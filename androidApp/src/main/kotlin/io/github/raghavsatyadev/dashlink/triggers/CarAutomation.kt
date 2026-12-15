package io.github.raghavsatyadev.dashlink.triggers

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Automatic Driving <-> Parking state machine:
 * - USB power connected or car Bluetooth connected -> `DRIVING` immediately.
 * - While `autoParking` is enabled:
 *   - Power lost for 30 s (without car BT) -> parked.
 *   - Car Bluetooth disconnected (without USB power, after 30 s grace) -> parked.
 *   - Stationary for 5 min (GPS speed < 0.8 m/s and no vehicle movement) -> parked.
 * - GPS speed >= 2.0 m/s while parked -> resumes `DRIVING`.
 *
 * Emits only `parked: Boolean`; `RecordingSession` maps `parked` + [RecordingConfig.parkingMode]
 * to `PARKING_BUFFERED` / `PARKING_TIMELAPSE` / `PARKING_LOW_BITRATE` / `PARKED_OFF`.
 */
class CarAutomation(
  private val context: Context,
  private val scope: CoroutineScope,
  private val config: StateFlow<RecordingConfig>,
  private val speedMps: () -> Float,
  private val onParkedChanged: suspend (Boolean) -> Unit,
) {
  @Volatile private var charging = false
  @Volatile private var carBtConnected = false
  @Volatile private var powerLostAtMs = 0L
  @Volatile private var btLostAtMs = 0L
  @Volatile private var lastMovedAtMs = SystemClock.elapsedRealtime()
  @Volatile private var parked = false

  private var job: Job? = null

  fun start(initialCharging: Boolean, initialCarBt: Boolean) {
    if (job != null) return
    val now = SystemClock.elapsedRealtime()
    charging = initialCharging
    carBtConnected = initialCarBt
    powerLostAtMs = if (initialCharging) 0L else now
    btLostAtMs = 0L
    lastMovedAtMs = now
    parked = false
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
  }

  /** Called by [ImpactDetector] when linear acceleration shows the vehicle is moving. */
  fun onVehicleMovement() {
    lastMovedAtMs = SystemClock.elapsedRealtime()
  }

  fun onPowerChanged(isCharging: Boolean) {
    val now = SystemClock.elapsedRealtime()
    charging = isCharging
    if (isCharging) {
      powerLostAtMs = 0L
      lastMovedAtMs = now
      scope.launch { setParked(false, "USB power connected") }
    } else {
      if (powerLostAtMs == 0L) powerLostAtMs = now
    }
  }

  fun onBluetoothChanged(connected: Boolean, device: BluetoothDevice?) {
    if (!matchesCarBluetooth(device)) return
    val now = SystemClock.elapsedRealtime()
    carBtConnected = connected
    if (connected) {
      btLostAtMs = 0L
      lastMovedAtMs = now
      scope.launch { setParked(false, "car Bluetooth connected") }
    } else {
      btLostAtMs = now
    }
  }

  private suspend fun evaluate(nowMs: Long) {
    if (!config.value.autoParking) {
      if (parked) setParked(false, "auto-parking disabled")
      return
    }
    val speed = speedMps()
    if (speed >= DRIVING_SPEED_MPS) {
      lastMovedAtMs = nowMs
      if (parked) setParked(false, "vehicle moving (${"%.1f".format(speed)} m/s)")
      return
    }
    if (speed >= STATIONARY_SPEED_MPS) {
      lastMovedAtMs = nowMs
    }

    if (parked) return

    val powerGoneLongEnough = !charging && !carBtConnected && powerLostAtMs > 0L && (nowMs - powerLostAtMs >= POWER_LOSS_MS)
    val btDisconnected = !carBtConnected && !charging && btLostAtMs > 0L && (nowMs - btLostAtMs >= BT_GRACE_MS)
    val stationaryLongEnough = nowMs - lastMovedAtMs >= STATIONARY_MS

    when {
      btDisconnected -> setParked(true, "car Bluetooth disconnected")
      powerGoneLongEnough -> setParked(true, "power lost for 30 s")
      stationaryLongEnough -> setParked(true, "stationary for 5 min")
    }
  }

  private suspend fun setParked(next: Boolean, reason: String) {
    if (parked == next) return
    parked = next
    Log.i(TAG, "parked=$parked ($reason)")
    onParkedChanged(parked)
  }

  @SuppressLint("MissingPermission")
  private fun matchesCarBluetooth(device: BluetoothDevice?): Boolean {
    if (device == null) return false
    val configured = config.value.carBluetoothAddress.trim()
    if (configured.isNotEmpty()) {
      return device.address.equals(configured, ignoreCase = true)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) {
      // Without BLUETOOTH_CONNECT we cannot distinguish car audio from DashLink's own BLE Client.
      return false
    }
    // Ignore pure BLE peers (such as DashLink's own Client phone) so BLE reconnects never wake parked dashcam.
    if (runCatching { device.type }.getOrDefault(BluetoothDevice.DEVICE_TYPE_UNKNOWN) == BluetoothDevice.DEVICE_TYPE_LE) {
      return false
    }
    val btClass = runCatching { device.bluetoothClass }.getOrNull() ?: return false
    val major = btClass.majorDeviceClass
    val deviceClass = btClass.deviceClass
    return deviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
      deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
      major == BluetoothClass.Device.Major.AUDIO_VIDEO
  }

  private companion object {
    const val TAG = "CarAutomation"
    const val TICK_MS = 2_000L
    const val POWER_LOSS_MS = 30_000L
    const val BT_GRACE_MS = 30_000L
    const val STATIONARY_MS = 5 * 60_000L
    const val STATIONARY_SPEED_MPS = 0.8f
    const val DRIVING_SPEED_MPS = 2.0f
  }
}
