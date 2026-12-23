package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.ui.dashcam.BlackoutRoute
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashcamHomeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashConfirmCodeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashHomeModeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashOemSurvivalScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashPermissionsScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashReadyScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashRepairScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashScanPairScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashStatusOverlayScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashWelcomeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.permissionRows
import kotlinx.coroutines.delay

/** QR invites expire after 10 minutes; an abandoned re-pair returns to Blackout and resumes recording. */
private const val REPAIR_IDLE_TIMEOUT_MS = 10L * 60_000L

/**
 * The mounted-phone side: setup wizard, pairing, then Blackout. Pairing ends in [AppNav.resetTo] so
 * back from Blackout never walks into setup again.
 */
fun EntryProviderScope<NavKey>.dashcamEntries(nav: AppNav, env: AppEnv) {
  entry<DashWelcome> {
    DashWelcomeScreen(
      onNext = { nav.open(DashPermissions) },
      onBack = if (nav.backStack.size > 1) nav::back else { { nav.resetTo(RoleSelect) } },
      onSettings = { nav.open(Settings) },
    )
  }
  entry<DashPermissions> {
    val granted by env.dashSetup.permissions.collectAsState()
    LaunchedEffect(Unit) { env.dashSetup.refresh() }
    DashPermissionsScreen(
      permissionRows(granted),
      onGrant = env.dashSetup::requestPermissions,
      onNext = { nav.open(DashOemSurvival) },
      onBack = if (nav.backStack.size > 1) nav::back else { { nav.resetTo(RoleSelect) } },
    )
  }
  entry<DashOemSurvival> {
    val batteryUnrestricted by env.dashSetup.batteryUnrestricted.collectAsState()
    LaunchedEffect(Unit) { env.dashSetup.refresh() }
    DashOemSurvivalScreen(
      vendor = env.deviceVendor.ifBlank { "Android" },
      batteryUnrestricted = batteryUnrestricted,
      onRequestBatteryUnrestricted = env.dashSetup::requestBatteryUnrestricted,
      onOpenOemSettings = env.dashSetup::openOemAutostartSettings,
      onOpenAppSettings = env.openAppSettings,
      onNext = { nav.open(DashHomeMode) },
      onBack = nav::back,
    )
  }
  entry<DashHomeMode> {
    val enabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    DashHomeModeScreen(
      enabled,
      onToggle = env.dashSetup::setHomeLauncherEnabled,
      onNext = { nav.open(DashScanPair) },
      onBack = nav::back,
      deviceSecure = env.dashSetup.deviceSecure,
    )
  }
  entry<DashScanPair> {
    val status by env.link.dashPairing.collectAsState()
    val dashStatus by env.dashcam.status.collectAsState()
    val permissions by env.dashSetup.permissions.collectAsState()
    val wasRecording = rememberSaveable {
      val cur = env.dashcam.status.value
      cur.state.recording || cur.sessionStartEpochMs != 0L
    }
    LaunchedEffect(Unit) {
      // The scanner needs the camera; onDispose restarts recording if the user backs out.
      env.dashcam.stop()
      // Keep Failed/Connecting so coming back from a failed confirm still shows why; only clear a finished pairing.
      if (env.link.dashPairing.value is DashPairStatus.Done) env.link.resetDashPairing()
    }
    DisposableEffect(Unit) {
      onDispose {
        val stillPairing = nav.backStack.any { it is DashScanPair || it is DashConfirmCode || it is DashReady }
        if (!stillPairing) {
          env.link.resetDashPairing()
          if (wasRecording && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) {
            env.dashcam.start()
          }
        }
      }
    }
    LaunchedEffect(status) {
      val s = status
      if (s is DashPairStatus.ConfirmSas && nav.current is DashScanPair) nav.open(DashConfirmCode(s.sas, wasRecording))
    }
    LaunchedEffect(status, env.prefs.dashReady) {
      if (env.prefs.dashReady && status !is DashPairStatus.Connecting && status !is DashPairStatus.ConfirmSas) {
        delay(REPAIR_IDLE_TIMEOUT_MS)
        if (nav.current is DashScanPair) {
          env.link.resetDashPairing()
          if (env.dashSetup.permissions.value[DashPermission.CAMERA] == true) env.dashcam.start()
          nav.resetTo(Blackout)
        }
      }
    }
    DashScanPairScreen(
      status,
      // Wait for DashcamService to release the camera before mounting CameraX QR scanner.
      scanner = if (dashStatus.state.recording) null else env.qrScanner,
      onScanned = env.link::pairFromQr,
      onRetry = env.link::resetDashPairing,
      onBack = {
        env.link.resetDashPairing()
        nav.back()
      },
      cameraGranted = permissions[DashPermission.CAMERA] == true,
      onAllowCamera = { env.dashSetup.requestPermission(DashPermission.CAMERA) },
    )
  }
  entry<DashConfirmCode> { key ->
    val status by env.link.dashPairing.collectAsState()
    LaunchedEffect(status) {
      when (status) {
        is DashPairStatus.Done ->
          if (nav.current is DashConfirmCode) {
            // The scanner stopped recording and is gone by now, so resume here, whatever is tapped next.
            if (key.wasRecording && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) env.dashcam.start()
            if (nav.backStack.any { it is Onboarding }) {
              while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
            } else {
              nav.backStack.removeAll { it is DashConfirmCode || it is DashScanPair }
              nav.open(DashReady)
            }
          }
        is DashPairStatus.Failed -> if (nav.current is DashConfirmCode) nav.back()
        else -> {}
      }
    }
    DisposableEffect(Unit) {
      onDispose {
        val next = nav.current
        // Never wipe Failed (the scanner shows why) or Done (DashReady reads it).
        val live = env.link.dashPairing.value
        if (next !is DashConfirmCode && next !is DashReady &&
          (live is DashPairStatus.Connecting || live is DashPairStatus.ConfirmSas)
        ) {
          env.link.resetDashPairing()
        }
      }
    }
    DashConfirmCodeScreen(
      key.sas,
      (status as? DashPairStatus.ConfirmSas)?.clientName ?: "your phone",
      onCancel = {
        env.link.resetDashPairing()
        nav.back()
      },
    )
  }
  entry<DashReady> {
    val status by env.link.dashPairing.collectAsState()
    DashReadyScreen(
      companionName = (status as? DashPairStatus.Done)?.client?.name ?: "your Companion",
      onStartRecording = {
        env.link.resetDashPairing()
        env.prefs.setDashReady(true)
        env.dashcam.start()
        nav.resetTo(Blackout)
      },
    )
  }
  entry<DashcamHome> {
    val status by env.dashcam.status.collectAsState()
    val peers by env.link.peers.collectAsState()
    val theme by env.prefs.theme.collectAsState()
    val homeEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
    val storeWarning by env.link.pairingStoreWarning.collectAsState()
    DashcamHomeScreen(
      status = status,
      pairedCompanionCount = peers.count { it.kind == PeerKind.Client },
      theme = theme,
      onTheme = env.prefs::setTheme,
      onStartDriving = {
        // A manual-start preset must not auto-boot into Blackout later.
        if (env.prefs.dashcamLoopPreset.value.autoBlackout) env.prefs.setDashReady(true)
        if (!status.state.recording && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) {
          env.dashcam.start()
        }
        nav.open(Blackout)
      },
      onPair = { nav.open(DashScanPair) },
      onOpenStatus = { nav.open(DashStatusOverlay) },
      onSettings = { nav.open(Settings) },
      showLauncherExit = homeEnabled || isDefaultHome,
      onOpenDefaultLauncher = env.dashSetup::openDefaultLauncher,
      storeWarning = storeWarning,
    )
  }
  entry<Blackout> {
    val status by env.dashcam.status.collectAsState()
    val homeEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
    val realPeers by env.link.peers.collectAsState()
    val linkLabel = if (realPeers.isEmpty()) "Not paired yet" else "${realPeers.size} paired"
    // Blackout is the recording root: arriving here (launch, HOME, reboot) starts the engine.
    LaunchedEffect(Unit) {
      val idle = !status.state.recording && status.sessionStartEpochMs == 0L
      if (idle && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) env.dashcam.start()
    }
    BlackoutRoute(
      status,
      setBlackoutWindow = env.dashSetup::setBlackoutWindow,
      onOpenStatus = { nav.open(DashcamHome) },
      onOpenRepair = { nav.open(DashRepair) },
      linkLabel = linkLabel,
      showLauncherExit = homeEnabled || isDefaultHome,
      onOpenDefaultLauncher = env.dashSetup::openDefaultLauncher,
    )
  }
  entry<DashStatusOverlay> {
    val status by env.dashcam.status.collectAsState()
    val homeEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
    DashStatusOverlayScreen(
      status,
      onMicMuted = env.dashcam::setMicMuted,
      onBack = nav::back,
      onRepair = { nav.open(DashRepair) },
      onSettings = { nav.open(Settings) },
      showLauncherExit = homeEnabled || isDefaultHome,
      onOpenDefaultLauncher = env.dashSetup::openDefaultLauncher,
      onOpenHomeSettings = env.dashSetup::openHomeSettings,
    )
  }
  entry<DashRepair> { DashRepairScreen(onShowScanner = { nav.open(DashScanPair) }, onCancel = nav::back) }
}
