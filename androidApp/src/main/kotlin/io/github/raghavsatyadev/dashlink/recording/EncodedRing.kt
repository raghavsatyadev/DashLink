package io.github.raghavsatyadev.dashlink.recording

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Format
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** What [EncodedRing] needs to save an event (called on the bus thread). */
interface EventHost {
  fun eventDir(): File?

  fun cameraId(): String

  fun codec(): VideoCodec

  /** Seconds kept before and recorded after a trigger (read at trigger time). */
  fun preEventSeconds(): Int

  fun postEventSeconds(): Int

  fun onEventOpened(segment: OpenSegment, reason: EventReason)

  /** A trigger during an open event: its window was extended instead of starting a new clip. */
  fun onEventExtended(reason: EventReason)

  fun onEventClosed(record: SegmentRecord, basePtsUs: Long, reason: EventReason)

  /** Event closed with 0 samples (aborted before writing video): clean up open window & DB row. */
  fun onEventAborted(id: String, startEpochMs: Long) {}

  fun onEventError(error: Throwable, id: String? = null, startEpochMs: Long? = null)
}

/**
 * The pre-event buffer: a [SampleSink] that keeps the last 10-15 s of encoded video and audio in a
 * [RingSlab] (pruned only on video keyframes). [triggerEvent] may be called from any thread; the bus
 * thread then writes the buffered seconds plus 20-30 s of live samples into `events/<id>.mp4` with
 * the same hashed, fsynced writer as loop segments, and the row is stored locked. A new trigger
 * while an event is open extends it (up to [MAX_EXTRA_US]) instead of starting a second file.
 *
 * Every pipeline attaches through its own [newSink]. A bus that outlives its bounded shutdown can
 * still call back; once a newer pipeline has delivered something, those late calls are ignored.
 * [capacityBytes] is read again at each hand-over, so the slab grows with the configured bitrate.
 */
class EncodedRing(private val host: EventHost, private val capacityBytes: () -> Int) {
  private class Trigger(val reason: EventReason, val ptsUs: Long)

  private val lock = Any()
  private val sinkIds = AtomicInteger()
  /** Id of the [newSink] that currently feeds the ring; guarded by [lock]. */
  private var ownerId = 0
  private var slab = RingSlab(capacityBytes())
  private val pending = AtomicReference<Trigger?>(null)
  private var videoFormat: Format? = null
  private var audioFormat: Format? = null
  private var event: OpenSegment? = null
  private var eventReason = EventReason.MANUAL
  private var eventEndUs = 0L
  private var eventCapUs = 0L

  /** Saves an event around now. Safe from any thread; the newest reason wins if two race. */
  fun triggerEvent(reason: EventReason) {
    pending.set(Trigger(reason, SystemClock.elapsedRealtimeNanos() / 1000))
  }

  /** The ring's sink for one pipeline. Takes over from the previous sink on its first callback. */
  fun newSink(): SampleSink {
    val id = sinkIds.incrementAndGet()
    return object : SampleSink {
      override fun onFormat(track: TrackKind, format: Format) = owned(id) { this@EncodedRing.onFormat(track, format) }

      override fun onSample(sample: EncodedSample) = owned(id) { this@EncodedRing.onSample(sample) }

      override fun onFlush() = owned(id) { this@EncodedRing.onFlush() }
    }
  }

  private inline fun owned(id: Int, block: () -> Unit) {
    synchronized(lock) {
      if (id < ownerId) return
      if (id > ownerId) {
        reset()
        ownerId = id
        val wanted = capacityBytes()
        if (wanted > slab.capacity) slab = RingSlab(wanted)
      }
      block()
    }
  }

  private fun onFormat(track: TrackKind, format: Format) {
    when (track) {
      TrackKind.VIDEO -> videoFormat = format
      TrackKind.AUDIO -> audioFormat = format
    }
  }

  private fun onSample(sample: EncodedSample) {
    if (sample.track == TrackKind.VIDEO) pending.getAndSet(null)?.let { onTrigger(it, sample) }
    if (slab.append(sample) && sample.track == TrackKind.VIDEO) {
      slab.prune(sample.ptsUs, host.preEventSeconds().coerceIn(MIN_PRE_S, MAX_PRE_S) * 1_000_000L)
    }
    val seg = event ?: return
    try {
      when (sample.track) {
        TrackKind.VIDEO -> {
          if (sample.ptsUs >= eventEndUs) {
            closeEvent()
            return
          }
          seg.writeVideo(sample)
        }
        TrackKind.AUDIO -> seg.writeAudio(sample)
      }
    } catch (t: Throwable) {
      abandon(t)
    }
  }

  private fun onFlush() {
    pending.set(null)
    reset()
  }

  private fun reset() {
    if (event != null) closeEvent()
    slab.clear()
    videoFormat = null
    audioFormat = null
  }

  private fun onTrigger(trigger: Trigger, sample: EncodedSample) {
    // Drop stale triggers queued while paused/parked-off so resuming doesn't immediately cut a 0-sample event.
    if (sample.ptsUs - trigger.ptsUs > MAX_TRIGGER_AGE_US) return
    val postUs = host.postEventSeconds().coerceIn(MIN_POST_S, MAX_POST_S) * 1_000_000L
    val anchorUs = maxOf(trigger.ptsUs, sample.ptsUs)
    val open = event
    if (open != null) {
      eventEndUs = minOf(maxOf(eventEndUs, anchorUs + postUs), eventCapUs)
      host.onEventExtended(trigger.reason)
      return
    }
    // Need a keyframe to start on: the ring's oldest, or (empty ring) this one if it is a keyframe.
    val baseUs = slab.firstKeyPtsUs ?: if (sample.keyFrame) sample.ptsUs else null
    if (baseUs == null || videoFormat == null) {
      pending.compareAndSet(null, trigger) // retry on the next video sample
      return
    }
    val seg = open(trigger.reason, baseUs) ?: return
    event = seg
    eventReason = trigger.reason
    eventEndUs = anchorUs + postUs
    eventCapUs = anchorUs + postUs + MAX_EXTRA_US
    val startedNs = System.nanoTime()
    try {
      slab.forEach { e, bytes ->
        val s = EncodedSample(e.track, bytes, e.ptsUs, e.keyFrame)
        if (e.track == TrackKind.VIDEO) seg.writeVideo(s) else seg.writeAudio(s)
      }
      val bufferedMs = (sample.ptsUs - baseUs) / 1000
      Log.i(TAG, "event ${seg.id}: $bufferedMs ms buffered, written in ${(System.nanoTime() - startedNs) / 1_000_000} ms")
      host.onEventOpened(seg, trigger.reason)
    } catch (t: Throwable) {
      abandon(t)
    }
  }

  private fun open(reason: EventReason, baseUs: Long): OpenSegment? {
    val dir = host.eventDir() ?: return null.also { host.onEventError(IllegalStateException("No storage for events")) }
    val startEpochMs = epochOf(baseUs)
    val camera = host.cameraId()
    val id = "${stamp(startEpochMs)}_cam${camera}_evt-${reason.tag}"
    return try {
      OpenSegment(
        id = id,
        partFile = File(dir, "$id.mp4${OpenSegment.PART_SUFFIX}"),
        category = SegmentCategory.EVENT,
        startEpochMs = startEpochMs,
        basePtsUs = baseUs,
        cameraId = camera,
        codec = host.codec(),
        videoFormat = videoFormat!!,
        audioFormat = audioFormat,
        fragmentMs = FRAGMENT_MS,
      )
    } catch (t: Throwable) {
      Log.e(TAG, "open event failed", t)
      host.onEventError(t)
      null
    }
  }

  private fun closeEvent() {
    val seg = event ?: return
    event = null
    if (seg.videoSamples == 0) {
      seg.abort()
      host.onEventAborted(seg.id, seg.startEpochMs)
      return
    }
    try {
      val startedNs = System.nanoTime()
      val record = seg.finish()
      val finishMs = (System.nanoTime() - startedNs) / 1_000_000
      Log.i(TAG, "event ${record.id} saved: ${record.durationMs} ms ${record.sizeBytes} B, closed in $finishMs ms")
      host.onEventClosed(record, seg.basePtsUs, eventReason)
    } catch (t: Throwable) {
      // The .part stays; boot recovery salvages it and keeps it locked as an event.
      Log.e(TAG, "finalize event ${seg.id} failed", t)
      host.onEventError(t, seg.id, seg.startEpochMs)
    }
  }

  private fun abandon(t: Throwable) {
    Log.e(TAG, "event write failed", t)
    val seg = event
    event = null
    if (seg != null && seg.videoSamples == 0) {
      runCatching { seg.abort() }
    } else if (seg != null) {
      // The video written so far is the event: keep the .part for PartRecovery.
      seg.closeKeepPart()
    }
    host.onEventError(t, seg?.id, seg?.startEpochMs)
  }

  private companion object {
    const val TAG = "EncodedRing"
    const val MIN_PRE_S = 10
    const val MAX_PRE_S = 15
    const val MIN_POST_S = 20
    const val MAX_POST_S = 30
    /** Repeated triggers can stretch one event by at most this much past its first window. */
    const val MAX_EXTRA_US = 60_000_000L
    const val MAX_TRIGGER_AGE_US = 10_000_000L
    const val FRAGMENT_MS = 1_000L
    val FORMAT = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)

    fun stamp(epochMs: Long): String = synchronized(FORMAT) { FORMAT.format(Date(epochMs)) }

    /** Wall-clock time of a sample PTS (elapsedRealtime clock, microseconds). */
    fun epochOf(ptsUs: Long): Long =
      System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() / 1000 - ptsUs) / 1000
  }
}
