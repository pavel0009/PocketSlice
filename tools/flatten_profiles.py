#!/usr/bin/env python3
"""
Flatten Bambu Studio system profiles (all vendors) into self-contained JSON for the app.

Bambu Studio profiles use `inherits` (parent preset) and `include` (template
snippets). The app doesn't ship Bambu's PresetBundle loader, so this resolves
both and writes one flat JSON per preset.

Output layout (under <out>):
  index.json                       vendors -> models -> machines (small, loaded at start)
  covers/<vendor>/<model>.webp     printer pictures (needs Pillow; skipped without it)
  lists/<vendor>/<machine>.json    compatible processes + filaments for one machine
  machine|process|filament/<vendor>/<preset>.json

Usage:
  python3 tools/flatten_profiles.py ../BambuStudio/resources/profiles app/src/main/assets/profiles [Vendor ...]

Profiles come from Bambu Studio (AGPL-3.0).
"""
import json
import os
import shutil
import sys

META_KEYS = {"inherits", "include", "from", "instantiation", "setting_id",
             "base_id", "upward_compatible_machine"}

DISPLAY = {"BBL": "Bambu Lab"}


def load_vendor(root):
    presets, models = {}, {}
    for kind in ("machine", "filament", "process"):
        d = os.path.join(root, kind)
        for dirpath, _, files in os.walk(d):
            for f in files:
                if not f.endswith(".json"):
                    continue
                try:
                    with open(os.path.join(dirpath, f), encoding="utf-8") as fh:
                        data = json.load(fh)
                except (json.JSONDecodeError, UnicodeDecodeError):
                    continue
                name = data.get("name")
                if not name:
                    continue
                if data.get("type") == "machine_model":
                    models[name] = data
                else:
                    presets[(kind, name)] = data
    return presets, models


def resolve(presets, kind, name, cache, seen=None):
    key = (kind, name)
    if key in cache:
        return cache[key]
    seen = seen or set()
    if key in seen:
        raise RuntimeError(f"inheritance loop at {name}")
    seen.add(key)
    data = presets[key]
    out = {}
    parent = data.get("inherits")
    if parent and (kind, parent) in presets:
        out.update(resolve(presets, kind, parent, cache, seen))
    for inc in data.get("include", []) or []:
        tpl = presets.get((kind, inc))
        if tpl:
            out.update({k: v for k, v in tpl.items() if k not in META_KEYS and k not in ("name", "type")})
    out.update({k: v for k, v in data.items() if k not in META_KEYS})
    cache[key] = out
    return out


def safe(name):
    return "".join(c if c.isalnum() or c in "-_.@" else "_" for c in name) + ".json"


def first(v, default=None):
    if isinstance(v, list):
        return v[0] if v else default
    return v if v is not None else default


def write_cover(src, dst, size=320):
    """Downscale a <model>_cover.png to a small WebP for the app."""
    try:
        from PIL import Image
    except ImportError:
        return False
    if not os.path.exists(src):
        return False
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    im = Image.open(src).convert("RGBA")
    im.thumbnail((size, size), Image.LANCZOS)
    im.save(dst, "WEBP", quality=82, method=6)
    return True


def dump(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, separators=(",", ":"), ensure_ascii=False)


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        sys.exit(1)
    root, out_dir = sys.argv[1], sys.argv[2]
    only = set(sys.argv[3:])
    for sub in ("machine", "process", "filament", "lists", "covers"):
        shutil.rmtree(os.path.join(out_dir, sub), ignore_errors=True)

    index = {"vendors": []}
    for vendor in sorted(os.listdir(root)):
        vdir = os.path.join(root, vendor)
        if not os.path.isdir(vdir) or (only and vendor not in only):
            continue
        presets, model_defs = load_vendor(vdir)
        cache = {}
        flat_all = {k: resolve(presets, k[0], k[1], cache) for k, d in presets.items()
                    if d.get("instantiation") == "true"}
        models = {}
        written = set()
        for (kind, name), flat in sorted(flat_all.items()):
            if kind != "machine":
                continue
            model = flat.get("printer_model") or name.split(" 0.")[0]
            mdef = model_defs.get(model, {})
            mfile = f"machine/{vendor}/{safe(name)}"
            dump(os.path.join(out_dir, mfile), flat)
            lists = {"processes": [], "filaments": []}
            for (k2, n2), f2 in sorted(flat_all.items()):
                if k2 == "machine":
                    continue
                cp = f2.get("compatible_printers")
                if not (isinstance(cp, list) and name in cp):
                    continue
                rel = f"{k2}/{vendor}/{safe(n2)}"
                if rel not in written:
                    dump(os.path.join(out_dir, rel), {k: v for k, v in f2.items() if k != "compatible_printers"})
                    written.add(rel)
                item = {"name": n2, "file": rel}
                if k2 == "filament":
                    item["type"] = first(f2.get("filament_type"), "PLA")
                    item["color"] = first(f2.get("default_filament_colour"), "")
                    lists["filaments"].append(item)
                else:
                    item["layer_height"] = f2.get("layer_height")
                    lists["processes"].append(item)
            lfile = f"lists/{vendor}/{safe(name)}"
            dump(os.path.join(out_dir, lfile), lists)
            nozzle = flat.get("nozzle_diameter", ["0.4"])
            if model not in models:
                cover = f"covers/{vendor}/{safe(model)[:-5]}.webp"
                has_cover = write_cover(os.path.join(vdir, model + "_cover.png"), os.path.join(out_dir, cover))
            models.setdefault(model, {
                "model": model,
                "cover": cover if has_cover else "",
                "model_id": mdef.get("model_id", ""),
                "family": mdef.get("family", ""),
                "machines": [],
            })["machines"].append({
                "name": name,
                "file": mfile,
                "lists": lfile,
                "nozzle": first(nozzle, "0.4"),
                "printable_area": flat.get("printable_area"),
                "printable_height": flat.get("printable_height"),
                "default_print_profile": flat.get("default_print_profile"),
                "default_filament_profile": first(flat.get("default_filament_profile")),
                "gcode_flavor": flat.get("gcode_flavor", "marlin"),
                "extruders": len(nozzle) if isinstance(nozzle, list) else 1,
                "processes": len(lists["processes"]),
                "filaments": len(lists["filaments"]),
            })
        if not models:
            continue
        vname = DISPLAY.get(vendor, vendor)
        index["vendors"].append({"id": vendor, "name": vname,
                                 "models": sorted(models.values(), key=lambda m: m["model"])})
        print(f"{vname}: {len(models)} models, {sum(len(m['machines']) for m in models.values())} machines")
    dump(os.path.join(out_dir, "index.json"), index)


if __name__ == "__main__":
    main()
