package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.link.DeleteEntry
import io.github.raghavsatyadev.dashlink.link.DeleteSegmentsPayload
import io.github.raghavsatyadev.dashlink.link.Dl1Stream
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock

/**
 * "Download All & Clear" for one paired Dashcam ([dashcamId]): pulls every closed segment (locked
 * events first, then oldest -> newest), resumes mid-file drops chunk by chunk, verifies SHA-256
 * against the Dashcam's manifest, commits atomically to the [library], and only then asks that
 * Dashcam to delete it in signed batches of 20.
 */
class OffloadEngine(
  val dashcamId: String,
  private val links: OffloadLinkSource,
  private val library: ClipLibrary,
  private val scope: CoroutineScope,
  keepLockedInitial: Boolean = true,
  private val onKeepLockedChanged: (Boolean) -> Unit = {},
  private val transferGate: Semaphore? = null,
  private val onHoldChanged: (Boolean) -> Unit = {},
) : OffloadController {
  private val _state = MutableStateFlow(OffloadState(dashcamId = dashcamId))
  override val state: StateFlow<OffloadState> = _state.asStateFlow()

  private val _keepLocked = MutableStateFlow(keepLockedInitial)
  override val keepLocked: StateFlow<Boolean> = _keepLocked.asStateFlow()

  private val running = Mutex()
  private var job: Job? = null

  override fun setKeepLocked(keep: Boolean) {
    _keepLocked.value = keep
    onKeepLockedChanged(keep)
  }

  override fun library(): ClipLibrary = library

  override fun startAll() {
    if (job?.isActive == true) return
    job = scope.launch { runOnce() }
  }

  override fun pause() {
    job?.cancel()
    job = null
  }

  /** Starts an offload each time [reachable] turns true (Desktop tray auto-offload). */
  fun autoStart(reachable: Flow<Boolean>): Job =
    scope.launch { reachable.distinctUntilChanged().filter { it }.collect { startAll() } }

  /** One full pass for [dashcamId]; returns false when not reachable or interrupted. */
  suspend fun runOnce(): Boolean = running.withLock {
    var acquiredGate = false
    onHoldChanged(true)
    try {
      if (linkToSelf() == null) {
        _state.update { it.copy(running = false, waiting = false, message = "Connect to this Dashcam over Wi-Fi to offload clips") }
        return@withLock false
      }
      if (transferGate != null) {
        if (!transferGate.tryAcquire()) {
          _state.update { it.copy(running = true, waiting = true, message = "Waiting for another dashcam's download…") }
          transferGate.acquire()
        }
        acquiredGate = true
      }
      _state.update { it.copy(waiting = false) }
      val link = linkToSelf()
      if (link == null) {
        _state.update { it.copy(running = false, waiting = false, message = "Connect to this Dashcam over Wi-Fi to offload clips") }
        return@withLock false
      }
      _state.update { it.copy(running = true, waiting = false, message = "Checking ${link.dashcamName}…") }
      val segments = link.listSegments()
      val keepInitial = _keepLocked.value
      _state.update { s ->
        s.copy(
          entries =
            segments.map { seg ->
              if (library.isCommitted(link.dashcamName, seg)) {
                val deletable = seg.sha256Hex.isNotBlank() && (!seg.locked || !keepInitial)
                OffloadEntry(seg, if (deletable) OffloadStatus.Verified else OffloadStatus.KeptOnDashcam, 1f)
              } else {
                OffloadEntry(seg, OffloadStatus.Queued)
              }
            },
          message = null,
        )
      }
      val pending = mutableListOf<DeleteEntry>()
      var anyFailed = false
      for (seg in segments) {
        currentCoroutineContext().ensureActive()
        when (fetchWithRetry(link, seg)) {
          FetchOutcome.Done -> Unit
          FetchOutcome.SegmentFailed -> {
            anyFailed = true
            continue
          }
          FetchOutcome.LinkLost -> {
            flush(pending, _keepLocked.value)
            _state.update { it.copy(message = "Dashcam offline — will resume when back") }
            return@withLock false
          }
        }
        val keepNow = _keepLocked.value
        val deletable = seg.sha256Hex.isNotBlank() && (!seg.locked || !keepNow)
        if (!deletable) {
          mark(seg.id, OffloadStatus.KeptOnDashcam, 1f)
          continue
        }
        mark(seg.id, OffloadStatus.Verified, 1f)
        pending += DeleteEntry(seg.id, seg.sizeBytes, seg.sha256Hex)
        if (pending.size == DeleteSegmentsPayload.MAX) flush(pending, _keepLocked.value)
      }
      flush(pending, _keepLocked.value)
      val st = _state.value
      _state.update { it.copy(message = "${st.done} of ${st.entries.size} clips saved and verified") }
      !anyFailed
    } catch (e: CancellationException) {
      _state.update { it.copy(message = "Paused — resumes where it stopped") }
      throw e
    } catch (e: Exception) {
      _state.update { it.copy(message = e.message ?: "Offload stopped") }
      false
    } finally {
      if (acquiredGate) transferGate?.release()
      _state.update { it.copy(running = false, waiting = false) }
      onHoldChanged(false)
    }
  }

  /** Always resolves the link for this engine's own [dashcamId]; never another dashcam's link. */
  private fun linkToSelf(): OffloadLink? = links.current(dashcamId)?.takeIf { it.dashcamId == dashcamId }

  private enum class FetchOutcome { Done, SegmentFailed, LinkLost }

  /** Downloads + commits [seg], retrying dropped links from the last verified chunk. */
  private suspend fun fetchWithRetry(first: OffloadLink, seg: SegmentInfo): FetchOutcome {
    var lastError: Exception? = null
    repeat(MAX_ATTEMPTS) { attempt ->
      val link = linkToSelf()
      if (link == null) {
        delay(RETRY_BASE_MS * (attempt + 1))
        return@repeat
      }
      try {
        fetch(link, first.dashcamName, seg)
        return FetchOutcome.Done
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        lastError = e
        delay(RETRY_BASE_MS * (attempt + 1))
      }
    }
    if (linkToSelf() == null) return FetchOutcome.LinkLost
    mark(seg.id, OffloadStatus.Failed, error = lastError?.message ?: "Dashcam not reachable")
    return FetchOutcome.SegmentFailed
  }

  private suspend fun fetch(link: OffloadLink, dashcamName: String, seg: SegmentInfo) {
    if (!library.isCommitted(dashcamName, seg)) {
      val count = (seg.sizeBytes + Dl1Stream.CHUNK - 1) / Dl1Stream.CHUNK
      val part = library.openPart(dashcamName, seg)
      try {
        var next = part.resumeChunk
        mark(seg.id, OffloadStatus.Downloading, next.toFloat() / count.coerceAtLeast(1))
        var lastPct = -1
        if (next < count) {
          link.download(seg, next) { index, bytes ->
            if (index != next) throw OffloadException("Chunk $index arrived out of order")
            part.write(bytes)
            next++
            val pct = (next * 100 / count).toInt()
            if (pct != lastPct) {
              lastPct = pct
              mark(seg.id, OffloadStatus.Downloading, pct / 100f)
            }
          }
        }
        if (next < count) throw OffloadException("Download ended early")
        part.commit(seg.sha256Hex)
      } finally {
        part.close()
      }
    }
    for ((kind, size) in seg.sidecars) {
      if (size <= 0L || (kind != "srt" && kind != "jsonl")) continue
      if (!library.hasSidecar(dashcamName, seg, kind)) {
        val bytes = link.downloadSidecar(seg.id, kind, size)
        library.saveSidecar(dashcamName, seg, kind, bytes)
      }
    }
  }

  private suspend fun flush(pending: MutableList<DeleteEntry>, keepLocked: Boolean) {
    if (pending.isEmpty()) return
    val batch = pending.toList()
    pending.clear()
    val link = linkToSelf() ?: return
    try {
      val res = link.deleteVerified(batch, allowLocked = !keepLocked)
      res.deleted.forEach { mark(it, OffloadStatus.Cleared, 1f) }
      if (res.freedBytes > 0) {
        _state.update { it.copy(freedBytes = it.freedBytes + res.freedBytes, celebrations = it.celebrations + 1) }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      _state.update { it.copy(message = "Saved, but the Dashcam didn't clear them: ${e.message}") }
    }
  }

  private fun mark(id: String, status: OffloadStatus, progress: Float = 0f, error: String? = null) {
    _state.update { s ->
      s.copy(entries = s.entries.map { if (it.segment.id == id) it.copy(status = status, progress = progress, error = error) else it })
    }
  }

  private companion object {
    const val MAX_ATTEMPTS = 4
    const val RETRY_BASE_MS = 2_000L
  }
}
