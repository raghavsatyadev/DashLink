package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.InitialPlayerState
import dev.nucleusframework.mediaplayer.SubtitleTrack
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.rememberVideoPlayerState
import io.github.raghavsatyadev.appkit.energy.EnergyHue
import io.github.raghavsatyadev.appkit.energy.EnergyIconButton
import io.github.raghavsatyadev.appkit.energy.EnergySlider
import io.github.raghavsatyadev.appkit.energy.GlassPanel
import io.github.raghavsatyadev.dashlink.offload.localFileUri
import io.github.raghavsatyadev.dashlink.ui.common.DashIcons
import io.github.raghavsatyadev.dashlink.ui.common.VideoPlaceholder
import io.github.raghavsatyadev.dashlink.ui.common.tnum

/**
 * A Nucleus Media Player for a local `.mp4`, or null in `@Preview`s, sample mode and for clips that
 * are still only on the Dashcam (the caller then shows [VideoPlaceholder]).
 */
@Composable
fun rememberClipPlayer(path: String?): VideoPlayerState? {
  if (path == null || LocalInspectionMode.current) return null
  val state = rememberVideoPlayerState()
  LaunchedEffect(path) { state.openUri(localFileUri(path), InitialPlayerState.PAUSE) }
  return state
}

/** Shows the sibling telemetry `.srt` as subtitles while [enabled]. */
@Composable
fun TelemetrySubtitles(player: VideoPlayerState?, srtPath: String?, enabled: Boolean) {
  LaunchedEffect(player, srtPath, enabled) {
    if (player == null) return@LaunchedEffect
    if (enabled && srtPath != null) player.selectSubtitleTrack(SubtitleTrack("Telemetry", "en", localFileUri(srtPath)))
    else player.disableSubtitles()
  }
}

/** The [player]'s picture for the file at [path]; each platform draws it its own way. */
@Composable internal expect fun ClipPicture(player: VideoPlayerState, path: String, modifier: Modifier)

/**
 * 16:9 video area: the picture of [path], or a placeholder with [label]. [overlay] draws on top of both.
 * [capture] also records the player's picture, so the overlay can draw parts of it again (blurred).
 */
@Composable
fun ClipSurface(player: VideoPlayerState?, path: String?, label: String, modifier: Modifier = Modifier, capture: GraphicsLayer? = null, overlay: @Composable BoxScope.() -> Unit = {}) {
  if (player == null || path == null) {
    VideoPlaceholder(label, modifier) { overlay() }
    return
  }
  Box(modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp))) {
    ClipPicture(player, path, Modifier.fillMaxWidth().aspectRatio(16f / 9f).recordInto(capture))
    overlay()
    player.error?.let {
      GlassPanel(
        modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
        shape = RoundedCornerShape(14.dp),
        hue = EnergyHue.Coral,
        glow = { 0.45f },
      ) {
        Text("Can't play this clip: $it", Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
      }
    }
  }
}

private fun Modifier.recordInto(layer: GraphicsLayer?): Modifier =
  if (layer == null) this
  else
    drawWithContent {
      layer.record { this@drawWithContent.drawContent() }
      drawLayer(layer)
    }

/** Play/pause, a scrubber (0..1) and the time. Without a player it drives [fallbackPosition]. */
@Composable
fun PlayerControls(player: VideoPlayerState?, fallbackPosition: Float, onFallbackSeek: (Float) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    EnergyIconButton(onClick = { if (player?.isPlaying == true) player.pause() else player?.play() }, enabled = player != null) {
      Icon(if (player?.isPlaying == true) DashIcons.Pause else DashIcons.Play, contentDescription = if (player?.isPlaying == true) "Pause" else "Play")
    }
    val currentFraction = (player?.let { it.sliderPos / 1000f } ?: fallbackPosition).coerceIn(0f, 1f)
    val posSummary =
      player?.let { "${it.positionText} of ${it.durationText}" }
        ?: "${(currentFraction * 100f).toInt()} percent"
    EnergySlider(
      value = currentFraction,
      onValueChange = { v ->
        if (player == null) onFallbackSeek(v)
        else {
          player.userDragging = true
          player.sliderPos = v * 1000f
        }
      },
      onValueChangeFinished = {
        player?.let {
          it.userDragging = false
          it.seekTo(it.sliderPos)
        }
      },
      height = 48.dp,
      modifier =
        Modifier.weight(1f).semantics {
          contentDescription = "Playback position"
          stateDescription = posSummary
        },
    )
    if (player != null) Text("${player.positionText} / ${player.durationText}", style = MaterialTheme.typography.labelMedium.tnum())
  }
}
