package io.github.raghavsatyadev.dashlink.triggers

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.SystemClock
import android.util.Log
import io.github.raghavsatyadev.dashlink.recording.EventReason
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 50 Hz G-sensor impact detector:
 * - Prefers `TYPE_LINEAR_ACCELERATION` (falls back to high-pass filtered `TYPE_ACCELEROMETER`)
 * - Tracks gravity direction (`TYPE_GRAVITY` or low-pass accel) to separate vertical pothole bumps
 *   from horizontal collisions regardless of windshield mount orientation
 * - Sharp impulse (< 150 ms) >= 2.5 g while driving, >= 1.2 g while parked
 * - Rejects vertical-only Z/gravity-axis pothole spikes (< 2.0 g horizontal) while moving
 * - Arms `TYPE_SIGNIFICANT_MOTION` one-shot wake trigger while parked.
 */
class ImpactDetector(
  context: Context,
  private val config: () -> RecordingConfig,
  private val onGForce: (Float) -> Unit,
  private val onMotionSample: () -> Unit,
  private val onTrigger: (EventReason) -> Unit,
) {
  private val sensorManager = context.getSystemService(SensorManager::class.java)
  private val linearSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
  private val accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
  private val gravitySensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
  private val sigMotionSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)

  @Volatile private var parked = false
  @Volatile private var started = false

  // Low-pass gravity estimate (m/s^2), updated from TYPE_GRAVITY or TYPE_ACCELEROMETER.
  private var gravInit = false
  private var gx = 0f
  private var gy = 0f
  private var gz = SensorManager.GRAVITY_EARTH

  // Impulse tracking state (sensor callback thread).
  private var impulseActive = false
  private var impulseTooLong = false
  private var impulseStartMs = 0L
  private var lastAboveMs = 0L
  private var peakTotalG = 0f
  private var peakHorizG = 0f
  private var peakVertG = 0f
  private var lastImpactMs = 0L
  private var lastWakeMs = 0L
  @Volatile private var sigMotionArmed = false

  private val sensorListener =
    object : SensorEventListener {
      override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
          Sensor.TYPE_GRAVITY -> {
            gx = event.values[0]
            gy = event.values[1]
            gz = event.values[2]
            gravInit = true
          }
          Sensor.TYPE_LINEAR_ACCELERATION -> processLinear(event.values[0], event.values[1], event.values[2])
          Sensor.TYPE_ACCELEROMETER -> {
            val ax = event.values[0]
            val ay = event.values[1]
            val az = event.values[2]
            if (!gravInit) {
              gx = ax
              gy = ay
              gz = az
              gravInit = true
              return
            }
            gx = GRAV_ALPHA * gx + (1f - GRAV_ALPHA) * ax
            gy = GRAV_ALPHA * gy + (1f - GRAV_ALPHA) * ay
            gz = GRAV_ALPHA * gz + (1f - GRAV_ALPHA) * az
            processLinear(ax - gx, ay - gy, az - gz)
          }
        }
      }

      override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

  private val sigMotionListener =
    object : TriggerEventListener() {
      override fun onTrigger(event: TriggerEvent?) {
        sigMotionArmed = false
        if (!started || !parked) return
        val now = SystemClock.elapsedRealtime()
        if (config().impactEnabled && now - lastWakeMs >= WAKE_COOLDOWN_MS) {
          lastWakeMs = now
          Log.i(TAG, "significant motion while parked")
          onTrigger(EventReason.WAKE)
        }
        armSignificantMotion()
      }
    }

  fun start() {
    if (started) return
    started = true
    val sm = sensorManager ?: return
    if (linearSensor != null) {
      sm.registerListener(sensorListener, linearSensor, SAMPLE_PERIOD_US)
      if (gravitySensor != null) {
        sm.registerListener(sensorListener, gravitySensor, SensorManager.SENSOR_DELAY_NORMAL)
      }
    } else if (accelSensor != null) {
      sm.registerListener(sensorListener, accelSensor, SAMPLE_PERIOD_US)
    }
    if (parked) armSignificantMotion()
  }

  fun stop() {
    if (!started) return
    started = false
    runCatching { sensorManager?.unregisterListener(sensorListener) }
    disarmSignificantMotion()
    impulseActive = false
    gravInit = false
  }

  fun setParked(isParked: Boolean) {
    if (parked == isParked) return
    parked = isParked
    impulseActive = false
    if (!started) return
    if (isParked) armSignificantMotion() else disarmSignificantMotion()
  }

  private fun processLinear(lx: Float, ly: Float, lz: Float) {
    val totalMps2 = sqrt(lx * lx + ly * ly + lz * lz)
    val totalG = totalMps2 / GRAVITY
    onGForce(totalG)
    if (totalG >= MOVEMENT_HINT_G) onMotionSample()

    if (!config().impactEnabled) {
      impulseActive = false
      return
    }

    // Decompose into vertical (along gravity, or phone Z if gravity unknown) and horizontal plane.
    val vertMps2: Float
    if (gravInit) {
      val gNorm = sqrt(gx * gx + gy * gy + gz * gz)
      vertMps2 = if (gNorm > 1f) abs((lx * gx + ly * gy + lz * gz) / gNorm) else abs(lz)
    } else {
      vertMps2 = abs(lz)
    }
    val vertG = vertMps2 / GRAVITY
    val horizG = sqrt(max(0f, totalG * totalG - vertG * vertG))

    val nowMs = SystemClock.elapsedRealtime()
    val threshold = if (parked) PARKED_G else DRIVING_G

    if (totalG >= threshold) {
      if (!impulseActive) {
        impulseActive = true
        impulseTooLong = false
        impulseStartMs = nowMs
        lastAboveMs = nowMs
        peakTotalG = totalG
        peakHorizG = horizG
        peakVertG = vertG
      } else {
        lastAboveMs = nowMs
        if (totalG > peakTotalG) peakTotalG = totalG
        if (horizG > peakHorizG) peakHorizG = horizG
        if (vertG > peakVertG) peakVertG = vertG
        // Sustained > 150 ms above threshold (hard braking/cornering) is not a sharp collision impulse.
        if (nowMs - impulseStartMs > MAX_IMPULSE_MS) {
          impulseTooLong = true
        }
      }
      return
    }

    if (impulseActive && totalG < threshold * 0.5f) {
      val durationMs = lastAboveMs - impulseStartMs
      val tooLong = impulseTooLong
      val total = peakTotalG
      val horiz = peakHorizG
      val vert = peakVertG
      impulseActive = false
      impulseTooLong = false
      if (!tooLong && durationMs <= MAX_IMPULSE_MS) {
        // Reject vertical-only pothole spikes while driving when horizontal component is < 2 g.
        val verticalOnlyPothole = !parked && horiz < POTHOLE_HORIZ_G && vert > horiz * 2f
        if (!verticalOnlyPothole && nowMs - lastImpactMs >= IMPACT_COOLDOWN_MS) {
          lastImpactMs = nowMs
          Log.i(TAG, "impact detected: ${"%.2f".format(total)}g (horiz=${"%.2f".format(horiz)}g, dur=${durationMs}ms, parked=$parked)")
          onTrigger(EventReason.IMPACT)
        }
      }
    }
  }

  @Synchronized
  private fun armSignificantMotion() {
    if (!started || !parked) return
    val sensor = sigMotionSensor ?: return
    if (sigMotionArmed) return
    sigMotionArmed = runCatching { sensorManager?.requestTriggerSensor(sigMotionListener, sensor) == true }.getOrDefault(false)
  }

  @Synchronized
  private fun disarmSignificantMotion() {
    val sensor = sigMotionSensor ?: return
    if (!sigMotionArmed) return
    runCatching { sensorManager?.cancelTriggerSensor(sigMotionListener, sensor) }
    sigMotionArmed = false
  }

  private companion object {
    const val TAG = "ImpactDetector"
    const val SAMPLE_PERIOD_US = 20_000 // 50 Hz
    const val GRAVITY = SensorManager.GRAVITY_EARTH
    const val GRAV_ALPHA = 0.90f
    const val DRIVING_G = 2.5f
    const val PARKED_G = 1.2f
    const val POTHOLE_HORIZ_G = 2.0f
    const val MOVEMENT_HINT_G = 0.15f
    const val MAX_IMPULSE_MS = 150L
    const val IMPACT_COOLDOWN_MS = 3_000L
    const val WAKE_COOLDOWN_MS = 15_000L
  }
}
