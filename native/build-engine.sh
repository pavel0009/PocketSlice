#!/usr/bin/env bash
# Build libpocketslice.so with Bambu Studio's slicing engine, outside Gradle,
# so errors are quick to read and fix. Run from the PocketSlice folder:
#   ./native/build-engine.sh 2>&1 | tee ../engine-build.log
set -euo pipefail
HERE=$(cd "$(dirname "$0")/.." && pwd)
BAMBU=$(cd "${1:-$HERE/../BambuStudio}" && pwd)
DEPS=$(cd "${2:-$HERE/../deps-android}" && pwd)/usr/local
NDK=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/27.2.12479018}
BUILD="$HERE/../engine-build"
JOBS=${JOBS:-4}   # libslic3r files need ~1-2 GB RAM each to compile

python3 "$HERE/native/patch-bambu-android.py" "$BAMBU"

cmake -S "$HERE/app/src/main/cpp" -B "$BUILD" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release \
    -DBAMBU_SOURCE_DIR="$BAMBU" \
    -DPOCKETSLICE_DEPS_PREFIX="$DEPS" \
    -DCMAKE_FIND_ROOT_PATH="$DEPS" \
    -DCMAKE_PREFIX_PATH="$DEPS" \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON

# -k 0: keep going past failures so one run shows every broken file
cmake --build "$BUILD" --target pocketslice -j "$JOBS" -- -k 0
# Strip debug info (~950 MB -> tens of MB) and drop the result where Gradle packages it.
TC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64"
[ -d "$TC" ] || TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
OUTLIBS="$HERE/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$OUTLIBS"
"$TC/bin/llvm-strip" --strip-unneeded -o "$OUTLIBS/libpocketslice.so" "$BUILD/libpocketslice.so"
cp "$TC/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$OUTLIBS/"
echo
echo "Engine built and installed into the app:"
ls -lh "$OUTLIBS"
echo
echo "16 KB page alignment check (the last column of every LOAD line must be 0x4000):"
"$TC/bin/llvm-readelf" -lW "$OUTLIBS/libpocketslice.so" | grep LOAD
