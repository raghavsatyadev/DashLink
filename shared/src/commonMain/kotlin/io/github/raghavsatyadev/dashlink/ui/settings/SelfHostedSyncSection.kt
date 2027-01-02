package io.github.raghavsatyadev.dashlink.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.appkit.energy.EnergyRow
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.appkit.energy.EnergySegmentedRow
import io.github.raghavsatyadev.appkit.energy.EnergySwitch
import io.github.raghavsatyadev.appkit.energy.EnergyTextField
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.sync.SyncConfig
import io.github.raghavsatyadev.dashlink.sync.SyncProvider
import io.github.raghavsatyadev.dashlink.sync.SyncState
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.SectionHeader

/**
 * Stateless "Self-Hosted Sync (Immich / WebDAV)" section rendered in Client `SettingsScreen`.
 * API keys and tokens are passed write-only into `SecretStore` and never echoed back.
 */
@Composable
fun SelfHostedSyncSection(
  config: SyncConfig,
  state: SyncState,
  onSave: (provider: SyncProvider, url: String, username: String, wifiAndChargingOnly: Boolean, secret: String?) -> Unit,
  onClearCredential: () -> Unit,
  onSyncNow: () -> Unit,
) {
  var provider by remember(config.provider) { mutableStateOf(config.provider) }
  var serverUrl by remember(config.serverUrl) { mutableStateOf(config.serverUrl) }
  var username by remember(config.username) { mutableStateOf(config.username) }
  var wifiOnly by remember(config.wifiAndChargingOnly) { mutableStateOf(config.wifiAndChargingOnly) }
  var secretDraft by remember { mutableStateOf("") }
  LaunchedEffect(state.message) {
    if (state.message == "Sync credentials verified and saved") secretDraft = ""
  }

  SectionHeader("Self-Hosted Sync (Immich / WebDAV)")
  Text(
    "Optional backup of verified offloaded clips and their GPS/speed files to your own server. WebDAV uploads .mp4, .srt, and .jsonl files; Immich uploads .mp4 with GPS/speed metadata. No account or cloud required.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  val providers = SyncProvider.entries
  EnergySegmentedRow(
    options = providers.map { it.label },
    selectedIndex = providers.indexOf(provider).coerceAtLeast(0),
    onSelect = { idx ->
      val p = providers[idx]
      provider = p
      if (p == SyncProvider.OFF) {
        onSave(SyncProvider.OFF, serverUrl, username, wifiOnly, null)
      }
    },
    modifier = Modifier.fillMaxWidth(),
  )
  if (provider != SyncProvider.OFF) {
    GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EnergyTextField(
          value = serverUrl,
          onValueChange = { serverUrl = it },
          label = if (provider == SyncProvider.IMMICH) "Immich server URL" else "WebDAV base URL",
          placeholder = if (provider == SyncProvider.IMMICH) "https://photos.home.arpa" else "https://nas.home.arpa/dav/dashlink",
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        if (provider == SyncProvider.WEBDAV) {
          EnergyTextField(
            value = username,
            onValueChange = { username = it },
            label = "Username (optional; blank = Bearer token)",
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        }
        EnergyTextField(
          value = secretDraft,
          onValueChange = { secretDraft = it },
          label =
            when {
              provider == SyncProvider.IMMICH -> "Immich API key"
              username.isNotBlank() -> "WebDAV password"
              else -> "Bearer token"
            },
          placeholder = if (config.hasCredential) "Saved in secure keystore (enter to replace)" else "Stored in secure keystore only",
          visualTransformation = PasswordVisualTransformation(),
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
          trailingIcon = {
            if (config.hasCredential && secretDraft.isEmpty()) {
              EnergyGhostButton(onClick = onClearCredential) { Text("Clear") }
            }
          },
        )
        EnergyRow(
          title = "Wi-Fi and charging only",
          subtitle = "Wait for home Wi-Fi and power before uploading clips and GPS/speed files",
          trailing = { EnergySwitch(checked = wifiOnly, onCheckedChange = null) },
          modifier =
            Modifier.toggleable(
              value = wifiOnly,
              role = Role.Switch,
              onValueChange = { wifiOnly = it },
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          EnergyButton(
            onClick = {
              onSave(provider, serverUrl, username, wifiOnly, secretDraft.takeIf { it.isNotBlank() })
            },
            enabled = !state.running && !state.verifying,
            modifier = Modifier.weight(1f),
          ) {
            Text(if (state.verifying) "Verifying…" else "Save sync")
          }
          EnergySecondaryButton(
            onClick = onSyncNow,
            enabled = !state.running && !state.verifying && config.provider != SyncProvider.OFF,
            modifier = Modifier.weight(1f),
          ) {
            Text(if (state.running) "Syncing…" else "Sync now")
          }
        }
        state.error?.let { err ->
          Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        state.message?.let { msg ->
          Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
  }
}

@Preview
@Composable
private fun SyncOffLightPreview() =
  DashPreview(dark = false) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SelfHostedSyncSection(SyncConfig(), SyncState(), { _, _, _, _, _ -> }, {}, {})
    }
  }

@Preview
@Composable
private fun SyncImmichDarkPreview() =
  DashPreview(dark = true) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SelfHostedSyncSection(
        SyncConfig(SyncProvider.IMMICH, "https://photos.home.arpa", "", true, hasCredential = true),
        SyncState(uploadedCount = 14, message = "All 14 verified clips and GPS/speed files are synced"),
        { _, _, _, _, _ -> },
        {},
        {},
      )
    }
  }

@Preview
@Composable
private fun SyncWebDavLightPreview() =
  DashPreview(dark = false) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SelfHostedSyncSection(
        SyncConfig(SyncProvider.WEBDAV, "https://nas.local/dav/dashcam", "raghav", true, hasCredential = true),
        SyncState(running = true, pendingCount = 3, message = "Syncing 3 clips…"),
        { _, _, _, _, _ -> },
        {},
        {},
      )
    }
  }
