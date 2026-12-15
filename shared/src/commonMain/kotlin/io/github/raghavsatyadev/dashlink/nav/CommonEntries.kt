package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.appkit.diagnostics.ui.DiagnosticsSettingsSection
import io.github.raghavsatyadev.dashlink.AppRole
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
    val apkPushState = env.apkPush?.state?.collectAsState()?.value ?: ApkPushState()
    SettingsScreen(
      SettingsState(
        platform = env.platform,
        role = role,
        theme = theme,
        sampleMode = sampleActive,
        aaPreviewWhileDriving = aaPreviewWhileDriving,
        syncConfig = syncConfig,
        syncState = syncState,
        canPushApkUpdate = env.apkPush != null,
        apkPushState = apkPushState,
      ),
      SettingsActions(
        onBack = nav::back,
        onRole = { r ->
          if (r != role) {
            env.prefs.setRole(r)
            when {
              r == AppRole.Dashcam && env.prefs.dashReady -> nav.resetTo(Blackout)
              r == AppRole.Dashcam -> {
                nav.resetTo(RoleSelect)
                nav.open(DashPermissions)
              }
              env.hasDashcam() -> nav.resetTo(Home)
              else -> {
                nav.resetTo(RoleSelect)
                nav.open(CompanionWelcome)
              }
            }
          }
        },
        onTheme = env.prefs::setTheme,
        onSampleMode = { on -> scope.launch { if (on) env.sample.start() else env.sample.exit() } },
        onAaPreviewWhileDriving = env.prefs::setAaPreviewWhileDriving,
        onSaveSync = env.sync::saveConfig,
        onClearSyncCredential = env.sync::clearCredential,
        onSyncNow = env.sync::syncNow,
        onPushApkUpdate = { env.apkPush?.pickAndPush() },
        onDiagnostics = { nav.open(Diagnostics) },
        onAbout = { nav.open(About) },
      ),
    )
  }
  entry<Diagnostics> { DiagnosticsScreen(onBack = nav::back) { DiagnosticsSettingsSection() } }
  entry<About> {
    val role by env.prefs.role.collectAsState()
    val isClient = !env.platform.canBeDashcam || role != AppRole.Dashcam
    val push = env.apkPush?.takeIf { isClient }
    val pushState = push?.state?.collectAsState()?.value ?: ApkPushState()
    AboutScreen(
      versionName = env.versionName,
      onCheckForUpdates = env.checkForUpdates,
      onBack = nav::back,
      onPushDashcamApk = push?.let { it::pickAndPush },
      apkPushState = pushState,
    )
  }
}
