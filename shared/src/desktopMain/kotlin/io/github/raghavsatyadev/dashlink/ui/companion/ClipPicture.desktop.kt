package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.loadVideoThumbnail
import io.github.raghavsatyadev.dashlink.editor.TelemetrySrt
import io.github.raghavsatyadev.dashlink.editor.findFfmpeg
import io.github.raghavsatyadev.dashlink.offload.localFileUri
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * The desktop picture. Nucleus's own surface needs its Tao window and leaves this app's window blank,
 * so the player only supplies sound and the clock and `ffmpeg` supplies the frames (it turns rotated
 * clips upright). Without ffmpeg, stills are decoded in-process and turned here: a few a second.
 */
@Composable
internal actual fun ClipPicture(player: VideoPlayerState, path: String, modifier: Modifier) {
  var frame by remember(path) { mutableStateOf<ImageBitmap?>(null) }
  val playing = player.isPlaying
  val ffmpeg = remember { findFfmpeg() }
  // Degrees the in-process stills still need turning; ffmpeg's frames arrive upright.
  val turn = remember(path) { if (ffmpeg == null) mp4Rotation(File(path)) else 0 }
  LaunchedEffect(player, path, playing) {
    fun position() = (player.sliderPos / 1000f * player.duration * 1000).toLong()
    if (playing && ffmpeg != null) {
      while (isActive) {
        stream(ffmpeg, path, position(), ::position) { frame = it }
        delay(RESTART_PAUSE_MS)
      }
    } else {
      val uri = localFileUri(path)
      snapshotFlow { position() }.distinctUntilChanged().conflate().collect { ms ->
        val still = if (ffmpeg != null) still(ffmpeg, path, ms) else loadVideoThumbnail(uri, ms, FRAME_WIDTH)
        still?.let { frame = it }
      }
    }
  }
  Box(modifier.background(Color.Black)) {
    frame?.let {
      val turned =
        Modifier.fillMaxSize().graphicsLayer {
          rotationZ = turn.toFloat()
          // On its side, the 16:9 picture has to shrink to the box's height.
          if (turn % 180 != 0) (size.height / size.width).let { fit -> scaleX = fit; scaleY = fit }
        }
      Image(it, contentDescription = null, modifier = turned, contentScale = ContentScale.Fit)
    }
    Subtitle(player, Modifier.align(Alignment.BottomCenter))
  }
}

/** `ffmpeg` writing upright, letterboxed raw frames of [path] from [fromMs] to its output. */
private fun frames(ffmpeg: File, path: String, fromMs: Long, rate: String, vararg more: String): Process {
  val size = "$FRAME_WIDTH:$FRAME_HEIGHT"
  return ProcessBuilder(
      ffmpeg.absolutePath, "-v", "error", "-nostdin", "-ss", String.format(Locale.ROOT, "%.3f", fromMs / 1000.0),
      "-i", path, "-an", "-vf", "${rate}scale=$size:force_original_aspect_ratio=decrease,pad=$size:-1:-1", *more,
      "-f", "rawvideo", "-pix_fmt", "bgra", "pipe:1",
    )
    .redirectError(ProcessBuilder.Redirect.DISCARD)
    .start()
}

/** The one frame at [ms], or null past the end. */
private suspend fun still(ffmpeg: File, path: String, ms: Long): ImageBitmap? =
  withContext(Dispatchers.IO) {
    val process = frames(ffmpeg, path, ms, "", "-frames:v", "1")
    try {
      val pixels = process.inputStream.readNBytes(FRAME_BYTES)
      if (pixels.size == FRAME_BYTES) Bitmap().filled(pixels) else null
    } finally {
      process.destroyForcibly()
    }
  }

/**
 * Plays frames from [fromMs], keeping to the player's clock: early frames wait, late ones are
 * dropped. Returns at the end of the file or when the player has jumped somewhere else.
 */
private suspend fun stream(ffmpeg: File, path: String, fromMs: Long, position: () -> Long, onFrame: (ImageBitmap) -> Unit) =
  coroutineScope {
    val process = frames(ffmpeg, path, fromMs, "fps=$FPS,")
    // A blocked pipe read ignores cancellation: killing ffmpeg ends it. Undispatched, so a cancel
    // that comes at once still finds it waiting.
    val killer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { process.destroyForcibly() } }
    // The player reports its position about ten times a second: run the clock on between reports.
    var reported = position()
    var reportedAt = System.nanoTime()
    fun clock(): Long {
      val now = position()
      if (now != reported) {
        reported = now
        reportedAt = System.nanoTime()
      }
      return reported + ((System.nanoTime() - reportedAt) / 1_000_000).coerceAtMost(MAX_RUN_ON_MS)
    }
    try {
      val input = DataInputStream(process.inputStream)
      val pixels = ByteArray(FRAME_BYTES)
      // Reused in turn, so playing doesn't pile up native memory; three keeps the one on screen intact.
      val ring = Array(3) { Bitmap() }
      var shown = 0
      var n = 0
      while (true) {
        try {
          withContext(Dispatchers.IO) { input.readFully(pixels) }
        } catch (_: IOException) {
          break
        }
        val at = fromMs + n++ * 1000L / FPS
        if (clock() !in at - SEEK_BACK_MS..at + SEEK_AHEAD_MS) break
        while (at - clock() in EARLY_MS..SEEK_BACK_MS) delay(5)
        // Late frames are dropped, but not all of them: a slow decode still moves the picture.
        if (clock() - at < LATE_MS || n % SHOW_AT_LEAST == 0) onFrame(ring[shown++ % ring.size].filled(pixels))
      }
    } finally {
      killer.cancel()
      process.destroyForcibly()
    }
  }

private fun Bitmap.filled(bgra: ByteArray): ImageBitmap {
  installPixels(ImageInfo(FRAME_WIDTH, FRAME_HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE), bgra, FRAME_WIDTH * 4)
  return asComposeImageBitmap()
}

/** The telemetry line at the playhead (Nucleus draws it only in its own surface). */
@Composable
private fun Subtitle(player: VideoPlayerState, modifier: Modifier) {
  val source = player.currentSubtitleTrack?.src?.takeIf { player.subtitlesEnabled }
  val cues by
    produceState(emptyList(), source) {
      value =
        source?.let { withContext(Dispatchers.IO) { runCatching { TelemetrySrt.parse(File(URI(it)).readText()) }.getOrNull() } }.orEmpty()
    }
  val ms = (player.sliderPos / 1000f * player.duration * 1000).toLong()
  val text = cues.firstOrNull { ms >= it.startMs && ms < it.endMs }?.text ?: return
  Text(
    text,
    modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp),
    color = Color.White,
    style = MaterialTheme.typography.labelLarge,
  )
}

private const val FRAME_WIDTH = 960
private const val FRAME_HEIGHT = 540
private const val FRAME_BYTES = FRAME_WIDTH * FRAME_HEIGHT * 4
private const val FPS = 30
private const val MAX_RUN_ON_MS = 150L
private const val SEEK_BACK_MS = 1000L
private const val SEEK_AHEAD_MS = 1500L
private const val LATE_MS = 100L
private const val EARLY_MS = 15L
private const val SHOW_AT_LEAST = 10
private const val RESTART_PAUSE_MS = 100L
