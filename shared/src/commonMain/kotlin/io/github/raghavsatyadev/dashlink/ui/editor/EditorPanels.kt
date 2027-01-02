package io.github.raghavsatyadev.dashlink.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.appkit.energy.EnergyBar
import io.github.raghavsatyadev.appkit.energy.EnergyChip
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergyRow
import io.github.raghavsatyadev.appkit.energy.EnergySlider
import io.github.raghavsatyadev.appkit.energy.EnergySwitch
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.editor.CropAspect
import io.github.raghavsatyadev.dashlink.editor.ExportState
import io.github.raghavsatyadev.dashlink.editor.NormRect
import io.github.raghavsatyadev.dashlink.ui.companion.EvidenceBanner

private const val MIN_SPAN = 0.02f

@Composable
fun TrimPanel(state: ClipEditorState) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    LabeledRange("Trim window", state.trim) { state.trim = it }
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
fun ExportPanel(state: ClipEditorState, hasTelemetry: Boolean) {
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
    when (val e = state.export) {
      ExportState.Idle -> Unit
      is ExportState.Running -> {
        Text("Saving a new copy… ${(e.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
        EnergyBar(progress = { e.progress }, hue = EnergyHue.Coral, modifier = Modifier.fillMaxWidth())
      }
      is ExportState.Done -> Text("Saved: ${e.path}", style = MaterialTheme.typography.bodyMedium)
      is ExportState.Failed -> Text("Couldn't save: ${e.message}", color = MaterialTheme.colorScheme.error)
    }
    EvidenceBanner()
  }
}

@Composable
internal fun <T> ChipRow(items: List<T>, label: (T) -> String, selected: T, onSelect: (T) -> Unit) {
  Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items.forEach { EnergyChip(selected = it == selected, onClick = { onSelect(it) }) { Text(label(it)) } }
  }
}

@Composable
internal fun LabeledSlider(label: String, value: Float, onChange: (Float) -> Unit) {
  Text(label, style = MaterialTheme.typography.labelLarge)
  EnergySlider(
    value = value,
    onValueChange = onChange,
    valueRange = 0.05f..1f,
    height = 48.dp,
    modifier =
      Modifier.fillMaxWidth().semantics {
        contentDescription = label
        stateDescription = "${(value * 100f).toInt()} percent"
      },
  )
}

@Composable
internal fun LabeledRange(label: String, value: ClosedFloatingPointRange<Float>, onChange: (ClosedFloatingPointRange<Float>) -> Unit) {
  Text(label, style = MaterialTheme.typography.labelLarge)
  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text("Start", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      EnergySlider(
        value = value.start,
        onValueChange = { s -> onChange(s.coerceAtMost(value.endInclusive - MIN_SPAN)..value.endInclusive) },
        valueRange = 0f..1f,
        height = 48.dp,
        modifier =
          Modifier.fillMaxWidth().semantics {
            contentDescription = "$label start"
            stateDescription = "${(value.start * 100f).toInt()} percent"
          },
      )
    }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text("End", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      EnergySlider(
        value = value.endInclusive,
        onValueChange = { e -> onChange(value.start..e.coerceAtLeast(value.start + MIN_SPAN)) },
        valueRange = 0f..1f,
        height = 48.dp,
        modifier =
          Modifier.fillMaxWidth().semantics {
            contentDescription = "$label end"
            stateDescription = "${(value.endInclusive * 100f).toInt()} percent"
          },
      )
    }
  }
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
  GlassPanel(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
    EnergyRow(
      title = title,
      subtitle = body,
      trailing = { EnergySwitch(checked = checked, onCheckedChange = null, enabled = enabled) },
      modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    )
  }
}

/** m:ss.t for editor labels. */
fun clock(ms: Long): String {
  val s = ms / 1000
  return "${s / 60}:${(s % 60).toString().padStart(2, '0')}.${(ms % 1000) / 100}"
}
