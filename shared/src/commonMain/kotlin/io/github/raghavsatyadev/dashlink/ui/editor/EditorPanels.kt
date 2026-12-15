package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.editor.CropAspect
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.editor.OverlayShape
import io.github.raghavsatyadev.dashlink.editor.OverlayStyle
import io.github.raghavsatyadev.dashlink.ui.companion.EvidenceBanner

private const val MIN_SPAN = 0.02f

@Composable
fun TrimPanel(state: ClipEditorState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    RangeSlider(value = state.trim, onValueChange = { if (it.endInclusive - it.start >= MIN_SPAN) state.trim = it })
    val spec = state.spec()
    Text(
      "${clock(spec.trimStartMs)} – ${clock(spec.trimEndMs)} · new copy is ${clock(spec.durationMs)} long",
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}

@Composable
fun CropPanel(state: ClipEditorState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    ChipRow(CropAspect.entries, { it.label }, state.aspect) { state.aspect = it }
    if (state.aspect.ratio == null) {
      val c = state.freeCrop
      LabeledRange("Left – right", c.left..c.right) { state.freeCrop = NormRect(it.start, c.top, it.endInclusive, c.bottom) }
      LabeledRange("Top – bottom", c.top..c.bottom) { state.freeCrop = NormRect(c.left, it.start, c.right, it.endInclusive) }
    } else {
      Text("Drag the video to move the ${state.aspect.label} frame.", style = MaterialTheme.typography.bodyMedium)
    }
  }
}

@Composable
fun OverlayPanel(state: ClipEditorState) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OverlayShape.entries.forEach { OutlinedButton(onClick = { state.addOverlay(it) }) { Text("+ ${it.label}") } }
    }
    if (state.overlays.isNotEmpty()) {
      ChipRow(state.overlays.indices.toList(), { "${state.overlays[it].shape.label} ${it + 1}" }, state.selected) { state.selected = it }
    }
    val o = state.selectedOverlay
    if (o == null) {
      Text("Add a shape to highlight something or hide a face or number plate. Drag it on the video to place it.", style = MaterialTheme.typography.bodyMedium)
      return@Column
    }
    ChipRow(OverlayStyle.entries, { it.label }, o.style) { s -> state.updateSelected { it.copy(style = s) } }
    if (o.shape == OverlayShape.Rectangle) {
      LabeledSlider("Width", o.rect.width) { state.resizeSelected(it, o.rect.height) }
    }
    LabeledSlider(if (o.shape == OverlayShape.Rectangle) "Height" else "Size", o.rect.height) { state.resizeSelected(o.rect.width, it) }
    LabeledRange("Shown ${clock(o.startMs)} – ${clock(o.endMs)}", state.fraction(o.startMs)..state.fraction(o.endMs)) { r ->
      state.updateSelected { it.copy(startMs = state.ms(r.start), endMs = state.ms(r.endInclusive)) }
    }
    TextButton(onClick = state::removeSelected) { Text("Remove shape") }
  }
}

@Composable
fun ExportPanel(state: ClipEditorState, hasTelemetry: Boolean, unavailableReason: String?) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    SwitchRow(
      "Burn in telemetry overlay",
      if (hasTelemetry) "Draws time and trip data from the .srt onto the video" else "No telemetry file for this clip",
      state.burnTelemetry && hasTelemetry,
      enabled = hasTelemetry,
    ) { state.burnTelemetry = it }
    SwitchRow("Strip GPS & Speed", "Leaves location, speed and file metadata out of the copy", state.stripGpsSpeed) {
      state.stripGpsSpeed = it
    }
    unavailableReason?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    when (val e = state.export) {
      ExportState.Idle -> Unit
      is ExportState.Running -> {
        Text("Saving a new copy… ${(e.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { e.progress })
      }
      is ExportState.Done -> Text("Saved: ${e.path}", style = MaterialTheme.typography.bodyMedium)
      is ExportState.Failed -> Text("Couldn't save: ${e.message}", color = MaterialTheme.colorScheme.error)
    }
    EvidenceBanner()
  }
}

@Composable
private fun <T> ChipRow(items: List<T>, label: (T) -> String, selected: T, onSelect: (T) -> Unit) {
  Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items.forEach { FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it)) }) }
  }
}

@Composable
private fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit) {
  Text(label, style = MaterialTheme.typography.labelLarge)
  Slider(value = value, onValueChange = onChange, valueRange = 0.05f..1f)
}

@Composable
private fun LabeledRange(label: String, value: ClosedFloatingPointRange<Float>, onChange: (ClosedFloatingPointRange<Float>) -> Unit) {
  Text(label, style = MaterialTheme.typography.labelLarge)
  RangeSlider(value = value, onValueChange = { if (it.endInclusive - it.start >= MIN_SPAN) onChange(it) })
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
  ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(body) },
    trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
  )
}

/** m:ss.t for editor labels. */
fun clock(ms: Long): String {
  val s = ms / 1000
  return "${s / 60}:${(s % 60).toString().padStart(2, '0')}.${(ms % 1000) / 100}"
}
