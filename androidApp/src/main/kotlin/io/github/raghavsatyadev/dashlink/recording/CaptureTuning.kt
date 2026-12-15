package io.github.raghavsatyadev.dashlink.recording

import android.hardware.camera2.CaptureRequest
import android.util.Range
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop

/**
 * Every Camera2 request option the dashcam sets, in one value. `setCaptureRequestOptions` replaces
 * the whole bundle, so fps (thermal), night AE range, noise reduction and edge mode must always be
 * sent together from here, never piecemeal.
 */
data class CaptureTuning(
  /** Target frame rate (profile fps, 24 at T2, 15 parked). */
  val fps: Int,
  /** Active night rung; null in daylight. BOOST is a CameraX switch, not a request option. */
  val night: NightLadder? = null,
  /** Thermal T1+: night noise reduction drops from HIGH_QUALITY to FAST. */
  val warm: Boolean = false,
)

/** Builds the request options for [t] using only AE fps ranges the camera reports in [ranges]. */
@OptIn(ExperimentalCamera2Interop::class)
internal fun captureOptions(t: CaptureTuning, ranges: List<Range<Int>>): CaptureRequestOptions {
  val range =
    when (t.night) {
      NightLadder.EXPOSURE -> nightRange(ranges, t.fps)
      NightLadder.CAPPED -> cappedRange(ranges, t.fps)
      else -> null
    } ?: pickRange(ranges, t.fps)
  val b = CaptureRequestOptions.Builder().setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
  if (t.night == NightLadder.EXPOSURE || t.night == NightLadder.CAPPED) {
    val nr = if (t.warm) CaptureRequest.NOISE_REDUCTION_MODE_FAST else CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY
    b.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, nr)
    b.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
  }
  return b.build()
}

/** Fixed range at [fps] if offered, else the tightest range whose upper bound is [fps]. */
internal fun pickRange(ranges: List<Range<Int>>, fps: Int): Range<Int> =
  ranges.firstOrNull { it.lower == fps && it.upper == fps }
    ?: ranges.filter { it.upper == fps }.maxByOrNull { it.lower }
    ?: ranges.filter { it.upper <= fps }.maxByOrNull { it.upper * 100 + it.lower }
    ?: Range(fps, fps)

/**
 * Tier B: let AE slow down to ~10 fps (about 1/10 s exposures) but not further, topping out at 24
 * (or the target if lower). Prefers a range whose floor is 8-15 and whose ceiling is closest to it.
 */
internal fun nightRange(ranges: List<Range<Int>>, fps: Int): Range<Int>? {
  val ceiling = minOf(NIGHT_MAX_FPS, fps)
  return ranges
    .filter { it.lower in 8..15 && it.upper <= fps }
    .minByOrNull { kotlin.math.abs(it.upper - ceiling) * 100 + kotlin.math.abs(it.lower - NIGHT_MIN_FPS) }
}

/** Tier C: floor of 24-30 fps keeps every exposure at 1/24-1/30 s or faster (sharper plates). */
internal fun cappedRange(ranges: List<Range<Int>>, fps: Int): Range<Int>? =
  ranges.filter { it.lower in CAP_MIN_FPS..fps && it.upper <= fps }.minByOrNull { it.lower * 100 + it.upper }

private const val NIGHT_MIN_FPS = 10
private const val NIGHT_MAX_FPS = 24
private const val CAP_MIN_FPS = 24
