package io.github.raghavsatyadev.dashlink.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyDivider
import io.github.raghavsatyadev.appkit.energy.EnergyRow
import io.github.raghavsatyadev.appkit.energy.EnergySegmentedRow
import io.github.raghavsatyadev.appkit.energy.EnergySwitch
import io.github.raghavsatyadev.appkit.energy.EnergyThemeSwitchRow
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.dashlink.AppPlatform
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.sync.SyncConfig
import io.github.raghavsatyadev.dashlink.sync.SyncProvider
import io.github.raghavsatyadev.dashlink.sync.SyncState
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.SectionHeader
import io.github.raghavsatyadev.dashlink.update.ApkPushState

/** Everything the Settings screen shows; the route builds it from `AppPrefs`, `SyncController` and `ApkPushController`. */
data class SettingsState(
  val platform: AppPlatform,
  val role: AppRole?,
  val theme: AppThemeMode,
  val sampleMode: Boolean,
  val aaPreviewWhileDriving: Boolean = true,
  val syncConfig: SyncConfig = SyncConfig(),
  val syncState: SyncState = SyncState(),
  val canPushApkUpdate: Boolean = false,
  val apkPushTargetName: String? = null,
  val apkPushTargetOnline: Boolean = false,
  val apkPushState: ApkPushState = ApkPushState(),
  val homeLauncherEnabled: Boolean = false,
  val isDefaultHome: Boolean = false,
)

class SettingsActions(
  val onBack: () -> Unit = {},
  val onRole: (AppRole) -> Unit = {},
  val onTheme: (AppThemeMode) -> Unit = {},
  val onSampleMode: (Boolean) -> Unit = {},
  val onAaPreviewWhileDriving: (Boolean) -> Unit = {},
  val onSaveSync: (SyncProvider, String, String, Boolean, String?) -> Unit = { _, _, _, _, _ -> },
  val onClearSyncCredential: () -> Unit = {},
  val onSyncNow: () -> Unit = {},
  val onPushApkUpdate: () -> Unit = {},
  val onReplayOnboarding: () -> Unit = {},
  val onOemSurvival: (() -> Unit)? = null,
  val onDiagnostics: () -> Unit = {},
  val onAbout: () -> Unit = {},
  val onToggleHomeLauncher: (Boolean) -> Unit = {},
  val onOpenDefaultLauncher: () -> Unit = {},
  val onOpenHomeSettings: () -> Unit = {},
)

@Composable
fun SettingsScreen(state: SettingsState, actions: SettingsActions) {
  val isClientMode = !state.platform.canBeDashcam || state.role != AppRole.Dashcam
  DashScaffold(title = "Settings", onBack = actions.onBack) {
    if (state.platform.canBeDashcam) {
      SectionHeader("This phone is a")
      val roles = AppRole.entries
      EnergySegmentedRow(
        options = roles.map { it.label },
        selectedIndex = roles.indexOf(state.role).coerceAtLeast(0),
        onSelect = { actions.onRole(roles[it]) },
        modifier = Modifier.fillMaxWidth(),
      )
      Text(
        "Switching restarts setup for the new role. Recordings already on this phone stay put.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      SectionHeader("Android Auto")
      GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        EnergyRow(
          title = "Show live preview while driving on Android Auto",
          subtitle = "Turn off to show a dark status-only HUD while moving",
          trailing = {
            EnergySwitch(checked = state.aaPreviewWhileDriving, onCheckedChange = null)
          },
          modifier =
            Modifier.toggleable(
              value = state.aaPreviewWhileDriving,
              role = Role.Switch,
              onValueChange = actions.onAaPreviewWhileDriving,
            ),
        )
      }
    }
    if (state.platform.canBeDashcam &&
      (state.role == AppRole.Dashcam || state.homeLauncherEnabled || state.isDefaultHome)
    ) {
      SectionHeader("Home launcher")
      GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Column {
          EnergyRow(
            title = "Use DashLink as home screen",
            subtitle =
              when {
                state.isDefaultHome -> "Currently active as default home app"
                state.homeLauncherEnabled -> "Enabled — pick DashLink in Android's default home list"
                else -> "Opens DashLink automatically after a restart"
              },
            trailing = {
              EnergySwitch(checked = state.homeLauncherEnabled, onCheckedChange = null)
            },
            modifier =
              Modifier.toggleable(
                value = state.homeLauncherEnabled,
                role = Role.Switch,
                onValueChange = actions.onToggleHomeLauncher,
              ),
          )
          EnergyDivider(Modifier.padding(horizontal = 16.dp))
          EnergyRow(
            title = "Open phone home screen",
            subtitle =
              if (state.isDefaultHome) "Exit Dashcam home mode and return to your normal launcher"
              else "Go to your phone's home screen",
            onClick = actions.onOpenDefaultLauncher,
          )
          EnergyDivider(Modifier.padding(horizontal = 16.dp))
          EnergyRow(
            title = "Change default home app",
            subtitle = "Open Android's default home app picker",
            onClick = actions.onOpenHomeSettings,
          )
          if (state.role == AppRole.Dashcam && actions.onOemSurvival != null) {
            EnergyDivider(Modifier.padding(horizontal = 16.dp))
            EnergyRow(
              title = "Background & OEM survival",
              subtitle = "Battery optimization and autostart checklist for this phone",
              onClick = actions.onOemSurvival,
            )
          }
        }
      }
    }
    if (isClientMode) {
      SelfHostedSyncSection(
        config = state.syncConfig,
        state = state.syncState,
        onSave = actions.onSaveSync,
        onClearCredential = actions.onClearSyncCredential,
        onSyncNow = actions.onSyncNow,
      )
      if (state.canPushApkUpdate) {
        val targetName = state.apkPushTargetName ?: "Dashcam"
        val pushEnabled = !state.apkPushState.busy && state.apkPushTargetOnline
        SectionHeader("Dashcam updates")
        GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
          EnergyRow(
            title = "Send update to $targetName",
            subtitle =
              state.apkPushState.message
                ?: if (state.apkPushTargetOnline) {
                  "Send a signed DashLink APK over Wi-Fi for silent installation on $targetName"
                } else {
                  "Connect to $targetName to send an update"
                },
            onClick = if (pushEnabled) actions.onPushApkUpdate else null,
          )
        }
      }
    }
    SectionHeader("Look")
    GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
      EnergyThemeSwitchRow(
        mode = state.theme,
        onModeChange = actions.onTheme,
        title = "Theme",
        lightLabel = "Light",
        darkLabel = "Dark",
      )
    }
    if (isClientMode) {
      SectionHeader("Try it")
      GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        EnergyRow(
          title = "Sample mode",
          subtitle = "Fake dashcams and clips, so you can look around without a second phone",
          trailing = { EnergySwitch(checked = state.sampleMode, onCheckedChange = null) },
          modifier =
            Modifier.toggleable(
              value = state.sampleMode,
              role = Role.Switch,
              onValueChange = actions.onSampleMode,
            ),
        )
      }
    }
    SectionHeader("Support & Diagnostics")
    GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
      Column {
        EnergyRow(
          title = "Re-run Setup Guide",
          subtitle = "Switch role, review permissions, or re-pair your dashcam",
          onClick = actions.onReplayOnboarding,
        )
        EnergyDivider(Modifier.padding(horizontal = 16.dp))
        EnergyRow(
          title = "Diagnostics & Logs",
          subtitle = "Local crash logs, consent prompt, and bug reports",
          onClick = actions.onDiagnostics,
        )
        EnergyDivider(Modifier.padding(horizontal = 16.dp))
        EnergyRow(
          title = "About",
          subtitle = "Version, privacy policy, updates",
          onClick = actions.onAbout,
        )
      }
    }
  }
}

@Preview
@Composable
private fun SettingsAndroidLightPreview() =
  DashPreview(dark = false) {
    SettingsScreen(SettingsState(AppPlatform.Android, AppRole.Dashcam, AppThemeMode.LIGHT, false, homeLauncherEnabled = true),
      SettingsActions(),
    )
  }

@Preview
@Composable
private fun SettingsClientDarkPreview() =
  DashPreview(dark = true) {
    SettingsScreen(
      SettingsState(
        platform = AppPlatform.Desktop,
        role = AppRole.Companion,
        theme = AppThemeMode.DARK,
        sampleMode = true,
        syncConfig = SyncConfig(SyncProvider.IMMICH, "https://photos.home.arpa", hasCredential = true),
        canPushApkUpdate = true,
      ),
      SettingsActions(),
    )
  }
