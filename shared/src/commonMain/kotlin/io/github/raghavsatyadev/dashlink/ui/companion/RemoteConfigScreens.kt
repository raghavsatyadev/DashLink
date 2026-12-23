package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import io.github.raghavsatyadev.dashlink.nav.SettingsSection
import io.github.raghavsatyadev.dashlink.pairing.FakeLinkController
import io.github.raghavsatyadev.dashlink.recording.MotionSensitivity
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.sample.PairedPeer
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.HeroText
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentNavRow
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentSectionLabel
import io.github.raghavsatyadev.dashlink.ui.common.VideoPlaceholder
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber

/**
 * 4x4 motion grid over the parked view; a cell is watched when it is in [zones] (index
 * `row * 4 + col` of the upright picture). The Dashcam only checks motion while parked.
 */
@Composable
fun MotionZoneEditorScreen(
  zones: Set<Int>,
  sensitivity: MotionSensitivity,
  error: String?,
  onToggle: (Int) -> Unit,
  onSensitivity: (MotionSensitivity) -> Unit,
  onSave: () -> Unit,
  onBack: () -> Unit,
  editable: Boolean = true,
) {
  DashScaffold(
    title = "Motion zones",
    onBack = onBack,
    bottomBar = { if (editable) ActionBar("Save zones", onSave) },
  ) {
    Text("Tap cells to watch. Leave out trees and busy roads to avoid false alarms.", style = MaterialTheme.typography.bodyLarge)
    if (!editable) {
      Text("Offline — connect to change settings.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    VideoPlaceholder("Parked view") {
      val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
      val grid = MaterialTheme.colorScheme.outline
      val tap =
        if (editable) {
          Modifier.pointerInput(Unit) {
            detectTapGestures { o ->
              val col = (o.x / size.width * GRID).toInt().coerceIn(0, GRID - 1)
              val row = (o.y / size.height * GRID).toInt().coerceIn(0, GRID - 1)
              onToggle(row * GRID + col)
            }
          }
        } else {
          Modifier
        }
      Canvas(Modifier.matchParentSize().then(tap)) {
        val cw = size.width / GRID
        val ch = size.height / GRID
        for (i in 0 until GRID * GRID) {
          val tl = Offset((i % GRID) * cw, (i / GRID) * ch)
          if (i in zones) drawRect(fill, tl, Size(cw, ch))
          drawRect(grid, tl, Size(cw, ch), style = Stroke(1f))
        }
      }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      (0 until GRID * GRID).forEach { i ->
        FilterChip(selected = i in zones, enabled = editable, onClick = { if (editable) onToggle(i) }, label = { Text("${i + 1}") })
      }
    }
    Text("Sensitivity", style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MotionSensitivity.entries.forEach { s ->
        FilterChip(selected = s == sensitivity, enabled = editable, onClick = { if (editable) onSensitivity(s) }, label = { Text(s.label) })
      }
    }
    Text(
      "Low ignores rain, leaves and passing headlights. A bump or crash is always saved, whatever the zones.",
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

private const val GRID = 4

@Preview
@Composable
private fun MotionZoneLightPreview() =
  DashPreview(dark = false) { MotionZoneEditorScreen(setOf(5, 6, 9, 10), MotionSensitivity.LOW, null, {}, {}, {}, {}) }

@Preview
@Composable
private fun MotionZoneDarkPreview() =
  DashPreview(dark = true) {
    MotionZoneEditorScreen(setOf(0, 1, 2, 3), MotionSensitivity.HIGH, "Only the dashcam's owner can change its settings", {}, {}, {}, {})
  }

/**
 * Dedicated per-dashcam settings screen, opened from the top bar of [DashcamDetailScreen].
 * Edits are sent as one signed `SetConfig` per change; Camera & Access tools live cleanly below.
 */
@Composable
fun RemoteSettingsScreen(
  dashcamName: String,
  section: SettingsSection,
  rows: List<RemoteRow>?,
  error: String?,
  onSection: (SettingsSection) -> Unit,
  onEdit: (key: String, value: String) -> Unit,
  onAlign: () -> Unit = {},
  onMotionZones: () -> Unit = {},
  onPairedDevices: () -> Unit = {},
  onBack: () -> Unit,
  editable: Boolean = true,
) {
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  DashScaffold(title = "Dashcam settings", subtitle = dashcamName, onBack = onBack) {
    LazyRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      items(SettingsSection.entries) { s ->
        FilterChip(
          selected = s == section,
          onClick = { onSection(s) },
          label = { Text(s.label, maxLines = 1, softWrap = false) },
        )
      }
    }
    if (!editable) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          "Connect to change settings.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
      }
    }
    if (error != null) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          error,
          color = MaterialTheme.colorScheme.onErrorContainer,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
      }
    }
    InstrumentSectionLabel(section.label)
    if (rows == null) {
      InstrumentCard {
        Text(
          "Connect to $dashcamName to view and change its settings.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(16.dp),
        )
      }
    } else {
      InstrumentCard {
        rows.forEachIndexed { index, row ->
          RemoteRowItem(row, onEdit = onEdit, enabled = editable)
          if (index < rows.lastIndex) {
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
      }
    }
    InstrumentSectionLabel("Camera & access")
    InstrumentCard {
      InstrumentNavRow(
        title = "Line up the view",
        subtitle = "Horizon alignment grid for windshield framing",
        icon = DashIcons.Horizon,
        onClick = onAlign,
      )
      HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 16.dp))
      InstrumentNavRow(
        title = "Motion detection zones",
        subtitle = "4×4 parked watch grid and false-alarm filter",
        icon = DashIcons.Grid,
        iconTint = instrumentAmber(),
        iconContainer = instrumentAmber().copy(alpha = 0.14f),
        onClick = onMotionZones,
      )
      HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 16.dp))
      InstrumentNavRow(
        title = "Paired companions",
        subtitle = "Manage phones, PCs, and revoke access",
        icon = DashIcons.Devices,
        iconTint = MaterialTheme.colorScheme.secondary,
        iconContainer = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
        onClick = onPairedDevices,
      )
    }
  }
}

@Preview
@Composable
private fun RemoteSettingsLightPreview() =
  DashPreview(dark = false) {
    RemoteSettingsScreen(
      dashcamName = "Front windshield",
      section = SettingsSection.Recording,
      rows = remoteRows(SettingsSection.Recording, RecordingConfig()),
      error = null,
      onSection = {},
      onEdit = { _, _ -> },
      onBack = {},
    )
  }

@Preview
@Composable
private fun RemoteSettingsDarkPreview() =
  DashPreview(dark = true) {
    RemoteSettingsScreen(
      dashcamName = "Front windshield",
      section = SettingsSection.Telemetry,
      rows = remoteRows(SettingsSection.Telemetry, RecordingConfig(vehiclePlate = "KA 01 AB 1234")),
      error = null,
      onSection = {},
      onEdit = { _, _ -> },
      onBack = {},
    )
  }

@Composable
fun PairedDevicesScreen(
  peers: List<PairedPeer>,
  onEnroll: () -> Unit,
  onRevoke: (PairedPeer) -> Unit,
  onBack: () -> Unit,
  error: String? = null,
) {
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  DashScaffold(
    title = "Paired companions",
    onBack = onBack,
    bottomBar = { ActionBar("Add a Companion", onEnroll) },
  ) {
    if (!error.isNullOrBlank()) {
      Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (peers.isEmpty()) {
      HeroText("Nothing to show yet", "Connect to the dashcam to see which companions are paired with it.")
    } else {
      InstrumentCard {
        peers.forEachIndexed { index, peer ->
          Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(peer.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
              Text(
                "${peer.kind} · added ${peer.addedOn}${if (peer.owner) " · Owner" else ""}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (!peer.owner) {
              TextButton(onClick = { onRevoke(peer) }) { Text("Remove") }
            }
          }
          if (index < peers.lastIndex) {
            HorizontalDivider(color = dividerColor, modifier = Modifier.padding(horizontal = 16.dp))
          }
        }
      }
    }
  }
}

@Preview
@Composable
private fun PairedDevicesLightPreview() = DashPreview(dark = false) { PairedDevicesScreen(SampleData.peers, {}, {}, {}) }

@Preview
@Composable
private fun PairedDevicesDarkPreview() = DashPreview(dark = true) { PairedDevicesScreen(SampleData.peers, {}, {}, {}) }

/**
 * The owner signs an EnrollPeer (ECDSA P-256) for a second phone or PC; no new QR on the windshield
 * needed. The other Client opens Add a dashcam › "Have an invite?" and pastes or scans [invite].
 */
@Composable
fun EnrollCompanionScreen(dashcamName: String, invite: String?, error: String?, onCreate: () -> Unit, onBack: () -> Unit) {
  DashScaffold(
    title = "Add a Companion",
    subtitle = dashcamName,
    onBack = onBack,
    bottomBar = { ActionBar(if (invite == null) "Create invite" else "Make a new invite", onCreate) },
  ) {
    when {
      error != null -> HeroText("Couldn't create an invite", error)
      invite == null ->
        HeroText(
          "Share this dashcam",
          "The other phone or PC joins with a one-time invite signed by this device. Only the owner can add or remove Companions.",
        )
      else -> {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
          Box(Modifier.background(Color.White, RoundedCornerShape(24.dp)).padding(20.dp)) {
            Image(rememberQrCodePainter(invite), contentDescription = "Invite QR code", modifier = Modifier.size(220.dp))
          }
        }
        Text(
          "Works once and expires in 10 minutes. On the other device: Add a dashcam › Have an invite?",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer { Text(invite, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}

@Preview
@Composable
private fun EnrollCompanionLightPreview() = DashPreview(dark = false) { EnrollCompanionScreen("Front windshield", null, null, {}, {}) }

@Preview
@Composable
private fun EnrollCompanionDarkPreview() =
  DashPreview(dark = true) { EnrollCompanionScreen("Front windshield", FakeLinkController.SAMPLE_URI, null, {}, {}) }
