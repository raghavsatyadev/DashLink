package io.github.raghavsatyadev.dashlink.recording

import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Coalesces concurrent pipeline faults into one delayed restart and caps restarts at [maxRestarts]
 * within [windowMs] so a broken camera/encoder doesn't spin-loop forever.
 */
internal class RestartGuard(
  private val scope: CoroutineScope,
  private val delayMs: Long = 1_000L,
  private val windowMs: Long = 60_000L,
  private val maxRestarts: Int = 3,
) {
  private val pending = AtomicBoolean(false)
  private val times = ArrayDeque<Long>()

  fun schedule(
    reason: String,
    onGiveUp: suspend (count: Int, reason: String) -> Unit,
    onRestart: suspend (reason: String) -> Unit,
  ) {
    if (!pending.compareAndSet(false, true)) return
    scope.launch {
      try {
        val now = SystemClock.elapsedRealtime()
        while (times.isNotEmpty() && now - times.first() > windowMs) times.removeFirst()
        times.addLast(now)
        if (times.size > maxRestarts) {
          onGiveUp(times.size, reason)
          return@launch
        }
        delay(delayMs)
        onRestart(reason)
      } finally {
        pending.set(false)
      }
    }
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
