package com.pavel.pocketslice.slicer

/**
 * JNI bridge to Bambu Studio's slicing engine (libslic3r), see src/main/cpp/slicer_jni.cpp.
 * When the app is built without the engine, [isAvailable] is false and slice() returns an error.
 */
object NativeSlicer {

    fun interface ProgressListener {
        /** Called from the slicing thread. percent = -1 for message-only updates. */
        fun onProgress(percent: Int, message: String)
    }

    private val loaded: Boolean = try {
        System.loadLibrary("pocketslice")
        true
    } catch (t: UnsatisfiedLinkError) {
        false
    }

    val isAvailable: Boolean get() = loaded && nativeHasEngine()

    val engineVersion: String get() = if (loaded) nativeEngineVersion() else "not loaded"

    /**
     * Slices the given binary STLs (one per object) with their column-major 4x4 transforms
     * (16 floats per object, bed coordinates in mm) and writes plain G-code to [outGcode].
     * [paintPaths]: per object, a painted-support file or "" (see PlateObject.writePaint).
     * [extruders]: per object, its 1-based filament. [filamentJsons]: one preset per filament.
     * @return null on success, or an error message.
     */
    fun slice(
        resourcesDir: String,
        tempDir: String,
        stlPaths: Array<String>,
        transforms: FloatArray,
        paintPaths: Array<String>,
        extruders: IntArray,
        machineJson: String,
        processJson: String,
        filamentJsons: Array<String>,
        outGcode: String,
        listener: ProgressListener,
    ): String? {
        if (!loaded) return "Native library not loaded"
        return nativeSlice(resourcesDir, tempDir, stlPaths, transforms, paintPaths, extruders,
            machineJson, processJson, filamentJsons, outGcode, listener)
    }

    fun cancel() { if (loaded) nativeCancel() }

    @JvmStatic private external fun nativeHasEngine(): Boolean
    @JvmStatic private external fun nativeEngineVersion(): String
    @JvmStatic private external fun nativeCancel()
    @JvmStatic private external fun nativeSlice(
        resourcesDir: String,
        tempDir: String,
        stlPaths: Array<String>,
        transforms: FloatArray,
        paintPaths: Array<String>,
        extruders: IntArray,
        machineJson: String,
        processJson: String,
        filamentJsons: Array<String>,
        outGcode: String,
        listener: ProgressListener,
    ): String?
}
