package io.github.raghavsatyadev.dashlink.recording

import android.app.ActivityManager
import android.content.Context
import java.nio.ByteBuffer

/**
 * A fixed direct-memory slab holding the last few seconds of encoded samples, oldest first. It is
 * allocated once per session, so the ring never churns the Java heap. Entries are packed one after
 * the other and wrap to the start when the end is reached; the oldest whole GOP makes room. Only
 * touched on the bus thread.
 */
class RingSlab(val capacity: Int) {
  class Entry(val track: TrackKind, val ptsUs: Long, val keyFrame: Boolean, val offset: Int, val length: Int)

  private val buffer: ByteBuffer = ByteBuffer.allocateDirect(capacity)
  private val entries = ArrayDeque<Entry>()
  /** PTS of every video keyframe still in the slab, oldest first. */
  private val keyframes = ArrayDeque<Long>()
  private var tail = 0

  val isEmpty: Boolean
    get() = entries.isEmpty()

  /** Oldest video keyframe PTS (the event's first frame), or null. */
  val firstKeyPtsUs: Long?
    get() = keyframes.firstOrNull()

  /** Adds [sample]; returns false when it alone is too big to keep (then the ring starts over). */
  fun append(sample: EncodedSample): Boolean {
    val len = sample.data.size
    if (len > capacity / 4) {
      clear()
      return false
    }
    // Audio before the first keyframe is useless to an event; skip it.
    if (entries.isEmpty() && !(sample.track == TrackKind.VIDEO && sample.keyFrame)) return true
    var offset = place(len)
    while (offset < 0) {
      dropOldestGop()
      if (entries.isEmpty()) {
        tail = 0
        if (!(sample.track == TrackKind.VIDEO && sample.keyFrame)) return true
      }
      offset = place(len)
    }
    val dup = buffer.duplicate()
    dup.position(offset)
    dup.put(sample.data)
    entries.addLast(Entry(sample.track, sample.ptsUs, sample.keyFrame, offset, len))
    if (sample.track == TrackKind.VIDEO && sample.keyFrame) keyframes.addLast(sample.ptsUs)
    tail = offset + len
    return true
  }

  /** Keeps at least [windowUs] before [newestPtsUs], cutting only on keyframes. */
  fun prune(newestPtsUs: Long, windowUs: Long) {
    while (keyframes.size >= 2 && newestPtsUs - keyframes[1] >= windowUs) dropOldestGop()
  }

  /** Copies every entry out, oldest first (only when an event opens). */
  fun forEach(block: (Entry, ByteArray) -> Unit) {
    val dup = buffer.duplicate()
    for (e in entries) {
      val bytes = ByteArray(e.length)
      dup.limit(e.offset + e.length)
      dup.position(e.offset)
      dup.get(bytes)
      dup.limit(capacity)
      block(e, bytes)
    }
  }

  fun clear() {
    entries.clear()
    keyframes.clear()
    tail = 0
  }

  /** Where [len] bytes fit without touching live entries, or -1. */
  private fun place(len: Int): Int {
    if (entries.isEmpty()) return if (len <= capacity) 0 else -1
    val head = entries.first().offset
    return when {
      // Live bytes are [head, tail): free space is after tail, then before head.
      tail > head ->
        when {
          capacity - tail >= len -> tail
          head >= len -> 0
          else -> -1
        }
      // Wrapped: live bytes are [head, end) + [0, tail); free space is [tail, head).
      tail < head -> if (head - tail >= len) tail else -1
      // tail == head with entries present: exactly full.
      else -> -1
    }
  }

  /** Drops everything up to (not including) the second keyframe; with one GOP left, clears. */
  private fun dropOldestGop() {
    if (keyframes.size < 2) {
      clear()
      return
    }
    keyframes.removeFirst()
    val next = keyframes.first()
    while (entries.isNotEmpty()) {
      val e = entries.first()
      if (e.track == TrackKind.VIDEO && e.keyFrame && e.ptsUs == next) break
      entries.removeFirst()
    }
  }

  companion object {
    private const val MB = 1024 * 1024

    /** 32 MB normally; 14 MB on low-RAM phones (<= 3 GB or `isLowRamDevice`). */
    fun sizeFor(context: Context): Int {
      val am = context.getSystemService(ActivityManager::class.java)
      val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
      val low = am?.isLowRamDevice == true || (info.totalMem in 1..3L * 1024 * MB)
      return if (low) 14 * MB else 32 * MB
    }
  }
}
