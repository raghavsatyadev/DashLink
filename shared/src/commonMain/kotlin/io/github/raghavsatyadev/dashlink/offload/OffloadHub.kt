package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import kotlin.jvm.Synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/**
 * Manages one [OffloadEngine] per paired dashcam, sharing a single [Semaphore(1)] transfer slot so
 * dashcams offload one after another while the rest wait in order. Unpairing stops that dashcam's
 * engine without deleting any locally saved clips.
 */
class OffloadHub(
  private val peers: StateFlow<List<PeerRecord>>,
  private val links: OffloadLinkSource,
  private val library: ClipLibrary,
  private val scope: CoroutineScope,
  private val readKeepLocked: (dashcamId: String) -> Boolean,
  private val writeKeepLocked: (dashcamId: String, keep: Boolean) -> Unit,
  private val onStartRequest: ((dashcamId: String) -> Unit)? = null,
  private val onPauseRequest: ((dashcamId: String) -> Unit)? = null,
  private val onHoldChanged: (dashcamId: String, held: Boolean) -> Unit = { _, _ -> },
) : OffloadHubController {
  private val transferGate = Semaphore(1)
  private val engines = mutableMapOf<String, OffloadEngine>()
  private val controllers = mutableMapOf<String, OffloadController>()
  private val watchJobs = mutableMapOf<String, Job>()

  private val _states = MutableStateFlow<Map<String, OffloadState>>(emptyMap())
  override val states: StateFlow<Map<String, OffloadState>> = _states.asStateFlow()

  init {
    scope.launch {
      peers
        .map { list -> list.filter { it.kind == PeerKind.Dashcam }.map { it.id }.toSet() }
        .distinctUntilChanged()
        .collect { ids -> reconcile(ids) }
    }
  }

  @Synchronized
  fun engineFor(dashcamId: String): OffloadEngine =
    engines.getOrPut(dashcamId) {
      val engine =
        OffloadEngine(
          dashcamId = dashcamId,
          links = links,
          library = library,
          scope = scope,
          keepLockedInitial = readKeepLocked(dashcamId),
          onKeepLockedChanged = { keep -> writeKeepLocked(dashcamId, keep) },
          transferGate = transferGate,
          onHoldChanged = { held -> onHoldChanged(dashcamId, held) },
        )
      _states.update { it + (dashcamId to engine.state.value) }
      watchJobs[dashcamId] =
        scope.launch {
          engine.state.collect { st -> _states.update { it + (dashcamId to st) } }
        }
      engine
    }

  @Synchronized
  override fun forDashcam(dashcamId: String): OffloadController =
    controllers.getOrPut(dashcamId) {
      val engine = engineFor(dashcamId)
      if (onStartRequest == null && onPauseRequest == null) {
        engine
      } else {
        object : OffloadController by engine {
          override fun startAll() {
            onStartRequest?.invoke(dashcamId) ?: engine.startAll()
          }

          override fun pause() {
            onPauseRequest?.invoke(dashcamId)
            engine.pause()
          }
        }
      }
    }

  override fun startAll() {
    val ids = peers.value.filter { it.kind == PeerKind.Dashcam }.map { it.id }
    ids.forEach { forDashcam(it).startAll() }
  }

  fun remove(dashcamId: String) {
    val engine = removeLocked(dashcamId)
    onPauseRequest?.invoke(dashcamId)
    engine?.pause()
  }

  @Synchronized
  private fun removeLocked(dashcamId: String): OffloadEngine? {
    watchJobs.remove(dashcamId)?.cancel()
    controllers.remove(dashcamId)
    val engine = engines.remove(dashcamId)
    _states.update { it - dashcamId }
    return engine
  }

  override fun library(): ClipLibrary = library

  private fun reconcile(ids: Set<String>) {
    val removed = synchronizedSnapshotKeys() - ids
    removed.forEach { remove(it) }
    ids.forEach { engineFor(it) }
  }

  @Synchronized
  private fun synchronizedSnapshotKeys(): Set<String> = engines.keys.toSet()
}
