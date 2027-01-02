package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.ui.dashcam.BlackoutRoute
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashConfirmCodeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashOemSurvivalScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashReadyScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashRepairScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashScanPairScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashStatusOverlayScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashcamHomeScreen
import kotlinx.coroutines.delay

/** QR invites expire after 10 minutes; an abandoned re-pair returns to Blackout and resumes recording. */
private const val REPAIR_IDLE_TIMEOUT_MS = 10L * 60_000L

@Composable
internal fun DashOemSurvivalEntry(nav: AppNav, env: AppEnv) {
  val batteryUnrestricted by env.dashSetup.batteryUnrestricted.collectAsState()
  LaunchedEffect(Unit) { env.dashSetup.refresh() }
  DashOemSurvivalScreen(
    vendor = env.deviceVendor.ifBlank { "Android" },
    batteryUnrestricted = batteryUnrestricted,
    onRequestBatteryUnrestricted = env.dashSetup::requestBatteryUnrestricted,
    onOpenOemSettings = env.dashSetup::openOemAutostartSettings,
    onOpenAppSettings = env.openAppSettings,
    onBack = nav::back,
  )
}

@Composable
internal fun DashScanPairEntry(nav: AppNav, env: AppEnv) {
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
      val stillPairing =
        nav.hasAnyRouteNow(DashScanPair::class, DashConfirmCode::class, DashReady::class)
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
    if (s is DashPairStatus.ConfirmSas && nav.isCurrentNow(DashScanPair::class)) {
      nav.open(DashConfirmCode(s.sas, wasRecording))
    }
  }
  LaunchedEffect(status, env.prefs.dashReady) {
    if (env.prefs.dashReady && status !is DashPairStatus.Connecting && status !is DashPairStatus.ConfirmSas) {
      delay(REPAIR_IDLE_TIMEOUT_MS)
      if (nav.isCurrentNow(DashScanPair::class)) {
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

@Composable
internal fun DashConfirmCodeEntry(key: DashConfirmCode, nav: AppNav, env: AppEnv) {
  val status by env.link.dashPairing.collectAsState()
  LaunchedEffect(status) {
    when (status) {
      is DashPairStatus.Done ->
        if (nav.isCurrentNow(DashConfirmCode::class)) {
          // The scanner stopped recording and is gone by now, so resume here, whatever is tapped next.
          if (key.wasRecording && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) {
            env.dashcam.start()
          }
          if (nav.hasAnyRouteNow(Onboarding::class)) {
            nav.popBackTo(Onboarding::class, inclusive = false)
          } else {
            nav.replaceFrom(DashScanPair::class, DashReady)
          }
        }
      is DashPairStatus.Failed -> if (nav.isCurrentNow(DashConfirmCode::class)) nav.back()
      else -> {}
    }
  }
  DisposableEffect(Unit) {
    onDispose {
      // Never wipe Failed (the scanner shows why) or Done (DashReady reads it).
      val live = env.link.dashPairing.value
      if (!nav.isCurrentNow(DashConfirmCode::class) && !nav.isCurrentNow(DashReady::class) &&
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

@Composable
internal fun DashReadyEntry(nav: AppNav, env: AppEnv) {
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

@Composable
internal fun DashcamHomeEntry(nav: AppNav, env: AppEnv) {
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

@Composable
internal fun BlackoutEntry(nav: AppNav, env: AppEnv) {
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

@Composable
internal fun DashStatusOverlayEntry(nav: AppNav, env: AppEnv) {
  val status by env.dashcam.status.collectAsState()
  val homeEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
  val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
  DashStatusOverlayScreen(
    status,
    onMicMuted = env.dashcam::setMicMuted,
    onBack = nav::back,
    onRepair = { nav.open(DashRepair) },
    onSettings = { nav.open(Settings) },
    onOemSurvival = { nav.open(DashOemSurvival) },
    showLauncherExit = homeEnabled || isDefaultHome,
    onOpenDefaultLauncher = env.dashSetup::openDefaultLauncher,
    onOpenHomeSettings = env.dashSetup::openHomeSettings,
  )
}

@Composable
internal fun DashRepairEntry(nav: AppNav) {
  DashRepairScreen(onShowScanner = { nav.open(DashScanPair) }, onCancel = nav::back)
}
