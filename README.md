# PocketSlice

A full slicer and printer controller for Android. The slicing runs **on the phone** using Bambu Studio's own engine (libslic3r). It works with all Bambu Lab printers over LAN, Klipper/Moonraker printers (Creality K1, Voron, Qidi, Elegoo Neptune 4, ...), OctoPrint and PrusaLink. Any other printer works by exporting the G-code to SD/USB. The **Home** tab has a step-by-step connection guide for each printer.

<p align="center">
  <img src="docs/demo.gif" width="300" alt="PocketSlice demo: arrange and rotate a model, slice it on the phone, then play the nozzle path in Preview"><br>
  <sub>Recorded on an Android phone (the slicing wait is sped up). <a href="docs/demo.mp4">Watch in full quality (MP4)</a></sub>
</p>

<p align="center">
  <img src="docs/screenshots/prepare.jpg" width="200" alt="Prepare: the plate with the compact dock">
  <img src="docs/screenshots/preview-supports.jpg" width="200" alt="Preview: toolpaths with tree supports">
  <img src="docs/screenshots/makerworld.jpg" width="200" alt="MakerWorld inside the app">
  <img src="docs/screenshots/device.jpg" width="200" alt="Device: AMS slots and sending a print">
</p>

> PocketSlice is an independent project. It is not affiliated with or endorsed by Bambu Lab. "Bambu Lab" and "Bambu Studio" are trademarks of their owners.

| Tab | What it does |
|---|---|
| **Home** | New project, open a model, **MakerWorld / Printables / Thingiverse** inside the app, a **History** of opened and downloaded models, **My printers** (switch the active printer), and an **Add printer** wizard: brand → model (with pictures) → nozzle → connection, then a step-by-step setup guide and a connection test |
| **Prepare** | Import STL / 3MF / ZIP (including Bambu Studio and OrcaSlicer projects with their settings), 3D plate view, move/rotate gizmos, scale (with decimals), lay flat, split into parts, multi-select, compact auto-arrange, undo/redo, **support painting**, **multi-colour (AMS)**, the printer's own filament and process presets, custom filaments and printers |
| **Preview** | Toolpaths coloured by line type or by filament, prime tower, hide supports, layer range slider, **nozzle path player**, **pause at a layer**, print time and filament use, export `.gcode.3mf` (Bambu) or `.gcode` (other printers) |
| **Device** | Live status, temperatures and progress, pause/resume/stop, and upload + start prints. Bambu Lab adds printer discovery, AMS slots, camera (A1 / P1), speed modes and Send only. Also sends any `.gcode.3mf` / `.gcode` you already have |

### Highlights

| | |
|---|---|
| <img src="docs/screenshots/scale.jpg" width="220"> | **Bambu Studio projects open as the designer saved them.** A 3MF from MakerWorld keeps its scale (e.g. 107.14 %) and orientation, and PocketSlice offers to use the designer's process, plate type, filaments and colours (*Use project settings*). |
| <img src="docs/screenshots/preview-supports.jpg" width="220"> | **Supports that behave.** Before slicing, PocketSlice checks for parts that start in mid-air and asks whether to add tree or normal supports, only from the build plate by default. You can also paint where supports must or must not go. |
| <img src="docs/screenshots/multi-select.jpg" width="220"> | **Many objects at once.** Multi-select, move/scale/delete together, and a compact auto-arrange that packs parts into a tight block. Models made of several bodies (a case with lid and base) can be split into parts and laid flat. |
| <img src="docs/screenshots/add-printer.jpg" width="220"> | **Any printer.** Every Bambu Studio printer profile plus Prusa, Creality K2, Elegoo, Sovol, Anycubic and DIY printers from OrcaSlicer, each with a picture and its own setup guide. |

**Multi-colour printing:** add filaments 2, 3, ... (up to 16), pick a colour for each selected object from the colour bar, or load the spools straight from the AMS. PocketSlice works out the purge volumes from the colours, places the prime tower in a free corner and tells the printer which AMS slot feeds each filament.

**Model libraries:** MakerWorld, Printables and Thingiverse open inside the app. *Download 3MF* (or *Open in Bambu Studio*) puts the model on the plate, ZIPs are unpacked, and every download is kept in the History so it opens again without the site. MakerWorld opens as its desktop page so the print-profile 3MF is offered, not only the raw STL files.

**Remote access:** PocketSlice talks to printers on your local network. Bambu Lab's cloud does not let third-party apps start prints, so away from home use a VPN such as Tailscale to reach your home network. Klipper and OctoPrint printers also work through Obico or OctoEverywhere.

You can also use **Share → PocketSlice** from any app: models land on the plate, and sliced files go straight to the active printer.

## Supported printers

**189 printer models from 14 brands**: every printer profile that ships with Bambu Studio, plus Prusa, Creality K2, Elegoo, Sovol, Anycubic and DIY printers from OrcaSlicer. Each comes with its own presets, picture and setup guide, and anything missing can be added as a custom printer.

<p align="center"><img src="docs/screenshots/printers.jpg" alt="Supported printer brands" width="100%"></p>

### What works with each connection

| | Bambu Lab (LAN) | Klipper / Moonraker | OctoPrint | PrusaLink | USB / SD card |
|---|:---:|:---:|:---:|:---:|:---:|
| Slice on the phone | ✓ | ✓ | ✓ | ✓ | ✓ |
| Upload the file | ✓ | ✓ | ✓ | ✓ | export |
| Start the print from the phone | ✓ ¹ | ✓ | ✓ | ✓ | – |
| Live status and progress | ✓ | ✓ | ✓ | ✓ | – |
| Pause / resume / stop | ✓ ¹ | ✓ | ✓ | ✓ | – |
| Temperatures, speed, fans | ✓ ¹ | – | – | – | – |
| AMS slots and multi-colour | ✓ | – | – | – | – |
| Camera | A1, A1 mini, P1P, P1S | – | – | – | – |
| Pause at a layer (Preview) | ✓ | ✓ | ✓ | ✓ | ✓ |

¹ Needs LAN-only + Developer Mode on the printer. Without it, PocketSlice uploads the file (*Send only*) and you start it on the printer's screen.

| Brand | Models | How PocketSlice sends prints |
|---|---|---|
| **Bambu Lab** | A1, A1 mini, A2L, P1P, P1S, P2S, P3C, X1, X1 Carbon, X1E, X2D, H2C, H2D, H2D Pro, H2S, H3C | LAN with access code (FTPS + MQTT) |
| **Creality** | K2, K2 Plus, K2 Pro, K2 SE, K1, K1C, K1 SE, K1 Max, Hi, Ender-3 V3 / V3 KE / V3 Plus | Klipper / Moonraker (needs root + Moonraker) |
| | Ender-3 V2 / S1 / S1 Pro, Ender-5 / 5 Plus / 5 S1 / 5S, Ender-6, CR-10 Max / V2, CR-6 SE / Max | OctoPrint or SD card |
| **Voron** | 0.1, 2.4 (250/300/350), Trident (250/300/350) | Klipper / Moonraker |
| **Qidi** | X-Plus 3, X-Max 3, X-Smart 3, Q1 Pro, X-Plus 4 | Klipper / Moonraker |
| | X-Plus, X-Max, X-CF Pro | OctoPrint or SD card |
| **Elegoo** | Neptune 4 / 4 Pro / 4 Plus / 4 Max | Klipper / Moonraker |
| | Centauri Carbon, Centauri Carbon 2, Centauri, OrangeStorm Giga | USB stick (Elegoo's SDCP network protocol isn't supported yet) |
| **Sovol** | SV07, SV08, SV08 MAX, Zero, SV06 ACE | Klipper / Moonraker |
| | SV01, SV02, SV05, SV06, SV06 Plus | OctoPrint or SD card |
| | Neptune, Neptune 2 / 2D / 2S, Neptune 3 / 3 Pro / 3 Plus / 3 Max, Neptune X | OctoPrint or SD card |
| **Prusa** | MK4, MK4S, CORE One, CORE One L, XL, MK3.5, MINI, MK3S | PrusaLink, OctoPrint or USB/SD |
| **Vivedino** | Troodon 2.0 (Klipper / RRF) | Klipper / Moonraker; RRF via SD card |
| **Anycubic** | Kobra 3 / 3 Max, Kobra S1 / S1 Max, Kobra X, Kobra 2 series | USB/SD, or Klipper / Moonraker with the community Rinkhals firmware |
| | Kobra, Vyper, Chiron, i3 Mega S, 4Max Pro / Pro 2 | OctoPrint or SD card |
| **DIY / Generic** | Generic Klipper, Marlin, RRF, Repetier, belt and tool-changer printers | Klipper / Moonraker, OctoPrint, PrusaLink or SD |
| **Anything else** | "+ Custom printer" in Add printer: start from a similar printer, set bed size, firmware and G-code | any of the above |
| **Geeetech** | A10, A20, A30 series, Mizar series, Thunder, M1 | OctoPrint or SD card |
| **Anker** | M5, M5C | SD card / USB (no open LAN API) |
| **Tronxy, Voxelab** | X5SA 400, Aquila X2 | OctoPrint or SD card |

Fully tested so far: **Bambu Lab A1**. The other connections follow each system's public API. Please open an issue if something doesn't work with your printer.

Known limits: the in-app camera works on the A1 / A1 mini / P1P / P1S (other Bambu models use RTSP, not yet supported). Multi-colour works per object on single-nozzle printers with an AMS; painting colours onto parts of one object, and two-nozzle Bambu printers (H2D, H2C, X2D, ...), are not supported yet. Painted supports saved inside Bambu projects are not read yet (paint them again in the app).

## Free and Pro

PocketSlice is free: slicing, every printer, sending prints and the model libraries. A one-time **Pro** unlock (Google Play) adds auto-arrange, advanced process settings, multi-colour printing and the camera on more printers. Debug builds have a switch to test Pro.

## Bambu Lab printer setup (once)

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

`app/src/main/assets/profiles` holds every system printer profile from Bambu Studio, plus printers Bambu Studio doesn't have taken from **OrcaSlicer** (Prusa MK4/CORE One/XL, Creality K2, Elegoo Centauri Carbon, Sovol, Anycubic Kobra 3/S1 and generic DIY printers). They are flattened so each preset is self-contained. To refresh them:

```bash
git clone --depth 1 https://github.com/SoftFever/OrcaSlicer.git ../OrcaSlicer   # profiles only are needed
python3 tools/flatten_profiles.py ../BambuStudio/resources/profiles app/src/main/assets/profiles \
    --orca ../OrcaSlicer/resources/profiles Prusa,Creality,Elegoo,Sovol,Anycubic,Custom
```

Screenshots for this README live in `docs/screenshots/`.

## Project layout

```
app/src/main/java/com/pavel/pocketslice/
  MainActivity.kt        top bar, tabs, share/open intents
  AppViewModel.kt        all app state: presets, plate, slicing, printer
  profiles/              loads flattened Bambu presets and writes engine configs
  model/                 STL + 3MF loaders (incl. project settings), plate objects, arranger, body splitting
  render/                OpenGL ES 3 plate and toolpath renderer, touch controls
  slicer/                JNI bridge, G-code parser, .gcode.3mf packager
  printer/               FTPS upload, MQTT control, SSDP discovery, camera, cert pinning
  ui/                    Home / Prepare / Preview / Device screens, model browser, tour
  billing/               Google Play one-time Pro unlock
app/src/main/cpp/        JNI wrapper around libslic3r (stub when the engine isn't configured)
native/                  dependency cross-compile script and notes
tools/                   profile flattener
```

## Licence

PocketSlice is free software under the **GNU Affero General Public License v3.0** (see `LICENSE`). It links Bambu Studio's libslic3r and ships printer profiles from Bambu Studio and OrcaSlicer, all AGPL-3.0 (derived from PrusaSlicer and Slic3r). Anyone who distributes this app, paid or free, must also offer the complete corresponding source.
