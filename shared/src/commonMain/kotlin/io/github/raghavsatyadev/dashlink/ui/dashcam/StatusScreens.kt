package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyDivider
import io.github.raghavsatyadev.appkit.energy.EnergyRow
import io.github.raghavsatyadev.appkit.energy.EnergySwitch
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.recording.StorageStats
import io.github.raghavsatyadev.dashlink.recording.ThermalTier
import io.github.raghavsatyadev.dashlink.recording.VideoCodec
import io.github.raghavsatyadev.dashlink.recording.VideoProfile
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SectionHeader
import io.github.raghavsatyadev.dashlink.ui.common.StatusPill

/** Full status on the dashcam itself, opened from the Blackout HUD. */
@Composable
fun DashStatusOverlayScreen(
  status: RecordingStatus,
  onMicMuted: (Boolean) -> Unit,
  onBack: () -> Unit,
  onRepair: () -> Unit,
  onSettings: () -> Unit,
  onOemSurvival: (() -> Unit)? = null,
  showLauncherExit: Boolean = false,
  onOpenDefaultLauncher: () -> Unit = {},
  onOpenHomeSettings: () -> Unit = {},
) {
  DashScaffold(
    title = "Dashcam status",
    subtitle = status.storage.volumeLabel.ifBlank { null },
    onBack = onBack,
    bottomBar = { ActionBar("Back to black", onBack, "Re-pair", onRepair) },
  ) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      StatusPill(status.state.label, dot = RecRed.takeIf { status.state.recording })
      StatusPill("Thermal ${status.tier.name} · ${status.tier.label}")
      StatusPill(DashFormat.battery(status))
      StatusPill(DashFormat.temperature(status.batteryTempC))
      status.activeProfile?.let { p ->
        val size = status.videoSize.ifBlank { p.label }
        StatusPill("${status.activeCodec?.label.orEmpty()} $size".trim())
      }
    }
    if (status.message.isNotBlank()) InfoCard("Attention", status.message)
    SectionHeader("Storage")
    val st = status.storage
    Text(
      "${DashFormat.storage(st)} · loop ${DashFormat.gb(st.loopBytes)} · events ${DashFormat.gb(st.eventBytes)}" +
        " · parking ${DashFormat.gb(st.parkingBytes)}",
      style = MaterialTheme.typography.bodyLarge,
    )
    Text(
      "${st.segmentCount} clips. Oldest loop clips are replaced first; locked events are never deleted.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (st.eventsOverCap) InfoCard("Events are over their share", "Offload or unlock events from the Companion.")
    if (st.lowSpace) InfoCard("Storage is full", "Nothing left to replace. Offload events to keep recording.")
    SectionHeader("Recording")
    GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
      Column {
        EnergyRow(
          title = status.encoderName.ifBlank { "Encoder not running" },
          subtitle =
            "Camera ${status.cameraId.ifBlank { "—" }} · ${status.segmentsWritten} clips this run" +
              if (status.recoveredSegments > 0) " · ${status.recoveredSegments} recovered after a power cut" else "",
        )
        EnergyDivider(Modifier.padding(horizontal = 16.dp))
        EnergyRow(
          title = "Mute microphone",
          subtitle = "Clips keep an audio track with silence",
          trailing = { EnergySwitch(checked = status.micMuted, onCheckedChange = null) },
          modifier =
            Modifier.toggleable(
              value = status.micMuted,
              role = Role.Switch,
              onValueChange = onMicMuted,
            ),
        )
      }
    }
    SectionHeader("This phone")
    GlassPanel(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
      Column {
        EnergyRow(
          title = "Settings",
          subtitle = "Role, theme, diagnostics",
          onClick = onSettings,
        )
        if (onOemSurvival != null) {
          EnergyDivider(Modifier.padding(horizontal = 16.dp))
          EnergyRow(
            title = "Background & OEM survival",
            subtitle = "Battery optimization and autostart checklist",
            onClick = onOemSurvival,
          )
        }
        if (showLauncherExit) {
          EnergyDivider(Modifier.padding(horizontal = 16.dp))
          EnergyRow(
            title = "Open phone home screen",
            subtitle = "Switch to your normal launcher now",
            onClick = onOpenDefaultLauncher,
          )
          EnergyDivider(Modifier.padding(horizontal = 16.dp))
          EnergyRow(
            title = "Change default home app",
            subtitle = "Open Android's home app picker",
            onClick = onOpenHomeSettings,
          )
        }
      }
    }
  }
}

private val previewStatus =
  RecordingStatus(
    state = DashcamState.DRIVING,
    tier = ThermalTier.T1,
    sessionStartEpochMs = 1,
    activeProfile = VideoProfile.FHD,
    activeCodec = VideoCodec.H264,
    encoderName = "c2.qti.avc.encoder",
    cameraId = "0",
    segmentsWritten = 84,
    recoveredSegments = 1,
    batteryPercent = 87,
    batteryTempC = 42.6f,
    charging = true,
    storage =
      StorageStats("SD card", true, 64_000_000_000, 25_600_000_000, 30_100_000_000, 6_200_000_000, 0, 612),
  )

@Preview
@Composable
private fun DashStatusLightPreview() = DashPreview(dark = false) { DashStatusOverlayScreen(previewStatus, {}, {}, {}, {}, showLauncherExit = true) }

@Preview
@Composable
private fun DashStatusDarkPreview() =
  DashPreview(dark = true) {
    val hot =
      previewStatus.copy(
        state = DashcamState.PAUSED_THERMAL,
        tier = ThermalTier.T3,
        micMuted = true,
        message = "Cooling down: recording resumes below 42 °C",
        storage = previewStatus.storage.copy(eventsOverCap = true),
      )
    DashStatusOverlayScreen(hot, {}, {}, {}, {})
  }

/** Blind re-pair: started by Volume Down 10 s; every step is also spoken. */
@Composable
fun DashRepairScreen(onShowScanner: () -> Unit, onCancel: () -> Unit) {
  DashScaffold(
    title = "Re-pair",
    onBack = onCancel,
    bottomBar = { ActionBar("Scan new QR", onShowScanner, "Cancel", onCancel) },
  ) {
    HeroText(
      "Pair a new phone",
      "Old pairings stay until you remove them. The dashcam keeps recording while you pair.",
    )
    InfoCard("Voice guided", "\"Hold the QR code about 20 centimetres from the windshield.\"")
    InfoCard(
      "Screen-blind shortcut",
      "When the screen is dark, hold Volume Down or press and hold anywhere on the black screen for 10 seconds to start voice-guided re-pairing.",
    )
  }
}

@Preview
@Composable
private fun DashRepairLightPreview() = DashPreview(dark = false) { DashRepairScreen({}, {}) }

@Preview
@Composable
private fun DashRepairDarkPreview() = DashPreview(dark = true) { DashRepairScreen({}, {}) }
