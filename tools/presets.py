#!/usr/bin/env python3
"""Pack OrcaSlicer's printer, quality and filament presets for the app: app/src/main/assets/presets.zip.

index.json       {"printers": [{"n": preset, "v": vendor, "m": model, "d": nozzle, "p": [quality presets], "f": [filament presets]}]}
machine|process|filament/<vendor>/<name>   one preset as it is in OrcaSlicer; the app follows "inherits" itself
"""
import json, pathlib, zipfile, collections
R = pathlib.Path(__file__).resolve().parent.parent
SRC = R / "engine/orca/resources/profiles"
OUT = R / "app/src/main/assets/presets.zip"
LIB = "OrcaFilamentLibrary"
KINDS = ("machine", "process", "filament")
raw = {}
for f in sorted(SRC.glob("*.json")):
    v = f.stem
    idx = json.loads(f.read_text("utf-8-sig"))
    if "machine_list" not in idx and v != LIB: continue
    for k in KINDS:
        for e in idx.get(k + "_list", []):
            p = SRC / v / e["sub_path"]
            if p.exists(): raw[k, v, e["name"]] = json.loads(p.read_text("utf-8-sig"))
bad = []
def full(k, v, n, depth=0):
    d = raw.get((k, v, n))
    if d is None and k == "filament": v, d = LIB, raw.get((k, LIB, n))
    if d is None or depth > 20: raise KeyError((k, v, n))
    return {**(full(k, v, d["inherits"], depth + 1) if d.get("inherits") else {}), **d}
one = lambda x: x[0] if isinstance(x, list) else x
res = collections.defaultdict(list)
for (k, v, n), d in raw.items():
    if str(d.get("instantiation")).lower() != "true": continue
    try: res[k, v].append((n, full(k, v, n)))
    except KeyError as e: bad.append((k, v, n, str(e)))
strs = []; sid = {}
def s(x):
    if x not in sid: sid[x] = len(strs); strs.append(x)
    return sid[x]
def fits(d, printer):
    c = d.get("compatible_printers") or []
    return printer in c if c else not d.get("compatible_printers_condition")
printers = []
for v in sorted({v for _, v, _ in raw} - {LIB}):
    for n, d in res["machine", v]:
        if one(d.get("printer_technology", "FFF")) != "FFF": continue
        p = [q for q, c in res["process", v] if fits(c, n)]
        own = [q for q, c in res["filament", v] if fits(c, n)]
        lib = [q for q, c in res["filament", LIB] if fits(c, n) and q not in own]
        multi = len(d.get("nozzle_diameter") or []) > 1
        if not p or not (own or lib) or multi: continue
        printers.append({"n": n, "v": v, "m": d.get("printer_model", n), "d": one(d.get("nozzle_diameter", ["0.4"])), "p": [s(q) for q in p], "f": [s(q) for q in own + lib],
                         "dp": d.get("default_print_profile", ""), "df": one(d.get("default_filament_profile") or [""])})
OUT.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    z.writestr("index.json", json.dumps({"printers": printers, "names": strs}, ensure_ascii=False, separators=(",", ":")))
    for (k, v, n), d in raw.items(): z.writestr(f"{k}/{v}/{n}", json.dumps(d, ensure_ascii=False, separators=(",", ":")))
print(len(printers), "printers,", len(raw), "presets,", OUT.stat().st_size // 1024, "KB; unresolved:", len(bad), bad[:3])
print([p for p in printers if p["n"] == "Creality Ender-3 V3 KE 0.4 nozzle"][0] | {"p": 0, "f": 0})
