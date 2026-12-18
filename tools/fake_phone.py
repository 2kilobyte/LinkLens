#!/usr/bin/env python3
"""Fake LinkLens phone: streams an Annex-B H.264 file + a test tone to a desktop app.
Usage: fake_phone.py HOST PORT PIN video.h264 [seconds] [screen.h264]
With screen.h264 the phone screen is sent as a second stream (SCREEN_* packets)."""
import json, math, socket, struct, sys, threading, time

def pkt(t, payload, flags=0):
    return struct.pack(">BBIQ", t, flags, len(payload), int(time.time() * 1e6)) + payload

def read_pkt(s):
    hdr = b""
    while len(hdr) < 14:
        c = s.recv(14 - len(hdr))
        if not c: raise EOFError
        hdr += c
    t, f, n, pts = struct.unpack(">BBIQ", hdr)
    body = b""
    while len(body) < n:
        c = s.recv(n - len(body))
        if not c: raise EOFError
        body += c
    return t, f, body

def nals(data):
    i, starts = 0, []
    while True:
        j = data.find(b"\x00\x00\x01", i)
        if j < 0: break
        k = j - 1 if j > 0 and data[j-1] == 0 else j
        starts.append((k, j + 3)); i = j + 3
    for idx, (k, p) in enumerate(starts):
        end = starts[idx+1][0] if idx + 1 < len(starts) else len(data)
        yield data[k:end], data[p] & 0x1f

host, port, pin, path = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4]
secs = float(sys.argv[5]) if len(sys.argv) > 5 else 4
screen_path = sys.argv[6] if len(sys.argv) > 6 else None
s = socket.create_connection((host, port))
s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
s.sendall(pkt(0x01, json.dumps({"proto":1,"device_id":"fake-phone","device_name":"Fake Phone","model":"Test","app_version":"1.0","pin":pin}).encode()))
t, f, body = read_pkt(s)
print("WELCOME", body.decode())
if not json.loads(body)["ok"]: sys.exit(1)
s.sendall(pkt(0x03, json.dumps({"video":{"enabled":True,"width":1280,"height":720,"fps":30,"codec":"h264","facing":"back"},"mic":{"enabled":True,"rate":48000,"channels":1},"speaker":{"enabled":True,"rate":48000,"channels":2},"screen":{"enabled":bool(screen_path),"width":720,"height":1280,"fps":30,"codec":"h264","facing":"screen"}}).encode()))
got = {"spk":0, "ctl":0, "ping":0}
def reader():
    try:
        while True:
            t, f, b = read_pkt(s)
            if t == 0x21: got["spk"] += 1
            elif t == 0x30: got["ctl"] += 1; print("CONTROL", b.decode())
            elif t == 0x40: got["ping"] += 1; s.sendall(pkt(0x41, b))
            elif t == 0x7f: print("BYE", b); break
    except Exception as e:
        pass
threading.Thread(target=reader, daemon=True).start()
data = open(path, "rb").read()
cfg, frames = b"", []
for nal, typ in nals(data):
    if typ in (7, 8): cfg += nal
    elif typ in (1, 5): frames.append((nal, typ == 5))
s.sendall(pkt(0x10, cfg))
scfg, sframes = b"", []
if screen_path:
    for nal, typ in nals(open(screen_path, "rb").read()):
        if typ in (7, 8): scfg += nal
        elif typ in (1, 5): sframes.append((nal, typ == 5))
    s.sendall(pkt(0x12, scfg))
start = time.time(); n = 0; ph = 0.0
while time.time() - start < secs:
    nal, key = frames[n % len(frames)]
    payload = (cfg + nal) if key else nal
    s.sendall(pkt(0x11, payload, 1 if key else 0))
    if sframes:
        snal, skey = sframes[n % len(sframes)]
        s.sendall(pkt(0x13, (scfg + snal) if skey else snal, 1 if skey else 0))
    for _ in range(3):  # ~33ms of audio in 10ms chunks
        pcm = b"".join(struct.pack("<h", int(8000*math.sin(ph + i*2*math.pi*440/48000))) for i in range(480))
        ph += 480*2*math.pi*440/48000
        s.sendall(pkt(0x20, pcm))
    s.sendall(pkt(0x31, json.dumps({"battery": 87, "charging": True, "torch": False, "zoom": 1.0, "zoom_max": 8.0}).encode()))
    n += 1
    time.sleep(1/30)
s.sendall(pkt(0x7f, b"done"))
time.sleep(0.3)
print("SENT_FRAMES", n, "GOT", got)
