package io.github.raghavsatyadev.dashlink

import android.app.UiModeManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import io.github.raghavsatyadev.dashlink.editor.Media3Exporter
import io.github.raghavsatyadev.dashlink.nav.AppRoute
import io.github.raghavsatyadev.dashlink.nav.DashScanPair
import io.github.raghavsatyadev.dashlink.nav.Home
import io.github.raghavsatyadev.dashlink.nav.OffloadQueue
import io.github.raghavsatyadev.dashlink.offload.AndroidOffload
import io.github.raghavsatyadev.dashlink.offload.OffloadWorker
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.pairing.LinkPermissions
import io.github.raghavsatyadev.dashlink.pairing.QrScannerView
import io.github.raghavsatyadev.dashlink.pairing.RepairHold
import io.github.raghavsatyadev.dashlink.service.AndroidDashcamController
import io.github.raghavsatyadev.dashlink.survival.AndroidDashSetupController
import io.github.raghavsatyadev.dashlink.survival.OemSettingsIntents
import io.github.raghavsatyadev.dashlink.sync.AndroidSync
import io.github.raghavsatyadev.dashlink.update.AndroidApkPusher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

class MainActivity : ComponentActivity() {
  // Registers a permission launcher, so it must exist before the activity reaches STARTED.
  private val dashSetup by lazy { AndroidDashSetupController(this) }
  private val dashcam by lazy { AndroidDashcamController(this) }
  private val link by lazy { AndroidLink.get(this) }
  private val linkPermissions = LinkPermissions(this) {
    link.onPermissionsChanged()
    dashSetup.refresh()
  }
  private val apkPusher = if (BuildConfig.SELF_UPDATE_ENABLED) AndroidApkPusher(this) { link.controller } else null
  private val navChannel = Channel<AppRoute>(Channel.BUFFERED)
  private val navRequests = navChannel.receiveAsFlow()
  private val repairHold =
    RepairHold(enabled = { (application as DashLinkApp).prefs.role.value == AppRole.Dashcam }) {
      link.announcer.say(RepairHold.PROMPT)
      navChannel.trySend(DashScanPair)
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    // Before anything else: plays the splash, then swaps in the app theme.
    installSplashScreen()
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    if (savedInstanceState == null) handleOffloadIntent(intent)
    val app = application as DashLinkApp
    dashSetup.refresh()
    setContent {
      // Tells the system when the first screen is up, so time to full display is measured.
      var firstContent by remember { mutableStateOf(false) }
      ReportDrawnWhen { firstContent }
      App(
        platform = AppPlatform.Android,
        prefs = app.prefs,
        versionName = BuildConfig.VERSION_NAME,
        deviceVendor = OemSettingsIntents.detectedVendorLabel(),
        openAppSettings = ::openAppSettings,
        updates = app.appUpdates,
        onFirstContent = { firstContent = true },
        dashcam = dashcam,
        dashSetup = dashSetup,
        link = link.controller,
        qrScanner = { modifier, onText, onCameraUnavailable ->
          QrScannerView(modifier, onText, onCameraUnavailable)
        },
        requestLinkPermissions = linkPermissions::request,
        offloadHub = AndroidOffload.get(this),
        exporter = Media3Exporter(this),
        faceDetector = app.faceDetector,
        sync = AndroidSync.get(this),
        apkPush = apkPusher,
        navRequests = navRequests,
      )
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleOffloadIntent(intent)
  }

  private fun handleOffloadIntent(intent: Intent?) {
    val dashcamId = intent?.getStringExtra(OffloadWorker.EXTRA_OFFLOAD_DASHCAM_ID)?.takeIf { it.isNotBlank() } ?: return
    intent.removeExtra(OffloadWorker.EXTRA_OFFLOAD_DASHCAM_ID)
    val paired = link.controller.peerStore.find(dashcamId) != null
    navChannel.trySend(if (paired) OffloadQueue(dashcamId) else Home)
  }

  override fun onResume() {
    super.onResume()
    // Permissions or the default HOME app may have changed in system settings.
    dashSetup.refresh()
  }

  // The system splash follows night mode, so hand it the in-app theme for the next launch. Done on
  // stop so no uiMode change lands during the theme reveal. Below API 31 there is no per-app mode.
  override fun onStop() {
    super.onStop()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val dark = (application as DashLinkApp).prefs.theme.value.isDark
      getSystemService(UiModeManager::class.java)
        .setApplicationNightMode(
          if (dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
        )
    }
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
    repairHold.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

  override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean = repairHold.onKeyUp(keyCode) || super.onKeyUp(keyCode, event)

  private fun openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
  }
}
