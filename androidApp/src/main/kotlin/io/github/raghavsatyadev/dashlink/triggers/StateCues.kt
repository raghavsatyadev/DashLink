package io.github.raghavsatyadev.dashlink.triggers

import android.os.SystemClock
import io.github.raghavsatyadev.dashlink.pairing.AndroidPairingAnnouncer
import io.github.raghavsatyadev.dashlink.recording.DashcamState
import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Screen-blind audio cues for a mounted dashcam using [AndroidPairingAnnouncer] (TTS + tones),
 * gated by [RecordingConfig.voiceCues]. Speaks concise state transitions:
 * `"Recording started"`, `"Event locked"`, `"Thermal pause"`, `"Low battery"`.
 */
class StateCues(
  private val scope: CoroutineScope,
  private val announcer: AndroidPairingAnnouncer,
  private val config: StateFlow<RecordingConfig>,
  private val status: StateFlow<RecordingStatus>,
) {
  private var job: Job? = null
  private var lastState: DashcamState = DashcamState.IDLE
  private var lastEventEpochMs: Long = 0L
  private var lastEventCueAtMs: Long = 0L

  fun start() {
    if (job != null) return
    lastState = status.value.state
    lastEventEpochMs = status.value.lastEventEpochMs
    job =
      scope.launch {
        status.collect { st -> onStatus(st) }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
  }

  private fun onStatus(st: RecordingStatus) {
    val prev = lastState
    lastState = st.state
    val enabled = config.value.voiceCues

    if (st.state != prev) {
      when (st.state) {
        DashcamState.DRIVING -> {
          if (!prev.recording && enabled) {
            announcer.confirmTone()
            announcer.say("Recording started")
          }
        }
        DashcamState.PAUSED_THERMAL -> {
          if (enabled) {
            announcer.errorTone()
            announcer.say("Thermal pause")
          }
        }
        DashcamState.PAUSED_BATTERY -> {
          if (enabled) {
            announcer.errorTone()
            announcer.say("Low battery")
          }
        }
        else -> Unit
      }
    }

    if (st.lastEventEpochMs != 0L && st.lastEventEpochMs != lastEventEpochMs) {
      lastEventEpochMs = st.lastEventEpochMs
      val now = SystemClock.elapsedRealtime()
      if (enabled && now - lastEventCueAtMs >= EVENT_CUE_COOLDOWN_MS) {
        lastEventCueAtMs = now
        announcer.confirmTone()
        announcer.say("Event locked")
      }
    }
  }

  private companion object {
    const val EVENT_CUE_COOLDOWN_MS = 8_000L
  }
}
