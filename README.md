# PocketSlice

A full slicer and printer controller for Android. The slicing runs **on the phone** using Bambu Studio's own engine (libslic3r). It works with all Bambu Lab printers over LAN, Klipper/Moonraker printers (Creality K1, Voron, Qidi, Elegoo Neptune 4, ...), OctoPrint and PrusaLink. Any other printer works by exporting the G-code to SD/USB. The **Home** tab has a step-by-step connection guide for each printer.

> PocketSlice is an independent project. It is not affiliated with or endorsed by Bambu Lab. "Bambu Lab" and "Bambu Studio" are trademarks of their owners.

| Tab | What it does |
|---|---|
| **Prepare** | Import STL / 3MF (including Bambu Studio projects), 3D plate view, move/rotate gizmos on the model, scale, lay flat (pick a face), auto-arrange with optional rotation, undo/redo, duplicate, pick the printer, filament and process presets (Bambu's own A1 / A1 mini system profiles), quick process settings |
| **Preview** | Toolpath view coloured by line type (same legend as Bambu Studio), layer range slider, print time and filament use, export `.gcode.3mf` |
| **Device** | Finds printers on your Wi-Fi, live status (temperatures, progress, stage, AMS lite slots), camera, pause/resume/stop, speed modes, uploads and starts prints, or sends any `.gcode.3mf` exported from Bambu Studio on your PC |

You can also use **Share → PocketSlice** from any app: models land on the plate, and `.gcode.3mf` files go straight to the printer.

## Printer setup (once)

**Without Developer Mode (Send only):** turn on *Send only* in Device → Send print. The app uploads the sliced file over LAN using the access code, and you start it on the printer's screen (Print files). Status and the camera still work.

**Full remote control** (start, pause, stop, temperatures and speed from the phone) needs LAN-only + Developer Mode, because current firmware rejects control commands from third-party apps otherwise. If the app can't start a print remotely, it falls back to Send only automatically.

For full control:

1. Printer screen → **Settings → Network → LAN Only Mode: ON**, then **Developer Mode: ON**. Power-cycle after turning LAN mode on the first time.
2. Note the **access code** shown there and the **serial number** (Settings → Device).
3. A microSD card must be inserted (the A1 stores uploaded files on it).
4. Optional: turn on **LAN mode liveview** to get the camera.

Trade-off: in this mode Bambu Handy and cloud printing stop working.

The app pins the printer's self-signed TLS certificate the first time it connects, and refuses to connect if the certificate changes. Use "Forget certificate" if you reset the printer.

## Building

Open the folder in **Android Studio** (Ladybug or newer). You need SDK 35, NDK 27.2.12479018 and CMake 3.22.1 from the SDK Manager. Then press Run.

That gives you a **UI-only build**. Prepare, Preview of exported files, Device control and sending `.gcode.3mf` files all work. **Slice plate** shows "engine not included" until you build the engine.

### Adding the slicing engine (Bambu Studio's libslic3r)

The real slicer is Bambu Studio's C++ engine, cross-compiled for Android (arm64-v8a) with NDK 27.2. Building it takes about an hour the first time, on macOS or Linux:

```bash
# next to this repo:
git clone --depth 1 https://github.com/bambulab/BambuStudio.git ../BambuStudio
./native/build-deps-android.sh ../BambuStudio ../deps-android   # Boost, TBB, CGAL, OpenCV, OpenVDB, OCCT, ...
bash ./native/build-engine.sh                                    # patches + builds libpocketslice.so
```

`build-engine.sh` drops `libpocketslice.so` and `libc++_shared.so` into `app/src/main/jniLibs/arm64-v8a/`. When that file exists, Gradle uses it as-is and skips the CMake step. The binaries are not committed (they're about 60 MB). Release builds attach them to GitHub Releases.

### Updating printer profiles

`app/src/main/assets/profiles` holds every system printer profile from Bambu Studio: Bambu Lab, Creality, Prusa, Voron, Elegoo, Qidi, Anycubic, Anker, Geeetech and more. They are flattened so each preset is self-contained. To refresh them from a newer Bambu Studio:

```bash
python3 tools/flatten_profiles.py ../BambuStudio/resources/profiles app/src/main/assets/profiles
```

## Project layout

```
app/src/main/java/com/pavel/pocketslice/
  MainActivity.kt        top bar, tabs, share/open intents
  AppViewModel.kt        all app state: presets, plate, slicing, printer
  profiles/              loads flattened Bambu presets and writes engine configs
  model/                 STL + 3MF loaders, plate objects
  render/                OpenGL ES 3 plate and toolpath renderer, touch controls
  slicer/                JNI bridge, G-code parser, .gcode.3mf packager
  printer/               FTPS upload, MQTT control, SSDP discovery, camera, cert pinning
  ui/                    Prepare / Preview / Device screens
app/src/main/cpp/        JNI wrapper around libslic3r (stub when the engine isn't configured)
native/                  dependency cross-compile script and notes
tools/                   profile flattener
```

## Licence

PocketSlice is free software under the **GNU Affero General Public License v3.0** (see `LICENSE`). It links Bambu Studio's libslic3r and ships its printer profiles, which are AGPL-3.0 (derived from PrusaSlicer and Slic3r). Anyone who distributes this app, paid or free, must also offer the complete corresponding source.
