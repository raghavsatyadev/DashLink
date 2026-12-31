@file:Suppress("unused")

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.AuroraShape
import io.github.raghavsatyadev.appkit.energy.EnergyButton
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergyIconButton
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.appkit.energy.EnergyThemeToggleButton
import io.github.raghavsatyadev.appkit.energy.aurora
import io.github.raghavsatyadev.appkit.energy.rememberEnergyTime
import io.github.raghavsatyadev.appkit.nav3.DefaultCardCorner
import io.github.raghavsatyadev.appkit.nav3.sharedContainer
import io.github.raghavsatyadev.appkit.theme.AppThemeMode
import io.github.raghavsatyadev.dashlink.offload.OffloadState
import io.github.raghavsatyadev.dashlink.sample.Clip
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.DashcamLinkState
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.InfoCard
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.SegmentedStorageBar
import io.github.raghavsatyadev.dashlink.ui.common.StatusPill
import io.github.raghavsatyadev.dashlink.ui.common.formatGb
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/** Shared-element key: a dashcam card grows into its detail screen. */
fun dashcamContainerKey(id: String) = "dashcam-card-$id"

/**
 * Companion Home: shows a single hero dashcam (with a scrollable tab bar above it when two or more
 * dashcams are paired), per-dashcam offload progress if active, latest clips, and Pair Another.
 */
@Composable
fun HomeScreen(
  dashcams: List<Dashcam>,
  selectedId: String? = dashcams.firstOrNull()?.id,
  onSelect: (String) -> Unit = {},
  latestClips: List<Clip> = emptyList(),
  offloadState: OffloadState? = null,
  onPauseOffload: (() -> Unit)? = null,
  theme: AppThemeMode = AppThemeMode.DARK,
  onTheme: (AppThemeMode) -> Unit = {},
  onOpen: (Dashcam) -> Unit,
  onLive: (Dashcam) -> Unit,
  onSync: (Dashcam) -> Unit = onOpen,
  onClip: (Clip) -> Unit = {},
  onAllClips: (Dashcam) -> Unit = onOpen,
  onAdd: () -> Unit,
  onTrySample: (() -> Unit)? = null,
  onSettings: () -> Unit,
  storeWarning: String? = null,
) {
  DashScaffold(
    title = "DashLink",
    onBack = null,
    actions = {
      EnergyThemeToggleButton(
        mode = theme,
        onModeChange = onTheme,
        toLightLabel = "Switch to light theme",
        toDarkLabel = "Switch to dark theme",
      )
      EnergyIconButton(onClick = onSettings, modifier = Modifier.padding(end = 8.dp)) {
        Icon(DashIcons.Settings, contentDescription = "Settings")
      }
    },
  ) {
    if (storeWarning != null) {
      InfoCard("Pairing storage", storeWarning)
    }
    val selected = dashcams.firstOrNull { it.id == selectedId } ?: dashcams.firstOrNull()
    if (selected == null) {
      UnpairedHeroCard(onAdd = onAdd, onTrySample = onTrySample)
    } else {
      DashcamTabs(
        dashcams = dashcams,
        selectedId = selected.id,
        onSelect = onSelect,
      )
      PrimaryDashcamHeroCard(
        dashcam = selected,
        onOpen = { onOpen(selected) },
        onLive = { onLive(selected) },
        onSync = { onSync(selected) },
      )
      if (offloadState != null && offloadState.running) {
        HomeOffloadBanner(
          state = offloadState,
          onOpenQueue = { onSync(selected) },
          onPause = onPauseOffload,
        )
      }
      if (latestClips.isNotEmpty()) {
        key(selected.id) {
          LatestClipsStrip(
            clips = latestClips.take(6),
            onClip = onClip,
            onAllClips = { onAllClips(selected) },
          )
        }
      }
      EnergySecondaryButton(
        onClick = onAdd,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      ) {
        Icon(DashIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Pair another dashcam")
      }
    }
  }
}

@Composable
private fun PrimaryDashcamHeroCard(
  dashcam: Dashcam,
  onOpen: () -> Unit,
  onLive: () -> Unit,
  onSync: () -> Unit,
) {
  val stateDot = stateDotColor(dashcam.state, dashcam.link)
  val total = dashcam.storageTotalGb?.takeIf { it > 0f }
  val used = dashcam.storageUsedGb
  val usedFraction = if (total != null && used != null) (used / total).coerceIn(0f, 1f) else 0f
  val statusSubtitle =
    when {
      dashcam.link == DashcamLinkState.Offline && dashcam.state == null -> "Offline · ${dashcam.model}"
      dashcam.link == DashcamLinkState.Connecting && dashcam.state == null -> "Connecting… · ${dashcam.model}"
      else -> "${dashcam.state?.label ?: dashcam.link.label} · ${dashcam.model}"
    }
  val pillLabel =
    when (dashcam.link) {
      DashcamLinkState.Connected -> dashcam.transport.label
      DashcamLinkState.Connecting -> "Connecting…"
      DashcamLinkState.Offline -> "Offline"
    }
  val storageLabel =
    if (total != null && used != null) "${formatGb(used)} / ${total.toInt()} GB" else "— GB"
  val tempLabel = dashcam.temperatureC?.let { "${it}°C" } ?: "—"
  val batteryLabel = dashcam.batteryPercent?.let { "${it}%" } ?: "—"
  val seenSuffix = dashcam.lastSeen?.let { " · $it" } ?: ""
  val telemetryA11y =
    listOfNotNull(
      dashcam.temperatureC?.let { "Temperature $it degrees" } ?: "Temperature unknown",
      dashcam.batteryPercent?.let { "Battery $it percent" } ?: "Battery unknown",
      dashcam.lastSeen?.let { "Last seen $it" },
    ).joinToString(", ")

  val heroHue =
    when {
      dashcam.link == DashcamLinkState.Offline -> EnergyHue.Cobalt
      dashcam.state == RecordingState.Recording -> EnergyHue.Coral
      dashcam.state == RecordingState.Parked || dashcam.state == RecordingState.Overheated -> EnergyHue.Gold
      else -> EnergyHue.Coral
    }
  val heroTime = rememberEnergyTime(dashcam.id, dashcam.state)

  InstrumentCard(
    onClick = onOpen,
    shape = RoundedCornerShape(DefaultCardCorner),
    hue = heroHue,
    glow = { 0.55f },
    modifier = Modifier.sharedContainer(dashcamContainerKey(dashcam.id)),
  ) {
    Column(
      Modifier
        .fillMaxWidth()
        .aurora(hue = { heroHue }, shape = AuroraShape.HORIZON, time = heroTime, gain = { 0.42f })
        .padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Box(Modifier.size(10.dp).clip(CircleShape).background(stateDot))
          Text(
            dashcam.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            statusSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          StatusPill(pillLabel)
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SegmentedStorageBar(fraction = usedFraction, height = 6.dp)
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text(
            storageLabel,
            style = MaterialTheme.typography.labelMedium.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            "$tempLabel · $batteryLabel$seenSuffix",
            style = MaterialTheme.typography.labelMedium.tnum(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { contentDescription = telemetryA11y },
          )
        }
      }

      EnergyButton(
        onClick = onLive,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
      ) {
        Icon(imageVector = DashIcons.Play, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text = "Open Live View", style = MaterialTheme.typography.titleSmall)
      }

      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        EnergySecondaryButton(
          onClick = onSync,
          modifier = Modifier.weight(1f, fill = true).heightIn(min = 48.dp),
        ) {
          Text("Sync Clips")
        }
        EnergySecondaryButton(
          onClick = onOpen,
          modifier = Modifier.weight(1f, fill = true).heightIn(min = 48.dp),
        ) {
          Text("Details")
        }
      }
    }
  }
}

@Composable
private fun stateDotColor(state: RecordingState?, link: DashcamLinkState): Color =
  when {
    link == DashcamLinkState.Offline -> MaterialTheme.colorScheme.outline
    link == DashcamLinkState.Connecting -> instrumentAmber()
    state == RecordingState.Recording -> RecRed
    state == RecordingState.Parked || state == RecordingState.Overheated -> instrumentAmber()
    else -> MaterialTheme.colorScheme.outline
  }

@Preview
@Composable
private fun HomeSingleDashcamLightPreview() =
  DashPreview(dark = false) {
    HomeScreen(
      dashcams = listOf(SampleData.dashcams[0]),
      latestClips = SampleData.clips,
      theme = AppThemeMode.LIGHT,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview
@Composable
private fun HomeThreeDashcamsDarkPreview() =
  DashPreview(dark = true) {
    HomeScreen(
      dashcams = SampleData.dashcams + SampleData.offlineDashcam,
      selectedId = SampleData.dashcams[0].id,
      latestClips = SampleData.clips,
      theme = AppThemeMode.DARK,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview
@Composable
private fun HomeSelectedOfflinePreview() =
  DashPreview(dark = true) {
    HomeScreen(
      dashcams = SampleData.dashcams + SampleData.offlineDashcam,
      selectedId = SampleData.offlineDashcam.id,
      theme = AppThemeMode.DARK,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview(widthDp = 840, heightDp = 420)
@Composable
private fun HomeLandscapePreview() =
  DashPreview(dark = false) {
    HomeScreen(
      dashcams = SampleData.dashcams + SampleData.offlineDashcam,
      selectedId = SampleData.dashcams[1].id,
      latestClips = SampleData.clips,
      theme = AppThemeMode.LIGHT,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }

@Preview
@Composable
private fun HomeEmptyPreview() =
  DashPreview(dark = true) {
    HomeScreen(
      dashcams = emptyList(),
      theme = AppThemeMode.DARK,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onTrySample = {},
      onSettings = {},
    )
  }

@Preview(fontScale = 2f, widthDp = 360)
@Composable
private fun HomeLargeFontPreview() =
  DashPreview(dark = false) {
    HomeScreen(
      dashcams = SampleData.dashcams + SampleData.offlineDashcam,
      selectedId = SampleData.dashcams[0].id,
      latestClips = SampleData.clips,
      theme = AppThemeMode.LIGHT,
      onOpen = {},
      onLive = {},
      onAdd = {},
      onSettings = {},
    )
  }
