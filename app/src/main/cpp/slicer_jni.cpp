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
#include "libslic3r/TriangleSelector.hpp"
#include "libslic3r/FlushVolCalc.hpp"
#include "libslic3r/Preset.hpp"
#include <unordered_map>
#include <cstdio>
#include <cmath>
#include <algorithm>

using namespace Slic3r;

// libslic3r's FlushVolCalculator calls RGB2HSV, which lives in Bambu Studio's GUI code
// (src/slic3r/Utils/ColorSpaceConvert.cpp, needs wxWidgets). Same function, no GUI.
// r, g, b in [0, 1]; h in [0, 360], s and v in [0, 1].
void RGB2HSV(float r, float g, float b, float *h, float *s, float *v) {
    float cmax = std::max(std::max(r, g), b);
    float cmin = std::min(std::min(r, g), b);
    float delta = cmax - cmin;
    if (std::abs(delta) < 0.001f) *h = 0.f;
    else if (cmax == r) *h = 60.f * std::fmod((g - b) / delta, 6.f);
    else if (cmax == g) *h = 60.f * ((b - r) / delta + 2);
    else *h = 60.f * ((r - g) / delta + 4);
    *s = std::abs(cmax) < 0.001f ? 0.f : delta / cmax;
    *v = cmax;
}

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

// Painted support for one object, written by the app: int32 count, then count x
// (float cx, cy, cz, int8 state) - triangle centroids in the STL's own coordinates.
// Facets are matched by position because the engine may reorder or repair triangles.
struct PaintMark { float x, y, z; int8_t state; };

std::vector<PaintMark> read_paint(const std::string &path) {
    std::vector<PaintMark> out;
    if (path.empty()) return out;
    FILE *f = fopen(path.c_str(), "rb");
    if (!f) return out;
    int32_t n = 0;
    if (fread(&n, 4, 1, f) == 1 && n > 0 && n < 50000000) {
        out.reserve(size_t(n));
        for (int32_t i = 0; i < n; ++i) {
            PaintMark m{};
            if (fread(&m.x, 4, 1, f) != 1 || fread(&m.y, 4, 1, f) != 1 || fread(&m.z, 4, 1, f) != 1 ||
                fread(&m.state, 1, 1, f) != 1) break;
            out.push_back(m);
        }
    }
    fclose(f);
    return out;
}

// Applies paint marks to every volume of obj. Returns {enforced facets, blocked facets}.
std::pair<int, int> apply_paint(ModelObject *obj, const std::vector<PaintMark> &marks) {
    std::pair<int, int> count{0, 0};
    if (marks.empty()) return count;
    const double q = 1000.0;   // 0.001 mm grid
    auto key = [](int64_t x, int64_t y, int64_t z) {
        return (uint64_t(x & 0x1FFFFF) << 42) | (uint64_t(y & 0x1FFFFF) << 21) | uint64_t(z & 0x1FFFFF);
    };
    std::unordered_map<uint64_t, int8_t> grid;
    grid.reserve(marks.size() * 2);
    for (const auto &m : marks)
        grid[key(llround(m.x * q), llround(m.y * q), llround(m.z * q))] = m.state;

    for (ModelVolume *v : obj->volumes) {
        if (!v->is_model_part()) continue;
        const TriangleMesh &mesh = v->mesh();
        const Transform3d &mx = v->get_matrix();
        TriangleSelector sel(mesh);
        bool any = false;
        for (size_t i = 0; i < mesh.its.indices.size(); ++i) {
            const auto &t = mesh.its.indices[i];
            Vec3d c = (mesh.its.vertices[t[0]].cast<double>() + mesh.its.vertices[t[1]].cast<double>() +
                       mesh.its.vertices[t[2]].cast<double>()) / 3.0;
            c = mx * c;
            int64_t cx = llround(c.x() * q), cy = llround(c.y() * q), cz = llround(c.z() * q);
            int8_t state = -1;
            for (int dx = -2; dx <= 2 && state < 0; ++dx)
                for (int dy = -2; dy <= 2 && state < 0; ++dy)
                    for (int dz = -2; dz <= 2 && state < 0; ++dz) {
                        auto it = grid.find(key(cx + dx, cy + dy, cz + dz));
                        if (it != grid.end()) state = it->second;
                    }
            if (state == 1) { sel.set_facet(int(i), EnforcerBlockerType::ENFORCER); ++count.first; any = true; }
            else if (state == 2) { sel.set_facet(int(i), EnforcerBlockerType::BLOCKER); ++count.second; any = true; }
        }
        if (any) v->supported_facets.set(sel);
    }
    return count;
}

std::string load_filament(DynamicPrintConfig &into, const std::string &path) {
    into.apply(FullPrintConfig::defaults());
    return load_preset(into, path);
}

int hex2(const std::string &c, int at) {
    if (c.size() < size_t(at + 2)) return 0;
    return int(std::strtol(c.substr(at, 2).c_str(), nullptr, 16));
}

std::string run_slice(const std::string &resources, const std::string &temp,
                      const std::vector<std::string> &stls, const std::vector<float> &transforms,
                      const std::vector<std::string> &paints, const std::vector<int> &extruders,
                      const std::string &machine, const std::string &process,
                      const std::vector<std::string> &filaments,
                      const std::string &out_gcode, const Progress &progress) {
    set_resources_dir(resources);
    set_data_dir(temp);
    set_temporary_dir(temp);
    if (filaments.empty()) return "No filament";

    // 1. configuration: defaults <- printer <- process <- filament 1 (same order as the CLI)
    DynamicPrintConfig config;
    config.apply(FullPrintConfig::defaults());
    for (const auto *p : {&machine, &process, &filaments[0]}) {
        std::string err = load_preset(config, *p);
        if (!err.empty()) return err;
    }

    // Several filaments (AMS): every filament option becomes a vector with one value per
    // filament, like PresetBundle::full_fff_config() does for a single-nozzle printer.
    const size_t nf = filaments.size();
    if (nf > 1) {
        std::vector<DynamicPrintConfig> fc(nf);
        for (size_t i = 0; i < nf; ++i) {
            std::string err = load_filament(fc[i], filaments[i]);
            if (!err.empty()) return err;
        }
        for (const std::string &key : Preset::filament_options()) {
            if (key == "compatible_prints" || key == "compatible_printers") continue;
            ConfigOption *dst = config.option(key, false);
            if (!dst) continue;
            if (dst->is_scalar()) continue;   // first filament already applied
            std::vector<const ConfigOption *> src(nf, nullptr);
            bool ok = true;
            for (size_t i = 0; i < nf; ++i) { src[i] = fc[i].option(key); if (!src[i]) ok = false; }
            if (!ok) continue;
            try { static_cast<ConfigOptionVectorBase *>(dst)->set(src); } catch (...) {}
        }
        auto &self = config.option<ConfigOptionInts>("filament_self_index", true)->values;
        self.resize(nf);
        for (size_t i = 0; i < nf; ++i) self[i] = int(i + 1);
        config.option<ConfigOptionInts>("filament_map", true)->values.assign(nf, 1);

        // Purge volumes between colours, estimated from the colours like Bambu Studio's
        // "Flushing volumes" dialog.
        const auto *colours = config.option<ConfigOptionStrings>("filament_colour");
        const auto *ids = config.option<ConfigOptionStrings>("filament_ids");
        int dataset = 0;
        if (const auto *d = config.option<ConfigOptionInts>("nozzle_flush_dataset"); d && !d->values.empty()) dataset = d->values[0];
        FlushVolCalculator calc(107, g_max_flush_volume, dataset);
        std::vector<double> flush(nf * nf, 0.);
        for (size_t a = 0; a < nf; ++a)
            for (size_t b = 0; b < nf; ++b) {
                if (a == b) continue;
                std::string ca = colours && a < colours->values.size() ? colours->values[a] : "#FFFFFF";
                std::string cb = colours && b < colours->values.size() ? colours->values[b] : "#FFFFFF";
                std::string ia = ids && a < ids->values.size() ? ids->values[a] : "";
                std::string ib = ids && b < ids->values.size() ? ids->values[b] : "";
                int va = 280;
                try {
                    va = calc.calc_flush_vol(ia, ib, 255, hex2(ca, 1), hex2(ca, 3), hex2(ca, 5), 255, hex2(cb, 1), hex2(cb, 3), hex2(cb, 5));
                } catch (...) {}
                flush[a * nf + b] = double(va);
            }
        config.option<ConfigOptionFloats>("flush_volumes_matrix", true)->values = flush;
        config.option<ConfigOptionFloats>("flush_multiplier", true)->values.assign(1, 1.0);
        config.option<ConfigOptionBool>("enable_prime_tower", true)->value = true;
    }
    config.normalize_fdm();

    // 2. model: one ModelObject per STL, placed with the app's transform
    Model model;
    int enforced = 0, blocked = 0;
    for (size_t i = 0; i < stls.size(); ++i) {
        Model loaded;
        try {
            loaded = Model::read_from_file(stls[i], nullptr, nullptr,
                                           LoadStrategy::LoadModel | LoadStrategy::AddDefaultInstances);
        } catch (const std::exception &e) {
            return std::string("Cannot read model: ") + e.what();
        }
        const std::vector<PaintMark> marks = read_paint(i < paints.size() ? paints[i] : std::string());
        const int extruder = i < extruders.size() ? std::max(1, std::min(int(nf), extruders[i])) : 1;
        for (ModelObject *src : loaded.objects) {
            ModelObject *obj = model.add_object(*src);
            auto c = apply_paint(obj, marks);   // before centering: marks are in STL coordinates
            enforced += c.first; blocked += c.second;
            if (nf > 1) {
                obj->config.set("extruder", extruder);
                for (ModelVolume *v : obj->volumes) v->config.set("extruder", extruder);
            }
            obj->center_around_origin(false);
            Transform3d t = Transform3d::Identity();
            for (int c4 = 0; c4 < 4; ++c4)
                for (int r = 0; r < 4; ++r)
                    t.matrix()(r, c4) = transforms[i * 16 + c4 * 4 + r];   // column-major from Kotlin
            for (ModelInstance *inst : obj->instances)
                inst->set_transformation(Geometry::Transformation(t));
            obj->ensure_on_bed();
        }
    }
    if (model.objects.empty()) return "Nothing to slice";
    if (enforced > 0 || blocked > 0)
        LOGI("painted support: %d enforced, %d blocked facets", enforced, blocked);
    // Painted "add support" with supports switched off: support only where painted
    // (Bambu Studio's manual "normal" / "tree" support types).
    if (enforced > 0) {
        auto *on = config.option<ConfigOptionBool>("enable_support", true);
        if (!on->value) {
            on->value = true;
            auto *type = config.option<ConfigOptionEnum<SupportType>>("support_type", true);
            type->value = is_tree(type->value) ? stTree : stNormal;
        }
    }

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
        jobjectArray jpaints, jintArray jextruders,
        jstring jmachine, jstring jprocess, jobjectArray jfilaments, jstring jout, jobject jlistener) {
#if POCKETSLICE_HAS_ENGINE
    auto strings = [env](jobjectArray arr) {
        std::vector<std::string> out;
        if (!arr) return out;
        const jsize n = env->GetArrayLength(arr);
        for (jsize i = 0; i < n; ++i) {
            auto s = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
            out.push_back(to_std(env, s));
            if (s) env->DeleteLocalRef(s);
        }
        return out;
    };
    std::vector<std::string> stls = strings(jstls);
    std::vector<std::string> paints = strings(jpaints);
    std::vector<std::string> filaments = strings(jfilaments);
    std::vector<int> extruders;
    if (jextruders) {
        extruders.resize(size_t(env->GetArrayLength(jextruders)));
        env->GetIntArrayRegion(jextruders, 0, jsize(extruders.size()), reinterpret_cast<jint *>(extruders.data()));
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

    LOGI("slicing %zu object(s), %zu filament(s)", stls.size(), filaments.size());
    std::string err = run_slice(to_std(env, jresources), to_std(env, jtemp), stls, transforms, paints, extruders,
                                to_std(env, jmachine), to_std(env, jprocess), filaments,
                                to_std(env, jout), progress);
    env->DeleteGlobalRef(progress.listener);
    if (!err.empty()) {
        LOGE("slice failed: %s", err.c_str());
        return env->NewStringUTF(err.c_str());
    }
    return nullptr;
#else
    (void) jresources; (void) jtemp; (void) jstls; (void) jtransforms;
    (void) jpaints; (void) jextruders;
    (void) jmachine; (void) jprocess; (void) jfilaments; (void) jout; (void) jlistener;
    return env->NewStringUTF("Slicing engine not included in this build");
#endif
}

} // extern "C"
