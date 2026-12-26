@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.github.raghavsatyadev.dashlink.nav.CameraLens
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.DashcamLinkState
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.ActionBar
import io.github.raghavsatyadev.dashlink.ui.common.DashPreview
import io.github.raghavsatyadev.dashlink.ui.common.DashScaffold
import io.github.raghavsatyadev.dashlink.ui.common.LivePreviewSurface
import io.github.raghavsatyadev.dashlink.ui.common.PhaseNote
import io.github.raghavsatyadev.dashlink.ui.common.RecRed

/** Low-latency preview from one lens; switching lenses swaps the stream, not the screen. */
@Composable
fun LiveViewScreen(
  dashcam: Dashcam,
  lens: CameraLens,
  onLens: (CameraLens) -> Unit,
  onSaveClip: () -> Unit,
  onBack: () -> Unit,
  liveFrame: ImageBitmap? = null,
  statusNote: String? = null,
) {
  val linkLabel = if (dashcam.link == DashcamLinkState.Connected) dashcam.transport.label else dashcam.link.label
  DashScaffold(
    title = "Live",
    subtitle = "${dashcam.name} · $linkLabel",
    onBack = onBack,
    bottomBar = { ActionBar("Save event", onSaveClip) },
  ) {
    LivePreviewSurface(liveFrame, "${lens.label} camera") {
      val isLive = liveFrame != null && dashcam.link == DashcamLinkState.Connected
      val statusDot = if (isLive) RecRed else Color(0xFF9CA3AF)
      val statusLabel =
        when {
          isLive -> "LIVE"
          dashcam.link == DashcamLinkState.Offline -> "OFFLINE"
          else -> "CONNECTING"
        }
      // A dark pill keeps the white status readable over a bright picture.
      Surface(
        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.62f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
      ) {
        Row(
          Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Box(Modifier.size(8.dp).background(statusDot, CircleShape))
          Text(statusLabel, color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
      }
    }
    if (dashcam.lenses.size > 1) {
      Row(
        Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
      ) {
        dashcam.lenses.forEachIndexed { index, l ->
          ToggleButton(
            checked = l == lens,
            onCheckedChange = { onLens(l) },
            modifier = Modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton },
            shapes =
              when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                dashcam.lenses.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
              },
          ) {
            Text(l.label)
          }
        }
      }
    }
    val note =
      statusNote
        ?: if (liveFrame == null) {
          "Waiting for encrypted live frames from ${dashcam.name}."
        } else {
          null
        }
    if (note != null) PhaseNote(note)
  }
}

@Preview
@Composable
private fun LiveViewLightPreview() =
  DashPreview(dark = false) { LiveViewScreen(SampleData.dashcams[0], CameraLens.Front, {}, {}, {}) }

@Preview
@Composable
private fun LiveViewDarkPreview() =
  DashPreview(dark = true) { LiveViewScreen(SampleData.dashcams[0], CameraLens.Cabin, {}, {}, {}) }
