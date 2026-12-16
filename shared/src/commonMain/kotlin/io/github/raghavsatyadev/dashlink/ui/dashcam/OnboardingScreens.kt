package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.recording.DashPermission
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.StepProgress

/** Dashcam setup is 5 steps after picking the role: permissions, survival, HOME mode, networks, pairing. */
const val DASH_SETUP_STEPS = 5

@Composable
fun DashWelcomeScreen(onNext: () -> Unit, onBack: (() -> Unit)?, onSettings: (() -> Unit)? = null) {
  DashScaffold(
    title = "Set up the dashcam",
    onBack = onBack,
    actions = {
      if (onSettings != null) {
        IconButton(onClick = onSettings) { Icon(DashIcons.Settings, contentDescription = "Settings") }
      }
    },
    bottomBar = { ActionBar("Start setup", onNext) },
  ) {
    HeroText(
      "Turn this phone into a dashcam",
      "Mount it once, pair it once. After that it starts recording by itself every time the car powers on.",
    )
    InfoCard("Crash-safe recording", "Clips are written so a power cut never loses more than a second.", icon = DashIcons.Videocam)
    InfoCard("Private by design", "Video stays on this phone until a paired Companion downloads it.", icon = DashIcons.Shield)
  }
}

@Preview
@Composable
private fun DashWelcomeLightPreview() = DashPreview(dark = false) { DashWelcomeScreen({}, {}) }

@Preview
@Composable
private fun DashWelcomeDarkPreview() = DashPreview(dark = true) { DashWelcomeScreen({}, {}) }

/** One runtime permission row: what it is, why DashLink needs it, granted or not. */
data class PermissionRow(val title: String, val why: String, val granted: Boolean, val required: Boolean = false)

/** Rows for the setup screen from the platform's live grant state. */
fun permissionRows(granted: Map<DashPermission, Boolean>): List<PermissionRow> =
  DashPermission.entries.map { PermissionRow(it.title, it.why, granted[it] == true, it.required) }

val dashPermissionRows =
  permissionRows(
    mapOf(DashPermission.CAMERA to true, DashPermission.NOTIFICATIONS to true, DashPermission.MICROPHONE to false)
  )

@Composable
fun DashPermissionsScreen(rows: List<PermissionRow>, onGrant: () -> Unit, onNext: () -> Unit, onBack: () -> Unit) {
  val allGranted = rows.all { it.granted }
  val requiredMissing = rows.any { it.required && !it.granted }
  DashScaffold(
    title = "Permissions",
    onBack = onBack,
    bottomBar = {
      if (allGranted) {
        ActionBar("Continue", onNext)
      } else {
        ActionBar(
          primary = "Grant all",
          onPrimary = onGrant,
          secondary = if (requiredMissing) "Skip for now" else "Continue",
          onSecondary = onNext,
        )
      }
    },
  ) {
    StepProgress(1, DASH_SETUP_STEPS)
    rows.forEach { row ->
      ListItem(
        modifier = Modifier.clickable(enabled = !row.granted, onClick = onGrant),
        headlineContent = { Text(if (row.required) "${row.title} (required)" else row.title) },
        supportingContent = { Text(row.why) },
        trailingContent = { Checkbox(checked = row.granted, onCheckedChange = null) },
      )
    }
    if (requiredMissing) {
      InfoCard("Camera is needed to record", "Tap Grant all. If Android stops asking, allow it in app settings.")
    }
  }
}

@Preview
@Composable
private fun DashPermissionsLightPreview() =
  DashPreview(dark = false) { DashPermissionsScreen(dashPermissionRows, {}, {}, {}) }

@Preview
@Composable
private fun DashPermissionsDarkPreview() =
  DashPreview(dark = true) {
    DashPermissionsScreen(permissionRows(DashPermission.entries.associateWith { true }), {}, {}, {})
  }

@Composable
fun DashHomeModeScreen(
  enabled: Boolean,
  onToggle: (Boolean) -> Unit,
  onNext: () -> Unit,
  onBack: () -> Unit,
  deviceSecure: Boolean = false,
) {
  DashScaffold(
    title = "Dashcam HOME mode",
    onBack = onBack,
    bottomBar = { ActionBar("Continue", onNext) },
  ) {
    StepProgress(3, DASH_SETUP_STEPS)
    HeroText(
      "Start with the car",
      "Make DashLink this phone's home screen. After any reboot or power cut it opens straight into recording.",
    )
    Row(
      Modifier.fillMaxWidth().padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("Use as home screen", style = MaterialTheme.typography.titleMedium)
      Switch(checked = enabled, onCheckedChange = onToggle)
    }
    Text(
      "Recommended for a phone that only lives in the car. Turning it on opens the system picker; " +
        "pick DashLink there. You can undo it in system settings.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (deviceSecure) {
      InfoCard(
        "Screen lock is set",
        "After a reboot Android keeps storage locked until the phone is unlocked once, so recording " +
          "starts after that first unlock. Remove the lock for fully hands-free starts.",
      )
    }
  }
}

@Preview
@Composable
private fun DashHomeModeLightPreview() = DashPreview(dark = false) { DashHomeModeScreen(true, {}, {}, {}) }

@Preview
@Composable
private fun DashHomeModeDarkPreview() =
  DashPreview(dark = true) { DashHomeModeScreen(false, {}, {}, {}, deviceSecure = true) }

@Composable
fun DashNetworksScreen(
  networks: List<String>,
  chosen: Set<String>,
  onToggle: (String) -> Unit,
  onNext: () -> Unit,
  onBack: () -> Unit,
) {
  DashScaffold(
    title = "Networks",
    onBack = onBack,
    bottomBar = { ActionBar("Continue", onNext) },
  ) {
    StepProgress(4, DASH_SETUP_STEPS)
    Text(
      "Pick the Wi-Fi networks the dashcam may join. The Companion can also send them after pairing.",
      style = MaterialTheme.typography.bodyLarge,
    )
    networks.forEach { name ->
      ListItem(
        leadingContent = { Icon(DashIcons.Wifi, contentDescription = null) },
        headlineContent = { Text(name) },
        trailingContent = {
          Checkbox(
            checked = name in chosen,
            onCheckedChange = { onToggle(name) },
          )
        },
      )
    }
  }
}

@Preview
@Composable
private fun DashNetworksLightPreview() =
  DashPreview(dark = false) { DashNetworksScreen(SampleData.networks, setOf(SampleData.networks.first()), {}, {}, {}) }

@Preview
@Composable
private fun DashNetworksDarkPreview() =
  DashPreview(dark = true) { DashNetworksScreen(SampleData.networks, setOf(SampleData.networks.first()), {}, {}, {}) }
