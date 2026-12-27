package io.github.raghavsatyadev.dashlink.editor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4LocationData
import androidx.media3.effect.Crop
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Android export with Media3 Transformer: [MediaItem.ClippingConfiguration] for the trim, [Crop]
 * (even pixel sizes, so every encoder accepts it), [RegionBlurEffect] for privacy blurs, and
 * [OverlayEffect]s for the other shapes and burned-in telemetry. Reads the original, writes only a
 * new file under `edited/`.
 */
@OptIn(UnstableApi::class)
class Media3Exporter(context: Context) : VideoExporter {
  private val app = context.applicationContext

  override fun unavailableReason(): String? = null

  override suspend fun export(clip: LocalClip, spec: EditSpec, onProgress: (Float) -> Unit): String {
    require(spec.durationMs > 0) { "Clip duration is not ready yet" }
    val source = File(clip.path)
    require(source.isFile) { "The original clip is missing" }
    val out = withContext(Dispatchers.IO) { EditedCopies.newOutput(clip) }
    try {
      val cues = withContext(Dispatchers.IO) { EditedCopies.telemetry(clip, spec).takeIf { spec.burnTelemetry }.orEmpty() }
      suspend fun render(opaqueBlurs: Boolean) {
        val effects = withContext(Dispatchers.IO) { videoEffects(source, spec, cues, opaqueBlurs) }
        val edited = EditedMediaItem.Builder(item(source, spec)).setEffects(Effects(emptyList(), effects)).build()
        withContext(Dispatchers.Main) { run(edited, out, spec.stripGpsSpeed, onProgress) }
      }
      try {
        render(opaqueBlurs = false)
      } catch (e: ExportException) {
        if (e.errorCode != ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED || spec.blurs().isEmpty()) throw e
        // This device cannot run the blur shader: hide the same areas with opaque shapes instead.
        Log.w(TAG, "Video effects failed, trying again with opaque shapes instead of the blur", e)
        try {
          render(opaqueBlurs = true)
        } catch (again: ExportException) {
          throw IllegalStateException("This phone can't process this clip, so no copy was saved", again)
        }
      }
      withContext(Dispatchers.IO) { EditedCopies.writeTelemetrySidecar(clip, spec, out) }
      return out.absolutePath
    } catch (t: Throwable) {
      EditedCopies.discard(out)
      throw t
    }
  }

  private fun item(source: File, spec: EditSpec): MediaItem =
    MediaItem.Builder()
      .setUri(Uri.fromFile(source))
      .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(spec.trimStartMs).setEndPositionMs(spec.trimEndMs).build()
      )
      .build()

  private fun EditSpec.blurs() = overlaysForOutput().filter { it.style == OverlayStyle.Blur }

  /** Every shape is drawn on the original frame (where its rects are), then the crop, then telemetry. */
  private fun videoEffects(source: File, spec: EditSpec, cues: List<SrtCue>, opaqueBlurs: Boolean): List<Effect> {
    val effects = mutableListOf<Effect>()
    val blurs = spec.blurs()
    if (blurs.isNotEmpty()) {
      effects += if (opaqueBlurs) OverlayEffect(listOf(EditOverlay(blurs, emptyList()))) else RegionBlurEffect(blurs)
    }
    val shapes = spec.overlaysForOutput().filter { it.style != OverlayStyle.Blur }
    if (shapes.isNotEmpty()) effects += OverlayEffect(listOf(EditOverlay(shapes, emptyList())))
    if (spec.crop != NormRect.Full) effects += evenCrop(source, spec.crop)
    if (cues.isNotEmpty()) effects += OverlayEffect(listOf(EditOverlay(emptyList(), cues)))
    return effects
  }

  /** NDC crop snapped to even pixel edges of the (rotated) source frame. */
  private fun evenCrop(source: File, c: NormRect): Crop {
    val (w, h) = frameSize(source)
    fun even(v: Float, max: Int) = ((v * max).toInt() / 2 * 2).coerceIn(0, max)
    val l = even(c.left, w)
    val r = even(c.right, w).coerceAtLeast(l + 2)
    val t = even(c.top, h)
    val b = even(c.bottom, h).coerceAtLeast(t + 2)
    return Crop(2f * l / w - 1f, 2f * r / w - 1f, 1f - 2f * b / h, 1f - 2f * t / h)
  }

  private fun frameSize(source: File): Pair<Int, Int> {
    val mmr = MediaMetadataRetriever()
    return try {
      mmr.setDataSource(source.absolutePath)
      val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
      val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
      val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
      if (rot % 180 != 0) h to w else w to h
    } finally {
      mmr.release()
    }
  }

  /** Runs one export on the main looper, polling progress until it completes, fails or is cancelled. */
  private suspend fun run(item: EditedMediaItem, out: File, stripLocation: Boolean, onProgress: (Float) -> Unit) = coroutineScope {
    val muxer =
      InAppMp4Muxer.Factory { entries ->
        if (stripLocation) entries.removeAll { it is Mp4LocationData || (it is MdtaMetadataEntry && it.key.contains("location", true)) }
      }.setAttemptStreamableOutputEnabled(true)
    var transformer: Transformer? = null
    var completed = false
    val poll = launch {
      val holder = ProgressHolder()
      while (true) {
        if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
        delay(PROGRESS_MS)
      }
    }
    try {
      suspendCancellableCoroutine { cont ->
        val t =
          Transformer.Builder(app)
            .setLooper(Looper.getMainLooper())
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setMuxerFactory(muxer)
            .addListener(
              object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                  completed = true
                  if (cont.isActive) cont.resume(Unit)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                  completed = true
                  if (cont.isActive) cont.resumeWithException(exportException)
                }
              }
            )
            .build()
        transformer = t
        t.start(item, out.absolutePath)
      }
      onProgress(1f)
    } finally {
      poll.cancel()
      if (!completed) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
          runCatching { transformer?.cancel() }
        }
      }
    }
  }

  private companion object {
    const val TAG = "Media3Exporter"
    const val PROGRESS_MS = 250L
  }
}
