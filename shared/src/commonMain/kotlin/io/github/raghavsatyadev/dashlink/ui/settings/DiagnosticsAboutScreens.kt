package io.github.raghavsatyadev.dashlink.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.components.AboutSection
import io.github.raghavsatyadev.appkit.components.EcosystemApps
import io.github.raghavsatyadev.appkit.components.RelatedAppsSection
import io.github.raghavsatyadev.appkit.components.privacyPolicyUrl
import io.github.raghavsatyadev.appkit.energy.EnergyRow
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.update.ApkPushState

/**
 * Diagnostics shell. [section] is AppKit's `DiagnosticsSettingsSection` in the app and a stand-in in
 * previews, so this stays stateless.
 */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit, section: @Composable () -> Unit) {
  DashScaffold(title = "Diagnostics", onBack = onBack) {
    HeroText("Stays on this device", "Logs never leave this device unless you send a report yourself.")
    section()
  }
}

@Composable
private fun DiagnosticsStandIn() = InfoCard("Local crash & diagnostic logs", "Off. Turn on to keep redacted logs for bug reports.")

@Preview
@Composable
private fun DiagnosticsLightPreview() = DashPreview(dark = false) { DiagnosticsScreen({}) { DiagnosticsStandIn() } }

@Preview
@Composable
private fun DiagnosticsDarkPreview() = DashPreview(dark = true) { DiagnosticsScreen({}) { DiagnosticsStandIn() } }

const val DASHLINK_PRODUCT = "dashlink"

@Composable
fun AboutScreen(
  versionName: String,
  onCheckForUpdates: (() -> Unit)?,
  onBack: () -> Unit,
  onPushDashcamApk: (() -> Unit)? = null,
  apkPushState: ApkPushState = ApkPushState(),
  apkPushTargetName: String? = null,
  apkPushTargetOnline: Boolean = true,
) {
  DashScaffold(title = "About", onBack = onBack) {
    HeroText("DashLink", "Turns a spare phone into a dashcam you manage from your phone, your PC or the car screen.")
    AboutSection(privacyPolicyUrl(DASHLINK_PRODUCT), versionName = versionName, onCheckForUpdates = onCheckForUpdates)
    if (onPushDashcamApk != null) {
      val targetName = apkPushTargetName ?: "Dashcam"
      GlassPanel(shape = RoundedCornerShape(22.dp)) {
        EnergyRow(
          title = "Send update to $targetName",
          subtitle =
            apkPushState.message
              ?: if (apkPushTargetOnline) "Send a local DashLink APK over Wi-Fi to update $targetName"
              else "Connect to $targetName to send an update",
          onClick = if (!apkPushState.busy && apkPushTargetOnline) onPushDashcamApk else null,
        )
      }
    }
    Text(
      "Recordings stay on your devices. No account, no cloud.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
    RelatedAppsSection(
      apps =
        listOfNotNull(
          EcosystemApps.PhoneBackup,
          EcosystemApps.DeskDeck,
          EcosystemApps.ReleaseDeck.takeIf { onCheckForUpdates != null },
        ),
    )
  }
}

@Preview
@Composable
private fun AboutLightPreview() = DashPreview(dark = false) { AboutScreen("0.1.6", {}, {}, onPushDashcamApk = {}) }

@Preview
@Composable
private fun AboutDarkPreview() = DashPreview(dark = true) { AboutScreen("0.1.6", null, {}) }
