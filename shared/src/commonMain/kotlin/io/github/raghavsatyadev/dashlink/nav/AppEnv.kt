package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.appkit.sample.SampleMode
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.AppPrefs
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.editor.FaceDetector
import io.github.raghavsatyadev.dashlink.editor.VideoExporter
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.offload.FakeOffloadController
import io.github.raghavsatyadev.dashlink.offload.OffloadController
import io.github.raghavsatyadev.dashlink.offload.OffloadHubController
import io.github.raghavsatyadev.dashlink.pairing.FakeLinkController
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import io.github.raghavsatyadev.dashlink.recording.DashSetupController
import io.github.raghavsatyadev.dashlink.recording.DashcamController
import io.github.raghavsatyadev.dashlink.recording.FakeDashSetupController
import io.github.raghavsatyadev.dashlink.recording.FakeDashcamController
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.sync.FakeSyncController
import io.github.raghavsatyadev.dashlink.sync.SyncController
import io.github.raghavsatyadev.dashlink.update.ApkPushController

/** What entry providers need beyond the back stack: platform hooks, prefs and sample mode. */
@Stable
class AppEnv(
  val platform: AppPlatform,
  val prefs: AppPrefs,
  val sample: SampleMode,
  val versionName: String,
  /** Phone maker shown on the OEM survival step ("Xiaomi"); blank on desktop. */
  val deviceVendor: String = "",
  /** Opens this app's system settings page (battery, autostart). No-op on desktop. */
  val openAppSettings: () -> Unit = {},
  /** Self-update check; null where updates come from elsewhere (Prod, desktop for now). */
  val checkForUpdates: (() -> Unit)? = null,
  /** Recording engine; Android binds it to `DashcamService`, elsewhere it is an in-memory fake. */
  val dashcam: DashcamController = FakeDashcamController(),
  /** Permissions, HOME mode and blackout window hooks for the dashcam setup. */
  val dashSetup: DashSetupController = FakeDashSetupController(),
  /** Pairing and the encrypted Dashcam link; a fake in previews and sample mode. */
  val link: LinkController = FakeLinkController(),
  /** Camera QR scanner (Android Dashcam); null where there is no camera, so a paste field shows. */
  val qrScanner: QrScanner? = null,
  /** Asks for Bluetooth / nearby-device permissions the link needs. */
  val requestLinkPermissions: () -> Unit = {},
  /** Per-dashcam offload hub; null where there is no clip library. */
  val offloadHub: OffloadHubController? = null,
  /** Renders edited copies (Media3 Transformer / ffmpeg); null in previews. */
  val exporter: VideoExporter? = null,
  /** Optional Client-side self-hosted clip sync (Immich / WebDAV); fake in previews. */
  val sync: SyncController = FakeSyncController(),
  /** Client-pushed APK update action (Dev + Git Android and Desktop; null in Prod Android). */
  val apkPush: ApkPushController? = null,
  /** On-device face finding for "Hide faces"; null until a platform supplies one. */
  val faceDetector: FaceDetector? = null,
) {
  /** Simulated offload for the sample dashcams. */
  val sampleOffload: OffloadController by lazy { FakeOffloadController() }

  /** The real engine for [dashcamId], or the simulator for sample ones. */
  fun offloadFor(dashcamId: String): OffloadController =
    if (SampleData.dashcams.any { it.id == dashcamId }) sampleOffload
    else offloadHub?.forDashcam(dashcamId) ?: sampleOffload

  fun clipLibrary() = offloadHub?.library()

  /** The first screen for the saved role: Android asks once, desktop is always a Companion. */
  /** A Client that already paired opens on Home every launch (zero-touch after the first QR). */
  fun hasDashcam(): Boolean = link.peers.value.any { it.kind == PeerKind.Dashcam }

  fun startKey(role: AppRole?, sampleActive: Boolean): NavKey =
    when {
      platform.canBeDashcam && role == AppRole.Dashcam && prefs.dashReady -> Blackout
      platform.canBeDashcam && role == AppRole.Dashcam && prefs.onboardingCompleted -> DashcamHome
      sampleActive || hasDashcam() || prefs.onboardingCompleted -> Home
      else -> Onboarding
    }
}

/** Draws a live camera view and reports each decoded QR text. */
typealias QrScanner = @Composable (modifier: Modifier, onText: (String) -> Unit) -> Unit
