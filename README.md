# LinkLens

Use your Android phone as a wireless **HD/4K webcam (OBS ready)**, **microphone** and **speaker** for **Windows 10/11** and **Linux**.

| Folder | What |
|---|---|
| `android/` | Android app (Kotlin, Jetpack Compose, Camera2 + MediaCodec H.264, AdMob) |
| `desktop/` | Desktop app for Windows & Linux (Tauri 2: Rust core + HTML UI) |
| `website/` | Download page, published by GitHub Pages |
| `docs/PROTOCOL.md` | Phone ⇄ PC wire protocol |
| `tools/fake_phone.py` | Test client that streams a video file to the desktop app |
| `.github/workflows/` | CI: builds `.exe`, `.deb`, `.AppImage`, `.apk`/`.aab`, publishes Releases and the website |

## How it works
- The desktop app listens on TCP `47321`, advertises itself with mDNS and shows a QR code + 6-digit PIN.
- The phone connects (QR, list, manual IP or USB via `adb reverse tcp:47321 tcp:47321`), streams hardware-encoded H.264 video and 48 kHz PCM audio, and receives PC audio for the speaker mode.
- Virtual devices:
  - **Linux:** camera via `v4l2loopback` (`LinkLens Virtual Camera`), mic via PipeWire/PulseAudio pipe source (`LinkLens Virtual Mic`), speaker via a null sink (`LinkLens Phone Speaker`) or mirroring the current output.
  - **Windows:** DirectShow camera filter (built from [softcam](https://github.com/tshino/softcam), MIT) registered as `LinkLens Virtual Camera`; mic through the free VB-CABLE driver; speaker via WASAPI loopback.

## Build locally
Desktop (needs Rust, Node 22; on Linux the WebKitGTK 4.1 dev packages):
```
cd desktop && npm install && npx tauri build      # or: npx tauri dev
```
Headless test (no window): `desktop/src-tauri/target/release/linklens-desktop --headless`, then
`python3 tools/fake_phone.py 127.0.0.1 47321 <PIN> video.h264`.

Android (Android Studio or JDK 17 + Android SDK 36):
```
cd android && ./gradlew assembleDebug
```

## Ads (AdMob)
The app ships with Google's **test** ad unit ids (`android/gradle.properties`). Before publishing set real ids
via repository secrets `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_INTERSTITIAL_ID`, `ADMOB_REWARDED_ID`.
Ad placements: banner on home/control screens, rewarded video unlocks 1080p/4K/60 FPS for 2 h (720p30 always free),
interstitial only after disconnecting (max once per 5 min). Never during a live stream.

## Releasing
Push a tag like `v1.0.0`. CI builds everything and attaches `LinkLens-Setup.exe`, `LinkLens-linux-amd64.deb`,
`LinkLens-linux-x86_64.AppImage`, `LinkLens-android.apk` to the GitHub Release. The website reads the latest release.
Optional Android signing secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
Enable Pages: Settings → Pages → Source: GitHub Actions.
