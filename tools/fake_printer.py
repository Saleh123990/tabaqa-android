#!/usr/bin/env python3
"""A pretend Moonraker for tests: a print that runs fast, files, a camera. engine/venv/bin/python tools/fake_printer.py [port]   (from the emulator: 10.0.2.2)"""
import asyncio, base64, hashlib, io, json, math, re, sys, time
from aiohttp import web, WSMsgType
from PIL import Image, ImageDraw
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7125
S = {"webhooks": {"state": "ready", "state_message": "Printer is ready"}, "print_stats": {"filename": "", "total_duration": 0.0, "print_duration": 0.0, "filament_used": 0.0, "state": "standby", "message": "", "info": {"total_layer": None, "current_layer": None}},
     "virtual_sdcard": {"progress": 0.0, "is_active": False, "layer": 0, "layer_count": 0}, "display_status": {"progress": 0.0}, "extruder": {"temperature": 28.0, "target": 0.0}, "heater_bed": {"temperature": 27.0, "target": 0.0},
     "gcode_move": {"speed_factor": 1.0, "extrude_factor": 1.0, "homing_origin": [0, 0, 0, 0], "gcode_position": [0, 0, 0, 0]}, "toolhead": {"homed_axes": ""}, "exclude_object": {"objects": [], "excluded_objects": [], "current_object": None},
     "output_pin fan0": {"value": 0.0}, "filament_switch_sensor filament_sensor": {"filament_detected": True, "enabled": True}, "bed_mesh": {}, "gcode_macro PRIME": {}, "gcode_macro PRINTER_PARAM": {"fan0_min": 140}, "gcode_macro G29": {}, "gcode_macro BED_MESH": {}, "gcode_macro _HIDDEN": {}}
FILES, META, THUMB, WS, LOG = {}, {}, {}, set(), []
def thumb():
    im = Image.new("RGBA", (300, 300)); d = ImageDraw.Draw(im)
    for y in range(270, 40, -3): w = 70 + 35 * math.sin(y / 42); d.line((150 - w, y, 150 + w, y), (240, 180, 41, 255), 2)
    b = io.BytesIO(); im.save(b, "PNG"); return b.getvalue()
def add(name, data):
    FILES[name] = {"path": name, "size": len(data), "modified": time.time(), "permissions": "rw"}; t = data.decode("utf-8", "replace")
    g = lambda p, d=None: (re.search(p, t) or [0, d])[1]; h = re.search(r"estimated printing time \(normal mode\) = (?:(\d+)h )?(?:(\d+)m )?(\d+)s", t); m = {"filename": name, "size": len(data)}
    if h: m["estimated_time"] = int(h[1] or 0) * 3600 + int(h[2] or 0) * 60 + int(h[3])
    if g(r"total filament used \[g\] = ([\d.]+)"): m["filament_weight_total"] = float(g(r"total filament used \[g\] = ([\d.]+)"))
    if g(r"total layers count = (\d+)"): m["layer_count"] = int(g(r"total layers count = (\d+)"))
    best = max(re.finditer(r"; thumbnail begin (\d+)x(\d+) \d+\n(.*?); thumbnail end", t, re.S), key=lambda x: int(x[1]), default=None)
    if best: p = f".thumbs/{name}.png"; THUMB[p] = base64.b64decode(best[3].replace("; ", "").replace("\n", "")); m["thumbnails"] = [{"width": int(best[1]), "height": int(best[2]), "relative_path": p}]
    META[name] = m
add("vase_demo.gcode", b"; estimated printing time (normal mode) = 1h 12m 5s\n; total filament used [g] = 23.4\n; total layers count = 210\n"); THUMB[".thumbs/v.png"] = thumb(); META["vase_demo.gcode"]["thumbnails"] = [{"width": 300, "height": 300, "relative_path": ".thumbs/v.png"}]
add("old/bracket.gcode", b"; estimated printing time (normal mode) = 25m 0s\n")
async def send(o):
    for w in list(WS):
        try: await w.send_str(json.dumps(o))
        except Exception: WS.discard(w)
def start(n):
    ps = S["print_stats"]; ps.update(filename=n, state="printing", print_duration=0.0, total_duration=0.0); lc = META[n].get("layer_count", 100)
    S["virtual_sdcard"].update(progress=0.0, is_active=True, layer=0, layer_count=lc); S["extruder"]["target"] = 220.0; S["heater_bed"]["target"] = 60.0; S["output_pin fan0"]["value"] = (140 + 115 * .6) / 255; S["toolhead"]["homed_axes"] = "xyz"
    S["exclude_object"].update(objects=[{"name": "CUP.STL_ID_0_COPY_0"}, {"name": "LID.STL_ID_1_COPY_0"}], excluded_objects=[], current_object="CUP.STL_ID_0_COPY_0")
def gcode(l):
    LOG.append(l)
    for x in l.split("\n"):
        if m := re.match(r"SET_HEATER_TEMPERATURE HEATER=(\w+) TARGET=([\d.]+)", x): S[m[1]]["target"] = float(m[2])
        elif m := re.match(r"M220 S(\d+)", x): S["gcode_move"]["speed_factor"] = int(m[1]) / 100
        elif m := re.match(r"M221 S(\d+)", x): S["gcode_move"]["extrude_factor"] = int(m[1]) / 100
        elif m := re.match(r"M106 S(\d+)", x): S["output_pin fan0"]["value"] = (140 + 115 / 255 * int(m[1])) / 255 if int(m[1]) else 0.0  # as the KE does
        elif m := re.match(r"SET_GCODE_OFFSET Z_ADJUST=(-?[\d.]+)", x): S["gcode_move"]["homing_origin"] = [0, 0, round(S["gcode_move"]["homing_origin"][2] + float(m[1]), 3), 0]
        elif m := re.match(r"EXCLUDE_OBJECT NAME=(.+)", x): S["exclude_object"]["excluded_objects"] = S["exclude_object"]["excluded_objects"] + [m[1]]
        elif x == "G28": S["toolhead"]["homed_axes"] = "xyz"
def rpc(m, p):
    if m == "server.info": return {"klippy_connected": True, "klippy_state": S["webhooks"]["state"]}
    if m == "printer.info": return {**S["webhooks"], "hostname": "FakeKE"}
    if m == "printer.objects.list": return {"objects": list(S)}
    if m == "printer.objects.subscribe": return {"eventtime": 1, "status": {k: S[k] for k in p["objects"] if k in S}}
    if m == "server.temperature_store": return {"extruder": {"temperatures": [28 + i / 10 for i in range(600)]}, "heater_bed": {"temperatures": [27 + i / 30 for i in range(600)]}}
    if m == "printer.gcode.script": gcode(p["script"]); return "ok"
    if m == "printer.print.start":
        if p["filename"] not in FILES: raise ValueError("no such file")
        start(p["filename"]); return "ok"
    if m == "printer.print.pause": S["print_stats"]["state"] = "paused"; return "ok"
    if m == "printer.print.resume": S["print_stats"]["state"] = "printing"; return "ok"
    if m == "printer.print.cancel": S["print_stats"]["state"] = "cancelled"; S["extruder"]["target"] = 0.0; return "ok"
    if m == "printer.emergency_stop": S["webhooks"].update(state="shutdown", state_message="Shutdown due to webhooks request"); return "ok"
    if m == "printer.firmware_restart": S["webhooks"].update(state="ready", state_message="Printer is ready"); return "ok"
    if m == "server.connection.identify": return {"connection_id": 1}
    raise ValueError("Method not found: " + m)
async def ws(r):
    w = web.WebSocketResponse(); await w.prepare(r); WS.add(w)
    async for m in w:
        if m.type != WSMsgType.TEXT: continue
        q = json.loads(m.data)
        try: a = {"result": rpc(q["method"], q.get("params") or {})}
        except Exception as e: a = {"error": {"code": 400, "message": str(e)}}
        await w.send_str(json.dumps({"jsonrpc": "2.0", "id": q["id"], **a}))
        if q["method"] in ("printer.emergency_stop", "printer.firmware_restart"): await send({"method": "notify_klippy_shutdown" if "emergency" in q["method"] else "notify_klippy_ready"})
    WS.discard(w); return w
ok = lambda x: web.json_response({"result": x})
async def upload(r):
    data = b""; f = {}
    async for part in await r.multipart():
        if part.name == "file": name, data = part.filename, await part.read()
        else: f[part.name] = await part.text()
    if f.get("checksum") != hashlib.sha256(data).hexdigest(): return web.json_response({"error": "checksum"}, status=422)
    add(name, bytes(data)); open("/tmp/tabaqa-upload.gcode", "wb").write(data); LOG.append(f"UPLOAD {name} {len(data)} print={f.get('print')}"); return ok({"item": {"path": name}})
async def gfile(r):
    p = r.match_info["p"]
    if r.method == "DELETE": FILES.pop(p); LOG.append("DELETE " + p); return ok({})
    return web.Response(body=THUMB[p], content_type="image/png") if p in THUMB else web.Response(status=404)
async def cam(r):
    x = web.StreamResponse(headers={"Content-Type": "multipart/x-mixed-replace;boundary=b"}); await x.prepare(r)
    while True:
        im = Image.new("RGB", (640, 480), (38, 44, 66)); d = ImageDraw.Draw(im); d.rectangle((90, 400, 550, 420), (180, 140, 60)); h = int(300 * S["virtual_sdcard"]["progress"])
        for y in range(0, h, 5): d.line((240, 398 - y, 400, 398 - y), (240, 180, 41), 4)
        d.text((10, 10), time.strftime("%H:%M:%S"), (255, 255, 255)); b = io.BytesIO(); im.save(b, "JPEG"); j = b.getvalue()
        await x.write(b"--b\r\nContent-Type: image/jpeg\r\nContent-Length: %d\r\n\r\n" % len(j) + j + b"\r\n"); await asyncio.sleep(.5)
async def ctl(r):  # tests: /ctl?k=print_stats&f=state&v="complete"
    q = r.query
    if "k" in q: S[q["k"]][q["f"]] = json.loads(q["v"]); await send({"method": "notify_status_update", "params": [{q["k"]: {q["f"]: S[q["k"]][q["f"]]}}, 0]})
    return web.json_response(LOG)
async def tick(app):
    async def run():
        while True:
            await asyncio.sleep(1); ps, sd = S["print_stats"], S["virtual_sdcard"]
            for h in ("extruder", "heater_bed"): x = S[h]; t = x["target"] or 26; x["temperature"] = round(x["temperature"] + (t - x["temperature"]) * .25, 2)
            if ps["state"] == "printing":
                e = META[ps["filename"]].get("estimated_time", 600); ps["print_duration"] += e / 240; ps["total_duration"] = ps["print_duration"] + 60; sd["progress"] = min(1, ps["print_duration"] / e); sd["layer"] = int(sd["progress"] * sd["layer_count"]); S["gcode_move"]["gcode_position"] = [0, 0, sd["layer"] * .2, 0]
                if sd["progress"] >= 1: ps["state"] = "complete"; S["extruder"]["target"] = S["heater_bed"]["target"] = 0.0
            await send({"jsonrpc": "2.0", "method": "notify_status_update", "params": [{k: S[k] for k in ("print_stats", "virtual_sdcard", "extruder", "heater_bed", "gcode_move", "toolhead", "exclude_object", "output_pin fan0")}, 0]})
    app["t"] = asyncio.create_task(run())
a = web.Application(client_max_size=2**30); a.on_startup.append(tick)
a.add_routes([web.get("/websocket", ws), web.get("/printer/info", lambda r: asyncio.sleep(0, ok(rpc("printer.info", {})))), web.get("/server/files/list", lambda r: asyncio.sleep(0, ok(list(FILES.values())))),
              web.get("/server/files/metadata", lambda r: asyncio.sleep(0, ok(META[r.query["filename"]]))), web.post("/server/files/upload", upload), web.get("/server/files/gcodes/{p:.*}", gfile), web.delete("/server/files/gcodes/{p:.*}", gfile),
              web.get("/server/webcams/list", lambda r: asyncio.sleep(0, ok({"webcams": [{"name": "Cam", "enabled": True, "stream_url": f"http://10.0.2.2:{PORT}/cam", "snapshot_url": "", "rotation": 0}]}))), web.get("/cam", cam), web.get("/", cam), web.get("/ctl", ctl)])
web.run_app(a, host="127.0.0.1", port=PORT, print=None, shutdown_timeout=0.1)
