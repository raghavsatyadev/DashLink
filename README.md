# DashLink

DashLink turns a spare Android phone into a windshield dashcam that you control from your daily Android phone, your PC, or your car's Android Auto screen.

DashLink is distributed through GitHub Releases for direct sideloading and is not published on Google Play. No account or cloud service is required.

## How it works

DashLink has two flows in one codebase:

- **Dashcam (Android 10+):** Runs on the spare phone mounted in your car. After initial setup and a one-time QR scan, you do not need to touch the mounted phone again. Voice cues announce recording state, locked events, and thermal or battery pauses.
- **Client (Android 10+ and Desktop):** Runs on your everyday phone or Windows/macOS/Linux PC. It reconnects automatically to your Dashcam over local Wi-Fi (mDNS), Bluetooth LE, or an automatic local-only hotspot to show live video, change settings, offload footage, and edit clips.

## Features

- **Crash-safe segmented loop recording:** Writes fragmented MP4 (`.mp4.part` -> `.mp4`) clips with periodic `fsync` and SHA-256 hashing. Interrupted clips are salvaged automatically after a power loss or reboot.
- **Buffered pre-event recording:** Keeps 10 to 15 seconds in memory and saves locked pre + post event clips on G-sensor impact, parked motion (with customizable 4x4 zones), or manual trigger.
- **Dual-camera recording (Android 11+):** Records a 720p 24 fps cabin stream alongside the road camera on devices with concurrent camera hardware, sharing a session group ID and turning off automatically if the phone gets hot.
- **Zero-touch QR pairing and encrypted link:** Uses P-256 Noise handshakes (`Noise_KXpsk2` on pairing, `Noise_KK` on reconnect), AES-256-GCM frames, chunked AEAD file transfers, and ECDSA-signed administrative commands. Device keys live in Android Keystore or OS credential storage (DPAPI / Keychain).
- **Android Auto live preview:** Shows the live road feed on your car display by default while driving, with an optional Settings toggle to switch to a dark status-only HUD while moving. Clip browsing and settings stay gated to when the vehicle is parked.
- **Verified Download-All & Clear:** Copies clips to your Client device with chunk-level resume, checks each SHA-256 hash against the Dashcam index, commits atomically, and only then deletes verified clips from the Dashcam. Locked clips stay on the Dashcam by default unless you choose to move and clear them too.
- **Non-destructive video editor:** Trim, crop, and add timed highlight or privacy masks. Exports always save as a separate copy so original clips and their `.sha256` sidecars remain untouched for insurance or law enforcement.
- **Old-phone survival suite:** Pure-black OLED blackout screen, 4-tier thermal step-down (bitrate, FPS, resolution, and cool-down pause), configurable driving and parking low-battery cutoffs, and optional default HOME launcher mode.
- **Night mode and telemetry:** Automatic low-light ladder (Android 15 `LowLightBoost` where supported, plus exposure and shutter-cap fallbacks) and 1 Hz GPS `.srt` / `.jsonl` sidecars with optional video burn-in.
- **Optional self-hosted sync (Immich / WebDAV):** Opt-in backup of verified offloaded clips to your own Immich server or WebDAV share on home Wi-Fi and power. API keys and tokens are stored only in Keystore / DPAPI.
- **Client-pushed silent updates (`Dev` / `Git` builds):** Push a local DashLink APK from an Android or Desktop Client over Wi-Fi to update the mounted Dashcam via `PackageInstaller` without taking it off the windshield.

## Permissions and setup notes

### Android permissions

- **Camera and Microphone:** Required on the Dashcam phone for road/cabin video and optional cabin audio.
- **Location:** Used for 1 Hz GPS speed/position telemetry sidecars (`.srt` / `.jsonl`) and sunset night-mode scheduling.
- **Bluetooth and Nearby Wi-Fi / Local Network:** Used for automatic Dashcam discovery, BLE control channel, and zero-touch local hotspot escalation.
- **Notifications and Foreground Services:** Keeps recording and background clip offload alive while the screen is off.
- **Install Unknown Apps (`Dev` and `Git` builds only):** Needed on the Dashcam phone only if you use self-update or Client-pushed APK updates. Not included in `Prod` builds.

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

# Desktop Client (compile check)
.\gradlew :desktopApp:compileKotlin -q

# Desktop Client Windows MSI installer (prod or -PappVariant=dev)
.\gradlew :desktopApp:packageReleaseMsi -q
```

## License

See repository license files for details.
