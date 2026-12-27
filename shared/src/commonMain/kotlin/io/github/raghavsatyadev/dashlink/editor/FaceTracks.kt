package io.github.raghavsatyadev.dashlink.editor

/** The faces seen in one sampled frame, at [timeMs] of the original clip. */
data class FaceFrame(val timeMs: Long, val faces: List<NormRect>)

/**
 * Finds faces in a clip, on this device only. No platform supplies one yet: it needs a detector
 * library, and adding one is the owner's decision. Until then the editor offers follow points.
 */
interface FaceDetector {
  /** Samples [path] between [startMs] and [endMs] (about 10 frames a second) and returns every face. */
  suspend fun detect(path: String, startMs: Long, endMs: Long, onProgress: (Float) -> Unit): List<FaceFrame>
}

/** Turns per-frame detections into one moving shape per face. */
object FaceTracks {
  /** A face unseen for longer than this is a new track when it comes back. */
  private const val MAX_GAP_MS = 1500L
  /** Hidden a little before the first sighting and after the last: detectors are late at both ends. */
  private const val LEAD_MS = 300L

  fun link(frames: List<FaceFrame>, durationMs: Long, style: OverlayStyle = OverlayStyle.Blur): List<TimedOverlay> {
    val tracks = mutableListOf<MutableList<FollowPoint>>()
    frames.sortedBy { it.timeMs }.forEach { frame ->
      val open = tracks.filter { frame.timeMs - it.last().timeMs in 1..MAX_GAP_MS }
      // Best pairs first, so the order the detector lists faces in can't swap who is who.
      val pairs =
        open.indices
          .flatMap { t -> frame.faces.indices.map { f -> Triple(t, f, match(open[t].last().rect, frame.faces[f])) } }
          .filter { it.third > 0f }
          .sortedByDescending { it.third }
      val takenTracks = mutableSetOf<Int>()
      val takenFaces = mutableSetOf<Int>()
      pairs.forEach { (t, f, _) ->
        if (t !in takenTracks && f !in takenFaces) {
          open[t] += FollowPoint(frame.timeMs, frame.faces[f])
          takenTracks += t
          takenFaces += f
        }
      }
      frame.faces.indices.filter { it !in takenFaces }.forEach { tracks += mutableListOf(FollowPoint(frame.timeMs, frame.faces[it])) }
    }
    return tracks.mapIndexed { i, points ->
      // Gaps between sightings are covered: the path runs straight from one to the next.
      val path = points.map { FollowPoint(it.timeMs, padded(it.rect)) }
      TimedOverlay(
        shape = OverlayShape.Rectangle,
        style = style,
        rect = path.first().rect,
        startMs = (path.first().timeMs - LEAD_MS).coerceAtLeast(0),
        endMs = (path.last().timeMs + LEAD_MS).coerceAtMost(durationMs),
        path = path,
        face = i + 1,
      )
    }
  }

  /** Higher is more likely the same face; 0 means it is not. Overlap first, then closeness. */
  private fun match(a: NormRect, b: NormRect): Float {
    val w = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
    val h = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
    val both = w * h
    if (both > 0f) return 1f + both / (a.width * a.height + b.width * b.height - both)
    val dx = (a.left + a.right - b.left - b.right) / 2 / maxOf(a.width, b.width)
    val dy = (a.top + a.bottom - b.top - b.bottom) / 2 / maxOf(a.height, b.height)
    return (1.5f - kotlin.math.sqrt(dx * dx + dy * dy)).coerceAtLeast(0f) / 2
  }

  /** The border: a little larger than the face, with more room above for hair and hats. */
  private fun padded(r: NormRect) =
    NormRect(
      (r.left - r.width * 0.2f).coerceAtLeast(0f),
      (r.top - r.height * 0.25f).coerceAtLeast(0f),
      (r.right + r.width * 0.2f).coerceAtMost(1f),
      (r.bottom + r.height * 0.15f).coerceAtMost(1f),
    )
}
