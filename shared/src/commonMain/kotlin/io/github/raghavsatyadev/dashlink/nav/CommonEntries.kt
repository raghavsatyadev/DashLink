package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.appkit.diagnostics.ui.DiagnosticsSettingsSection
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashcamLoopPreset
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.recording.VideoProfile
import io.github.raghavsatyadev.dashlink.ui.onboarding.DashLinkOnboardingActions
import io.github.raghavsatyadev.dashlink.ui.onboarding.DashLinkOnboardingFlow
import io.github.raghavsatyadev.dashlink.ui.onboarding.DashLinkOnboardingScreen
import io.github.raghavsatyadev.dashlink.ui.onboarding.DashLinkOnboardingState
import io.github.raghavsatyadev.dashlink.ui.role.RoleSelectScreen
import io.github.raghavsatyadev.dashlink.ui.settings.AboutScreen
import io.github.raghavsatyadev.dashlink.ui.settings.DiagnosticsScreen
import io.github.raghavsatyadev.dashlink.ui.settings.SettingsActions
import io.github.raghavsatyadev.dashlink.ui.settings.SettingsScreen
import io.github.raghavsatyadev.dashlink.ui.settings.SettingsState
import io.github.raghavsatyadev.dashlink.update.ApkPushState
import kotlinx.coroutines.launch

/** Role choice, Settings, Diagnostics and About: shared by both roles and both platforms. */
fun EntryProviderScope<NavKey>.commonEntries(nav: AppNav, env: AppEnv) {
  entry<Onboarding> {
    val scope = rememberCoroutineScope()
    val theme by env.prefs.theme.collectAsState()
    val role by env.prefs.role.collectAsState()
    val preset by env.prefs.dashcamLoopPreset.collectAsState()
    val permissions by env.dashSetup.permissions.collectAsState()
    val batteryUnrestricted by env.dashSetup.batteryUnrestricted.collectAsState()
    val homeLauncherEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
    val peers by env.link.peers.collectAsState()
    val dashPairing by env.link.dashPairing.collectAsState()
    val clientPairing by env.link.clientPairing.collectAsState()
    val sampleActive by env.sample.active.collectAsState()
    LaunchedEffect(Unit) { env.dashSetup.refresh() }
    val onboardingState =
      DashLinkOnboardingState(
        platform = env.platform,
        theme = theme,
        initialRole = role,
        initialPreset = preset,
        deviceVendor = env.deviceVendor.ifBlank { "Android" },
        permissions = permissions,
        batteryUnrestricted = batteryUnrestricted,
        homeLauncherEnabled = homeLauncherEnabled,
        isDefaultHome = isDefaultHome,
        hasPairedDashcam = peers.any { it.kind == PeerKind.Dashcam },
        hasPairedClient = peers.any { it.kind == PeerKind.Client },
        dashPairStatus = dashPairing,
        clientPairStatus = clientPairing,
        sampleActive = sampleActive,
      )
    DashLinkOnboardingScreen(
      state = onboardingState,
      // Scoped to this entry: survives the pairing screens, cleared when onboarding is left.
      flow = viewModel { DashLinkOnboardingFlow(onboardingState) },
      actions =
        DashLinkOnboardingActions(
          onTheme = env.prefs::setTheme,
          onRequestPermissions = env.dashSetup::requestPermissions,
          onRequestPermission = env.dashSetup::requestPermission,
          onRequestBatteryUnrestricted = env.dashSetup::requestBatteryUnrestricted,
          onToggleHomeMode = env.dashSetup::setHomeLauncherEnabled,
          onOpenDashScanner = {
            env.prefs.setRole(AppRole.Dashcam)
            nav.open(DashScanPair)
          },
          onRequestLinkPermissions = env.requestLinkPermissions,
          onOpenPairQr = {
            env.prefs.setRole(AppRole.Companion)
            nav.open(ShowPairQr)
          },
          onStartSample = { scope.launch { env.sample.start() } },
          onComplete = { chosenRole, chosenPreset ->
            env.prefs.setRole(chosenRole)
            env.prefs.setDashcamLoopPreset(chosenPreset)
            env.prefs.setOnboardingCompleted(true)
            if (chosenRole == AppRole.Dashcam && env.platform.canBeDashcam) {
              env.dashcam.updateConfig { cfg ->
                cfg.copy(
                  profile =
                    if (chosenPreset == DashcamLoopPreset.LongRange) VideoProfile.HD
                    else VideoProfile.FHD,
                  impactEnabled = true,
                )
              }
              // "You start it" presets must not auto-boot into Blackout.
              env.prefs.setDashReady(chosenPreset.autoBlackout)
              nav.resetTo(DashcamHome)
            } else {
              nav.resetTo(Home)
            }
          },
          onSkip = { chosenRole ->
            env.prefs.setRole(chosenRole)
            env.prefs.setOnboardingCompleted(true)
            nav.resetTo(
              if (chosenRole == AppRole.Dashcam && env.platform.canBeDashcam) DashcamHome else Home
            )
          },
        ),
    )
  }
  entry<RoleSelect> {
    val scope = rememberCoroutineScope()
    RoleSelectScreen(
      onPick = { role ->
        env.prefs.setRole(role)
        nav.open(if (role == AppRole.Dashcam) DashPermissions else CompanionWelcome)
      },
      onTrySample = {
        env.prefs.setRole(AppRole.Companion)
        scope.launch {
          env.sample.start()
          nav.resetTo(Home)
        }
      },
    )
  }
  entry<Settings> {
    val scope = rememberCoroutineScope()
    val theme by env.prefs.theme.collectAsState()
    val role by env.prefs.role.collectAsState()
    val sampleActive by env.sample.active.collectAsState()
    val aaPreviewWhileDriving by env.prefs.aaPreviewWhileDriving.collectAsState()
    val syncConfig by env.sync.config.collectAsState()
    val syncState by env.sync.state.collectAsState()
    val peers by env.link.peers.collectAsState()
    val activeId by env.link.activeDashcamId.collectAsState()
    val dashcams = peers.filter { it.kind == PeerKind.Dashcam }
    val targetPeer = (if (activeId != null) dashcams.firstOrNull { it.id == activeId } else null) ?: dashcams.firstOrNull()
    val targetState = targetPeer?.let { env.link.linkState(it.id).collectAsState().value }
    val targetOnline = targetPeer != null && (targetState as? LinkState.Connected)?.peerId == targetPeer.id
    val apkPushState = env.apkPush?.state?.collectAsState()?.value ?: ApkPushState()
    val homeLauncherEnabled by env.dashSetup.homeLauncherEnabled.collectAsState()
    val isDefaultHome by env.dashSetup.isDefaultHome.collectAsState()
    LaunchedEffect(Unit) { env.dashSetup.refresh() }
    SettingsScreen(
      SettingsState(
        platform = env.platform,
        role = role,
        theme = theme,
        sampleMode = sampleActive,
        aaPreviewWhileDriving = aaPreviewWhileDriving,
        syncConfig = syncConfig,
        syncState = syncState,
        canPushApkUpdate = env.apkPush != null && targetPeer != null,
        apkPushTargetName = targetPeer?.name,
        apkPushTargetOnline = targetOnline,
        apkPushState = apkPushState,
        homeLauncherEnabled = homeLauncherEnabled,
        isDefaultHome = isDefaultHome,
      ),
      SettingsActions(
        onBack = nav::back,
        onRole = { r ->
          if (r != role) {
            env.prefs.setRole(r)
            when {
              r == AppRole.Dashcam && env.prefs.dashReady -> nav.resetTo(DashcamHome)
              r == AppRole.Dashcam -> {
                env.prefs.resetOnboarding()
                nav.resetTo(Onboarding)
              }
              else -> nav.resetTo(Home)
            }
          }
        },
        onTheme = env.prefs::setTheme,
        onSampleMode = { on -> scope.launch { if (on) env.sample.start() else env.sample.exit() } },
        onAaPreviewWhileDriving = env.prefs::setAaPreviewWhileDriving,
        onSaveSync = env.sync::saveConfig,
        onClearSyncCredential = env.sync::clearCredential,
        onSyncNow = env.sync::syncNow,
        onPushApkUpdate = { targetPeer?.let { env.apkPush?.pickAndPush(it.id) } },
        onReplayOnboarding = {
          env.prefs.resetOnboarding()
          nav.resetTo(Onboarding)
        },
        onDiagnostics = { nav.open(Diagnostics) },
        onAbout = { nav.open(About) },
        onToggleHomeLauncher = env.dashSetup::setHomeLauncherEnabled,
        onOpenDefaultLauncher = env.dashSetup::openDefaultLauncher,
        onOpenHomeSettings = env.dashSetup::openHomeSettings,
      ),
    )
  }
  entry<Diagnostics> { DiagnosticsScreen(onBack = nav::back) { DiagnosticsSettingsSection() } }
  entry<About> {
    val role by env.prefs.role.collectAsState()
    val isClient = !env.platform.canBeDashcam || role != AppRole.Dashcam
    val peers by env.link.peers.collectAsState()
    val activeId by env.link.activeDashcamId.collectAsState()
    val dashcams = peers.filter { it.kind == PeerKind.Dashcam }
    val targetPeer = (if (activeId != null) dashcams.firstOrNull { it.id == activeId } else null) ?: dashcams.firstOrNull()
    val targetState = targetPeer?.let { env.link.linkState(it.id).collectAsState().value }
    val targetOnline = targetPeer != null && (targetState as? LinkState.Connected)?.peerId == targetPeer.id
    val push = env.apkPush?.takeIf { isClient && targetPeer != null }
    val pushState = push?.state?.collectAsState()?.value ?: ApkPushState()
    AboutScreen(
      versionName = env.versionName,
      onCheckForUpdates = env.checkForUpdates,
      onBack = nav::back,
      onPushDashcamApk = push?.let { controller -> targetPeer?.let { peer -> { controller.pickAndPush(peer.id) } } },
      apkPushState = pushState,
      apkPushTargetName = targetPeer?.name,
      apkPushTargetOnline = targetOnline,
    )
  }
}
