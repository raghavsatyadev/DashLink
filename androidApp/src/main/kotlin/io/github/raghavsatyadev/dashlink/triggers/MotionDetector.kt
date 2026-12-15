package io.github.raghavsatyadev.dashlink.triggers

import android.os.SystemClock
import android.util.Log
import io.github.raghavsatyadev.dashlink.recording.LumaSink
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Parked-mode visual motion detector on the existing CameraX `ImageAnalysis` Y plane (zero extra
 * camera stream):
 * - Downsamples luma to 160x120 upright at <= 5 fps
 * - Applies a 3x3 box blur
 * - Maintains a slow running background (`alpha = 0.05`)
 * - Evaluates only enabled 4x4 zones (16-bit mask from [RecordingConfig.motionZoneMask])
 * - Rejects > 25% global brightness jumps (clouds, headlights, AE shifts)
 * - Fires when >= 3 of the last 5 frames exceed the sensitivity's active-zone area threshold
 *   (Low default: 1.5%, Medium: 1.0%, High: 0.6%).
 */
class MotionDetector(
  private val config: () -> RecordingConfig,
  private val active: () -> Boolean,
  private val onMotion: () -> Unit,
) : LumaSink {
  private val raw = IntArray(PIXELS)
  private val blurred = FloatArray(PIXELS)
  private val background = FloatArray(PIXELS)
  private val hits = BooleanArray(WINDOW_SIZE)

  private var initialized = false
  private var hitCursor = 0
  private var hitCount = 0
  private var lastFrameNs = 0L
  private var lastTriggerMs = 0L

  @Synchronized
  fun reset() {
    initialized = false
    hitCursor = 0
    hitCount = 0
    hits.fill(false)
  }

  @Synchronized
  override fun onLuma(
    yPlane: ByteBuffer,
    width: Int,
    height: Int,
    rowStride: Int,
    pixelStride: Int,
    rotationDegrees: Int,
  ) {
    val cfg = config()
    if (!cfg.motionEnabled || !active()) {
      if (initialized) reset()
      return
    }
    val nowNs = SystemClock.elapsedRealtimeNanos()
    if (nowNs - lastFrameNs < MIN_INTERVAL_NS) return
    lastFrameNs = nowNs

    if (width <= 0 || height <= 0) return
    downsampleUpright(yPlane, width, height, rowStride, pixelStride, rotationDegrees)
    boxBlur3x3()

    if (!initialized) {
      System.arraycopy(blurred, 0, background, 0, PIXELS)
      initialized = true
      return
    }

    // Global brightness jump rejection (> 25% frame mean shift).
    var sumCur = 0.0
    var sumBg = 0.0
    for (i in 0 until PIXELS) {
      sumCur += blurred[i]
      sumBg += background[i]
    }
    val meanCur = (sumCur / PIXELS).toFloat()
    val meanBg = (sumBg / PIXELS).toFloat()
    val meanDiff = abs(meanCur - meanBg)
    val globalJump =
      meanDiff > GLOBAL_JUMP_ABS || (meanBg > MIN_MEAN_FOR_RATIO && meanDiff / meanBg > GLOBAL_JUMP_RATIO)
    if (globalJump) {
      // Re-adapt background quickly to the new exposure/lighting without firing a false alert.
      blendBackground(FAST_ADAPT_ALPHA)
      recordHit(false)
      return
    }

    val mask = cfg.motionZoneMask
    val sensitivity = cfg.motionSensitivity
    val deltaThresh = sensitivity.pixelDelta.toFloat()
    var activePx = 0
    var changedPx = 0

    for (y in 0 until GRID_H) {
      val zoneRow = (y * 4) / GRID_H
      val rowOffset = y * GRID_W
      for (x in 0 until GRID_W) {
        val zoneCol = (x * 4) / GRID_W
        val bit = 1 shl (zoneRow * 4 + zoneCol)
        if ((mask and bit) == 0) continue
        activePx++
        val idx = rowOffset + x
        if (abs(blurred[idx] - background[idx]) >= deltaThresh) changedPx++
      }
    }

    blendBackground(BG_ALPHA)

    val pct = if (activePx > 0) (changedPx * 100f) / activePx else 0f
    val isHit = activePx > 0 && pct >= sensitivity.areaPercent
    recordHit(isHit)

    if (hitCount >= REQUIRED_HITS) {
      val nowMs = SystemClock.elapsedRealtime()
      if (nowMs - lastTriggerMs >= COOLDOWN_MS) {
        lastTriggerMs = nowMs
        hits.fill(false)
        hitCount = 0
        Log.i(TAG, "motion detected (${"%.1f".format(pct)}% active zone, ${sensitivity.label})")
        onMotion()
      }
    }
  }

  private fun downsampleUpright(
    buf: ByteBuffer,
    srcW: Int,
    srcH: Int,
    rowStride: Int,
    pixelStride: Int,
    rotationDegrees: Int,
  ) {
    val limit = buf.limit()
    val rot = ((rotationDegrees % 360) + 360) % 360
    for (dy in 0 until GRID_H) {
      val rowOff = dy * GRID_W
      for (dx in 0 until GRID_W) {
        val sx: Int
        val sy: Int
        when (rot) {
          90 -> {
            sx = (dy * srcW) / GRID_H
            sy = ((GRID_W - 1 - dx) * srcH) / GRID_W
          }
          180 -> {
            sx = ((GRID_W - 1 - dx) * srcW) / GRID_W
            sy = ((GRID_H - 1 - dy) * srcH) / GRID_H
          }
          270 -> {
            sx = ((GRID_H - 1 - dy) * srcW) / GRID_H
            sy = (dx * srcH) / GRID_W
          }
          else -> {
            sx = (dx * srcW) / GRID_W
            sy = (dy * srcH) / GRID_H
          }
        }
        val pos = sy * rowStride + sx * pixelStride
        raw[rowOff + dx] = if (pos in 0 until limit) buf.get(pos).toInt() and 0xFF else 0
      }
    }
  }

  private fun boxBlur3x3() {
    for (y in 0 until GRID_H) {
      val y0 = (y - 1).coerceAtLeast(0) * GRID_W
      val y1 = y * GRID_W
      val y2 = (y + 1).coerceAtMost(GRID_H - 1) * GRID_W
      for (x in 0 until GRID_W) {
        val x0 = (x - 1).coerceAtLeast(0)
        val x2 = (x + 1).coerceAtMost(GRID_W - 1)
        val sum =
          raw[y0 + x0] + raw[y0 + x] + raw[y0 + x2] +
            raw[y1 + x0] + raw[y1 + x] + raw[y1 + x2] +
            raw[y2 + x0] + raw[y2 + x] + raw[y2 + x2]
        blurred[y1 + x] = sum / 9f
      }
    }
  }

  private fun blendBackground(alpha: Float) {
    val keep = 1f - alpha
    for (i in 0 until PIXELS) {
      background[i] = background[i] * keep + blurred[i] * alpha
    }
  }

  private fun recordHit(hit: Boolean) {
    if (hits[hitCursor]) hitCount--
    hits[hitCursor] = hit
    if (hit) hitCount++
    hitCursor = (hitCursor + 1) % WINDOW_SIZE
  }

  private companion object {
    const val TAG = "MotionDetector"
    const val GRID_W = 160
    const val GRID_H = 120
    const val PIXELS = GRID_W * GRID_H
    const val BG_ALPHA = 0.05f
    const val FAST_ADAPT_ALPHA = 0.25f
    const val GLOBAL_JUMP_RATIO = 0.25f
    const val GLOBAL_JUMP_ABS = 64f
    const val MIN_MEAN_FOR_RATIO = 16f
    const val WINDOW_SIZE = 5
    const val REQUIRED_HITS = 3
    const val MIN_INTERVAL_NS = 200_000_000L // <= 5 fps
    const val COOLDOWN_MS = 5_000L
  }
}
