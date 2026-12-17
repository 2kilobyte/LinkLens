#!/usr/bin/env python3
"""Fake LinkLens phone for the sharing channel.
Opens the transfer connection, sends a text and a folder/file, and saves whatever the PC sends.
Usage: fake_transfer.py HOST PORT PIN SEND_PATH OUT_DIR [seconds]"""
import json, os, socket, struct, sys, threading, time

def pkt(t, payload, flags=0):
    return struct.pack(">BBIQ", t, flags, len(payload), int(time.time() * 1e6)) + payload

def read_exact(s, n):
    b = b""
    while len(b) < n:
        c = s.recv(n - len(b))
        if not c: raise EOFError
        b += c
    return b

def read_pkt(s):
    t, f, n, pts = struct.unpack(">BBIQ", read_exact(s, 14))
    return t, f, read_exact(s, n)

host, port, pin, send_path, out_dir = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4], sys.argv[5]
secs = float(sys.argv[6]) if len(sys.argv) > 6 else 6
s = socket.create_connection((host, port))
s.sendall(pkt(0x01, json.dumps({"proto": 1, "device_id": "fake-phone", "device_name": "Fake Phone", "model": "Test",
                               "app_version": "1.1", "pin": pin, "purpose": "transfer"}).encode()))
t, f, body = read_pkt(s)
print("WELCOME", body.decode())
if not json.loads(body)["ok"]: sys.exit(1)
lock = threading.Lock()
def send(p):
    with lock: s.sendall(p)

def reader():
    cur = None
    try:
        while True:
            t, f, b = read_pkt(s)
            if t == 0x50: print("TEXT_FROM_PC", json.loads(b)["text"])
            elif t == 0x51:
                m = json.loads(b); p = os.path.join(out_dir, m["path"]); os.makedirs(os.path.dirname(p), exist_ok=True)
                cur = open(p, "wb"); print("BEGIN", m)
            elif t == 0x52: cur.write(b)
            elif t == 0x53: cur.close(); print("END", json.loads(b))
            elif t == 0x55: print("CANCEL", b)
            elif t == 0x40: send(pkt(0x41, b))
    except Exception as e:
        print("reader end", e)
threading.Thread(target=reader, daemon=True).start()

send(pkt(0x50, json.dumps({"text": "https://example.com/hello from phone"}).encode()))
files = []
base = os.path.basename(send_path.rstrip("/"))
if os.path.isdir(send_path):
    for root, _, names in os.walk(send_path):
        for n in sorted(names):
            full = os.path.join(root, n)
            files.append((full, base + "/" + os.path.relpath(full, send_path).replace(os.sep, "/")))
else:
    files.append((send_path, base))
total = sum(os.path.getsize(f) for f, _ in files)
for i, (full, rel) in enumerate(files):
    size = os.path.getsize(full)
    send(pkt(0x51, json.dumps({"id": f"b1-{i}", "batch": "b1", "path": rel, "size": size, "batch_name": base,
                               "batch_files": len(files), "batch_bytes": total}).encode()))
    with open(full, "rb") as fh:
        while True:
            c = fh.read(1 << 20)
            if not c: break
            send(pkt(0x52, c))
    send(pkt(0x53, json.dumps({"id": f"b1-{i}"}).encode()))
print("SENT", len(files), "files", total, "bytes")
time.sleep(secs)
