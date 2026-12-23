package io.github.raghavsatyadev.dashlink.recording

import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coalesces concurrent pipeline faults into one delayed restart and caps restarts at [maxRestarts]
 * within [windowMs] so a broken camera/encoder doesn't spin-loop forever. After give-up, schedules
 * a slow retry every [slowRetryMs] while the service stays alive until [cancel] or [reset].
 */
internal class RestartGuard(
  private val scope: CoroutineScope,
  private val delayMs: Long = 1_000L,
  private val windowMs: Long = 60_000L,
  private val maxRestarts: Int = 3,
  private val slowRetryMs: Long = 60_000L,
) {
  /** The queued fault, or null; a token, so an old job never clears a newer job's claim. */
  private val pending = AtomicReference<Any?>(null)
  private val times = ArrayDeque<Long>()
  private var restartJob: Job? = null
  private var slowRetryJob: Job? = null

  fun schedule(
    reason: String,
    onGiveUp: suspend (count: Int, reason: String) -> Unit,
    onRestart: suspend (reason: String) -> Unit,
    onSlowRetry: suspend (reason: String) -> Unit = onRestart,
  ) {
    val token = Any()
    if (!pending.compareAndSet(null, token)) return
    restartJob =
      scope.launch {
        try {
          val now = SystemClock.elapsedRealtime()
          while (times.isNotEmpty() && now - times.first() > windowMs) times.removeFirst()
          times.addLast(now)
          if (times.size > maxRestarts) {
            onGiveUp(times.size, reason)
            scheduleSlowRetry(reason, onSlowRetry)
            return@launch
          }
          delay(delayMs)
          // From here on a new fault belongs to the new pipeline and must queue its own restart.
          pending.compareAndSet(token, null)
          onRestart(reason)
        } finally {
          pending.compareAndSet(token, null)
        }
      }
  }

  private fun scheduleSlowRetry(reason: String, onSlowRetry: suspend (reason: String) -> Unit) {
    slowRetryJob?.cancel()
    slowRetryJob =
      scope.launch {
        delay(slowRetryMs)
        times.clear()
        // onSlowRetry calls reset(), which must not cancel the job it runs in.
        slowRetryJob = null
        onSlowRetry(reason)
      }
  }

  fun reset() {
    cancel()
    times.clear()
  }

  fun cancel() {
    restartJob?.cancel()
    restartJob = null
    slowRetryJob?.cancel()
    slowRetryJob = null
    pending.set(null)
  }
}

/** Bridges bus-thread [SegmentHost] callbacks from [SegmentWriter] to [RecordingSession]. */
internal class SessionSegmentHost(
  private val quota: StorageQuotaManager,
  private val ledger: SegmentLedger,
  private val currentState: () -> DashcamState,
  private val cameraIdProvider: () -> String,
  private val codecProvider: () -> VideoCodec,
  private val sessionGroupIdProvider: () -> String = { "" },
  private val onSyncFrame: () -> Unit,
  private val onError: (Throwable) -> Unit,
) : SegmentHost {
  override fun directoryFor(category: SegmentCategory): File? = quota.dirFor(category)

  override fun currentCategory(): SegmentCategory =
    when (currentState()) {
      DashcamState.PARKING_BUFFERED,
      DashcamState.PARKING_TIMELAPSE,
      DashcamState.PARKING_LOW_BITRATE -> SegmentCategory.PARKING
      else -> SegmentCategory.LOOP
    }

  override fun cameraId(): String = cameraIdProvider()

  override fun codec(): VideoCodec = codecProvider()

  override fun sessionGroupId(): String = sessionGroupIdProvider()

  override fun requestSyncFrame() = onSyncFrame()

  override fun onSegmentOpened(segment: OpenSegment) = ledger.segmentOpened(segment)

  override fun onSegmentClosed(record: SegmentRecord) = ledger.segmentClosed(record)

  override fun onWriterError(error: Throwable) = onError(error)
}

/**
 * Watches encoded video samples on [SampleBus] and fires [onStalled] if none arrive while the
 * session claims to be recording. Uses a longer grace window in sparse parking modes.
 */
internal class VideoSampleWatchdog(
  private val scope: CoroutineScope,
  private val currentState: () -> DashcamState,
  private val onStalled: () -> Unit,
) : SampleSink {
  @Volatile private var lastVideoMs = 0L
  @Volatile private var tripped = false
  private var job: Job? = null

  override fun onSample(sample: EncodedSample) {
    if (sample.track == TrackKind.VIDEO) {
      lastVideoMs = SystemClock.elapsedRealtime()
      tripped = false
    }
  }

  fun start() {
    stop()
    lastVideoMs = SystemClock.elapsedRealtime()
    tripped = false
    job =
      scope.launch {
        while (true) {
          delay(CHECK_INTERVAL_MS)
          val st = currentState()
          if (!st.recording) {
            lastVideoMs = SystemClock.elapsedRealtime()
            continue
          }
          val timeout =
            when (st) {
              DashcamState.PARKING_TIMELAPSE,
              DashcamState.PARKING_BUFFERED -> SPARSE_STALL_MS
              else -> DRIVING_STALL_MS
            }
          if (!tripped && SystemClock.elapsedRealtime() - lastVideoMs >= timeout) {
            tripped = true
            onStalled()
          }
        }
      }
  }

  fun stop() {
    job?.cancel()
    job = null
    tripped = false
  }

  private companion object {
    const val CHECK_INTERVAL_MS = 2_000L
    const val DRIVING_STALL_MS = 10_000L
    const val SPARSE_STALL_MS = 30_000L
  }
}
