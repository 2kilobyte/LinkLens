# Installing LinkLens

You need two parts: the **Android app** on your phone and the **desktop app** on your computer.
Website with download buttons: <https://linklens.timelinesoft.com/#install>

## Windows 10 / 11

### Option 1: winget (recommended)

winget is the package manager built into Windows 10 (version 1809 and newer) and Windows 11.
It downloads the official `LinkLens-Setup.exe` from this repository's GitHub release, checks its SHA-256 and installs it.

1. Right-click **Start** and open **Terminal** (on Windows 10: **Windows PowerShell**).
2. Run:
   ```powershell
   winget install TimelineSoft.LinkLens
   ```
3. If asked *"Do you agree to all the source agreements terms?"*, type `Y` and press Enter.
4. Click **Yes** when Windows asks to allow changes. The installer also registers the **LinkLens Virtual Camera**.
5. Open **LinkLens** from the Start menu.

Update and remove:
```powershell
winget upgrade TimelineSoft.LinkLens
winget uninstall TimelineSoft.LinkLens
```

*"winget is not recognized"*: install or update [App Installer](https://apps.microsoft.com/detail/9nblggh4nns1) from the Microsoft Store and open a new terminal.

### Option 2: the installer

1. Download `LinkLens-Setup.exe` from the [website](https://linklens.timelinesoft.com/#download) or the [latest release](https://github.com/2kilobyte/LinkLens/releases/latest).
2. Open it. If **"Windows protected your PC"** appears, click **More info → Run anyway**.
   This shows because the installer is not code-signed yet (see [Code signing policy](../README.md#code-signing-policy)).
   You can compare the file with `SHA256SUMS.txt` in the release.
3. Click **Yes** on the admin prompt, then **Next → Install**.

### Microphone on Windows
To use the phone as a microphone, install the free [VB-CABLE](https://vb-audio.com/Cable/) driver once and restart.
Then choose the CABLE Output device in Zoom, Discord or OBS.

## Linux (x86_64)

**Ubuntu, Debian, Mint, Pop!_OS** (`.deb`):
```bash
sudo apt install ./LinkLens-linux-amd64.deb
sudo apt install v4l2loopback-dkms v4l2loopback-utils   # virtual camera
```

**Any distro** (`.AppImage`):
```bash
chmod +x LinkLens-linux-x86_64.AppImage && ./LinkLens-linux-x86_64.AppImage
```
Install `v4l2loopback` from your distro's packages for the virtual camera. Audio uses PipeWire or PulseAudio.

## Android (8.0+)
Install from Google Play, or download `LinkLens-android.apk` and allow "Install unknown apps" for your browser.

## Connect
1. Phone and computer on the same Wi-Fi, or a USB cable.
2. Open LinkLens on both. Tap your PC in the phone app or scan the QR code on the PC.
3. Enter the PIN shown on the PC. Pick **LinkLens Virtual Camera** in OBS, Zoom, Meet or Teams.

---

## For maintainers: the winget package

- Package id: `TimelineSoft.LinkLens`. Manifest templates: [`packaging/winget/templates/`](../packaging/winget/templates/),
  rendered by [`packaging/winget/render.sh`](../packaging/winget/render.sh).
  The manifests of the first submitted version are in [`packaging/winget/manifests/`](../packaging/winget/manifests/).
- [`.github/workflows/winget.yml`](../.github/workflows/winget.yml) builds the manifests from a release
  (downloads `LinkLens-Setup.exe`, computes the SHA-256) and opens a pull request on
  [microsoft/winget-pkgs](https://github.com/microsoft/winget-pkgs) with `wingetcreate`.
  It runs by itself after every `v*` release (job `winget` in `build.yml`) and can be started by hand
  (Actions → *Publish to winget* → *Run workflow*, optional version).
- It needs the repository secret **`WINGET_TOKEN`**: a classic GitHub token with the `public_repo` scope.
  Without it the run only uploads the manifests as an artifact.
- Microsoft reviews every pull request. The first one (new package) usually takes a few days; later
  version updates are often merged within a day. After the first merge, tick *Customize → LinkLens →
  "winget package is live"* on the website to remove the "Coming soon" labels.
