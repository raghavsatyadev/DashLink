package io.github.raghavsatyadev.dashlink.recording

import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Writes a clip's telemetry sidecars once it is closed (runs on the DB dispatcher). */
fun interface SidecarSink {
  fun write(record: SegmentRecord, basePtsUs: Long)
}

/**
 * Index bookkeeping for loop and event clips: DB rows in order, quota after each close, sidecars,
 * and event locking. Every loop/parking clip that overlaps an event window is locked too (it holds
 * the context around the event), both when it closes and for clips already closed. The window of an
 * event still recording stays open-ended, so a loop clip closing meanwhile is locked as well.
 */
class SegmentLedger(
  private val dao: SegmentDao,
  private val quota: StorageQuotaManager,
  private val db: CoroutineScope,
  private val status: MutableStateFlow<RecordingStatus>,
  private val config: () -> RecordingConfig,
  private val camera: () -> String,
  private val codec: () -> VideoCodec,
  /** Bytes the next segment will need, so quota makes room ahead of it. */
  private val nextSegmentBytes: () -> Long,
) : EventHost {
  @Volatile var sidecars: SidecarSink? = null
  private val basePts = ConcurrentHashMap<String, Long>()
  /** [start, end] wall-clock windows of recent events; end is MAX_VALUE while recording. */
  private val windows = ArrayDeque<LongArray>()

  // ---- loop / parking segments (bus thread) ----

  fun segmentOpened(segment: OpenSegment) {
    basePts[segment.id] = segment.basePtsUs
    val record = segment.openRecord()
    db.launch { dao.upsert(SegmentEntity.from(record, closed = false)) }
  }

  fun segmentClosed(record: SegmentRecord) {
    Log.i(TAG, "closed ${record.path} ${record.durationMs} ms ${record.sizeBytes} B")
    val locked = record.locked || overlapsEvent(record.startEpochMs, record.startEpochMs + record.durationMs)
    val row = record.copy(locked = locked)
    val base = basePts.remove(record.id)
    val nextBytes = nextSegmentBytes()
    db.launch {
      // Sidecars first: once closed, a Client may list the clip, save it and delete it with them.
      if (base != null) writeSidecars(row, base)
      dao.upsert(SegmentEntity.from(row, closed = true))
      val stats = quota.ensureSpace(nextBytes)
      status.update {
        it.copy(
          segmentsWritten = it.segmentsWritten + 1,
          storage = stats,
          message = if (stats.lowSpace) "Storage full: offload events" else it.message,
        )
      }
    }
  }

  // ---- events (EventHost, bus thread) ----

  override fun eventDir(): File? = quota.dirFor(SegmentCategory.EVENT)

  override fun cameraId(): String = camera()

  override fun codec(): VideoCodec = codec.invoke()

  override fun preEventSeconds(): Int = config().preEventSeconds

  override fun postEventSeconds(): Int = config().postEventSeconds

  override fun onEventOpened(segment: OpenSegment, reason: EventReason) {
    val start = segment.startEpochMs
    synchronized(windows) {
      windows.addLast(longArrayOf(start, Long.MAX_VALUE))
      while (windows.size > MAX_WINDOWS) windows.removeFirst()
    }
    val now = System.currentTimeMillis()
    db.launch {
      dao.upsert(SegmentEntity.from(segment.openRecord().copy(locked = true), closed = false))
      dao.lockOverlapping(start, now)
    }
    status.update { it.copy(eventRecording = true, lastEvent = reason, lastEventEpochMs = now) }
  }

  override fun onEventExtended(reason: EventReason) {
    status.update { it.copy(lastEvent = reason, lastEventEpochMs = System.currentTimeMillis()) }
  }

  override fun onEventClosed(record: SegmentRecord, basePtsUs: Long, reason: EventReason) {
    val end = record.startEpochMs + record.durationMs
    synchronized(windows) {
      windows.lastOrNull { it[0] == record.startEpochMs && it[1] == Long.MAX_VALUE }?.set(1, end)
    }
    val row = record.copy(locked = true)
    db.launch {
      writeSidecars(row, basePtsUs)
      dao.upsert(SegmentEntity.from(row, closed = true))
      dao.lockOverlapping(record.startEpochMs, end)
      val stats = quota.ensureSpace(0)
      status.update { it.copy(storage = stats) }
    }
    status.update { it.copy(eventRecording = false, eventsSaved = it.eventsSaved + 1) }
  }

  override fun onEventAborted(id: String, startEpochMs: Long) {
    synchronized(windows) {
      windows.removeAll { it[0] == startEpochMs && it[1] == Long.MAX_VALUE }
    }
    db.launch { dao.delete(id) }
    status.update { it.copy(eventRecording = false) }
  }

  /** Event failures don't restart the pipeline: loop recording carries on, the user is told. */
  override fun onEventError(error: Throwable, id: String?, startEpochMs: Long?) {
    Log.e(TAG, "event failed", error)
    val now = System.currentTimeMillis()
    synchronized(windows) {
      windows.filter { it[1] == Long.MAX_VALUE && (startEpochMs == null || it[0] == startEpochMs) }.forEach { it[1] = now }
    }
    if (id != null) db.launch { dao.delete(id) }
    status.update { it.copy(eventRecording = false, message = "Couldn't save an event: ${error.message ?: "write failed"}") }
  }

  /** Waits up to [timeoutMs] for queued rows and sidecars of clips that just closed. */
  fun drainBlocking(timeoutMs: Long) {
    val done =
      runBlocking { withTimeoutOrNull(timeoutMs) { db.coroutineContext.job.children.toList().joinAll() } }
    if (done == null) Log.w(TAG, "index writes still pending after $timeoutMs ms")
  }

  private fun overlapsEvent(start: Long, end: Long): Boolean =
    synchronized(windows) { windows.any { w -> start < w[1] && end > w[0] } }

  private fun writeSidecars(record: SegmentRecord, basePtsUs: Long) {
    val sink = sidecars ?: return
    runCatching { sink.write(record, basePtsUs) }.onFailure { Log.w(TAG, "sidecars for ${record.id} failed", it) }
  }

  private companion object {
    const val TAG = "SegmentLedger"
    const val MAX_WINDOWS = 32
  }
}
