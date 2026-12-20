package io.github.raghavsatyadev.dashlink.triggers

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.telemetry.TelemetrySample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Automatic Driving <-> Parking state machine:
 * - USB power connected or car Bluetooth connected -> `DRIVING` immediately.
 * - While `autoParking` is enabled:
 *   - Power lost for 30 s (without car BT) -> parked.
 *   - Car Bluetooth disconnected (without USB power, after 30 s grace) -> parked.
 * - Plugged in or on car Bluetooth never parks, however long the car stands still: a traffic jam must
 *   stay fully recorded. In a car whose USB stays powered, unplugging the phone parks it.
 * - GPS speed >= 2.0 m/s while parked -> resumes `DRIVING`.
 * - The Companion's "Park now" / "Resume recording" ([requestParked]) works with `autoParking` off too.
 *
 * Emits only `parked: Boolean`; `RecordingSession` maps `parked` + [RecordingConfig.parkingMode]
 * to `PARKING_BUFFERED` / `PARKING_TIMELAPSE` / `PARKING_LOW_BITRATE` / `PARKED_OFF`.
 */
class CarAutomation(
  private val context: Context,
  private val scope: CoroutineScope,
  private val config: StateFlow<RecordingConfig>,
  private val telemetry: () -> TelemetrySample,
  private val onParkedChanged: suspend (Boolean) -> Unit,
) {
  @Volatile private var charging = false
  @Volatile private var carBtConnected = false
  @Volatile private var powerLostAtMs = 0L
  @Volatile private var btLostAtMs = 0L
  @Volatile private var parked = false

  /** Parked from the Companion: stays parked even with `autoParking` off. */
  @Volatile private var manualPark = false

  /** Keeps two mode switches (each rebuilds the pipeline) from overlapping; the last one wins. */
  private val switchLock = Mutex()
  private var job: Job? = null

  fun start(initialCharging: Boolean, initialCarBt: Boolean) {
    if (job != null) return
    val now = SystemClock.elapsedRealtime()
    charging = initialCharging
    carBtConnected = initialCarBt
    powerLostAtMs = if (initialCharging) 0L else now
    btLostAtMs = 0L
    parked = false
    manualPark = false
    job =
      scope.launch {
        launch { config.collect { evaluate(SystemClock.elapsedRealtime()) } }
        while (isActive) {
          evaluate(SystemClock.elapsedRealtime())
          delay(TICK_MS)
        }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
    parked = false
    manualPark = false
  }

  fun onPowerChanged(isCharging: Boolean) {
    val now = SystemClock.elapsedRealtime()
    charging = isCharging
    if (isCharging) {
      powerLostAtMs = 0L
      scope.launch { setParked(false, "USB power connected") }
    } else {
      if (powerLostAtMs == 0L) powerLostAtMs = now
    }
  }

  fun onBluetoothChanged(connected: Boolean, device: BluetoothDevice?) {
    if (!CarBluetooth.matches(context, config.value, device)) return
    val now = SystemClock.elapsedRealtime()
    carBtConnected = connected
    if (connected) {
      btLostAtMs = 0L
      scope.launch { setParked(false, "car Bluetooth connected") }
    } else {
      btLostAtMs = now
    }
  }

  /**
   * Parks or resumes on the owner's request. Returns false (and does nothing) when asked to park a
   * moving car. After a manual resume the car parks again only once power or car Bluetooth is lost anew.
   */
  suspend fun requestParked(park: Boolean): Boolean {
    if (park) {
      if (telemetry().speedMps >= DRIVING_SPEED_MPS) return false
      setParked(true, "requested from the Companion", manual = true)
    } else {
      powerLostAtMs = 0L
      btLostAtMs = 0L
      setParked(false, "requested from the Companion")
    }
    return true
  }

  private suspend fun evaluate(nowMs: Long) {
    val speed = telemetry().speedMps
    if (speed >= DRIVING_SPEED_MPS) {
      if (parked) setParked(false, "vehicle moving (${"%.1f".format(speed)} m/s)")
      return
    }
    if (!config.value.autoParking) {
      if (parked && !manualPark) setParked(false, "auto-parking disabled")
      return
    }
    if (parked) return

    val powerGoneLongEnough = !charging && !carBtConnected && powerLostAtMs > 0L && (nowMs - powerLostAtMs >= POWER_LOSS_MS)
    val btDisconnected = !carBtConnected && !charging && btLostAtMs > 0L && (nowMs - btLostAtMs >= BT_GRACE_MS)

    when {
      btDisconnected -> setParked(true, "car Bluetooth disconnected")
      powerGoneLongEnough -> setParked(true, "power lost for 30 s")
    }
  }

  private suspend fun setParked(next: Boolean, reason: String, manual: Boolean = false) =
    switchLock.withLock {
      if (!next) manualPark = false else if (manual) manualPark = true
      if (parked == next) return@withLock
      parked = next
      Log.i(TAG, "parked=$next ($reason)")
      onParkedChanged(next)
    }

  private companion object {
    const val TAG = "CarAutomation"
    const val TICK_MS = 2_000L
    const val POWER_LOSS_MS = 30_000L
    const val BT_GRACE_MS = 30_000L
    const val DRIVING_SPEED_MPS = 2.0f
  }
}
