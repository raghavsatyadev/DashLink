package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.raghavsatyadev.appkit.nav3.DefaultCardCorner
import io.github.raghavsatyadev.appkit.nav3.sharedContainer
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SegmentedStorageBar
import io.github.raghavsatyadev.dashlink.ui.common.formatGb
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/** Shared-element key: a dashcam card grows into its detail screen. */
fun dashcamContainerKey(id: String) = "dashcam-card-$id"

/** Client root: every paired Dashcam as an automotive instrument card. */
@Composable
fun HomeScreen(
  dashcams: List<Dashcam>,
  onOpen: (Dashcam) -> Unit,
  onLive: (Dashcam) -> Unit,
  onAdd: () -> Unit,
  onSettings: () -> Unit,
) {
  DashScaffold(
    title = "Dashcams",
    onBack = null,
    actions = { IconButton(onClick = onSettings) { Icon(DashIcons.Settings, contentDescription = "Settings") } },
    bottomBar = {
      Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.End) {
        ExtendedFloatingActionButton(
          onClick = onAdd,
          icon = { Icon(DashIcons.Add, contentDescription = null) },
          text = { Text("Add dashcam", maxLines = 1, softWrap = false) },
        )
      }
    },
  ) {
    if (dashcams.isEmpty()) {
      EmptyHomeCard()
    }
    dashcams.forEach { DashcamCard(it, onOpen = { onOpen(it) }, onLive = { onLive(it) }) }
  }
}

@Composable
private fun EmptyHomeCard() {
  InstrumentCard {
    Column(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        modifier =
          Modifier.size(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(DashIcons.Videocam, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
      }
      Text(
        "No dashcams paired yet",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
      )
      Text(
        "Pair an old phone in about a minute. Once mounted on the windshield, it reconnects automatically without touch.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
  }
}

@Composable
private fun DashcamCard(dashcam: Dashcam, onOpen: () -> Unit, onLive: () -> Unit) {
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val stateDot =
    when (dashcam.state) {
      RecordingState.Recording -> RecRed
      RecordingState.Parked,
      RecordingState.Overheated -> instrumentAmber()
      RecordingState.Paused -> MaterialTheme.colorScheme.outline
    }
  val stateShort =
    when (dashcam.state) {
      RecordingState.Recording -> "REC"
      RecordingState.Parked -> "PARKED"
      RecordingState.Paused -> "PAUSED"
      RecordingState.Overheated -> "COOLING"
    }
  val stateColor =
    when (dashcam.state) {
      RecordingState.Recording -> RecRed
      RecordingState.Parked -> instrumentAmber()
      RecordingState.Overheated -> RecRed
      RecordingState.Paused -> MaterialTheme.colorScheme.onSurfaceVariant
    }
  val healthColor =
    when {
      dashcam.temperatureC >= 52 || dashcam.batteryPercent <= 15 -> RecRed
      dashcam.temperatureC >= 45 || dashcam.batteryPercent <= 25 -> instrumentAmber()
      else -> MaterialTheme.colorScheme.onSurface
    }
  val total = dashcam.storageTotalGb.coerceAtLeast(1f)
  val usedFraction = (dashcam.storageUsedGb / total).coerceIn(0f, 1f)
  val stripBg =
    if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.55f)
    else MaterialTheme.colorScheme.surfaceContainerLow
  val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

  InstrumentCard(
    onClick = onOpen,
    shape = RoundedCornerShape(DefaultCardCorner),
    modifier = Modifier.sharedContainer(dashcamContainerKey(dashcam.id)),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(stateDot))
            Text(
              dashcam.name,
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            dashcam.model,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Surface(
          onClick = onLive,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.primaryContainer,
          contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Icon(DashIcons.Play, contentDescription = null, modifier = Modifier.size(15.dp))
            Text(
              "Live",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }

      Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = stripBg,
        border = BorderStroke(1.dp, dividerColor),
      ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
          CardMetric("STATE", stateShort, valueColor = stateColor, modifier = Modifier.weight(0.9f))
          Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
          CardMetric("LINK", dashcam.transport.label, modifier = Modifier.weight(1.15f))
          Box(Modifier.width(1.dp).fillMaxHeight().background(dividerColor))
          CardMetric(
            "TEMP · BAT",
            "${dashcam.temperatureC}°C · ${dashcam.batteryPercent}%",
            valueColor = healthColor,
            modifier = Modifier.weight(1.1f),
          )
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SegmentedStorageBar(fraction = usedFraction, height = 5.dp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(
            "${formatGb(dashcam.storageUsedGb)} / ${total.toInt()} GB",
            style = MaterialTheme.typography.labelMedium.tnum(),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
          )
          Text(
            "Seen ${dashcam.lastSeen}",
            style = MaterialTheme.typography.labelSmall.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
          )
        }
      }
    }
  }
}

@Composable
private fun CardMetric(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
  valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
  Column(
    modifier = modifier.padding(horizontal = 10.dp, vertical = 9.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      fontSize = 10.sp,
      letterSpacing = 0.6.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      softWrap = false,
    )
    Text(
      value,
      style = MaterialTheme.typography.labelLarge.tnum(),
      fontWeight = FontWeight.SemiBold,
      color = valueColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Preview
@Composable
private fun HomeLightPreview() = DashPreview(dark = false) { HomeScreen(SampleData.dashcams, {}, {}, {}, {}) }

@Preview
@Composable
private fun HomeDarkPreview() = DashPreview(dark = true) { HomeScreen(SampleData.dashcams, {}, {}, {}, {}) }

@Preview
@Composable
private fun HomeEmptyPreview() = DashPreview(dark = true) { HomeScreen(emptyList(), {}, {}, {}, {}) }
