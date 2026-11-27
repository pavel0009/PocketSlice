cmake_minimum_required(VERSION 3.22)
project(pocketslice LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Passed from app/build.gradle.kts (gradle.properties: pocketslice.bambuSource / pocketslice.depsPrefix)
set(BAMBU_SOURCE_DIR "" CACHE PATH "Bambu Studio source checkout")
set(POCKETSLICE_DEPS_PREFIX "" CACHE PATH "Prefix with Android-built Boost/TBB/CGAL/... (native/build-deps-android.sh)")

add_library(pocketslice SHARED slicer_jni.cpp)
# Android 15+ devices can use 16 KB memory pages, and Google Play requires 16 KB-aligned native libraries.
target_link_options(pocketslice PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")
target_link_libraries(pocketslice PRIVATE log android)

if (BAMBU_SOURCE_DIR AND EXISTS "${BAMBU_SOURCE_DIR}/src/libslic3r/Print.hpp"
        AND POCKETSLICE_DEPS_PREFIX AND EXISTS "${POCKETSLICE_DEPS_PREFIX}")
    message(STATUS "PocketSlice: building with Bambu Studio engine from ${BAMBU_SOURCE_DIR}")

    # Headless engine build: Bambu Studio's own CMake with the GUI switched off.
    list(PREPEND CMAKE_PREFIX_PATH "${POCKETSLICE_DEPS_PREFIX}" "${POCKETSLICE_DEPS_PREFIX}/usr/local")
    list(PREPEND CMAKE_FIND_ROOT_PATH "${POCKETSLICE_DEPS_PREFIX}" "${POCKETSLICE_DEPS_PREFIX}/usr/local")
    set(SLIC3R_GUI OFF CACHE BOOL "" FORCE)
    set(SLIC3R_STATIC ON CACHE BOOL "" FORCE)
    set(SLIC3R_PCH ON CACHE BOOL "" FORCE)   # Bambu relies on its precompiled header for some includes
    set(SLIC3R_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(SLIC3R_BUILD_SANDBOXES OFF CACHE BOOL "" FORCE)
    set(BUILD_BBS_TEST_TOOLS OFF CACHE BOOL "" FORCE)
    # The prebuilt OpenMeshCraft boolean library is desktop-only; use the MCUT path.
    set(SLIC3R_ENABLE_OPENMESHCRAFT_BOOLEAN OFF CACHE BOOL "" FORCE)
    set(SLIC3R_ALLOW_MCUT_BOOLEAN ON CACHE BOOL "" FORCE)
    set(LINUX_CLI_COMPILE ON CACHE BOOL "" FORCE)
    set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE BOTH)
    set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY BOTH)
    set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE BOTH)
    # OpenCV installs its Android CMake config under sdk/native/jni
    foreach(_p "${POCKETSLICE_DEPS_PREFIX}" "${POCKETSLICE_DEPS_PREFIX}/usr/local")
        if (EXISTS "${_p}/sdk/native/jni/OpenCVConfig.cmake")
            set(OpenCV_DIR "${_p}/sdk/native/jni" CACHE PATH "" FORCE)
        endif()
    endforeach()

    add_subdirectory("${BAMBU_SOURCE_DIR}" bambustudio EXCLUDE_FROM_ALL)

    target_compile_definitions(pocketslice PRIVATE POCKETSLICE_HAS_ENGINE=1)
    target_include_directories(pocketslice PRIVATE
        "${BAMBU_SOURCE_DIR}/src"
        "${BAMBU_SOURCE_DIR}/src/eigen"
        "${BAMBU_SOURCE_DIR}/src/libigl"
        "${CMAKE_BINARY_DIR}/bambustudio/src/platform"
        "${POCKETSLICE_DEPS_PREFIX}/include"
        "${CMAKE_BINARY_DIR}/bambustudio/src"
        "${CMAKE_BINARY_DIR}/bambustudio/src/libslic3r")
    # A few symbols libslic3r expects from Bambu's GUI layer (log upload over HTTP,
    # log encryption, SVG parsing). These files are self-contained, so compile them in.
    target_sources(pocketslice PRIVATE
        nanosvg_impl.cpp
        "${BAMBU_SOURCE_DIR}/src/slic3r/Utils/Http.cpp"
        "${BAMBU_SOURCE_DIR}/src/slic3r/Utils/BBLUtil.cpp")
    target_link_libraries(pocketslice PRIVATE libslic3r libslic3r_cgal
        "${POCKETSLICE_DEPS_PREFIX}/lib/libcurl.a"
        "${POCKETSLICE_DEPS_PREFIX}/lib/libssl.a"
        "${POCKETSLICE_DEPS_PREFIX}/lib/libcrypto.a"
        z)
else()
    message(WARNING "PocketSlice: Bambu Studio engine not configured - building UI-only native stub. "
                    "Set pocketslice.bambuSource and pocketslice.depsPrefix in gradle.properties.")
    target_compile_definitions(pocketslice PRIVATE POCKETSLICE_HAS_ENGINE=0)
endif()
