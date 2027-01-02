package io.github.raghavsatyadev.dashlink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import io.github.raghavsatyadev.appkit.diagnostics.ui.DiagnosticsHost
import io.github.raghavsatyadev.appkit.sample.InMemorySampleMode
import io.github.raghavsatyadev.appkit.sample.SampleModeBanner
import io.github.raghavsatyadev.appkit.updater.AppUpdates
import io.github.raghavsatyadev.appkit.updater.NoOpAppUpdates
import io.github.raghavsatyadev.appkit.updater.ui.UpdateDialog
import io.github.raghavsatyadev.dashlink.editor.FaceDetector
import io.github.raghavsatyadev.dashlink.editor.VideoExporter
import io.github.raghavsatyadev.dashlink.nav.AppEnv
import io.github.raghavsatyadev.dashlink.nav.AppNavDisplay
import io.github.raghavsatyadev.dashlink.nav.AppRoute
import io.github.raghavsatyadev.dashlink.nav.Blackout
import io.github.raghavsatyadev.dashlink.nav.Home
import io.github.raghavsatyadev.dashlink.nav.Onboarding
import io.github.raghavsatyadev.dashlink.nav.QrScanner
import io.github.raghavsatyadev.dashlink.nav.rememberAppNav
import io.github.raghavsatyadev.dashlink.offload.OffloadHubController
import io.github.raghavsatyadev.dashlink.pairing.FakeLinkController
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import io.github.raghavsatyadev.dashlink.recording.DashSetupController
import io.github.raghavsatyadev.dashlink.recording.DashcamController
import io.github.raghavsatyadev.dashlink.recording.FakeDashSetupController
import io.github.raghavsatyadev.dashlink.recording.FakeDashcamController
import io.github.raghavsatyadev.dashlink.sync.FakeSyncController
import io.github.raghavsatyadev.dashlink.sync.SyncController
import io.github.raghavsatyadev.dashlink.ui.common.DashLinkTheme
import io.github.raghavsatyadev.dashlink.update.ApkPushController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Root for both apps. [env] carries platform hooks; theme and role live in [AppPrefs]. Sample mode
 * persists across launches and shows a banner with an exit while viewing Companion screens.
 */
@Composable
fun App(
  platform: AppPlatform,
  prefs: AppPrefs,
  versionName: String,
  deviceVendor: String = "",
  openAppSettings: () -> Unit = {},
  updates: AppUpdates = NoOpAppUpdates(versionName),
  checkForUpdates: (() -> Unit)? = if (updates.isEnabled) ({ updates.check(manual = true) }) else null,
  onFirstContent: () -> Unit = {},
  dashcam: DashcamController? = null,
  dashSetup: DashSetupController? = null,
  link: LinkController? = null,
  qrScanner: QrScanner? = null,
  requestLinkPermissions: () -> Unit = {},
  offloadHub: OffloadHubController? = null,
  exporter: VideoExporter? = null,
  sync: SyncController? = null,
  apkPush: ApkPushController? = null,
  faceDetector: FaceDetector? = null,
  /** Screens the platform wants opened (e.g. the Volume-Down re-pair gesture). */
  navRequests: Flow<AppRoute>? = null,
  wrapTheme: Boolean = true,
) {
  val sample =
    remember(prefs) {
      InMemorySampleMode(
        initiallyActive = prefs.sampleMode,
        onStart = { prefs.setSampleMode(true) },
        onExit = { prefs.setSampleMode(false) },
      )
    }
  val env =
    remember(platform, prefs, sample, checkForUpdates) {
      AppEnv(
        platform,
        prefs,
        sample,
        versionName,
        deviceVendor,
        openAppSettings,
        checkForUpdates,
        dashcam ?: FakeDashcamController(),
        dashSetup ?: FakeDashSetupController(),
        link ?: FakeLinkController(),
        qrScanner,
        requestLinkPermissions,
        offloadHub,
        exporter,
        sync ?: FakeSyncController(),
        apkPush,
        faceDetector,
      )
    }
  val theme by prefs.theme.collectAsState()
  val role by prefs.role.collectAsState()
  val sampleActive by sample.active.collectAsState()
  val startRoute = remember(env) { env.startKey(prefs.role.value, sample.active.value) }
  val nav = rememberAppNav()
  val scope = rememberCoroutineScope()
  LaunchedEffect(navRequests) {
    navRequests?.collect { route ->
      if (!nav.isCurrentNow(route::class)) nav.open(route)
    }
  }

  val body: @Composable () -> Unit = {
    Surface(Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize()) {
        // The setup guide shows sample mode on its own card, and Dashcam screens show real sensor state only.
        val inSetup = nav.hasRouteInStack(Onboarding::class)
        val isBlackout = nav.isCurrent(Blackout::class)
        val isDashcamRole = platform.canBeDashcam && role == AppRole.Dashcam
        val banner = sampleActive && !isDashcamRole && !inSetup && !isBlackout
        if (banner) {
          SampleModeBanner(
            // The colour runs edge to edge; the text stays clear of a landscape camera cutout.
            modifier =
              Modifier.statusBarsPadding()
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            active = true,
            onExit = {
              scope.launch {
                sample.exit()
                if (platform == AppPlatform.Desktop || prefs.role.value == AppRole.Companion) {
                  nav.resetTo(if (env.hasDashcam() || prefs.onboardingCompleted) Home else Onboarding)
                }
              }
            },
          )
        }
        val content = if (banner) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier
        Box(Modifier.weight(1f).then(content)) {
          AppNavDisplay(nav, env, startRoute)
          if (!isBlackout) {
            UpdateDialog(updates = updates)
          }
          DiagnosticsHost()
        }
      }
    }
    LaunchedEffect(Unit) { onFirstContent() }
  }
  if (wrapTheme) {
    DashLinkTheme(mode = theme, content = body)
  } else {
    body()
  }
}
