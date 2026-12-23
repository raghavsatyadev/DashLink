<div align="center">

# DashLink

**Turn a spare Android phone into a windshield dashcam controlled from your daily Android phone, your desktop PC, or Android Auto.**

Distributed through GitHub Releases for direct sideloading with no account or cloud service required.

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20%26%20Desktop-1b6b46?style=flat-square)](#building-from-source)
[![Link](https://img.shields.io/badge/Link-Local%20Encrypted%20(Noise%20%2B%20AES--256--GCM)-3b4cca?style=flat-square)](#features)

[Download](../../releases) · [How It Works](#how-it-works) · [Permissions & Setup](#permissions-and-setup-notes)

</div>

<p align="center">
  <img src="docs/screenshots/onboarding-role.png" width="28%" alt="DashLink adaptive role selection for Dashcam or Companion">
  <img src="docs/screenshots/companion-home.png" width="28%" alt="DashLink Companion home screen with QR pairing and sample dashcams">
  <img src="docs/screenshots/settings.png" width="28%" alt="DashLink settings with Android Auto preview, Immich/WebDAV sync, and dark theme">
</p>

---

## How it works

DashLink ships two roles in one Kotlin Multiplatform / Compose Multiplatform codebase, chosen in the setup guide and switchable later in Settings:

- **Dashcam (Android 10+):** Runs on the spare phone mounted on your windshield. The setup guide covers permissions, battery limits, opening after a restart, recording quality and pairing. After initial setup and a one-time QR scan, you do not need to touch the mounted phone again; voice cues announce recording state, locked events, and thermal or battery pauses.
- **Companion (Android 10+ and Windows/macOS/Linux Desktop):** Runs on your everyday phone or PC. It reconnects automatically to your Dashcam over local Wi-Fi (mDNS), Bluetooth LE, or an automatic local-only hotspot to show live video, change settings, offload SHA-256 verified footage, and edit clips. Includes a sample dashcams mode to explore the UI before pairing hardware.

## Features

- **Crash-safe segmented loop recording:** Writes fragmented MP4 (`.mp4.part` -> `.mp4`) clips with periodic `fsync` and SHA-256 hashing. Interrupted clips are salvaged automatically after a power loss or reboot.
- **Buffered pre-event recording:** Keeps 10 to 15 seconds in memory and saves locked pre + post event clips on G-sensor impact, parked motion (with customizable 4x4 zones), or manual trigger.
- **Dual-camera recording (Android 11+):** Records a 720p 24 fps cabin stream alongside the road camera on devices with concurrent camera hardware, sharing a session group ID and turning off automatically if the phone gets hot.
- **Zero-touch QR pairing and encrypted link:** Uses P-256 Noise handshakes (`Noise_KXpsk2` on pairing, `Noise_KK` on reconnect), AES-256-GCM frames, chunked AEAD file transfers, and ECDSA-signed administrative commands. Device keys live in Android Keystore or OS credential storage (DPAPI / Keychain).
- **Android Auto live preview:** Shows the live road feed on your car display by default while driving, with a Settings toggle to switch to a dark status-only HUD while moving. Clip browsing and settings stay gated to when the vehicle is parked.
- **Verified Download-All & Clear:** Copies clips to your Companion device with chunk-level resume, checks each SHA-256 hash against the Dashcam index, commits atomically, and only then deletes verified clips from the Dashcam. Locked clips stay on the Dashcam by default unless you choose to move and clear them too.
- **Non-destructive video editor:** Trim, crop, and add timed highlight or privacy masks. Exports always save as a separate copy so original clips and their `.sha256` sidecars remain untouched for insurance or law enforcement.
- **Old-phone survival suite:** Pure-black OLED blackout screen, 4-tier thermal step-down (bitrate, FPS, resolution, and cool-down pause), configurable driving and parking low-battery cutoffs, OEM background-survival guidance, and optional default HOME launcher mode.
- **Night mode and telemetry:** Automatic low-light ladder (Android 15 `LowLightBoost` where supported, plus exposure and shutter-cap fallbacks) and 1 Hz GPS `.srt` / `.jsonl` sidecars with optional video burn-in.
- **Optional self-hosted sync (Immich / WebDAV):** Opt-in backup of verified offloaded clips and their GPS/speed files to your own WebDAV share (`.mp4`, `.srt`, `.jsonl`) or Immich server (`.mp4` plus GPS/speed metadata) on home Wi-Fi and power. API keys and tokens are stored only in Keystore / DPAPI.
- **Companion-pushed silent updates (`Dev` / `Git` builds):** Push a signed DashLink APK from an Android or Desktop Companion over Wi-Fi to update the mounted Dashcam via `PackageInstaller` without taking it off the windshield.
- **Light/Dark expressive theme and opt-in diagnostics:** One-tap Light/Dark theme switch with synced Android splash screen, plus optional on-device redacted crash logs that are never uploaded automatically.

## Permissions and setup notes

### Android permissions

- **Camera and Microphone:** Required on the Dashcam phone for road/cabin video and optional cabin audio.
- **Location:** Used for 1 Hz GPS speed/position telemetry sidecars (`.srt` / `.jsonl`) and sunset night-mode scheduling.
- **Bluetooth and Nearby Wi-Fi / Local Network:** Used for automatic Dashcam discovery, BLE control channel, and zero-touch local hotspot escalation.
- **Notifications and Foreground Services:** Keeps recording and background clip offload alive while the screen is off.
- **Install Unknown Apps (`Dev` and `Git` builds only):** Needed on the Dashcam phone only if you use self-update or Companion-pushed APK updates. Not included in `Prod` builds.

### Enabling Android Auto live preview (sideloaded builds)

Because DashLink is sideloaded from GitHub Releases rather than installed from Google Play, Android Auto hides it until Unknown Sources are allowed:

1. Open **Settings -> Connected devices -> Connection preferences -> Android Auto** on your phone.
2. Scroll to **Version** at the bottom and tap it 10 times to enable Developer Settings.
3. Open the three-dot menu -> **Developer settings** and turn on **Unknown sources**.
4. Reconnect to your car (or Android Auto Desktop Head Unit) and open **DashLink**.

## Building from source

Requires JDK 21 and Android SDK 37 (`compileSdk = 37`, `minSdk = 29`).

```powershell
# Run shared crypto test vectors
.\gradlew :shared:jvmTest -q

# Android Dev debug build (side-by-side "DashLink [D]", self-updater enabled)
.\gradlew :androidApp:assembleDevDebug -q

# Android Git release build (GitHub Releases build, self-updater enabled)
.\gradlew :androidApp:assembleGitRelease -q

# Android Prod release build (no self-updater dependency)
.\gradlew :androidApp:assembleProdRelease -q

# Desktop Companion (compile check)
.\gradlew :desktopApp:compileKotlin -q

# Desktop Companion Windows MSI installer (prod or -PappVariant=dev)
.\gradlew :desktopApp:packageReleaseMsi -q
```

## License

See repository license files for details.
