package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.sample.SampleData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Sample mode and previews: plays a short, made-up offload so the queue and celebration can be seen. */
class FakeOffloadController(initial: OffloadState = SampleData.offloadState) : OffloadController {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val _state = MutableStateFlow(initial.copy(running = false))
  override val state: StateFlow<OffloadState> = _state.asStateFlow()
  private val _keep = MutableStateFlow(true)
  override val keepLocked: StateFlow<Boolean> = _keep.asStateFlow()
  private var job: Job? = null

  override fun setKeepLocked(keep: Boolean) {
    _keep.value = keep
  }

  override fun startAll() {
    if (job?.isActive == true) return
    job =
      scope.launch {
        _state.update { it.copy(running = true, message = null) }
        while (_state.value.entries.any { it.status == OffloadStatus.Queued || it.status == OffloadStatus.Downloading }) {
          delay(120)
          _state.update { s ->
            val i = s.entries.indexOfFirst { it.status == OffloadStatus.Queued || it.status == OffloadStatus.Downloading }
            val e = s.entries[i]
            val p = (e.progress + 0.08f).coerceAtMost(1f)
            val done = p >= 1f
            val keep = e.segment.locked && _keep.value
            val next = if (!done) e.copy(status = OffloadStatus.Downloading, progress = p) else e.copy(status = if (keep) OffloadStatus.KeptOnDashcam else OffloadStatus.Cleared, progress = 1f)
            val freed = if (done && !keep) e.segment.sizeBytes else 0
            s.copy(
              entries = s.entries.toMutableList().also { it[i] = next },
              freedBytes = s.freedBytes + freed,
              celebrations = s.celebrations + if (freed > 0) 1 else 0,
            )
          }
        }
        _state.update { it.copy(running = false, message = "Sample offload finished") }
      }
  }

  override fun pause() {
    job?.cancel()
    _state.update { it.copy(running = false, message = "Paused — resumes where it stopped") }
  }

  override fun library(): ClipLibrary? = null
}
