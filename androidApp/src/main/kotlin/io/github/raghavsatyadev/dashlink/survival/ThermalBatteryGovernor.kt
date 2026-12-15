package io.github.raghavsatyadev.dashlink.survival

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.dashlink.recording.ThermalTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the governor wants the recording session to do. */
data class GovernorState(
  val tier: ThermalTier = ThermalTier.T0,
  val thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE,
  val headroom: Float = Float.NaN,
  val batteryPercent: Int = -1,
  val batteryTempC: Float = Float.NaN,
  val charging: Boolean = false,
  /** Battery below the cutoff for the current mode (driving 15%, parking 40%), with +5% hysteresis. */
  val batteryLow: Boolean = false,
)

/**
 * Keeps an old phone on a hot dashboard alive. Inputs: the platform thermal status listener (API
 * 29+), `getThermalHeadroom(30)` (API 30+) and battery temperature/level from the sticky
 * `ACTION_BATTERY_CHANGED`. The tier is the worst of the three; it rises at once and falls only
 * after [COOL_DOWN_MS] below the threshold (T3 needs < 42 °C for that long).
 */
class ThermalBatteryGovernor(
  private val context: Context,
  private val scope: CoroutineScope,
  /** Current battery cutoff in percent; the session switches it between driving and parking. */
  private val cutoffPercent: () -> Int,
) {
  private val power = context.getSystemService(PowerManager::class.java)
  private val _state = MutableStateFlow(GovernorState())
  val state: StateFlow<GovernorState> = _state.asStateFlow()

  private var thermalStatus = PowerManager.THERMAL_STATUS_NONE
  private var headroom = Float.NaN
  private var tempC = Float.NaN
  private var percent = -1
  private var charging = false
  private var batteryLow = false
  private var tier = ThermalTier.T0
  /** When the raw tier first dropped below the current tier; 0 while it is not lower. */
  private var coolSinceMs = 0L
  private var pollJob: Job? = null

  private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
    thermalStatus = status
    recompute()
  }

  private val batteryReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) = onBattery(intent)
    }

  fun start() {
    power.addThermalStatusListener(ContextCompat.getMainExecutor(context), thermalListener)
    thermalStatus = power.currentThermalStatus
    val sticky =
      ContextCompat.registerReceiver(
        context,
        batteryReceiver,
        IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    sticky?.let(::onBattery)
    // Headroom forecasts throttling before the status flips, and lets a hot tier relax on time.
    pollJob =
      scope.launch {
        while (isActive) {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            headroom = runCatching { power.getThermalHeadroom(HEADROOM_FORECAST_S) }.getOrDefault(Float.NaN)
          }
          recompute()
          delay(POLL_MS)
        }
      }
  }

  fun stop() {
    pollJob?.cancel()
    runCatching { power.removeThermalStatusListener(thermalListener) }
    runCatching { context.unregisterReceiver(batteryReceiver) }
  }

  /** Re-evaluate the battery cutoff right away (driving <-> parking switch). */
  fun refresh() = recompute()

  private fun onBattery(intent: Intent) {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
    if (level >= 0) percent = level * 100 / scale
    val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    if (tenths != Int.MIN_VALUE) tempC = tenths / 10f
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    charging = plugged != 0
    recompute()
  }

  @Synchronized
  private fun recompute() {
    val raw = maxOf(statusTier(thermalStatus), tempTier(tempC), headroomTier(headroom))
    val now = SystemClock.elapsedRealtime()
    when {
      raw > tier -> {
        Log.w(TAG, "tier $tier -> $raw (status=$thermalStatus temp=$tempC headroom=$headroom)")
        tier = raw
        coolSinceMs = 0
      }
      raw < tier && canRelax() -> {
        if (coolSinceMs == 0L) coolSinceMs = now
        if (now - coolSinceMs >= COOL_DOWN_MS) {
          Log.i(TAG, "tier $tier -> $raw after cool-down")
          tier = raw
          coolSinceMs = 0
        }
      }
      else -> coolSinceMs = 0
    }

    val cutoff = cutoffPercent()
    batteryLow =
      when {
        // On car power the level only climbs; never stop a powered dashcam for battery.
        percent < 0 || charging -> false
        batteryLow -> percent < cutoff + HYSTERESIS_PERCENT
        else -> percent <= cutoff
      }
    _state.value = GovernorState(tier, thermalStatus, headroom, percent, tempC, charging, batteryLow)
  }

  /** T3 only relaxes once the battery is back under 42 °C (or the reading is unavailable). */
  private fun canRelax(): Boolean = tier != ThermalTier.T3 || tempC.isNaN() || tempC < T1_TEMP

  companion object {
    private const val TAG = "ThermalGovernor"
    const val COOL_DOWN_MS = 2 * 60_000L
    private const val POLL_MS = 30_000L
    private const val HEADROOM_FORECAST_S = 30
    private const val HYSTERESIS_PERCENT = 5
    const val T1_TEMP = 42f
    const val T2_TEMP = 45f
    const val T3_TEMP = 49f

    fun statusTier(status: Int): ThermalTier =
      when {
        status >= PowerManager.THERMAL_STATUS_CRITICAL -> ThermalTier.T3
        status >= PowerManager.THERMAL_STATUS_SEVERE -> ThermalTier.T2
        status >= PowerManager.THERMAL_STATUS_MODERATE -> ThermalTier.T1
        else -> ThermalTier.T0
      }

    fun tempTier(tempC: Float): ThermalTier =
      when {
        tempC.isNaN() -> ThermalTier.T0
        tempC >= T3_TEMP -> ThermalTier.T3
        tempC >= T2_TEMP -> ThermalTier.T2
        tempC >= T1_TEMP -> ThermalTier.T1
        else -> ThermalTier.T0
      }

    /**
     * Headroom 1.0 = throttling starts; only used to step in early, never to reach T3 alone.
     * T1 needs 0.95: emulators (and some idle phones) report ~0.9 at room temperature.
     */
    fun headroomTier(headroom: Float): ThermalTier =
      when {
        headroom.isNaN() -> ThermalTier.T0
        headroom >= 1.0f -> ThermalTier.T2
        headroom >= 0.95f -> ThermalTier.T1
        else -> ThermalTier.T0
      }
  }
}
