package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.motion.animationsEnabled
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.DashcamLinkState
import io.github.raghavsatyadev.dashlink.sample.LinkTransport
import io.github.raghavsatyadev.dashlink.sample.RecordingState
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.RecRed
import io.github.raghavsatyadev.dashlink.ui.common.instrumentAmber
import io.github.raghavsatyadev.dashlink.ui.common.nominalEmerald

/**
 * Scrollable pill tab bar for switching between paired dashcams on Home.
 * Renders nothing when fewer than two dashcams are paired so single-dashcam Home is unchanged.
 */
@Composable
fun DashcamTabs(
  dashcams: List<Dashcam>,
  selectedId: String?,
  onSelect: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (dashcams.size < 2) return
  val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val trackColor =
    if (isDark) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh
  val listState = rememberLazyListState()
  val reducedMotion = !animationsEnabled()
  val focusManager = LocalFocusManager.current

  val selectedIndex = dashcams.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
  LaunchedEffect(selectedIndex, dashcams.size) {
    if (selectedIndex in dashcams.indices) {
      if (reducedMotion) listState.scrollToItem(selectedIndex) else listState.animateScrollToItem(selectedIndex)
    }
  }

  val duplicateNames =
    dashcams.groupingBy { it.name.trim().lowercase() }.eachCount().filterValues { it > 1 }.keys

  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(16.dp),
    color = trackColor,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
  ) {
    LazyRow(
      state = listState,
      modifier =
        Modifier.fillMaxWidth()
          .selectableGroup()
          .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
              Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
              Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left)
              else -> false
            }
          },
      contentPadding = PaddingValues(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      itemsIndexed(dashcams, key = { _, cam -> cam.id }) { index, cam ->
        val isSelected = index == selectedIndex
        val label =
          if (cam.name.trim().lowercase() in duplicateNames) cam.folderName.ifBlank { cam.name } else cam.name
        val statusWord =
          when (cam.link) {
            DashcamLinkState.Connected -> "connected"
            DashcamLinkState.Connecting -> "connecting"
            DashcamLinkState.Offline -> "offline"
          }
        val a11y = "$label, $statusWord, tab ${index + 1} of ${dashcams.size}"
        DashcamTabPill(
          label = label,
          dashcam = cam,
          selected = isSelected,
          description = a11y,
          onClick = { onSelect(cam.id) },
        )
      }
    }
  }
}

@Composable
private fun DashcamTabPill(
  label: String,
  dashcam: Dashcam,
  selected: Boolean,
  description: String,
  onClick: () -> Unit,
) {
  val dotColor =
    when {
      dashcam.link == DashcamLinkState.Offline ->
        if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline
      dashcam.link == DashcamLinkState.Connecting ->
        if (selected) MaterialTheme.colorScheme.onPrimary else instrumentAmber()
      dashcam.state == RecordingState.Recording ->
        if (selected) MaterialTheme.colorScheme.onPrimary else RecRed
      else ->
        if (selected) MaterialTheme.colorScheme.onPrimary else nominalEmerald()
    }
  Surface(
    modifier =
      Modifier.heightIn(min = 48.dp)
        .clip(RoundedCornerShape(12.dp))
        .selectable(selected = selected, onClick = onClick, role = Role.Tab)
        .semantics(mergeDescendants = true) { contentDescription = description },
    shape = RoundedCornerShape(12.dp),
    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 200.dp).clearAndSetSemantics {},
      )
    }
  }
}

private val sixSampleDashcams =
  listOf(
    SampleData.dashcams[0],
    SampleData.dashcams[1],
    SampleData.offlineDashcam,
    SampleData.dashcams[0].copy(
      id = "dc-long",
      name = "Work delivery van windshield camera",
      link = DashcamLinkState.Connecting,
      transport = LinkTransport.Offline,
    ),
    SampleData.dashcams[1].copy(id = "dc-car-2", name = "Family SUV", folderName = "Family SUV"),
    SampleData.offlineDashcam.copy(id = "dc-spare", name = "Garage spare", folderName = "Garage spare"),
  )

@Preview
@Composable
private fun DashcamTabsTwoLightPreview() =
  DashPreview(dark = false) {
    DashcamTabs(
      dashcams = SampleData.dashcams,
      selectedId = SampleData.dashcams[0].id,
      onSelect = {},
      modifier = Modifier.padding(16.dp),
    )
  }

@Preview
@Composable
private fun DashcamTabsTwoOneOfflineDarkPreview() =
  DashPreview(dark = true) {
    DashcamTabs(
      dashcams = listOf(SampleData.dashcams[0], SampleData.offlineDashcam),
      selectedId = SampleData.offlineDashcam.id,
      onSelect = {},
      modifier = Modifier.padding(16.dp),
    )
  }

@Preview
@Composable
private fun DashcamTabsSixDarkPreview() =
  DashPreview(dark = true) {
    DashcamTabs(
      dashcams = sixSampleDashcams,
      selectedId = sixSampleDashcams[3].id,
      onSelect = {},
      modifier = Modifier.padding(16.dp),
    )
  }

@Preview(fontScale = 2f, widthDp = 360)
@Composable
private fun DashcamTabsLargeFontPreview() =
  DashPreview(dark = false) {
    DashcamTabs(
      dashcams = listOf(SampleData.dashcams[0], SampleData.offlineDashcam),
      selectedId = SampleData.dashcams[0].id,
      onSelect = {},
      modifier = Modifier.padding(16.dp),
    )
  }
