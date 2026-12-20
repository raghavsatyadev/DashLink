package io.github.raghavsatyadev.dashlink.triggers

import android.bluetooth.BluetoothDevice
import android.content.Context
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.recording.ExposureSink
import io.github.raghavsatyadev.dashlink.recording.NightModeController
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.recording.RecordingSession
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.telemetry.GpsTelemetryTracker
import io.github.raghavsatyadev.dashlink.telemetry.TelemetrySidecarWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Coordinates every Phase 5 trigger, automation, night-mode, voice-cue, and telemetry hook with
 * [RecordingSession]. Owned by `DashcamService` and cleanly started/stopped with each run.
 */
class TriggerHub(
  context: Context,
  scope: CoroutineScope,
  private val session: RecordingSession,
  private val tracker: GpsTelemetryTracker,
  private val config: StateFlow<RecordingConfig>,
  private val status: StateFlow<RecordingStatus>,
) {
  @Volatile private var parked = false
  private var started = false

  private val sidecarWriter = TelemetrySidecarWriter(tracker) { config.value }

  private val motion =
    MotionDetector(
      config = { config.value },
      active = { parked },
      onMotion = { session.triggerEvent("motion") },
    )

  private val automation: CarAutomation =
    CarAutomation(
      context = context,
      scope = scope,
      config = config,
      telemetry = tracker::snapshot,
      onParkedChanged = { isParked ->
        parked = isParked
        impact.setParked(isParked)
        motion.reset()
        session.setParked(isParked)
      },
    )

  private val impact: ImpactDetector =
    ImpactDetector(
      context = context,
      config = { config.value },
      onGForce = tracker::recordG,
      onTrigger = session::triggerEvent,
    )

  private val night =
    NightModeController(
      context = context,
      scope = scope,
      config = config,
      coords = { tracker.lastKnownLat to tracker.lastKnownLon },
      epochMs = tracker::correctedEpochMs,
      onNightChanged = session::setNight,
    )

  private val cues =
    StateCues(
      scope = scope,
      announcer = AndroidLink.get(context).announcer,
      config = config,
      status = status,
    )

  fun start() {
    if (started) return
    started = true
    session.sidecars = sidecarWriter
    session.telemetrySample = tracker::snapshot
    session.lumaSink = motion
    session.exposureSink = ExposureSink(night::onExposure)

    val st = status.value
    automation.start(initialCharging = st.charging, initialCarBt = st.carBluetooth)
    impact.start()
    night.start()
    cues.start()
  }

  fun stop() {
    if (!started) return
    started = false
    cues.stop()
    night.stop()
    impact.stop()
    automation.stop()
    motion.reset()
    session.lumaSink = null
    session.exposureSink = null
    session.telemetrySample = null
    session.sidecars = null
    parked = false
  }

  /** Companion "Park now" / "Resume recording"; false when the car is moving. */
  suspend fun requestParked(park: Boolean): Boolean = automation.requestParked(park)

  fun onPowerChanged(charging: Boolean) = automation.onPowerChanged(charging)

  fun onBluetoothChanged(connected: Boolean, device: BluetoothDevice?) =
    automation.onBluetoothChanged(connected, device)
}
