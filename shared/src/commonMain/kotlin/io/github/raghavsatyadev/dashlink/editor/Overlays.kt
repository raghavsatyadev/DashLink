package io.github.raghavsatyadev.dashlink.editor

import kotlin.math.abs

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
  Solid("Black block"),
}

/** Where a moving shape is at [timeMs] of the clip: one point of its follow path. */
data class FollowPoint(val timeMs: Long, val rect: NormRect)

/**
 * A shape shown between [startMs] and [endMs] of the ORIGINAL clip, placed in original-frame
 * coordinates. It stays at [rect] unless [path] (sorted by time) says it moves. [face] is the number
 * of the automatically found face it hides, null for a shape added by hand. A shape that is not
 * [enabled] is neither previewed nor exported.
 */
data class TimedOverlay(
  val shape: OverlayShape,
  val style: OverlayStyle,
  val rect: NormRect,
  val startMs: Long,
  val endMs: Long,
  val path: List<FollowPoint> = emptyList(),
  val face: Int? = null,
  val enabled: Boolean = true,
) {
  /** The place and size at [ms]: straight lines between follow points, held still past the ends. */
  fun rectAt(ms: Long): NormRect {
    if (path.isEmpty()) return rect
    val found = path.binarySearchBy(ms) { it.timeMs }
    if (found >= 0) return path[found].rect
    val next = -found - 1
    if (next == 0) return path.first().rect
    if (next == path.size) return path.last().rect
    val a = path[next - 1]
    val b = path[next]
    val t = (ms - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
    fun mix(from: Float, to: Float) = from + (to - from) * t
    return NormRect(
      mix(a.rect.left, b.rect.left),
      mix(a.rect.top, b.rect.top),
      mix(a.rect.right, b.rect.right),
      mix(a.rect.bottom, b.rect.bottom),
    )
  }

  /** Puts the shape at [to] at [ms]: a new follow point if it follows something, else it just moves. */
  fun placed(ms: Long, to: NormRect): TimedOverlay = if (path.isEmpty()) copy(rect = to) else withPoint(ms, to)

  /** Adds a follow point, replacing any within [POINT_SNAP_MS] of it. */
  fun withPoint(ms: Long, at: NormRect): TimedOverlay =
    copy(path = (path.filter { abs(it.timeMs - ms) > POINT_SNAP_MS } + FollowPoint(ms, at)).sortedBy { it.timeMs })

  fun hasPointAt(ms: Long): Boolean = path.any { abs(it.timeMs - ms) <= POINT_SNAP_MS }

  /** Removes the follow points near [ms]; the last one leaves the shape standing where it was. */
  fun withoutPoint(ms: Long): TimedOverlay {
    val kept = path.filter { abs(it.timeMs - ms) > POINT_SNAP_MS }
    return copy(rect = if (kept.isEmpty()) rectAt(ms) else rect, path = kept)
  }

  companion object {
    const val POINT_SNAP_MS = 150L
  }
}

/** How strongly [OverlayStyle.Blur] hides a region: the preview and both exporters agree on it. */
object PrivacyBlur {
  /**
   * Pixels averaged into one blur step. A fifth of the region's short side leaves a face about five
   * steps wide; the frame-based floor hides small text under a small or flat shape.
   */
  fun cell(regionShortSide: Float, frameShortSide: Float): Float = maxOf(regionShortSide / 5f, frameShortSide / 60f)
}
