package io.github.raghavsatyadev.dashlink.auto

import android.os.SystemClock
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.Speed
import androidx.core.content.ContextCompat
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.DashLinkApp
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.service.DashcamRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Determines whether the vehicle is parked (`< 2 km/h` continuously for 5 s) by combining
 * Android Auto's [CarHardwareManager] (`CarInfo.addSpeedListener`) when available with the
 * Dashcam's GPS speed. Moving immediately flips [isParked] to `false`.
 */
class ParkedDetector(private val carContext: CarContext) {
  private val app = carContext.applicationContext
  // Fail-closed until speed telemetry verifies < 2 km/h for 5 s.
  private val _isParked = MutableStateFlow(false)
  val isParked: StateFlow<Boolean> = _isParked.asStateFlow()

  private val _speedMps = MutableStateFlow<Float?>(null)
  val speedMps: StateFlow<Float?> = _speedMps.asStateFlow()

  private var carInfo: CarInfo? = null
  private var job: Job? = null

  @Volatile private var carSpeedMps: Float? = null
  @Volatile private var carSpeedAtMs: Long = 0L
  @Volatile private var gpsSpeedMps: Float? = null
  @Volatile private var gpsSpeedAtMs: Long = 0L
  @Volatile private var stoppedSinceMs: Long = 0L

  private val speedListener =
    OnCarDataAvailableListener<Speed> { data ->
      val display = data.displaySpeedMetersPerSecond
      val raw = data.rawSpeedMetersPerSecond
      val speed =
        when {
          display.status == CarValue.STATUS_SUCCESS && display.value != null -> display.value
          raw.status == CarValue.STATUS_SUCCESS && raw.value != null -> raw.value
          else -> null
        }
      if (speed != null && speed.isFinite()) {
        carSpeedMps = speed.coerceAtLeast(0f)
        carSpeedAtMs = SystemClock.elapsedRealtime()
        evaluate(carSpeedAtMs)
      }
    }

  @OptIn(ExperimentalCoroutinesApi::class)
  fun start(scope: CoroutineScope) {
    if (job?.isActive == true) return
    registerCarHardwareSpeed()
    val prefs = (app as? DashLinkApp)?.prefs
    val link = AndroidLink.get(app)
    val remoteFlow =
      combine(link.controller.peers, link.controller.activeDashcamId) { peers, active ->
          val dashcams = peers.filter { it.kind == PeerKind.Dashcam }
          (if (active != null) dashcams.firstOrNull { it.id == active } else null)?.id ?: dashcams.firstOrNull()?.id
        }
        .distinctUntilChanged()
        .flatMapLatest { id ->
          if (id == null) flowOf(LinkState.NotPaired to null)
          else combine(link.controller.linkState(id), link.controller.status(id)) { st, stat -> st to stat }
        }
    job =
      scope.launch {
        launch {
          combine(
              prefs?.role ?: MutableStateFlow(null),
              DashcamRuntime.status,
              remoteFlow,
            ) { role, local, (linkState, remote) ->
              when (role) {
                AppRole.Dashcam -> if (local.gpsFix) local.speedMps else null
                else -> if (linkState is LinkState.Connected && remote?.gpsFix == true) remote.speedMps else null
              }
            }
            .collect { speed ->
              if (speed != null && speed.isFinite()) {
                gpsSpeedMps = speed.coerceAtLeast(0f)
                gpsSpeedAtMs = SystemClock.elapsedRealtime()
              }
              evaluate(SystemClock.elapsedRealtime())
            }
        }
        // Periodic tick lets the 5 s dwell timer complete even when speed updates stop arriving at 0 km/h.
        while (isActive) {
          evaluate(SystemClock.elapsedRealtime())
          delay(EVAL_INTERVAL_MS)
        }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
    carInfo?.let { info -> runCatching { info.removeSpeedListener(speedListener) } }
    carInfo = null
  }

  private fun registerCarHardwareSpeed() {
    if (carContext.carAppApiLevel < 3) return
    runCatching {
        val manager = carContext.getCarService(CarHardwareManager::class.java)
        val info = manager.carInfo
        info.addSpeedListener(ContextCompat.getMainExecutor(carContext), speedListener)
        carInfo = info
      }
      .onFailure { Log.i(TAG, "CarHardwareManager speed unavailable; using GPS fallback", it) }
  }

  @Synchronized
  private fun evaluate(nowMs: Long) {
    val carFresh = carSpeedMps?.takeIf { nowMs - carSpeedAtMs <= FRESH_MS }
    val gpsFresh = gpsSpeedMps?.takeIf { nowMs - gpsSpeedAtMs <= FRESH_MS }
    val active = carFresh ?: gpsFresh
    _speedMps.value = active
    if (active == null) {
      // Fail closed when speed cannot be verified so driving restrictions stay enforced.
      stoppedSinceMs = 0L
      if (_isParked.value) _isParked.value = false
      return
    }
    if (active >= MOVING_THRESHOLD_MPS) {
      stoppedSinceMs = 0L
      if (_isParked.value) _isParked.value = false
    } else {
      if (stoppedSinceMs == 0L) stoppedSinceMs = nowMs
      if (!_isParked.value && nowMs - stoppedSinceMs >= PARKED_DWELL_MS) {
        _isParked.value = true
      }
    }
  }

  private companion object {
    const val TAG = "DashLinkAA"
    const val MOVING_THRESHOLD_MPS = 2.0f / 3.6f // 2 km/h
    const val PARKED_DWELL_MS = 5_000L
    const val FRESH_MS = 8_000L
    const val EVAL_INTERVAL_MS = 1_000L
  }
}
