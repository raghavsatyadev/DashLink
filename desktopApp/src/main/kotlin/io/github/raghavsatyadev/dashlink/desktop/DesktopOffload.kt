package io.github.raghavsatyadev.dashlink.desktop

import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.link.LinkTransport
import io.github.raghavsatyadev.dashlink.offload.FileClipLibrary
import io.github.raghavsatyadev.dashlink.offload.OffloadEngine
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import java.io.File
import java.util.prefs.Preferences
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The PC's "Download All & Clear": clips land in `~/Videos/DashLink` (`DashLink-dev` for the dev
 * variant) and a pass starts by itself whenever the Dashcam becomes reachable over the LAN, so the
 * tray app empties the Dashcam as soon as the car pulls into the driveway.
 */
fun desktopOffload(link: DashLinkController, dev: Boolean, notify: (String, String) -> Unit): OffloadEngine {
  val prefs = Preferences.userRoot().node(if (dev) "dashlink-dev/offload" else "dashlink/offload")
  val scope =
    CoroutineScope(
      SupervisorJob() + Dispatchers.IO +
        CoroutineExceptionHandler { _, t -> System.err.println("DashLink offload failed: $t") },
    )
  val engine =
    OffloadEngine(
      links = { link.offloadLink() },
      library = FileClipLibrary(File(System.getProperty("user.home"), if (dev) "Videos/DashLink-dev" else "Videos/DashLink")),
      scope = scope,
      keepLockedInitial = prefs.getBoolean(KEEP_LOCKED, true),
      onKeepLockedChanged = { prefs.putBoolean(KEEP_LOCKED, it) },
    )
  engine.autoStart(link.linkState.map { it is LinkState.Connected && it.transport == LinkTransport.Lan })
  scope.launch {
    engine.state.map { it.celebrations }.distinctUntilChanged().drop(1).collect {
      val s = engine.state.value
      notify("Dashcam cleared", "${s.done} clips saved and verified on this PC.")
    }
  }
  return engine
}

private const val KEEP_LOCKED = "keepLocked"
