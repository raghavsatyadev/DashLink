package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.InstrumentCard

/** Progress of a "Park now" / "Resume" tap. [note] is why it failed, or null. */
data class ParkRequestState(val busy: Boolean = false, val note: String? = null)

/** Parks the dashcam from here, for cars whose USB stays powered, and resumes full recording. */
@Composable
internal fun ParkControlCard(
  parked: Boolean,
  stateLabel: String,
  request: ParkRequestState,
  onPark: (Boolean) -> Unit,
) {
  InstrumentCard {
    val padding = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
    // Large text leaves no room beside the button, so it goes below.
    if (LocalDensity.current.fontScale >= 1.3f) {
      Column(padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ParkControlText(parked, stateLabel, request.note)
        ParkControlButton(parked, request.busy, onPark, Modifier.fillMaxWidth())
      }
    } else {
      Row(padding, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        ParkControlText(parked, stateLabel, request.note, Modifier.weight(1f))
        ParkControlButton(parked, request.busy, onPark)
      }
    }
  }
}

@Composable
private fun ParkControlText(parked: Boolean, stateLabel: String, note: String?, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(
      if (parked) stateLabel.ifBlank { "Parked" } else "Leaving the car?",
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
    )
    Text(
      if (parked) "Full recording returns when the car moves." else "Park to stop full recording. It returns when the car moves.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (note != null) {
      Text(
        note,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.error,
      )
    }
  }
}

@Composable
private fun ParkControlButton(parked: Boolean, busy: Boolean, onPark: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  FilledTonalButton(
    onClick = { onPark(!parked) },
    enabled = !busy,
    modifier = modifier.heightIn(min = 48.dp),
    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
  ) {
    Icon(
      if (parked) DashIcons.Videocam else DashIcons.Pause,
      contentDescription = null,
      modifier = Modifier.padding(end = 8.dp).size(18.dp),
    )
    Text(
      when {
        busy -> if (parked) "Resuming" else "Parking"
        parked -> "Resume"
        else -> "Park now"
      },
      maxLines = 1,
      softWrap = false,
    )
  }
}

@Preview
@Composable
private fun ParkControlStatesLightPreview() = DashPreview(dark = false) { ParkControlStates() }

@Preview
@Composable
private fun ParkControlStatesDarkPreview() = DashPreview(dark = true) { ParkControlStates() }

@Composable
private fun ParkControlStates() =
  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    ParkControlCard(parked = false, stateLabel = "Recording", ParkRequestState()) {}
    ParkControlCard(parked = false, stateLabel = "Recording", ParkRequestState(busy = true)) {}
    ParkControlCard(parked = true, stateLabel = "Parked · motion watch", ParkRequestState()) {}
    ParkControlCard(parked = false, stateLabel = "Recording", ParkRequestState(note = "The car is moving, so it keeps recording")) {}
  }
