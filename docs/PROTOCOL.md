# LinkLens wire protocol (v1)

The desktop app is the **server**, the phone is the **client**.

- TCP port: `47321` by default (the desktop app falls back to the next free port).
- mDNS / DNS-SD service type: `_linklens._tcp.local.` with TXT keys
  `v` (protocol version), `id` (desktop id), `name` (PC name).
- QR code payload: `linklens://connect?h=<ip1>,<ip2>&p=<port>&k=<pin>&n=<pc name>`
- USB: `adb reverse tcp:47321 tcp:47321`, then the phone connects to `127.0.0.1`.

## Framing

Every message is one packet. All integers are big-endian.

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | `type` |
| 1 | 1 | `flags` |
| 2 | 4 | `length` of payload in bytes (max 16 MiB) |
| 6 | 8 | `pts` timestamp in microseconds (sender clock) |
| 14 | n | payload |

## Packet types

| Type | Dir | Payload |
|---|---|---|
| `0x01 HELLO` | phone → pc | JSON `{proto, device_id, device_name, model, app_version, pin}` (`pin` may be empty for trusted devices) |
| `0x02 WELCOME` | pc → phone | JSON `{ok, reason, pc_name, pc_id, os, speaker: bool}` |
| `0x03 CONFIG` | phone → pc | JSON `{video:{enabled,width,height,fps,codec:"h264",facing:"back"/"front"}, mic:{enabled,rate,channels}, speaker:{enabled,rate,channels}}` |
| `0x10 VIDEO_CONFIG` | phone → pc | H.264 SPS+PPS in Annex-B |
| `0x11 VIDEO_FRAME` | phone → pc | One H.264 access unit, Annex-B. `flags & 1` = key frame |
| `0x20 MIC_AUDIO` | phone → pc | PCM s16le, rate/channels from CONFIG (default 48000 Hz mono), 10 ms chunks |
| `0x21 SPEAKER_AUDIO` | pc → phone | PCM s16le, 48000 Hz stereo, 10 ms chunks |
| `0x30 CONTROL` | pc → phone | JSON `{cmd, value}`; cmds: `switch_camera`, `torch`, `zoom` (ratio), `focus_auto`, `focus_at` (`{x,y}` 0..1), `exposure` (EV index), `request_keyframe`, `mic_mute` |
| `0x31 STATUS` | phone → pc | JSON `{battery, charging, facing, torch, zoom, zoom_max, exposure, exposure_min, exposure_max, mic_muted}` |
| `0x40 PING` / `0x41 PONG` | both | 8-byte echo payload; used to measure round-trip latency |
| `0x7F BYE` | both | optional UTF-8 reason |

## Session flow

1. Phone connects and sends `HELLO`.
2. PC checks the PIN (or the trusted device list) and answers `WELCOME`. On failure `ok=false` and the socket is closed.
3. Phone sends `CONFIG`, then media. It may send `CONFIG` again at any time (e.g. resolution change) followed by a new `VIDEO_CONFIG` and key frame.
4. Phone drops video (never audio) when its send queue backs up and resumes on the next key frame.

## Sharing connection (files, folders, text and links)

Since app version 1.1 the phone opens a **second** TCP connection to the same port for sharing,
so large files never delay video or audio. It sends `HELLO` with the extra field
`"purpose":"transfer"`; authentication is the same as for the media session (trusted device,
PIN or USB). The media `WELCOME` contains `"transfer": true` when the PC supports it.
Either side may send at any time; files are sent one after another.

| Type | Dir | Payload |
|---|---|---|
| `0x50 CLIP_TEXT` | both | JSON `{text}`: a link or any text |
| `0x51 FILE_BEGIN` | both | JSON `{id, batch, path, size, batch_name, batch_files, batch_bytes}`. `path` is relative and uses `/` (e.g. `Photos/2024/a.jpg` when a folder is sent) |
| `0x52 FILE_CHUNK` | both | Raw bytes of the current file (at most 1 MiB each) |
| `0x53 FILE_END` | both | JSON `{id}`; the receiver checks that exactly `size` bytes arrived |
| `0x55 FILE_CANCEL` | both | JSON `{batch, reason?}`. From the sender: drop the partial file. From the receiver: stop sending that batch |
| `0x40 PING` / `0x41 PONG` | both | keepalive (every 3 s) |

Receivers write to a temporary file and only keep it after `FILE_END`; path components are
sanitised (`..`, absolute paths and characters invalid on Windows are removed). The PC saves to
`Downloads/LinkLens` (changeable), the phone to `Download/LinkLens`.

## Screen sharing (app 1.2)

The phone can send its screen instead of the camera. Nothing new on the wire: `CONFIG.video.facing`
is `"screen"`, `rotation` is `0`, and width/height change when the phone is rotated (a new
`VIDEO_CONFIG` + key frame follows). The PC treats it like camera video (preview, virtual camera).

## Separate screen stream (app 1.2.4)

A PC app that sets `"screen_stream": true` in WELCOME takes the phone screen as a second,
independent video stream, so camera and screen can run at the same time.

| Type | Dir | Payload |
|---|---|---|
| `0x12 SCREEN_CONFIG` | phone → pc | H.264 SPS+PPS of the screen stream, Annex-B |
| `0x13 SCREEN_FRAME` | phone → pc | One H.264 access unit of the screen stream. `flags & 1` = key frame |

- `CONFIG` gains `screen:{enabled,width,height,fps,codec:"h264",facing:"screen",rotation:0}`;
  `video` then always describes the camera only.
- The PC asks for a screen key frame with `CONTROL {"cmd":"request_keyframe","value":"screen"}`.
- The PC shows the camera on the virtual camera and the screen on its Screen share page, in a
  separate window, and at `http://127.0.0.1:47330/screen` (MJPEG at `/screen.mjpg`; ports
  47330–47339) for an OBS Browser Source. While the camera is off, the screen also goes to the
  virtual camera (setting `screen_on_vcam`).
- Without `screen_stream` the phone falls back to the 1.2 behaviour above (one video at a time).
