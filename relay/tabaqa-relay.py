#!/usr/bin/env python3
"""Carries the phone's connection to the printer when the phone is away from home. Listens on this computer only; `tailscale serve` is what
lets your own devices reach it.   tabaqa-relay.py [printer address] [--port 7465] [--api 7125] [--cam 8080]
Port N goes to Moonraker, N+1 to the camera. If the printer got a new address, it is looked for on the home network by its name."""
import argparse, asyncio, ipaddress, json, pathlib, re, socket, subprocess, time
A = argparse.ArgumentParser(); A.add_argument("host", nargs="?", default=""); A.add_argument("--port", type=int, default=7465); A.add_argument("--api", type=int, default=7125); A.add_argument("--cam", type=int, default=8080)
A = A.parse_args(); F = pathlib.Path.home() / ".local/state/tabaqa-relay.json"
S = {"host": "", "name": ""}
if F.exists(): S.update(json.loads(F.read_text()))
if A.host and not S["host"]: S["host"] = A.host
looked = -1e9; lock = asyncio.Lock()

async def dial(host, port, wait):
    # small packets: the printer's Wi-Fi loses the big ones
    s = socket.socket(); s.setblocking(False); s.setsockopt(socket.IPPROTO_TCP, socket.TCP_MAXSEG, 400)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1); s.setsockopt(socket.IPPROTO_TCP, socket.TCP_KEEPIDLE, 30); s.setsockopt(socket.IPPROTO_TCP, socket.TCP_KEEPINTVL, 10); s.setsockopt(socket.IPPROTO_TCP, socket.TCP_KEEPCNT, 4)
    try: await asyncio.wait_for(asyncio.get_running_loop().sock_connect(s, (host, port)), wait); return await asyncio.open_connection(sock=s)
    except BaseException: s.close(); raise
async def name(host):
    """The printer's own name, or None if no Moonraker answers there."""
    try:
        r, w = await dial(host, A.api, 2.5)
        try: w.write(f"GET /printer/info HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\n\r\n".encode()); t = (await asyncio.wait_for(r.read(-1), 6)).decode(errors="replace")
        finally: w.close()
        m = re.search(r'"hostname":\s*"([^"]*)"', t); return m[1] if m else None
    except (OSError, TimeoutError): return None
def homes():
    for i in json.loads(subprocess.run(["ip", "-j", "-4", "addr"], capture_output=True, text=True).stdout):
        if i["ifname"].startswith(("lo", "tailscale", "docker", "veth", "br-", "virbr")): continue
        for a in i["addr_info"]: yield ipaddress.ip_network(f"{a['local']}/{max(22, a['prefixlen'])}", strict=False)
async def look():
    """Finds the printer's new address, at most every five minutes. With a known name, only that name counts."""
    global looked
    async with lock:
        if time.monotonic() - looked < 300: return
        looked = time.monotonic(); gate = asyncio.Semaphore(128); hits = []
        async def one(ip):
            async with gate:
                n = await name(ip)
                if n is not None: hits.append((ip, n))
        await asyncio.gather(*(one(str(ip)) for net in homes() for ip in net.hosts()))
        good = [h for h in hits if h[1] == S["name"]] if S["name"] else hits
        print("found", hits, flush=True)
        if len(good) == 1: S.update(host=good[0][0], name=good[0][1]); save()
def save(): F.parent.mkdir(parents=True, exist_ok=True); F.write_text(json.dumps(S))

async def pipe(r, w):
    try:
        while d := await r.read(65536): w.write(d); await w.drain()
    except OSError: pass
    finally:
        try: w.close()
        except OSError: pass
def serve(port):
    async def on(r, w):
        try: far = await dial(S["host"], port, 4) if S["host"] else None
        except (OSError, TimeoutError): far = None
        if far is None: w.close(); asyncio.create_task(look()); return
        if not S["name"] and port == A.api and (n := await name(S["host"])): S["name"] = n; save()
        await asyncio.gather(pipe(r, far[1]), pipe(far[0], w))
    return on
async def main():
    a = await asyncio.start_server(serve(A.api), "127.0.0.1", A.port); b = await asyncio.start_server(serve(A.cam), "127.0.0.1", A.port + 1)
    if S["host"] and not S["name"] and (n := await name(S["host"])): S["name"] = n; save()
    print("printer", S, flush=True); await asyncio.gather(a.serve_forever(), b.serve_forever())
asyncio.run(main())
