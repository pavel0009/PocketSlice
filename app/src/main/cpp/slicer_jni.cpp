// JNI bridge between PocketSlice (Kotlin) and Bambu Studio's slicing engine (libslic3r).
//
// The flow mirrors Bambu Studio's CLI (src/BambuStudio.cpp) for a single plate:
//   load machine/process/filament presets -> load objects -> Print::apply ->
//   Print::validate -> Print::process -> Print::export_gcode
//
// Built with POCKETSLICE_HAS_ENGINE=0 this compiles to a stub so the app (UI, printer
// control, sending existing .gcode.3mf files) works before the engine is ported.

#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include <vector>

#define LOG_TAG "PocketSliceNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

#ifndef POCKETSLICE_HAS_ENGINE
#define POCKETSLICE_HAS_ENGINE 0
#endif

namespace {

std::string to_std(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

// Calls ProgressListener.onProgress(int, String) from whatever thread the engine reports on.
struct Progress {
    JavaVM *vm = nullptr;
    jobject listener = nullptr; // global ref
    jmethodID method = nullptr;

    void report(int percent, const std::string &msg) const {
        if (!vm || !listener) return;
        JNIEnv *env = nullptr;
        bool attached = false;
        if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
#ifdef __ANDROID__
            if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;   // NDK signature: JNIEnv**
#else
            if (vm->AttachCurrentThread(reinterpret_cast<void **>(&env), nullptr) != JNI_OK) return;
#endif
            attached = true;
        }
        jstring jmsg = env->NewStringUTF(msg.c_str());
        env->CallVoidMethod(listener, method, static_cast<jint>(percent), jmsg);
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(jmsg);
        if (attached) vm->DetachCurrentThread();
    }
};

} // namespace

#if POCKETSLICE_HAS_ENGINE

#include "libslic3r/libslic3r.h"
#include "libslic3r/Model.hpp"
#include "libslic3r/Print.hpp"
#include "libslic3r/PrintConfig.hpp"
#include "libslic3r/Utils.hpp"
#include "libslic3r/Geometry.hpp"
#include "libslic3r/GCode/GCodeProcessor.hpp"

using namespace Slic3r;

namespace {
std::atomic<Print *> g_running_print{nullptr};

std::string load_preset(DynamicPrintConfig &into, const std::string &path) {
    DynamicPrintConfig part;
    std::map<std::string, std::string> key_values;
    std::string reason;
    try {
        part.load_from_json(path, ForwardCompatibilitySubstitutionRule::Enable, key_values, reason);
    } catch (const std::exception &e) {
        return std::string("Cannot load ") + path + ": " + e.what();
    }
    if (!reason.empty()) return "Cannot load " + path + ": " + reason;
    into.apply(part, true);
    return {};
}

std::string run_slice(const std::string &resources, const std::string &temp,
                      const std::vector<std::string> &stls, const std::vector<float> &transforms,
                      const std::string &machine, const std::string &process, const std::string &filament,
                      const std::string &out_gcode, const Progress &progress) {
    set_resources_dir(resources);
    set_data_dir(temp);
    set_temporary_dir(temp);

    // 1. configuration: defaults <- printer <- process <- filament (same order as the CLI)
    DynamicPrintConfig config;
    config.apply(FullPrintConfig::defaults());
    for (const auto *p : {&machine, &process, &filament}) {
        std::string err = load_preset(config, *p);
        if (!err.empty()) return err;
    }
    config.normalize_fdm();

    // 2. model: one ModelObject per STL, placed with the app's transform
    Model model;
    for (size_t i = 0; i < stls.size(); ++i) {
        Model loaded;
        try {
            loaded = Model::read_from_file(stls[i], nullptr, nullptr,
                                           LoadStrategy::LoadModel | LoadStrategy::AddDefaultInstances);
        } catch (const std::exception &e) {
            return std::string("Cannot read model: ") + e.what();
        }
        for (ModelObject *src : loaded.objects) {
            ModelObject *obj = model.add_object(*src);
            obj->center_around_origin(false);
            Transform3d t = Transform3d::Identity();
            for (int c = 0; c < 4; ++c)
                for (int r = 0; r < 4; ++r)
                    t.matrix()(r, c) = transforms[i * 16 + c * 4 + r];   // column-major from Kotlin
            for (ModelInstance *inst : obj->instances)
                inst->set_transformation(Geometry::Transformation(t));
            obj->ensure_on_bed();
        }
    }
    if (model.objects.empty()) return "Nothing to slice";

    // 3. slice
    Print print;
    // Print::m_origin is an uninitialised Eigen vector; Bambu Studio always sets it per plate.
    // Leaving it unset gave random X offsets (and infinite time estimates) on some slices.
    print.set_plate_origin(Vec3d::Zero());
    g_running_print = &print;
    print.set_status_callback([&progress](const PrintBase::SlicingStatus &s) {
        progress.report(s.percent, s.text);
    });
    try {
        print.apply(model, config);
        std::vector<StringObjectException> warnings;
        StringObjectException err = print.validate(&warnings);
        if (!err.string.empty()) { g_running_print = nullptr; return err.string; }
        for (auto &w : warnings) progress.report(-1, "Warning: " + w.string);

        print.process();
        progress.report(90, "Generating G-code");
        GCodeProcessorResult result;
        print.export_gcode(out_gcode, &result, nullptr);
    } catch (const CanceledException &) {
        g_running_print = nullptr;
        return "Canceled";
    } catch (const std::exception &e) {
        g_running_print = nullptr;
        return e.what();
    }
    g_running_print = nullptr;
    return {};
}
} // namespace

#endif // POCKETSLICE_HAS_ENGINE

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_pavel_pocketslice_slicer_NativeSlicer_nativeHasEngine(JNIEnv *, jclass) {
    return POCKETSLICE_HAS_ENGINE ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_pavel_pocketslice_slicer_NativeSlicer_nativeEngineVersion(JNIEnv *env, jclass) {
#if POCKETSLICE_HAS_ENGINE
    return env->NewStringUTF((std::string("Bambu Studio libslic3r ") + SLIC3R_VERSION).c_str());
#else
    return env->NewStringUTF("none (UI-only build)");
#endif
}

JNIEXPORT void JNICALL
Java_com_pavel_pocketslice_slicer_NativeSlicer_nativeCancel(JNIEnv *, jclass) {
#if POCKETSLICE_HAS_ENGINE
    if (Print *p = g_running_print.load()) p->cancel();
#endif
}

JNIEXPORT jstring JNICALL
Java_com_pavel_pocketslice_slicer_NativeSlicer_nativeSlice(
        JNIEnv *env, jclass,
        jstring jresources, jstring jtemp, jobjectArray jstls, jfloatArray jtransforms,
        jstring jmachine, jstring jprocess, jstring jfilament, jstring jout, jobject jlistener) {
#if POCKETSLICE_HAS_ENGINE
    std::vector<std::string> stls;
    const jsize n = env->GetArrayLength(jstls);
    for (jsize i = 0; i < n; ++i) {
        auto s = static_cast<jstring>(env->GetObjectArrayElement(jstls, i));
        stls.push_back(to_std(env, s));
        env->DeleteLocalRef(s);
    }
    std::vector<float> transforms(static_cast<size_t>(env->GetArrayLength(jtransforms)));
    env->GetFloatArrayRegion(jtransforms, 0, static_cast<jsize>(transforms.size()), transforms.data());
    if (transforms.size() != stls.size() * 16)
        return env->NewStringUTF("transform array size mismatch");

    Progress progress;
    env->GetJavaVM(&progress.vm);
    progress.listener = env->NewGlobalRef(jlistener);
    jclass cls = env->GetObjectClass(jlistener);
    progress.method = env->GetMethodID(cls, "onProgress", "(ILjava/lang/String;)V");
    env->DeleteLocalRef(cls);

    LOGI("slicing %zu object(s)", stls.size());
    std::string err = run_slice(to_std(env, jresources), to_std(env, jtemp), stls, transforms,
                                to_std(env, jmachine), to_std(env, jprocess), to_std(env, jfilament),
                                to_std(env, jout), progress);
    env->DeleteGlobalRef(progress.listener);
    if (!err.empty()) {
        LOGE("slice failed: %s", err.c_str());
        return env->NewStringUTF(err.c_str());
    }
    return nullptr;
#else
    (void) jresources; (void) jtemp; (void) jstls; (void) jtransforms;
    (void) jmachine; (void) jprocess; (void) jfilament; (void) jout; (void) jlistener;
    return env->NewStringUTF("Slicing engine not included in this build");
#endif
}

} // extern "C"
