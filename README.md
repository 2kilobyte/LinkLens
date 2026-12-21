# LinkLens

Use your Android phone as a wireless **HD/4K webcam (OBS ready)**, **microphone** and **speaker** for **Windows 10/11** and **Linux**.

## Install
**Windows 10/11** (winget):
```powershell
winget install TimelineSoft.LinkLens
```
Or download `LinkLens-Setup.exe`, the Linux `.deb` / `.AppImage` and the Android app from
[linklens.timelinesoft.com](https://linklens.timelinesoft.com/#download) or the [latest release](https://github.com/2kilobyte/LinkLens/releases/latest).
Step-by-step guide for every system: [docs/INSTALL.md](docs/INSTALL.md).

| Folder | What |
|---|---|
| `android/` | Android app (Kotlin, Jetpack Compose, Camera2 + MediaCodec H.264, AdMob) |
| `desktop/` | Desktop app for Windows & Linux (Tauri 2: Rust core + HTML UI) |
| `website/` | Download page, published by GitHub Pages |
| `wordpress-theme/linklens/` | WordPress theme of [linklens.timelinesoft.com](https://linklens.timelinesoft.com/) |
| `packaging/winget/` | winget manifests (`TimelineSoft.LinkLens`) |
| `docs/INSTALL.md` | Install guide for Windows (winget or installer), Linux and Android |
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
Ad placements: banner on home/control screens, rewarded video unlocks 1080p/4K/60 FPS for the current session (720p30 always free),
interstitial only after disconnecting (max once per 5 min). Never during a live stream.

## Releasing
Push a tag like `v1.0.0`. CI builds everything and attaches `LinkLens-Setup.exe`, `LinkLens-linux-amd64.deb`,
`LinkLens-linux-x86_64.AppImage`, `LinkLens-android.apk` to the GitHub Release. The website reads the latest release.
Optional Android signing secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
Enable Pages: Settings → Pages → Source: GitHub Actions.
After the release, the `winget` job sends the new installer to [winget](https://github.com/microsoft/winget-pkgs)
as a pull request (needs the `WINGET_TOKEN` secret, see [docs/INSTALL.md](docs/INSTALL.md#for-maintainers-the-winget-package)).

## Code signing policy
Windows releases (`LinkLens-Setup.exe`) are signed through SignPath (application in review as of December 2026; earlier releases are unsigned).
Free code signing provided by [SignPath.io](https://about.signpath.io/), certificate by [SignPath Foundation](https://signpath.org/).

- Committers and reviewers: [Repository owner](https://github.com/2kilobyte)
- Approvers: [Repository owner](https://github.com/2kilobyte)

Only binaries built by GitHub Actions from this repository are signed. Every signing request is approved manually.

**Privacy:** the desktop app sends nothing to other networked systems. It only talks to the phone you pair it with on your
own network or USB. The Android app shows Google AdMob ads; see the [privacy policy](https://linklens.timelinesoft.com/privacy-policy/).

## License
LinkLens is free software under the [GNU General Public License v3.0](LICENSE).
As an additional permission under GPLv3 section 7, you may combine the Android app with the Google Mobile Ads SDK
and Google Play services libraries and distribute the result. Third-party components: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
