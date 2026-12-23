package io.github.raghavsatyadev.dashlink.link

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes BLE and hotspot attempts across all [DashcamConnection]s. Only the shown dashcam may
 * use BLE or hotspot, and hotspot is additionally blocked while any other dashcam has a live
 * connection or active offload/Auto hold (joining a hotspot binds the process to one network).
 * Switching tabs mid-attempt cancels the in-flight attempt and releases the lock.
 */
class RadioGate(
  private val activeDashcamId: StateFlow<String?>,
  private val fallbackActiveId: () -> String?,
  private val hasOtherLanSession: (dashcamId: String) -> Boolean,
) {
  private val mutex = Mutex()

  private fun shownId(): String? = activeDashcamId.value ?: fallbackActiveId()

  fun mayUse(dashcamId: String): Boolean = shownId() == dashcamId

  fun mayJoinHotspot(dashcamId: String): Boolean = mayUse(dashcamId) && !hasOtherLanSession(dashcamId)

  suspend fun <T> runBle(dashcamId: String, block: suspend () -> T?): T? {
    if (!mayUse(dashcamId)) return null
    return mutex.withLock {
      if (!mayUse(dashcamId)) return@withLock null
      runWhileShown(dashcamId, block)
    }
  }

  suspend fun <T> runHotspot(dashcamId: String, block: suspend () -> T?): T? {
    if (!mayJoinHotspot(dashcamId)) return null
    return mutex.withLock {
      if (!mayJoinHotspot(dashcamId)) return@withLock null
      runWhileShown(dashcamId, block)
    }
  }

  private suspend fun <T> runWhileShown(dashcamId: String, block: suspend () -> T?): T? =
    coroutineScope {
      var switched = false
      val work = async { block() }
      val watcher =
        launch {
          activeDashcamId.first { next -> (next ?: fallbackActiveId()) != dashcamId }
          switched = true
          work.cancel()
        }
      try {
        work.await()
      } catch (e: CancellationException) {
        if (switched) null else throw e
      } finally {
        watcher.cancel()
      }
    }
}
