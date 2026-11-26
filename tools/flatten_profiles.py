#!/usr/bin/env python3
"""
Flatten Bambu Studio system profiles into self-contained JSON files for the app.

Bambu Studio profiles use `inherits` (parent preset) and `include` (template
snippets such as start/end G-code). The Android app doesn't ship Bambu's
PresetBundle loader, so this script resolves both and writes one flat JSON per
preset, plus an index.

Usage:
  git clone --depth 1 https://github.com/bambulab/BambuStudio.git
  python3 tools/flatten_profiles.py BambuStudio/resources/profiles/BBL \
      app/src/main/assets/profiles "Bambu Lab A1" "Bambu Lab A1 mini"

Profiles come from Bambu Studio (AGPL-3.0).
"""
import json
import os
import sys

META_KEYS = {"inherits", "include", "from", "instantiation", "setting_id",
             "base_id", "upward_compatible_machine"}


def load_all(root):
    presets = {}
    for kind in ("machine", "filament", "process"):
        d = os.path.join(root, kind)
        for dirpath, _, files in os.walk(d):
            for f in files:
                if not f.endswith(".json"):
                    continue
                with open(os.path.join(dirpath, f), encoding="utf-8") as fh:
                    try:
                        data = json.load(fh)
                    except json.JSONDecodeError:
                        continue
                name = data.get("name")
                if name:
                    presets[(kind, name)] = data
    return presets


def resolve(presets, kind, name, seen=None):
    seen = seen or set()
    if (kind, name) in seen:
        raise RuntimeError(f"inheritance loop at {name}")
    seen.add((kind, name))
    data = presets[(kind, name)]
    out = {}
    parent = data.get("inherits")
    if parent:
        out.update(resolve(presets, kind, parent, seen))
    for inc in data.get("include", []) or []:
        tpl = presets.get((kind, inc))
        if tpl:
            out.update({k: v for k, v in tpl.items() if k not in META_KEYS and k not in ("name", "type")})
    out.update({k: v for k, v in data.items() if k not in META_KEYS})
    return out


def compatible(preset, machine_name):
    cp = preset.get("compatible_printers")
    return isinstance(cp, list) and machine_name in cp


def safe(name):
    return "".join(c if c.isalnum() or c in "-_.@ " else "_" for c in name).replace(" ", "_") + ".json"


def main():
    if len(sys.argv) < 4:
        print(__doc__)
        sys.exit(1)
    root, out_dir, models = sys.argv[1], sys.argv[2], sys.argv[3:]
    presets = load_all(root)
    index = {"machines": []}
    for kind in ("machine", "filament", "process"):
        os.makedirs(os.path.join(out_dir, kind), exist_ok=True)

    written = {"filament": set(), "process": set()}
    for (kind, name), data in sorted(presets.items()):
        if kind != "machine" or data.get("instantiation") != "true":
            continue
        flat = resolve(presets, kind, name)
        if flat.get("printer_model") not in models:
            continue
        mfile = safe(name)
        with open(os.path.join(out_dir, "machine", mfile), "w", encoding="utf-8") as fh:
            json.dump(flat, fh, indent=1)
        entry = {
            "name": name,
            "file": "machine/" + mfile,
            "printer_model": flat.get("printer_model"),
            "nozzle": flat.get("nozzle_diameter", ["0.4"])[0],
            "printable_area": flat.get("printable_area"),
            "printable_height": flat.get("printable_height"),
            "default_print_profile": flat.get("default_print_profile"),
            "default_filament_profile": (flat.get("default_filament_profile") or [None])[0],
            "processes": [],
            "filaments": [],
        }
        for sub in ("process", "filament"):
            for (k2, n2), d2 in sorted(presets.items()):
                if k2 != sub or d2.get("instantiation") != "true":
                    continue
                f2 = resolve(presets, k2, n2)
                if not compatible(f2, name):
                    continue
                fname = safe(n2)
                if n2 not in written[sub]:
                    f2.pop("compatible_printers", None)
                    with open(os.path.join(out_dir, sub, fname), "w", encoding="utf-8") as fh:
                        json.dump(f2, fh, indent=1)
                    written[sub].add(n2)
                item = {"name": n2, "file": f"{sub}/{fname}"}
                if sub == "filament":
                    item["type"] = (f2.get("filament_type") or ["PLA"])[0]
                    item["color"] = (f2.get("default_filament_colour") or [""])[0]
                else:
                    item["layer_height"] = f2.get("layer_height")
                entry["processes" if sub == "process" else "filaments"].append(item)
        index["machines"].append(entry)
        print(f"{name}: {len(entry['processes'])} processes, {len(entry['filaments'])} filaments")

    with open(os.path.join(out_dir, "index.json"), "w", encoding="utf-8") as fh:
        json.dump(index, fh, indent=1)


if __name__ == "__main__":
    main()
