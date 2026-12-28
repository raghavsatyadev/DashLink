<div align="center">

# DashLink

**Turn a spare Android phone into a windshield dashcam controlled from your daily phone, desktop PC, or Android Auto over an encrypted local link.**

[![Release](https://img.shields.io/github/v/release/raghavsatyadev/DashLink?style=flat-square&color=1b6b46)](https://github.com/raghavsatyadev/DashLink/releases/latest)
[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20%26%20Desktop-3b4cca?style=flat-square)](#install)
[![License](https://img.shields.io/badge/License-MIT-d97706?style=flat-square)](LICENSE)

[Download](https://github.com/raghavsatyadev/DashLink/releases/latest) · [How It Works](#how-it-works) · [What It Does](#what-it-does) · [Privacy & Permissions](#privacy-and-permissions)

</div>

<p align="center">
  <img src="docs/screenshots/onboarding-role.png" width="23%" alt="DashLink adaptive role selection between Dashcam and Companion">
  <img src="docs/screenshots/companion-home.png" width="23%" alt="DashLink Companion home screen with multi-dashcam tabs and latest clips">
  <img src="docs/screenshots/dashcam-detail.png" width="23%" alt="DashLink dashcam detail overview with Park now control and telemetry deck">
  <img src="docs/screenshots/settings.png" width="23%" alt="DashLink settings with Companion role, Android Auto preview, Immich/WebDAV sync, and theme switch">
</p>

## Install

### Android (GitHub Releases)

GitHub Releases (`v0.1.6+`) publish ABI-split APKs alongside `SHA256SUMS.txt` for direct sideloading. Pick the APK that matches your phone:

1. Download **`DashLink-<version>-arm64-v8a.apk`** for almost all modern Android phones (Android 10+).
2. Older 32-bit phones use `armeabi-v7a.apk`; x86 emulators use `x86_64.apk` or `x86.apk`.
3. Verify the checksum against `SHA256SUMS.txt` if desired, then install on both the spare windshield phone and your daily phone.

Tip: You can keep DashLink updated automatically alongside other GitHub-released apps with [ReleaseDeck](https://github.com/raghavsatyadev/ReleaseDeck).

| Variant | Package ID | Self-update & Wi-Fi APK push | Where used |
| --- | --- | --- | --- |
| `Git` | `io.github.raghavsatyadev.dashlink` | Enabled | GitHub Releases sideload builds |
| `Dev` | `io.github.raghavsatyadev.dashlink.debug` | Enabled (`DashLink [D]`) | Side-by-side development builds |
| `Prod` | `io.github.raghavsatyadev.dashlink` | Disabled (no install permission) | Local store-style builds |

### Desktop Companion (Windows, macOS, Linux)

GitHub Releases currently ship Android APKs only. Desktop Companion binaries are not yet attached to releases, so build from source below to run on Windows, macOS, or Linux.

- Closing the Desktop window keeps DashLink running in the system tray so clip offloads can finish; use **Quit** in the tray menu to exit.
- Exporting edited clip copies on Desktop requires **`ffmpeg` on `PATH`** (for example `winget install Gyan.FFmpeg` on Windows).

### Enabling Android Auto live preview (sideloaded builds)

Because DashLink is sideloaded from GitHub Releases rather than installed from Google Play, Android Auto hides it until Unknown Sources are turned on:

1. Open **Settings > Connected devices > Connection preferences > Android Auto** on your phone.
2. Scroll to **Version** and tap it 10 times to unlock Developer Settings.
3. Open the three-dot menu > **Developer settings** and enable **Unknown sources**.
4. Reconnect to your car (or Android Auto Desktop Head Unit) and open **DashLink**.

## How it works

DashLink puts two roles in one Kotlin Multiplatform / Compose Multiplatform codebase, chosen during onboarding and switchable anytime in Settings:

- **Dashcam (Android 10+):** Runs on the spare phone mounted on your windshield. The setup guide walks through permissions, battery limits, default home launcher setup, loop presets, and QR pairing. After setup, voice cues announce recording state, locked events, and thermal or battery pauses.
- **Companion (Android 10+ and Desktop):** Runs on your everyday phone or PC. It connects to multiple paired dashcams at once over local Wi-Fi (mDNS), Bluetooth LE, or a BLE-bootstrapped `LocalOnlyHotspot`. Switch between dashcams with pill tabs, trigger **Park now** / **Resume** remotely (for cars whose USB ports stay powered), offload SHA-256 verified footage, and edit copies of clips. Includes a **sample dashcams** mode to explore the interface before pairing hardware.

## What it does

- **Crash-safe loop recording:** Writes fragmented MP4 (`.mp4.part` to `.mp4`) clips with periodic `fsync` and SHA-256 hashing. Interrupted clips are salvaged automatically after a power loss or reboot.
- **Encrypted Room 3 clip index:** Stores the Dashcam segment ledger in Room 3 encrypted at rest via Android Keystore.
- **Buffered pre-event recording:** Keeps 10-15 seconds in memory and saves locked pre- and post-event clips on G-sensor impact, parked motion (configurable 4x4 zones), or manual save.
- **Dual-camera capture (Android 11+):** Records a 720p 24 fps cabin stream alongside the road camera on phones with concurrent camera hardware, sharing a session group ID.
- **Multi-dashcam tabs and remote Park now:** Companion connects to multiple paired dashcams simultaneously with a pill tab bar when two or more are paired. Use **Park now** / **Resume** from the detail screen to control parking mode manually.
- **Encrypted local link:** Uses P-256 Noise handshakes (`Noise_KXpsk2` on pairing, `Noise_KK` on reconnect), AES-256-GCM frames, chunked AEAD file transfers, and ECDSA-signed admin commands. Volume-Down hold supports blind re-pairing if all companions are lost.
- **Android Auto live preview:** Shows the live road feed on the car display while driving by default, with a Settings toggle for a dark status-only HUD while moving. Clip browsing and settings stay parked-gated.
- **Verified Download-All & Clear:** Resumes per-dashcam transfers at chunk level, checks each SHA-256 hash against the Dashcam index, commits atomically, and only then clears verified clips. Locked clips stay on the Dashcam by default unless you opt to move and clear them.
- **Non-destructive video editor:** Trim, crop, and add timed shapes that highlight something, mask it, or blur a face or number plate. **Hide faces** finds faces on your device and blurs or blocks them as they move; check the clip for any it missed. The first use downloads face detection (about 8 to 25 MB, depending on the device) from this repository's releases, and you can remove it again. On Windows it needs `ffmpeg`. Shapes you add by hand stay put unless you give them follow points. Exports always write a separate copy (via Media3 Transformer on Android or system `ffmpeg` on Desktop) so original clips and `.sha256` sidecars stay intact.
- **Old-phone survival suite:** Pure-black OLED blackout screen, 4-tier thermal step-down (42/45/49 C ladder plus headroom forecast), configurable driving and parking battery cutoffs, OEM background survival guide, and optional default HOME launcher mode.
- **Night mode and 1 Hz GPS telemetry:** Uses CameraX `LowLightBoost` where supported with exposure fallbacks, plus 1 Hz GPS `.srt` and `.jsonl` sidecars with optional burn-in on exported copies.
- **Optional self-hosted sync (Immich / WebDAV):** Opt-in backup of verified offloaded clips and telemetry files to your own WebDAV share or Immich server on home Wi-Fi and power.
- **Companion-pushed APK updates (`Dev` / `Git` builds):** Push a signed local APK over Wi-Fi from **Send update to &lt;Dashcam&gt;** while the target Dashcam is connected. Not included in `Prod` builds.
- **Light/Dark theme and local diagnostics:** Segmented Light/Dark theme switch in Settings, plus optional on-device redacted crash logs that are never uploaded automatically.

## Privacy and permissions

No cloud account, no relay server, and no analytics. Footage travels only between your Dashcam and paired Companion devices; keys and optional Immich or WebDAV credentials stay in Android Keystore, Windows DPAPI, or macOS Keychain. Diagnostics logs are redacted on-device and never leave the device unless you share a report yourself ([local diagnostics details](shared/src/commonMain/kotlin/io/github/raghavsatyadev/dashlink/ui/settings/DiagnosticsAboutScreens.kt)).

- **Camera and Microphone:** Records road and optional cabin video/audio on the Dashcam phone.
- **Location:** Writes 1 Hz GPS speed and position telemetry sidecars (`.srt` / `.jsonl`) and schedules sunset night mode.
- **Bluetooth and Nearby Wi-Fi / Local Network:** Discovers paired dashcams, runs the BLE control channel, and starts the local hotspot link.
- **Notifications and Foreground Services:** Keeps recording and background clip offload alive while the screen is off.
- **Install Unknown Apps (`Dev` and `Git` builds only):** Used only for self-updates or Companion-pushed APK updates on the Dashcam phone. Not included in `Prod` builds.

<details>
<summary>Build from source &amp; developer notes</summary>

Requires JDK 21 and Android SDK 37 (`compileSdk = 37`, `minSdk = 29`). On Windows, pass `--no-daemon -Pkotlin.compiler.execution.strategy=in-process` so Gradle and Kotlin do not spawn detached console windows. Release builds output 4 ABI-split APKs under `androidApp/build/outputs/apk/<Flavor>/release/`.

```powershell
# Android Git release APKs (4 ABI splits, self-updater enabled)
.\gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process :androidApp:assembleGitRelease -q

# Android Dev debug APKs (side-by-side "DashLink [D]")
.\gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process :androidApp:assembleDevDebug -q

# Android Prod release APKs (no self-updater dependency)
.\gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process :androidApp:assembleProdRelease -q

# Desktop Companion Windows MSI installer (add -PappVariant=dev for "DashLink [D]")
.\gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process :desktopApp:packageReleaseMsi -q
```

Modules: `:shared` (Compose Multiplatform UI, link crypto, sync, sample data), `:androidApp` (Dashcam service, Android Auto, Companion), `:desktopApp` (Desktop Companion, system tray, `ffmpeg` exporter), `:baselineprofile`.

</details>

## Related Projects

- [PhoneBackup](https://github.com/raghavsatyadev/PhoneBackup): Back up dashcam recordings from your spare phone to a PC over Wi-Fi with hash checks.
- [DeskDeck](https://github.com/raghavsatyadev/DeskDeck): Wake and unlock Windows and launch the DashLink desktop viewer from your phone.
- [ReleaseDeck](https://github.com/raghavsatyadev/ReleaseDeck): Tracks and updates GitHub-released apps on Android and desktop.
- [AppKit](https://github.com/raghavsatyadev/AppKit): Shared Kotlin and Compose Multiplatform modules used by DashLink.

## License

[MIT](LICENSE)
