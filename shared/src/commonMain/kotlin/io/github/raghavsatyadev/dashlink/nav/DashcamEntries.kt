package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.DashPairStatus
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.dashcam.BlackoutRoute
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashcamHomeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashConfirmCodeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashHomeModeScreen
import io.github.raghavsatyadev.dashlink.ui.dashcam.DashNetworksScreen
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
      onNext = { nav.open(DashNetworks) },
      onBack = nav::back,
      deviceSecure = env.dashSetup.deviceSecure,
    )
  }
  entry<DashNetworks> {
    var chosen by rememberSaveable { mutableStateOf(SampleData.networks.take(1)) }
    DashNetworksScreen(
      networks = SampleData.networks,
      chosen = chosen.toSet(),
      onToggle = { name -> chosen = if (name in chosen) chosen - name else chosen + name },
      onNext = { nav.open(DashScanPair) },
      onBack = nav::back,
    )
  }
  entry<DashScanPair> {
    val status by env.link.dashPairing.collectAsState()
    val dashStatus by env.dashcam.status.collectAsState()
    LaunchedEffect(Unit) {
      // The scanner needs the camera; Blackout restarts recording when the owner comes back.
      env.dashcam.stop()
      if (env.link.dashPairing.value !is DashPairStatus.Connecting) env.link.resetDashPairing()
      env.requestLinkPermissions()
    }
    LaunchedEffect(status) {
      val s = status
      if (s is DashPairStatus.ConfirmSas && nav.current is DashScanPair) nav.open(DashConfirmCode(s.sas))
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
    )
  }
  entry<DashConfirmCode> { key ->
    val status by env.link.dashPairing.collectAsState()
    LaunchedEffect(status) {
      when (status) {
        is DashPairStatus.Done ->
          if (nav.current is DashConfirmCode) {
            if (nav.backStack.any { it is Onboarding }) {
              while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
            } else {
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
        if (next !is DashConfirmCode && next !is DashReady) env.link.resetDashPairing()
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
    DashcamHomeScreen(
      status = status,
      pairedCompanionCount = peers.count { it.kind == PeerKind.Client },
      theme = theme,
      onTheme = env.prefs::setTheme,
      onStartDriving = {
        env.prefs.setDashReady(true)
        if (!status.state.recording && env.dashSetup.permissions.value[DashPermission.CAMERA] == true) {
          env.dashcam.start()
        }
        nav.open(Blackout)
      },
      onPair = { nav.open(DashScanPair) },
      onOpenStatus = { nav.open(DashStatusOverlay) },
      onSettings = { nav.open(Settings) },
    )
  }
  entry<Blackout> {
    val status by env.dashcam.status.collectAsState()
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
    )
  }
  entry<DashStatusOverlay> {
    val status by env.dashcam.status.collectAsState()
    DashStatusOverlayScreen(
      status,
      onMicMuted = env.dashcam::setMicMuted,
      onBack = nav::back,
      onRepair = { nav.open(DashRepair) },
      onSettings = { nav.open(Settings) },
    )
  }
  entry<DashRepair> { DashRepairScreen(onShowScanner = { nav.open(DashScanPair) }, onCancel = nav::back) }
}
