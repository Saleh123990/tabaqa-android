#!/usr/bin/env python3
"""Lets the emulator look at a real printer without being able to change anything: only GET requests and reading JSON-RPC methods pass. readonly_relay.py <printer> <port>"""
import asyncio, json, socket, sys
from aiohttp import web, ClientSession, TCPConnector, WSMsgType
H, P = sys.argv[1], int(sys.argv[2])
OK = {"server.connection.identify", "server.info", "printer.info", "printer.objects.list", "printer.objects.subscribe", "server.temperature_store"}
def small(addr): s = socket.socket(addr[0], addr[1], addr[2]); s.setsockopt(socket.IPPROTO_TCP, socket.TCP_MAXSEG, 400); return s
async def go(r):
    if r.path == "/websocket":
        a = web.WebSocketResponse(max_msg_size=0); await a.prepare(r)
        async with r.app["s"].ws_connect(f"http://{H}:7125/websocket", max_msg_size=0) as b:
            async def up():
                async for m in a:
                    if m.type == WSMsgType.TEXT:
                        q = json.loads(m.data); print("rpc", q["method"], flush=True)
                        if q["method"] in OK: await b.send_str(m.data)
                        else: print("BLOCKED", m.data, flush=True); await a.send_str(json.dumps({"id": q["id"], "error": {"code": 403, "message": "read only"}}))
                await b.close()
            t = asyncio.create_task(up())
            async for m in b:
                if m.type == WSMsgType.TEXT: await a.send_str(m.data)
            t.cancel()
        return a
    if r.method != "GET": print("BLOCKED", r.method, r.path, flush=True); return web.Response(status=403)
    cam = r.path == "/" ; u = f"http://{H}:8080/?action=stream" if cam else f"http://{H}:7125{r.path_qs}"
    async with r.app["s"].get(u) as x:
        d = None
        if r.path == "/server/webcams/list": d = await x.json(); [w.update(stream_url=f"http://10.0.2.2:{P}/") for w in d["result"]["webcams"]]; return web.json_response(d)
        o = web.StreamResponse(status=x.status, headers={"Content-Type": x.headers.get("Content-Type", "")}); await o.prepare(r)
        async for c in x.content.iter_any(): await o.write(c)
        return o
async def start(app): app["s"] = ClientSession(connector=TCPConnector(socket_factory=small, limit=20))
a = web.Application(); a.on_startup.append(start); a.router.add_route("*", "/{p:.*}", go); web.run_app(a, host="127.0.0.1", port=P, print=None)
