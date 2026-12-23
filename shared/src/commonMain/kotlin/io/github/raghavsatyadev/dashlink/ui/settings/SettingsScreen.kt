package io.github.raghavsatyadev.dashlink.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.appkit.theme.ui.ExpressiveThemeSwitchRow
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
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        AppRole.entries.forEachIndexed { i, r ->
          SegmentedButton(
            selected = state.role == r,
            onClick = { actions.onRole(r) },
            shape = SegmentedButtonDefaults.itemShape(i, AppRole.entries.size),
          ) {
            Text(r.label)
          }
        }
      }
      Text(
        "Switching restarts setup for the new role. Recordings already on this phone stay put.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      SectionHeader("Android Auto")
      ListItem(
        headlineContent = { Text("Show live preview while driving on Android Auto") },
        supportingContent = { Text("Turn off to show a dark status-only HUD while moving") },
        trailingContent = {
          Switch(checked = state.aaPreviewWhileDriving, onCheckedChange = actions.onAaPreviewWhileDriving)
        },
      )
    }
    if (state.platform.canBeDashcam &&
      (state.role == AppRole.Dashcam || state.homeLauncherEnabled || state.isDefaultHome)
    ) {
      SectionHeader("Home launcher")
      ListItem(
        headlineContent = { Text("Use DashLink as home screen") },
        supportingContent = {
          Text(
            when {
              state.isDefaultHome -> "Currently active as default home app"
              state.homeLauncherEnabled -> "Enabled — pick DashLink in Android's default home list"
              else -> "Opens DashLink automatically after a restart"
            }
          )
        },
        trailingContent = {
          Switch(checked = state.homeLauncherEnabled, onCheckedChange = null)
        },
        modifier =
          Modifier.toggleable(
            value = state.homeLauncherEnabled,
            role = Role.Switch,
            onValueChange = actions.onToggleHomeLauncher,
          ),
      )
      ListItem(
        headlineContent = { Text("Open phone home screen") },
        supportingContent = {
          Text(
            if (state.isDefaultHome) "Exit Dashcam home mode and return to your normal launcher"
            else "Go to your phone's home screen"
          )
        },
        modifier = Modifier.clickable(onClick = actions.onOpenDefaultLauncher),
      )
      ListItem(
        headlineContent = { Text("Change default home app") },
        supportingContent = { Text("Open Android's default home app picker") },
        modifier = Modifier.clickable(onClick = actions.onOpenHomeSettings),
      )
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
        ListItem(
          headlineContent = { Text("Send update to $targetName") },
          supportingContent = {
            Text(
              state.apkPushState.message
                ?: if (state.apkPushTargetOnline) {
                  "Send a signed DashLink APK over Wi-Fi for silent installation on $targetName"
                } else {
                  "Connect to $targetName to send an update"
                }
            )
          },
          modifier = Modifier.clickable(enabled = pushEnabled, onClick = actions.onPushApkUpdate),
        )
      }
    }
    SectionHeader("Look")
    ExpressiveThemeSwitchRow(mode = state.theme, onModeChange = actions.onTheme)
    SectionHeader("Try it")
    ListItem(
      headlineContent = { Text("Sample mode") },
      supportingContent = { Text("Fake dashcams and clips, so you can look around without a second phone") },
      trailingContent = { Switch(checked = state.sampleMode, onCheckedChange = actions.onSampleMode) },
    )
    SectionHeader("Support & Diagnostics")
    ListItem(
      headlineContent = { Text("Re-run Setup Guide") },
      supportingContent = { Text("Switch role, review permissions, or re-pair your dashcam") },
      modifier = Modifier.clickable(onClick = actions.onReplayOnboarding),
    )
    ListItem(
      headlineContent = { Text("Diagnostics & Logs") },
      supportingContent = { Text("Local crash logs, consent prompt, and bug reports") },
      modifier = Modifier.clickable(onClick = actions.onDiagnostics),
    )
    ListItem(
      headlineContent = { Text("About") },
      supportingContent = { Text("Version, privacy policy, updates") },
      modifier = Modifier.clickable(onClick = actions.onAbout),
    )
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
