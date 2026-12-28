#!/usr/bin/env python3
"""Slice the same part with the same presets in the Android engine (over adb) and in desktop OrcaSlicer, then compare the G-code.
engine_test.py [model.stl] [process preset] [filament preset]"""
import json, pathlib, re, subprocess, sys, zipfile, os, tempfile, time
R = pathlib.Path(__file__).resolve().parent.parent; T = R / "test/run"; T.mkdir(parents=True, exist_ok=True)
ADB = [str(pathlib.Path.home() / "Android/Sdk/platform-tools/adb"), "-s", os.environ.get("DEV", "emulator-5596")]
model = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else pathlib.Path.home() / "Projects/vent-pod/stl/v1.2_cup.stl")
names = {"machine": "Creality Ender-3 V3 KE 0.4 nozzle", "process": sys.argv[2] if len(sys.argv) > 2 else "0.20mm Standard @Creality Ender3V3KE",
         "filament": sys.argv[3] if len(sys.argv) > 3 else "Hyper PLA @Ender-3 V3 KE-all"}
z = zipfile.ZipFile(R / "app/src/main/assets/presets.zip"); have = set(z.namelist())
def full(k, n):
    d = json.loads(z.read(next(p for v in ("Creality", "OrcaFilamentLibrary") if (p := f"{k}/{v}/{n}") in have)))
    return {**(full(k, d["inherits"]) if d.get("inherits") else {}), **d}
for k, n in names.items():
    d = full(k, n); d.pop("inherits", None); d.update({"from": "system", "name": n}); (T / f"{k}.json").write_text(json.dumps(d))
D = "/data/local/tmp"
q = {**{k: f"{D}/{k}.json" for k in names}, "items": [{"path": f"{D}/{model.name}", "part": 0, "x": 110, "y": 110}], "gcode": f"{D}/a.gcode", "preview": f"{D}/a.prv"}
(T / "q.json").write_text(json.dumps(q)); (T / "l.json").write_text(json.dumps({"path": q["items"][0]["path"], "mesh": f"{D}/a.mesh"}))
subprocess.run(ADB + ["push", *[str(T / f"{k}.json") for k in names], str(T / "q.json"), str(T / "l.json"), str(model), D], check=True, capture_output=True)
if "--nopush" not in sys.argv:
    cli = R / "engine/build/engine-x86_64/engine-cli"; subprocess.run([next((pathlib.Path.home() / "Android/Sdk/ndk").glob("*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip")), "-o", T / "engine-cli", cli], check=True)
    subprocess.run(ADB + ["push", str(T / "engine-cli"), D], check=True, capture_output=True)
for c, f in (("load", "l"), ("orient", "l"), ("arrange", "q"), ("slice", "q")):
    t = time.time(); r = subprocess.run(ADB + ["shell", f"cd {D} && ./engine-cli {c} {f}.json 2>/dev/null"], capture_output=True, text=True); print(c, f"{time.time()-t:.1f}s", r.stdout.strip()[:600], r.stderr[:300])
subprocess.run(ADB + ["pull", f"{D}/a.gcode", str(T / "android.gcode")], capture_output=True)
with tempfile.TemporaryDirectory() as t:
    r = subprocess.run(["orca-slicer", "--datadir", t + "/d", "--load-settings", f"{T}/machine.json;{T}/process.json", "--load-filaments", f"{T}/filament.json", "--arrange", "1", "--orient", "0", "--slice", "0", "--outputdir", t, str(model)], capture_output=True, text=True)
    g = pathlib.Path(t) / "plate_1.gcode"
    if not g.exists(): sys.exit("desktop failed " + r.stdout[-500:])
    (T / "desktop.gcode").write_text(g.read_text())
def info(f):
    s = (T / f).read_text(); v = lambda p: (re.search(p, s, re.M) or [0, "?"])[1]
    body = s[:s.find("; CONFIG_BLOCK_START")] if "; CONFIG_BLOCK_START" in s else s
    cfg = dict(re.findall(r"^; (\w+) = (.*)$", s[s.find("; CONFIG_BLOCK_START"):], re.M))
    e = sum(float(x) for x in re.findall(r"^G1 .*E([\d.]+)", body, re.M))
    return {"time": v(r"estimated printing time.*= (.+)"), "g": v(r"total filament used .g. = (.+)"), "layers": v(r"total layers count = (.+)"), "E": round(e, 2), "lines": body.count("\n"), "types": sorted(set(re.findall(r"^;TYPE:(.+)", body, re.M)))}, cfg
(a, ca), (b, cb) = info("android.gcode"), info("desktop.gcode"); print("android", a); print("desktop", b)
print("config differences:", {k: (ca.get(k), cb.get(k)) for k in sorted(set(ca) | set(cb)) if ca.get(k) != cb.get(k)})
