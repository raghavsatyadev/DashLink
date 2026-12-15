package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import io.github.raghavsatyadev.dashlink.telemetry.SunSchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Decides when night mode should be active using:
 * 1. Ambient light sensor (`TYPE_LIGHT` < 12 lux enter, > 35 lux exit),
 * 2. Camera AE exposure time (>= 1/30 s sustained for 6 s enter, < 1/60 s exit when no lux sensor),
 * 3. Optional astronomical sunset/sunrise via [SunSchedule],
 * with 15 s exit hysteresis so streetlamps and oncoming headlights do not flap day/night.
 */
class NightModeController(
  context: Context,
  private val scope: CoroutineScope,
  private val config: StateFlow<RecordingConfig>,
  private val coords: () -> Pair<Double, Double>,
  private val epochMs: () -> Long,
  private val onNightChanged: suspend (Boolean) -> Unit,
) {
  private val sensorManager = context.getSystemService(SensorManager::class.java)
  private val lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)

  @Volatile private var lastLux = Float.NaN
  @Volatile private var lastExposureNs = 0L
  @Volatile private var lastExposureIso = 0

  private var nightActive = false
  private var darkLuxSinceMs = 0L
  private var longExposureSinceMs = 0L
  private var brightSinceMs = 0L

  private var registered = false
  private var job: Job? = null

  private val lightListener =
    object : SensorEventListener {
      override fun onSensorChanged(event: SensorEvent) {
        if (event.values.isNotEmpty()) lastLux = event.values[0]
      }

      override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

  /** Receives throttled Camera2 capture exposure results from [CameraCaptureEngine]. */
  fun onExposure(exposureNs: Long, iso: Int) {
    lastExposureNs = exposureNs
    lastExposureIso = iso
  }

  fun start() {
    if (job != null) return
    if (lightSensor != null) {
      registered =
        runCatching {
          sensorManager?.registerListener(lightListener, lightSensor, SensorManager.SENSOR_DELAY_NORMAL) == true
        }.getOrDefault(false)
    }
    job =
      scope.launch {
        launch {
          config.collect { evaluate(SystemClock.elapsedRealtime()) }
        }
        while (isActive) {
          evaluate(SystemClock.elapsedRealtime())
          delay(EVAL_INTERVAL_MS)
        }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
    if (registered) {
      runCatching { sensorManager?.unregisterListener(lightListener) }
      registered = false
    }
    darkLuxSinceMs = 0L
    longExposureSinceMs = 0L
    brightSinceMs = 0L
    nightActive = false
  }

  private suspend fun evaluate(nowMs: Long) {
    val cfg = config.value
    val target =
      when (cfg.nightMode) {
        NightModeSetting.ALWAYS -> true
        NightModeSetting.OFF -> false
        NightModeSetting.AUTO -> evaluateAuto(cfg, nowMs)
      }
    if (target != nightActive) {
      nightActive = target
      Log.i(TAG, "night=$nightActive (mode=${cfg.nightMode}, lux=$lastLux, expMs=${lastExposureNs / 1_000_000L}, iso=$lastExposureIso)")
      onNightChanged(nightActive)
    }
  }

  private fun evaluateAuto(cfg: RecordingConfig, nowMs: Long): Boolean {
    val lux = lastLux
    val hasLux = !lux.isNaN()
    val expNs = lastExposureNs

    val scheduleDark =
      if (cfg.nightSunsetSchedule) {
        val (lat, lon) = coords()
        SunSchedule.isDark(lat, lon, epochMs())
      } else {
        false
      }

    if (!nightActive) {
      brightSinceMs = 0L
      if (scheduleDark) return true

      // Don't let shaded cabin lux force night mode when the road-facing camera sees bright daylight.
      val roadIsBright = expNs in 1L until EXIT_EXPOSURE_NS
      if (hasLux && lux < ENTER_LUX && !roadIsBright) {
        if (darkLuxSinceMs == 0L) darkLuxSinceMs = nowMs
        if (nowMs - darkLuxSinceMs >= ENTER_LUX_MS) return true
      } else {
        darkLuxSinceMs = 0L
      }

      if (expNs >= ENTER_EXPOSURE_NS) {
        if (longExposureSinceMs == 0L) longExposureSinceMs = nowMs
        if (nowMs - longExposureSinceMs >= ENTER_EXPOSURE_MS) return true
      } else {
        longExposureSinceMs = 0L
      }
      return false
    }

    // Currently in night mode: require sustained bright conditions to exit (hysteresis).
    darkLuxSinceMs = 0L
    longExposureSinceMs = 0L
    val brightEnough =
      when {
        scheduleDark -> false
        else -> (hasLux && lux > EXIT_LUX) || (expNs in 1L until EXIT_EXPOSURE_NS)
      }
    if (brightEnough) {
      if (brightSinceMs == 0L) brightSinceMs = nowMs
      if (nowMs - brightSinceMs >= EXIT_HYSTERESIS_MS) return false
    } else {
      brightSinceMs = 0L
    }
    return true
  }

  private companion object {
    const val TAG = "NightModeController"
    const val EVAL_INTERVAL_MS = 1_000L
    const val ENTER_LUX = 12f
    const val EXIT_LUX = 35f
    const val ENTER_LUX_MS = 5_000L
    const val ENTER_EXPOSURE_NS = 33_333_333L // 1/30 s
    const val EXIT_EXPOSURE_NS = 16_666_667L // 1/60 s
    const val ENTER_EXPOSURE_MS = 6_000L
    const val EXIT_HYSTERESIS_MS = 15_000L
  }
}
