package io.github.raghavsatyadev.dashlink.recording

import android.util.Log
import androidx.media3.common.Format
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class TrackKind {
  VIDEO,
  AUDIO,
}

/**
 * One encoded access unit, copied out of the codec so the codec buffer is released at once. [ptsUs]
 * is on the `elapsedRealtimeNanos` clock (microseconds) for both tracks.
 */
class EncodedSample(
  val track: TrackKind,
  val data: ByteArray,
  val ptsUs: Long,
  val keyFrame: Boolean,
)

/**
 * Consumer of the encoded streams. Every callback runs on the bus thread, so a sink may own
 * thread-unsafe objects (the fMP4 muxer). Phase 5's `EncodedRing` plugs in here as a second sink.
 */
interface SampleSink {
  fun onFormat(track: TrackKind, format: Format) = Unit

  fun onSample(sample: EncodedSample)

  /** The producers stopped (pipeline stop or restart): finalize whatever is open. */
  fun onFlush() = Unit
}

/**
 * Fans encoded samples out to [SampleSink]s on one dedicated thread. If the disk stalls and the
 * queue backs up past [MAX_PENDING], video is dropped up to the next keyframe (never mid-GOP) so
 * memory stays bounded and the file stays decodable.
 */
class SampleBus(private val onError: (Throwable) -> Unit) {
  private val executor: ExecutorService =
    Executors.newSingleThreadExecutor { r -> Thread(r, "dashlink-mux").apply { priority = Thread.NORM_PRIORITY + 1 } }
  private val sinks = CopyOnWriteArrayList<SampleSink>()
  private val pending = AtomicInteger()
  @Volatile private var droppingVideo = false

  fun addSink(sink: SampleSink) {
    sinks += sink
  }

  fun removeSink(sink: SampleSink) {
    sinks -= sink
  }

  fun publishFormat(track: TrackKind, format: Format) = post { sinks.forEach { it.onFormat(track, format) } }

  fun publish(sample: EncodedSample) {
    if (sample.track == TrackKind.VIDEO) {
      val backlog = pending.get()
      if (!droppingVideo && backlog > MAX_PENDING) {
        droppingVideo = true
        Log.w(TAG, "mux backlog $backlog: dropping video to next keyframe")
      }
      if (droppingVideo) {
        if (!sample.keyFrame || backlog > RESUME_PENDING) return
        droppingVideo = false
      }
    }
    pending.incrementAndGet()
    post {
      try {
        sinks.forEach { it.onSample(sample) }
      } finally {
        pending.decrementAndGet()
      }
    }
  }

  /** Runs [onFlush] on every sink and waits (bounded) until it is done. */
  fun flush(timeoutMs: Long = 10_000) {
    val future = executor.submit { sinks.forEach { it.onFlush() } }
    runCatching { future.get(timeoutMs, TimeUnit.MILLISECONDS) }.onFailure(onError)
  }

  /** Runs [block] on the bus thread (for sink state changes that must not race samples). */
  fun post(block: () -> Unit) {
    if (executor.isShutdown) return
    executor.execute {
      try {
        block()
      } catch (t: Throwable) {
        Log.e(TAG, "sink failed", t)
        onError(t)
      }
    }
  }

  fun shutdown() {
    executor.shutdown()
    executor.awaitTermination(5, TimeUnit.SECONDS)
  }

  private companion object {
    const val TAG = "SampleBus"
    const val MAX_PENDING = 600
    const val RESUME_PENDING = 120
  }
}
