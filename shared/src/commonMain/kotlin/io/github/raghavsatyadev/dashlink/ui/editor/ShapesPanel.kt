package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.editor.TimedOverlay

private val FaceStyles = listOf(OverlayStyle.Blur, OverlayStyle.Solid)

/**
 * "Hide faces" and shapes added by hand. [positionMs] is the playhead, where follow points go.
 * [onFindFaces] is null where no face detector is built in.
 */
@Composable
fun OverlayPanel(state: ClipEditorState, positionMs: Long, onFindFaces: (() -> Unit)?) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = { onFindFaces?.invoke() }, enabled = onFindFaces != null && state.faceScan !is FaceScan.Running) {
        Text("Hide faces")
      }
      OverlayShape.entries.forEach { OutlinedButton(onClick = { state.addOverlay(it) }) { Text("+ ${it.label}") } }
    }
    FaceScanStatus(state, onFindFaces != null)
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
private fun FaceScanStatus(state: ClipEditorState, canFind: Boolean) {
  val small = MaterialTheme.typography.bodyMedium
  when (val scan = state.faceScan) {
    FaceScan.Idle ->
      if (!canFind) Text("Finding faces automatically isn't in this version yet. Add a shape over each face and let it follow.", style = small)
    is FaceScan.Running -> {
      Text("Looking for faces… ${(scan.progress * 100).toInt()}%", style = small)
      LinearProgressIndicator(progress = { scan.progress }, modifier = Modifier.fillMaxWidth())
    }
    is FaceScan.Done -> {
      Text(
        if (scan.found == 0) "No faces found. Add a shape over any face you can see."
        else "Check the whole clip: add a shape over any face that was missed.",
        style = small,
      )
      val spec = state.spec()
      if (spec.trimStartMs < scan.fromMs || spec.trimEndMs > scan.toMs) {
        Text(
          "Faces were looked for from ${clock(scan.fromMs)} to ${clock(scan.toMs)} only. Tap Hide faces again.",
          style = small,
          color = MaterialTheme.colorScheme.error,
        )
      }
    }
    is FaceScan.Failed -> Text("Couldn't look for faces: ${scan.message}", style = small, color = MaterialTheme.colorScheme.error)
  }
}

/** One row per found face: hide it or not, and how; above them the same choice for all. */
@Composable
private fun FaceList(state: ClipEditorState) {
  val faces = state.overlays.indices.filter { state.overlays[it].face != null }
  if (faces.isEmpty()) return
  val common = faces.map { state.overlays[it].style }.distinct().singleOrNull()
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    Text("All faces", style = MaterialTheme.typography.labelLarge)
    FaceStyles.forEach { s -> FilterChip(selected = common == s, onClick = { state.styleFaces(s) }, label = { Text(s.label) }) }
  }
  faces.forEach { i ->
    val face = state.overlays[i]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
      Checkbox(
        checked = face.enabled,
        onCheckedChange = { on -> state.change(i) { it.copy(enabled = on) } },
        modifier = Modifier.semantics { contentDescription = "Hide face ${face.face}" },
      )
      Text("Face ${face.face} · ${clock(face.startMs)} – ${clock(face.endMs)}", style = MaterialTheme.typography.bodyMedium)
      FaceStyles.forEach { s ->
        FilterChip(selected = face.style == s, enabled = face.enabled, onClick = { state.change(i) { it.copy(style = s) } }, label = { Text(s.label) })
      }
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
      OutlinedButton(onClick = { state.addFollowPoint(positionMs) }) { Text("Follow a moving target") }
    } else {
      OutlinedButton(onClick = { state.addFollowPoint(positionMs) }) { Text("Add point here") }
      OutlinedButton(onClick = { state.removeFollowPoint(positionMs) }, enabled = o.hasPointAt(positionMs)) { Text("Remove point here") }
      TextButton(onClick = { state.stopFollowing(positionMs) }) { Text("Stop following") }
    }
    TextButton(onClick = state::removeSelected) { Text("Remove shape") }
  }
  if (o.path.isNotEmpty()) {
    Text(
      "Follows ${o.path.size} ${if (o.path.size == 1) "point" else "points"}. Move along the clip, then drag the shape onto the target.",
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}
