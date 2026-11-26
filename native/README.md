# Porting Bambu Studio's engine to Android: notes

`app/src/main/cpp/CMakeLists.txt` pulls in the whole Bambu Studio CMake project with
`SLIC3R_GUI=OFF` and links the `libslic3r` and `libslic3r_cgal` targets into
`libpocketslice.so`. `slicer_jni.cpp` then runs the same sequence as the Bambu Studio CLI:
load presets → `Print::apply` → `validate` → `process` → `export_gcode`.

Bambu Studio has no official Android build, so expect to fix a few things the first time.
These are the places most likely to break:

## Dependencies (`build-deps-android.sh`)

| Dependency | Status / what to watch for |
|---|---|
| GMP, MPFR, OpenSSL | Built by hand with `--host=aarch64-linux-android`; these normally just work |
| Boost | Bambu builds it with Boost's CMake. If `log` or `locale` fail, add `-DBOOST_LOCALE_ENABLE_ICU=OFF` |
| TBB | Needs `-DTBB_TEST=OFF`; on NDK r27 you may need `-DTBBMALLOC_BUILD=OFF` |
| OpenVDB / Blosc / OpenEXR | Heavy, and optional: libslic3r only compiles `OpenVDBUtils.cpp` when the `OpenVDB::openvdb` target exists. If these fail, remove their `include(...)` lines from the copied deps CMakeLists |
| OCCT | Only needed for STEP import. It's the slowest to build, and can be dropped by removing `Format/STEP.cpp` from libslic3r |
| OpenCV (core) | Builds with `-DBUILD_ANDROID_PROJECTS=OFF -DBUILD_JAVA=OFF` |
| CURL | Required by Bambu's top-level CMake even without the GUI. Build it against the OpenSSL above |
| GLEW, OpenCSG, GLFW, wxWidgets, FFmpeg, libharu | Skipped; desktop GUI only |
| OpenMeshCraft | Prebuilt desktop binary; skipped. The CMake switches to the MCUT boolean path |

## libslic3r itself

- **Top-level `find_package` calls** for OpenGL/GLEW/glfw may run even with `SLIC3R_GUI=OFF`. Wrap them in `if (SLIC3R_GUI)` in your BambuStudio checkout, or point them at dummy imported targets.
- **`boost::process` / `boost::dll`** are used in a few utility files. If they don't compile on Android, exclude those files; slicing doesn't need them.
- **Threads:** libslic3r uses TBB for parallel slicing, which works on Android. Slicing runs on `Dispatchers.Default`, never on the main thread.
- **Memory:** big models can use a few GB. The manifest sets `largeHeap`, but native memory isn't capped by the Java heap anyway.
- **Resources dir:** `set_resources_dir()` points at `filesDir/bbs_resources`. If the engine complains about a missing file (e.g. `info/filament_info.json`), copy that file from `BambuStudio/resources/` into assets and extract it there on first start.

## Checking the bridge without Android

`slicer_jni.cpp` only depends on libslic3r and JNI. You can link it into a small desktop test
program against a normal Linux build of Bambu Studio to check the config/model/print flow before
cross-compiling. Pass the files the app writes to `cache/slice/config/*.json` along with an STL.
