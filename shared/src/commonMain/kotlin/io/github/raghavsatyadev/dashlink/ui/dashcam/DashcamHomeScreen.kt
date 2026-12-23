@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.dashcam

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.nav3.DefaultCardCorner
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.appkit.theme.ui.ExpressiveThemeToggleButton
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.recording.StorageStats
import io.github.raghavsatyadev.dashlink.recording.ThermalTier
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SegmentedStorageBar
import io.github.raghavsatyadev.dashlink.ui.common.StatusPill
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/**
 * Focused Dashcam Hero Home: highlights Recording Status + ONE prominent "Start Driving / Blackout
 * Mode" CTA, with clean secondary access to pairing, recording details, and Settings.
 */
@Composable
fun DashcamHomeScreen(
  status: RecordingStatus,
  pairedCompanionCount: Int,
  theme: AppThemeMode,
  onTheme: (AppThemeMode) -> Unit,
  onStartDriving: () -> Unit,
  onPair: () -> Unit,
  onOpenStatus: () -> Unit,
  onSettings: () -> Unit,
  showLauncherExit: Boolean = false,
  onOpenDefaultLauncher: () -> Unit = {},
  storeWarning: String? = null,
) {
  val isRecording = status.state.recording
  val dotColor =
    when {
      isRecording -> RecRed
      status.state == DashcamState.PAUSED_THERMAL -> instrumentAmber()
      else -> MaterialTheme.colorScheme.outline
    }
  val usedFraction =
    if (status.storage.totalBytes > 0L) {
      ((status.storage.totalBytes - status.storage.freeBytes).toFloat() / status.storage.totalBytes)
        .coerceIn(0f, 1f)
    } else {
      0f
    }

  DashScaffold(
    title = "DashLink",
    subtitle = "Dashcam",
    onBack = null,
    actions = {
      if (showLauncherExit) {
        IconButton(onClick = onOpenDefaultLauncher) { Icon(DashIcons.Home, contentDescription = "Phone home") }
      }
      ExpressiveThemeToggleButton(mode = theme, onModeChange = onTheme)
      IconButton(onClick = onSettings) { Icon(DashIcons.Settings, contentDescription = "Settings") }
    },
  ) {
    if (storeWarning != null) {
      InfoCard("Pairing storage", storeWarning)
    }
    InstrumentCard(shape = RoundedCornerShape(DefaultCardCorner)) {
      Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(dotColor))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = status.state.label,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = "${DashFormat.battery(status)} · ${DashFormat.temperature(status.batteryTempC)}",
                style = MaterialTheme.typography.bodySmall.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          StatusPill(
            text =
              when (pairedCompanionCount) {
                0 -> "Unpaired"
                1 -> "1 Companion"
                else -> "$pairedCompanionCount Companions"
              }
          )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          SegmentedStorageBar(fraction = usedFraction, height = 6.dp)
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              DashFormat.storage(status.storage),
              style = MaterialTheme.typography.labelMedium.tnum(),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              "${status.storage.segmentCount} clips",
              style = MaterialTheme.typography.labelMedium.tnum(),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Button(
          onClick = onStartDriving,
          shapes = ButtonDefaults.shapes(),
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
          Icon(DashIcons.Videocam, contentDescription = null, modifier = Modifier.size(22.dp))
          Spacer(Modifier.width(10.dp))
          Text(
            text = if (isRecording) "Enter Blackout Mode" else "Start Driving / Blackout Mode",
            style = MaterialTheme.typography.titleSmall,
          )
        }
      }
    }

    if (status.message.isNotBlank()) {
      InfoCard("Attention", status.message, icon = DashIcons.Shield)
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedButton(
        onClick = onPair,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.weight(1f),
      ) {
        Icon(DashIcons.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Pair device", maxLines = 1, softWrap = false)
      }
      OutlinedButton(
        onClick = onOpenStatus,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.weight(1f),
      ) {
        Icon(DashIcons.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Status & Mic", maxLines = 1, softWrap = false)
      }
    }

    if (showLauncherExit) {
      OutlinedButton(
        onClick = onOpenDefaultLauncher,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Icon(DashIcons.Home, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Open phone home", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

private val previewDashHomeStatus =
  RecordingStatus(
    state = DashcamState.DRIVING,
    tier = ThermalTier.T0,
    sessionStartEpochMs = 1,
    batteryPercent = 94,
    batteryTempC = 37.5f,
    charging = true,
    storage =
      StorageStats("Internal", false, 64_000_000_000, 28_000_000_000, 24_000_000_000, 4_200_000_000, 0, 312),
  )

@Preview
@Composable
private fun DashcamHomeLightPreview() =
  DashPreview(dark = false) {
    DashcamHomeScreen(
      status = previewDashHomeStatus.copy(state = DashcamState.IDLE),
      pairedCompanionCount = 0,
      theme = AppThemeMode.LIGHT,
      onTheme = {},
      onStartDriving = {},
      onPair = {},
      onOpenStatus = {},
      onSettings = {},
      showLauncherExit = true,
    )
  }

@Preview
@Composable
private fun DashcamHomeDarkPreview() =
  DashPreview(dark = true) {
    DashcamHomeScreen(
      status = previewDashHomeStatus,
      pairedCompanionCount = 1,
      theme = AppThemeMode.DARK,
      onTheme = {},
      onStartDriving = {},
      onPair = {},
      onOpenStatus = {},
      onSettings = {},
      showLauncherExit = true,
    )
  }
