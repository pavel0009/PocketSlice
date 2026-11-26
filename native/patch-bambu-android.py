#!/usr/bin/env python3
"""
Idempotent Android tweaks to a Bambu Studio checkout so libslic3r can be built
with SLIC3R_GUI=OFF for Android. Safe to run repeatedly.

Usage: python3 native/patch-bambu-android.py /path/to/BambuStudio
"""
import os
import sys

root = sys.argv[1]
MARK = "# [pocketslice-android]"


def patch(rel, old, new):
    p = os.path.join(root, rel)
    s = open(p).read()
    if new in s:
        return  # already applied
    if old not in s:
        raise SystemExit(f"anchor not found in {rel}:\n{old}")
    open(p, "w").write(s.replace(old, new, 1))
    print(f"patched {rel}")


# Desktop GUI libraries: not needed (and not available) for the headless engine
for pkg in ("find_package(OpenGL REQUIRED)", "find_package(GLEW REQUIRED)", "find_package(glfw3 REQUIRED)"):
    patch("CMakeLists.txt", f"\n{pkg}\n", f"\nif (NOT ANDROID) {MARK}\n    {pkg}\nendif ()\n")

# The desktop app copies FFmpeg .so files at configure time; there are none on Android
patch("src/CMakeLists.txt",
      "    if (NOT APPLE AND NOT FLATPAK)\n        set(output_sos_Release",
      f"    if (NOT APPLE AND NOT FLATPAK AND NOT ANDROID) {MARK}\n        set(output_sos_Release")

# fontconfig is linked on Linux but no engine code uses it, and Android has none
patch("src/libslic3r/CMakeLists.txt",
      "    if (NOT APPLE)\n        target_link_libraries(libslic3r fontconfig)",
      f"    if (NOT APPLE AND NOT ANDROID) {MARK}\n        target_link_libraries(libslic3r fontconfig)")
