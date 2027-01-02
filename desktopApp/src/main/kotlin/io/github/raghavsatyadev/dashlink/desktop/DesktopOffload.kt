package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.LinkTransport
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.offload.FileClipLibrary
import io.github.raghavsatyadev.dashlink.offload.OffloadHub
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import java.io.File
import java.util.prefs.Preferences
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The PC's per-dashcam "Download All & Clear": clips land in `~/Videos/DashLink` (`DashLink-dev`
 * for the dev variant) and each dashcam starts offloading by itself whenever it becomes reachable
 * over LAN, queued one after another through [OffloadHub].
 */
fun desktopOffload(link: DashLinkController, dev: Boolean, notify: (String, String) -> Unit): OffloadHub {
  val prefs = Preferences.userRoot().node(if (dev) "dashlink-dev/offload" else "dashlink/offload")
  val scope =
    CoroutineScope(
      SupervisorJob() + Dispatchers.IO +
        CoroutineExceptionHandler { _, t ->
          DiagnosticsManager.log(LogLevel.ERROR, "DesktopOffload", "DashLink offload task failed", t)
        },
    )
  val hub =
    OffloadHub(
      peers = link.peers,
      links = { id -> link.offloadLink(id) },
      library = FileClipLibrary(File(System.getProperty("user.home"), if (dev) "Videos/DashLink-dev" else "Videos/DashLink")),
      scope = scope,
      readKeepLocked = { id ->
        val key = "${KEEP_LOCKED}_$id"
        if (prefs.get(key, null) != null) prefs.getBoolean(key, true) else prefs.getBoolean(KEEP_LOCKED, true)
      },
      writeKeepLocked = { id, keep -> prefs.putBoolean("${KEEP_LOCKED}_$id", keep) },
    )
  val watchers = mutableMapOf<String, List<Job>>()
  scope.launch {
    link.peers
      .map { list -> list.filter { it.kind == PeerKind.Dashcam }.map { it.id }.toSet() }
      .distinctUntilChanged()
      .collect { ids ->
        for (removed in watchers.keys - ids) {
          watchers.remove(removed)?.forEach { it.cancel() }
        }
        for (id in ids - watchers.keys) {
          val engine = hub.engineFor(id)
          val autoJob =
            engine.autoStart(link.linkState(id).map { it is LinkState.Connected && it.transport == LinkTransport.Lan })
          val notifyJob =
            scope.launch {
              engine.state.map { it.celebrations }.distinctUntilChanged().drop(1).collect {
                val s = engine.state.value
                val camName = link.peerStore.find(id)?.name ?: "Dashcam"
                notify("$camName cleared", "${s.done} clips saved and verified on this PC.")
              }
            }
          watchers[id] = listOf(autoJob, notifyJob)
        }
      }
  }
  return hub
}

private const val KEEP_LOCKED = "keepLocked"
