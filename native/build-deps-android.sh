#!/usr/bin/env bash
# Cross-compile Bambu Studio's engine dependencies for Android (arm64-v8a).
#
# This is the hard part of the port. It reuses Bambu Studio's own deps/ CMake
# project with the Android NDK toolchain, and builds the three autotools
# libraries (GMP, MPFR, OpenSSL) by hand first because Bambu's recipes don't
# pass an Android --host to configure. Expect to fix a few recipes the first
# time; notes are in native/README.md.
#
# Usage:
#   export ANDROID_NDK=$HOME/Android/Sdk/ndk/27.2.12479018
#   ./native/build-deps-android.sh /path/to/BambuStudio /path/to/deps-out
#
# Then set in gradle.properties:
#   pocketslice.bambuSource=/path/to/BambuStudio
#   pocketslice.depsPrefix=/path/to/deps-out

set -euo pipefail

BAMBU_SRC=$(cd "${1:?path to BambuStudio checkout}" && pwd)
mkdir -p "${2:?output prefix}"
OUT=$(cd "$2" && pwd)
API=${ANDROID_API:-26}
ABI=arm64-v8a
TRIPLE=aarch64-linux-android
JOBS=${JOBS:-$(sysctl -n hw.ncpu 2>/dev/null || nproc)}
: "${ANDROID_NDK:=$HOME/Library/Android/sdk/ndk/27.2.12479018}"
[ -d "$ANDROID_NDK" ] || { echo "NDK not found at $ANDROID_NDK"; exit 1; }

TC="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -d "$TC" ] || TC="$ANDROID_NDK/toolchains/llvm/prebuilt/darwin-x86_64"
export AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" STRIP="$TC/bin/llvm-strip"
export CC="$TC/bin/${TRIPLE}${API}-clang" CXX="$TC/bin/${TRIPLE}${API}-clang++"
TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake"

# Bambu's deps project installs into $DESTDIR/usr/local; put everything there.
PFX="$OUT/usr/local"
WORK="$OUT/_build"
mkdir -p "$WORK" "$PFX"

fetch() { # dest url [mirror-url...]
    local dest=$1; shift
    [ -f "$dest" ] && return 0
    for url in "$@"; do
        if curl -L --fail --retry 3 --retry-delay 2 -o "$dest.part" "$url"; then
            mv "$dest.part" "$dest"; return 0
        fi
        echo "download failed from $url, trying next mirror"
    done
    rm -f "$dest.part"; echo "could not download $dest"; exit 1
}

# ---------------------------------------------------------------- GMP
if [ ! -f "$PFX/lib/libgmp.a" ]; then
    echo "== GMP"
    fetch "$WORK/gmp.tar.xz" https://ftp.gnu.org/gnu/gmp/gmp-6.3.0.tar.xz https://gmplib.org/download/gmp/gmp-6.3.0.tar.xz https://mirrors.kernel.org/gnu/gmp/gmp-6.3.0.tar.xz
    rm -rf "$WORK/gmp" && mkdir "$WORK/gmp" && tar -xf "$WORK/gmp.tar.xz" -C "$WORK/gmp" --strip-components=1
    (cd "$WORK/gmp" && ./configure --host=$TRIPLE --prefix="$PFX" --enable-static --disable-shared \
        --enable-cxx --with-pic && make -j"$JOBS" && make install)
fi

# ---------------------------------------------------------------- MPFR
if [ ! -f "$PFX/lib/libmpfr.a" ]; then
    echo "== MPFR"
    fetch "$WORK/mpfr.tar.xz" https://ftp.gnu.org/gnu/mpfr/mpfr-4.2.1.tar.xz https://www.mpfr.org/mpfr-4.2.1/mpfr-4.2.1.tar.xz https://mirrors.kernel.org/gnu/mpfr/mpfr-4.2.1.tar.xz
    rm -rf "$WORK/mpfr" && mkdir "$WORK/mpfr" && tar -xf "$WORK/mpfr.tar.xz" -C "$WORK/mpfr" --strip-components=1
    (cd "$WORK/mpfr" && ./configure --host=$TRIPLE --prefix="$PFX" --enable-static --disable-shared \
        --with-gmp="$PFX" --with-pic && make -j"$JOBS" && make install)
fi

# ---------------------------------------------------------------- OpenSSL (libslic3r's CMake requires it)
if [ ! -f "$PFX/lib/libssl.a" ]; then
    echo "== OpenSSL"
    fetch "$WORK/openssl.tgz" https://github.com/openssl/openssl/releases/download/openssl-3.3.2/openssl-3.3.2.tar.gz
    rm -rf "$WORK/openssl" && mkdir "$WORK/openssl" && tar -xf "$WORK/openssl.tgz" -C "$WORK/openssl" --strip-components=1
    (cd "$WORK/openssl" && export PATH="$TC/bin:$PATH" ANDROID_NDK_ROOT="$ANDROID_NDK" && \
        ./Configure android-arm64 -D__ANDROID_API__=$API no-shared no-tests --prefix="$PFX" --libdir=lib \
        && make -j"$JOBS" && make install_sw)
fi
unset CC CXX AR RANLIB STRIP

# ---------------------------------------------------------------- Bambu's deps project
# Copy deps/ and drop desktop-only pieces (OpenGL, GUI, media) that libslic3r doesn't need.
DEPS="$WORK/bambu-deps"
rm -rf "$DEPS" && cp -r "$BAMBU_SRC/deps" "$DEPS"
python3 - "$DEPS/CMakeLists.txt" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p).read()
for name in ["GLEW/GLEW.cmake", "OpenCSG/OpenCSG.cmake", "OpenMeshCraft/OpenMeshCraft.cmake",
             "libharu/libharu.cmake", "FFMPEG/FFMPEG.cmake", "wxWidgets/wxWidgets.cmake", "GLFW/GLFW.cmake"]:
    s = s.replace(f"include({name})", f"# android: skipped include({name})")
# dependency lists may still reference the skipped targets
s = re.sub(r"\bdep_(GLEW|OpenCSG|OpenMeshCraft|libharu|FFMPEG|wxWidgets|GLFW)\b", "", s)
open(p, "w").write(s)
PY

# Android-specific fixes to individual dependency recipes
python3 - "$DEPS" "$PFX" <<'PY'
import sys, os
d, pfx = sys.argv[1], sys.argv[2]
def patch(rel, old, new):
    p = os.path.join(d, rel); s = open(p).read()
    if old not in s:
        raise SystemExit(f"patch anchor not found in {rel}: {old!r}")
    open(p, "w").write(s.replace(old, new, 1))

# Bambu's Linux recipe (used for Android too) *overwrites* DEP_CMAKE_OPTS, which
# silently dropped ANDROID_ABI and made every CMake dependency 32-bit ARM.
patch("deps-linux.cmake",
      'set(DEP_CMAKE_OPTS "-DCMAKE_POSITION_INDEPENDENT_CODE=ON")',
      'list(APPEND DEP_CMAKE_OPTS "-DCMAKE_POSITION_INDEPENDENT_CODE=ON")')

# Boost 1.84 Boost.Locale: source_group(TREE) rejects locale.hpp with newer CMake
patch("Boost/Boost.cmake",
      "${CMAKE_CURRENT_LIST_DIR}/0001-FIX-OBS-cannot-start-streaming-on-MAC.patch\n",
      "${CMAKE_CURRENT_LIST_DIR}/0001-FIX-OBS-cannot-start-streaming-on-MAC.patch\n"
      "    COMMAND sed -i.bak \"/source_group(TREE/d\" libs/locale/CMakeLists.txt\n")
# Assimp's bundled minizip uses the glibc *64 stdio names; on Android off_t is already 64-bit
patch("Assimp/Assimp.cmake",
      "-DASSIMP_WARNINGS_AS_ERRORS=OFF\n",
      "-DASSIMP_WARNINGS_AS_ERRORS=OFF\n"
      "        \"-DCMAKE_C_FLAGS=-Dfopen64=fopen -Dftello64=ftell -Dfseeko64=fseek\"\n")
# CURL: point it at the OpenSSL we cross-compiled (Android is neither APPLE nor Linux in its recipe)
patch("CURL/CURL.cmake",
      "-DUSE_MBEDTLS:BOOL=OFF\n",
      "-DUSE_MBEDTLS:BOOL=OFF\n"
      "  -DCMAKE_USE_OPENSSL:BOOL=ON\n"
      "  -DCURL_CA_PATH:STRING=none\n"
      f"  -DOPENSSL_ROOT_DIR:PATH={pfx}\n"
      f"  -DOPENSSL_INCLUDE_DIR:PATH={pfx}/include\n"
      f"  -DOPENSSL_CRYPTO_LIBRARY:FILEPATH={pfx}/lib/libcrypto.a\n"
      f"  -DOPENSSL_SSL_LIBRARY:FILEPATH={pfx}/lib/libssl.a\n")
# OpenVDB (needed by tree supports): let its find modules see our prefix. The NDK
# toolchain restricts find_* to CMAKE_FIND_ROOT_PATH, and Bambu's Linux recipe
# drops our DEP_CMAKE_OPTS, so pass the roots here explicitly.
patch("OpenVDB/OpenVDB.cmake",
      "-DDISABLE_DEPENDENCY_VERSION_CHECKS=ON",
      "-DDISABLE_DEPENDENCY_VERSION_CHECKS=ON\n"
      f"        -DCMAKE_FIND_ROOT_PATH:PATH={pfx}\n"
      f"        -DBOOST_ROOT:PATH={pfx}\n"
      f"        -DBoost_INCLUDE_DIR:PATH={pfx}/include\n"
      "        -DBoost_USE_STATIC_LIBS:BOOL=ON\n"
      "        -DOPENVDB_BUILD_VDB_PRINT:BOOL=OFF\n"
      "        -DOPENVDB_BUILD_BINARIES:BOOL=OFF\n")
# TBB copies libc++_shared.so from the pre-r23 NDK layout when ANDROID_STL=c++_shared;
# it's a static library anyway, so build it against the static STL headers.
patch("TBB/TBB.cmake",
      "-DTBB_BUILD_SHARED=OFF\n",
      "-DTBB_BUILD_SHARED=OFF\n"
      "        -DANDROID_STL=c++_static\n")
# OpenCV: don't build the Android Java/Gradle sample projects
patch("OpenCV/OpenCV.cmake",
      "-DBUILD_JAVA=OFF\n",
      "-DBUILD_JAVA=OFF\n"
      "       -DBUILD_ANDROID_PROJECTS=OFF\n"
      "       -DBUILD_ANDROID_EXAMPLES=OFF\n"
      "       -DBUILD_ANDROID_SERVICE=OFF\n"
      "       -DBUILD_KOTLIN_EXTENSIONS=OFF\n")
PY

cmake -S "$DEPS" -B "$WORK/deps-build" -G "Unix Makefiles" \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN_FILE" \
    -DANDROID_ABI=$ABI -DANDROID_PLATFORM=android-$API -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release \
    -DDESTDIR="$OUT" \
    -DCMAKE_PREFIX_PATH="$PFX" \
    -DCMAKE_FIND_ROOT_PATH="$PFX" \
    -DDEP_BUILD_GMP=OFF -DDEP_BUILD_MPFR=OFF -DDEP_BUILD_OPENSSL=OFF \
    -DDEP_BUILD_WXWIDGETS=OFF -DDEP_BUILD_GLFW=OFF -DDEP_BUILD_FFMPEG=OFF \
    -DDEP_BUILD_LIBHARU=OFF -DDEP_BUILD_TIFF=OFF -DDEP_DEBUG=OFF \
    -DDEP_CMAKE_OPTS="-DANDROID_ABI=$ABI;-DANDROID_PLATFORM=android-$API;-DANDROID_STL=c++_shared;-DCMAKE_FIND_ROOT_PATH=$PFX;-DCMAKE_FIND_ROOT_PATH_MODE_PACKAGE=BOTH;-DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=BOTH;-DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=BOTH"

cmake --build "$WORK/deps-build" -j"$JOBS"

echo
echo "Done. Dependencies installed under: $PFX"
echo "Add to gradle.properties:"
echo "  pocketslice.bambuSource=$BAMBU_SRC"
echo "  pocketslice.depsPrefix=$OUT"
