package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyGhostButton
import io.github.raghavsatyadev.appkit.energy.EnergySecondaryButton
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay

/**
 * "Hide faces" and shapes added by hand. [positionMs] is the playhead, where follow points go.
 * [faces] is null where faces can't be looked for (no detector here, or a sample clip).
 */
@Composable
fun OverlayPanel(state: ClipEditorState, positionMs: Long, faces: FaceActions?) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HideFacesButton(state, faces)
      OverlayShape.entries.forEach { EnergySecondaryButton(onClick = { state.addOverlay(it) }) { Text("+ ${it.label}") } }
    }
    FaceScanStatus(state, faces)
    FaceList(state)
    val byHand = state.overlays.indices.filter { state.overlays[it].face == null }
    if (byHand.isNotEmpty()) {
      ChipRow(byHand, { "${state.overlays[it].shape.label} ${byHand.indexOf(it) + 1}" }, state.selected) { state.selected = it }
    }
    val o = state.selectedOverlay
    if (o == null || o.face != null) {
      Text("Add a shape to highlight something or hide a face or number plate. Drag it on the video to place it.", style = MaterialTheme.typography.bodyMedium)
    } else {
      SelectedShape(state, o, positionMs)
    }
  }
}

@Composable
private fun SelectedShape(state: ClipEditorState, o: TimedOverlay, positionMs: Long) {
  val now = o.rectAt(positionMs)
  ChipRow(OverlayStyle.entries, { it.label }, o.style) { s -> state.updateSelected { it.copy(style = s) } }
  if (o.shape == OverlayShape.Rectangle) {
    LabeledSlider("Width", now.width) { state.resizeSelected(it, now.height, positionMs) }
  }
  LabeledSlider(if (o.shape == OverlayShape.Rectangle) "Height" else "Size", now.height) { state.resizeSelected(now.width, it, positionMs) }
  LabeledRange("Shown ${clock(o.startMs)} – ${clock(o.endMs)}", state.fraction(o.startMs)..state.fraction(o.endMs)) { r ->
    state.updateSelected { it.copy(startMs = state.ms(r.start), endMs = state.ms(r.endInclusive)) }
  }
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (o.path.isEmpty()) {
      EnergySecondaryButton(onClick = { state.addFollowPoint(positionMs) }) { Text("Follow a moving target") }
    } else {
      EnergySecondaryButton(onClick = { state.addFollowPoint(positionMs) }) { Text("Add point here") }
      EnergySecondaryButton(onClick = { state.removeFollowPoint(positionMs) }, enabled = o.hasPointAt(positionMs)) { Text("Remove point here") }
      EnergyGhostButton(onClick = { state.stopFollowing(positionMs) }) { Text("Stop following") }
    }
    EnergyGhostButton(onClick = state::removeSelected, danger = true) { Text("Remove shape") }
  }
  if (o.path.isNotEmpty()) {
    Text(
      "Follows ${o.path.size} ${if (o.path.size == 1) "point" else "points"}. Move along the clip, then drag the shape onto the target.",
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}
