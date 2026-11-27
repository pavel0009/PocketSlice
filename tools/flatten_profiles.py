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
  python3 tools/flatten_profiles.py ../BambuStudio/resources/profiles app/src/main/assets/profiles \
      [--orca ../OrcaSlicer/resources/profiles Prusa,Creality,Elegoo,Sovol,Anycubic,Custom]

--orca adds printers that Bambu Studio doesn't have from OrcaSlicer's profiles (also AGPL-3.0),
merged into the same brands. OrcaSlicer's "Custom" vendor is published as "DIY".

Profiles come from Bambu Studio (AGPL-3.0).
"""
import json
import os
import shutil
import sys

META_KEYS = {"inherits", "include", "from", "instantiation", "setting_id",
             "base_id", "upward_compatible_machine"}

DISPLAY = {"BBL": "Bambu Lab"}
ORCA_ID = {"Custom": "DIY"}          # don't clash with the app's own "Custom printers"
ORCA_DISPLAY = {"Custom": "DIY / Generic"}


# ---------------------------------------------------------------- compatible_printers_condition

import re as _re

class _S(str):
    """String value that supports the =~ / !~ operators (written as @ by the translator)."""
    def __matmul__(self, pat):
        hit = _re.search(pat.rx, str(self), _re.S) is not None
        return hit != pat.neg

class _P:
    def __init__(self, rx, neg): self.rx, self.neg = rx, neg

_TOK = _re.compile(r'\s+|/(?:\\/|[^/])*/|"[^"]*"|\d+(?:\.\d+)?|=~|!~|==|!=|>=|<=|>|<|\(|\)|!|&&|\|\||\[\d+\]|[A-Za-z_]\w*')

def condition_ok(cond, machine):
    """Evaluates OrcaSlicer's compatible_printers_condition against a flattened machine preset."""
    if not cond or not cond.strip():
        return True
    out, toks, i = [], [t for t in _TOK.findall(cond) if not t.isspace()], 0
    while i < len(toks):
        t = toks[i]
        if t in ("and", "or", "not"): out.append(f" {t} ")
        elif t == "&&": out.append(" and ")
        elif t == "||": out.append(" or ")
        elif t == "!": out.append(" not ")
        elif t in ("true", "false"): out.append(t.capitalize())
        elif t in ("=~", "!~"):
            rx = toks[i + 1][1:-1].replace("\\/", "/")
            out.append(f" @ _P({rx!r}, {t == '!~'})"); i += 1
        elif t.startswith('"'): out.append(repr(t[1:-1]))
        elif t[0].isdigit(): out.append(t)
        elif t in ("==", "!=", ">=", "<=", ">", "<", "(", ")"): out.append(f" {t} ")
        elif _re.match(r"[A-Za-z_]", t):
            v = machine.get(t, "")
            if i + 1 < len(toks) and toks[i + 1].startswith("["):
                idx = int(toks[i + 1][1:-1]); i += 1
                v = v[idx] if isinstance(v, list) and idx < len(v) else ""
            elif isinstance(v, list):
                v = v[0] if v else ""
            try: out.append(repr(float(v)))
            except (TypeError, ValueError): out.append(f"_S({str(v)!r})")
        else:
            return False
        i += 1
    try:
        return bool(eval("".join(out), {"_S": _S, "_P": _P, "__builtins__": {}}))
    except Exception:
        return False


def compatible_with(preset, machine_name, machine_flat):
    cp = preset.get("compatible_printers")
    if isinstance(cp, list) and cp:
        return machine_name in cp
    if preset.get("_lib"):
        return False
    return condition_ok(preset.get("compatible_printers_condition", ""), machine_flat)


def load_vendor(root, base=None):
    presets, models = dict(base or {}), {}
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
    # "_lib" marks OrcaSlicer library presets themselves, not the presets that inherit from them
    out.pop("_lib", None)
    if data.get("_lib"):
        out["_lib"] = True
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


def flatten_vendor(vdir, vendor_id, out_dir, written_files, skip_models=(), extra_presets=None, strict_lists=True):
    """Returns {model: model-entry} for one vendor folder."""
    presets, model_defs = load_vendor(vdir, extra_presets)
    cache = {}
    flat_all = {k: resolve(presets, k[0], k[1], cache) for k, d in presets.items()
                if d.get("instantiation") == "true"}
    models = {}
    for (kind, name), flat in sorted(flat_all.items()):
        if kind != "machine":
            continue
        model = flat.get("printer_model") or name.split(" 0.")[0]
        if model in skip_models:
            continue
        mdef = model_defs.get(model, {})
        mfile = f"machine/{vendor_id}/{safe(name)}"
        dump(os.path.join(out_dir, mfile), flat)
        lists = {"processes": [], "filaments": []}
        for (k2, n2), f2 in sorted(flat_all.items()):
            if k2 == "machine":
                continue
            if strict_lists:
                cp = f2.get("compatible_printers")
                if not (isinstance(cp, list) and name in cp):
                    continue
            elif not compatible_with(f2, name, flat):
                continue
            rel = f"{k2}/{vendor_id}/{safe(n2)}"
            if rel not in written_files:
                dump(os.path.join(out_dir, rel), {k: v for k, v in f2.items()
                                                  if k not in ("compatible_printers", "compatible_printers_condition", "_lib")})
                written_files.add(rel)
            item = {"name": n2, "file": rel}
            if k2 == "filament":
                item["type"] = first(f2.get("filament_type"), "PLA")
                item["color"] = first(f2.get("default_filament_colour"), "")
                lists["filaments"].append(item)
            else:
                item["layer_height"] = f2.get("layer_height")
                lists["processes"].append(item)
        # OrcaSlicer offers its generic filament library to every printer; we only add it where the
        # printer has few filaments of its own (otherwise the list gets huge)
        if not strict_lists and len(lists["filaments"]) < 15:
            for (k2, n2), f2 in sorted(flat_all.items()):
                if k2 != "filament" or not f2.get("_lib") or f2.get("compatible_printers") \
                        or f2.get("compatible_printers_condition"):
                    continue
                rel = f"{k2}/{vendor_id}/{safe(n2)}"
                if rel not in written_files:
                    dump(os.path.join(out_dir, rel), {k: v for k, v in f2.items()
                                                      if k not in ("compatible_printers", "compatible_printers_condition", "_lib")})
                    written_files.add(rel)
                lists["filaments"].append({"name": n2, "file": rel, "type": first(f2.get("filament_type"), "PLA"),
                                           "color": first(f2.get("default_filament_colour"), "")})
        if not lists["processes"] or not lists["filaments"]:
            print(f"  skipped {name}: no compatible presets")
            continue
        lfile = f"lists/{vendor_id}/{safe(name)}"
        dump(os.path.join(out_dir, lfile), lists)
        nozzle = flat.get("nozzle_diameter", ["0.4"])
        if model not in models:
            cover = f"covers/{vendor_id}/{safe(model)[:-5]}.webp"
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
    return models


def main():
    args = sys.argv[1:]
    orca_root, orca_vendors = None, []
    if "--orca" in args:
        k = args.index("--orca")
        orca_root = args[k + 1]
        orca_vendors = [v for v in args[k + 2].split(",") if v] if len(args) > k + 2 else []
        args = args[:k]
    if len(args) < 2:
        print(__doc__)
        sys.exit(1)
    root, out_dir = args[0], args[1]
    only = set(args[2:])
    for sub in ("machine", "process", "filament", "lists", "covers"):
        shutil.rmtree(os.path.join(out_dir, sub), ignore_errors=True)

    vendors = {}          # id -> {"id","name","models":{model: entry}}
    written = set()
    for vendor in sorted(os.listdir(root)):
        vdir = os.path.join(root, vendor)
        if not os.path.isdir(vdir) or (only and vendor not in only):
            continue
        models = flatten_vendor(vdir, vendor, out_dir, written)
        if models:
            vendors[vendor] = {"id": vendor, "name": DISPLAY.get(vendor, vendor), "models": models}

    if orca_root:
        lib = os.path.join(orca_root, "OrcaFilamentLibrary")
        lib_presets = load_vendor(lib)[0] if os.path.isdir(lib) else {}
        # library filaments are offered only to printers they explicitly list (others just serve as parents)
        lib_presets = {k: dict(v, _lib=True) for k, v in lib_presets.items()}
        for vendor in orca_vendors:
            vdir = os.path.join(orca_root, vendor)
            if not os.path.isdir(vdir):
                print(f"OrcaSlicer vendor not found: {vendor}"); continue
            vid = ORCA_ID.get(vendor, vendor)
            existing = vendors.get(vid, {}).get("models", {})
            models = flatten_vendor(vdir, "Orca-" + vid, out_dir, written, skip_models=set(existing),
                                    extra_presets=lib_presets, strict_lists=False)
            if not models:
                continue
            entry = vendors.setdefault(vid, {"id": vid, "name": ORCA_DISPLAY.get(vendor, DISPLAY.get(vendor, vendor)), "models": {}})
            entry["models"].update(models)
            print(f"OrcaSlicer {vendor}: +{len(models)} models")

    index = {"vendors": []}
    for vid in sorted(vendors, key=lambda v: (v != "BBL", vendors[v]["name"].lower())):
        v = vendors[vid]
        index["vendors"].append({"id": v["id"], "name": v["name"],
                                 "models": sorted(v["models"].values(), key=lambda m: m["model"])})
        print(f"{v['name']}: {len(v['models'])} models, {sum(len(m['machines']) for m in v['models'].values())} machines")
    dump(os.path.join(out_dir, "index.json"), index)


if __name__ == "__main__":
    main()
