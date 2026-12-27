package io.github.raghavsatyadev.dashlink.editor

import io.github.raghavsatyadev.dashlink.offload.LocalClip

/** A rectangle in 0..1 frame coordinates, origin top-left. */
data class NormRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
  val width: Float
    get() = right - left

  val height: Float
    get() = bottom - top

  /** This rect expressed inside [frame] (e.g. an overlay inside the crop), clamped to 0..1. */
  fun relativeTo(frame: NormRect): NormRect =
    NormRect(
      ((left - frame.left) / frame.width).coerceIn(0f, 1f),
      ((top - frame.top) / frame.height).coerceIn(0f, 1f),
      ((right - frame.left) / frame.width).coerceIn(0f, 1f),
      ((bottom - frame.top) / frame.height).coerceIn(0f, 1f),
    )

  companion object {
    val Full = NormRect(0f, 0f, 1f, 1f)

    /** The largest centred rect with [aspect] (w/h) in a [sourceAspect] frame, shifted by pan 0..1. */
    fun forAspect(aspect: Float, sourceAspect: Float, panX: Float = 0.5f, panY: Float = 0.5f): NormRect {
      val rel = aspect / sourceAspect
      val (w, h) = if (rel >= 1f) 1f to 1f / rel else rel to 1f
      val l = (1f - w) * panX
      val t = (1f - h) * panY
      return NormRect(l, t, l + w, t + h)
    }
  }
}

enum class CropAspect(val label: String, val ratio: Float?) {
  Free("Freeform", null),
  Wide("16:9", 16f / 9f),
  Tall("9:16", 9f / 16f),
  Square("1:1", 1f),
}

enum class OverlayShape(val label: String) {
  Rectangle("Rectangle"),
  Square("Square"),
  Circle("Circle"),
}

enum class OverlayStyle(val label: String) {
  /** A coloured border that draws the eye (a plate, a hazard). */
  Highlight("Highlight"),
  /** Privacy blur over faces or plates. */
  Blur("Blur"),
  /** An opaque privacy mask. */
  Solid("Solid mask"),
}

/** A shape shown between [startMs] and [endMs] of the ORIGINAL clip, placed in original-frame [rect]. */
data class TimedOverlay(val shape: OverlayShape, val style: OverlayStyle, val rect: NormRect, val startMs: Long, val endMs: Long)

/** How strongly [OverlayStyle.Blur] hides a region: the preview and the Android export agree on it. */
object PrivacyBlur {
  /**
   * Pixels averaged into one blur step. A fifth of the region's short side leaves a face about five
   * steps wide; the frame-based floor hides small text under a small or flat shape.
   */
  fun cell(regionShortSide: Float, frameShortSide: Float): Float = maxOf(regionShortSide / 5f, frameShortSide / 60f)
}

/** Everything the exporter renders into a new copy. Times are on the original clip's timeline. */
data class EditSpec(
  val trimStartMs: Long,
  val trimEndMs: Long,
  val crop: NormRect = NormRect.Full,
  val overlays: List<TimedOverlay> = emptyList(),
  val burnTelemetry: Boolean = false,
  val stripGpsSpeed: Boolean = true,
) {
  val durationMs: Long
    get() = (trimEndMs - trimStartMs).coerceAtLeast(0)

  /**
   * Overlays as exporters need them: times shifted to the trimmed copy (which starts at 0) and rects
   * placed inside the crop. Overlays entirely outside the trim are dropped.
   */
  fun overlaysForOutput(): List<TimedOverlay> =
    overlays.mapNotNull { o ->
      val s = (o.startMs - trimStartMs).coerceAtLeast(0)
      val e = (o.endMs - trimStartMs).coerceAtMost(durationMs)
      if (e <= s) null else o.copy(rect = o.rect.relativeTo(crop), startMs = s, endMs = e)
    }

  /** Telemetry cues shifted to the trimmed copy, GPS/speed removed when [stripGpsSpeed]. */
  fun telemetryForOutput(cues: List<SrtCue>): List<SrtCue> =
    cues.mapNotNull { c ->
      val s = (c.startMs - trimStartMs).coerceAtLeast(0)
      val e = (c.endMs - trimStartMs).coerceAtMost(durationMs)
      val text = if (stripGpsSpeed) TelemetrySrt.stripGpsSpeed(c.text) else c.text
      if (e <= s || text.isBlank()) null else SrtCue(s, e, text)
    }
}

sealed interface ExportState {
  data object Idle : ExportState

  data class Running(val progress: Float) : ExportState

  data class Done(val path: String) : ExportState

  data class Failed(val message: String) : ExportState
}

/** Renders an [EditSpec] into a NEW file under `edited/`; originals are never opened for writing. */
interface VideoExporter {
  /** Null when export works here; otherwise a message for the UI (e.g. ffmpeg not on PATH). */
  fun unavailableReason(): String?

  /** Exports and returns the new copy's path. */
  suspend fun export(clip: LocalClip, spec: EditSpec, onProgress: (Float) -> Unit): String
}

const val EVIDENCE_NOTICE =
  "Saved as a new copy — the original clip and its SHA-256 hash are never altered, in case law " +
    "enforcement or insurance requires the unedited original as evidence."
