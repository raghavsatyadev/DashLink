package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.lan.LanDiscovery
import kotlin.concurrent.Volatile
import kotlin.jvm.Synchronized
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Client device can do right now, for choosing transports. */
data class TransportCaps(
  val bleAvailable: Boolean = false,
  /** The Client is not on any Wi-Fi network, so joining the Dashcam's hotspot costs nothing. */
  val clientWifiIdle: Boolean = false,
  /** API 31+ `isStaConcurrencyForLocalOnlyConnectionsSupported()`: can join a hotspot and keep Wi-Fi. */
  val staConcurrency: Boolean = false,
)

/** One way to reach the Dashcam; a live session, or null when it didn't work in time. */
fun interface TransportAttempt {
  suspend fun attempt(dashcam: PeerRecord, link: ClientLink, scope: CoroutineScope): ClientSession?
}

sealed interface LinkState {
  data object NotPaired : LinkState

  data class Searching(val stage: LinkTransport) : LinkState

  data class Connected(val transport: LinkTransport, val dashcamName: String, val peerId: String = "") : LinkState

  data class Waiting(val retryInMs: Long) : LinkState
}

/** Escalation order: LAN mDNS → BLE → BLE-negotiated LocalOnlyHotspot. */
object LinkEscalation {
  /** The hotspot is used only when joining it won't cut the Client off its current Wi-Fi. */
  fun hotspotAllowed(caps: TransportCaps): Boolean = caps.clientWifiIdle || caps.staConcurrency

  fun plan(caps: TransportCaps): List<LinkTransport> = buildList {
    add(LinkTransport.Lan)
    if (caps.bleAvailable) {
      add(LinkTransport.Ble)
      if (hotspotAllowed(caps)) add(LinkTransport.Hotspot)
    }
  }

  fun backoffMs(failures: Int): Long = min(60_000L, 2_000L shl min(failures, 5))
}

/**
 * Keeps one [DashcamConnection] per paired Dashcam in sync with [PeerStore.peers]. LAN runs in
 * parallel across all paired dashcams; BLE and hotspot are serialized for the shown dashcam through
 * [RadioGate].
 */
class ClientLinkManager(
  private val link: ClientLink,
  private val peers: PeerStore,
  private val discovery: LanDiscovery?,
  private val caps: () -> TransportCaps = { TransportCaps() },
  private val ble: TransportAttempt? = null,
  private val hotspot: TransportAttempt? = null,
) {
  private val _connections = MutableStateFlow<Map<String, DashcamConnection>>(emptyMap())
  val connections: StateFlow<Map<String, DashcamConnection>> = _connections.asStateFlow()

  private val stateFlows = mutableMapOf<String, MutableStateFlow<LinkState>>()
  private val sessionFlows = mutableMapOf<String, MutableStateFlow<ClientSession?>>()
  private val perConnJobs = mutableMapOf<String, List<Job>>()

  private var syncJob: Job? = null
  private var runScope: CoroutineScope? = null

  @Volatile private var foreground: Boolean = true
  private var sleepJob: Job? = null
  private val holds = mutableMapOf<String, Int>()

  private val radioGate =
    RadioGate(
      activeDashcamId = peers.activeDashcamId,
      fallbackActiveId = { dashcam()?.id },
      hasOtherLanSession = { id -> hasOtherLanSession(id) },
    )

  fun dashcam(): PeerRecord? {
    val dashcams = peers.peers.value.filter { it.kind == PeerKind.Dashcam }
    val activeId = peers.activeDashcamId.value
    return (if (activeId != null) dashcams.firstOrNull { it.id == activeId } else null) ?: dashcams.firstOrNull()
  }

  @Synchronized
  fun state(id: String): StateFlow<LinkState> =
    stateFlows.getOrPut(id) {
      val initial = _connections.value[id]?.state?.value ?: initialLinkState(id)
      MutableStateFlow(initial)
    }.asStateFlow()

  @Synchronized
  fun session(id: String): StateFlow<ClientSession?> =
    sessionFlows.getOrPut(id) { MutableStateFlow(_connections.value[id]?.session?.value) }.asStateFlow()

  /** Selects which paired dashcam is shown and kicks its connection without closing others. */
  fun selectDashcam(id: String) {
    val target = peers.find(id) ?: return
    if (target.kind != PeerKind.Dashcam) return
    peers.setActiveDashcam(id)
    kick(id)
  }

  fun start(scope: CoroutineScope) {
    if (syncJob?.isActive == true) return
    val managerScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    runScope = managerScope
    syncJob =
      managerScope.launch {
        peers.peers
          .map { list -> list.filter { it.kind == PeerKind.Dashcam }.map { it.id }.toSet() }
          .distinctUntilChanged()
          .collect { ids -> reconcileConnections(ids, managerScope) }
      }
  }

  fun kick(id: String) {
    _connections.value[id]?.kick()
  }

  fun kickAll() {
    _connections.value.values.forEach { it.kick() }
  }

  /** Closes the active session if it belongs to [peerId] and kicks reconnect. */
  fun dropSession(peerId: String) {
    _connections.value[peerId]?.drop()
  }

  /** Retry now instead of waiting out the backoff (pull-to-refresh, network change). */
  fun reconnectNow() {
    kickAll()
  }

  /**
   * Reports whether the UI is in the foreground. In the background, connections without an active
   * [hold] (offload or Android Auto) are stopped after 30 s to save battery. Returning to foreground
   * restarts all paired connections and kicks them immediately.
   */
  @Synchronized
  fun setForeground(inForeground: Boolean) {
    if (foreground == inForeground) return
    foreground = inForeground
    sleepJob?.cancel()
    sleepJob = null
    val scope = runScope ?: return
    if (inForeground) {
      _connections.value.values.forEach { it.start() }
      kickAll()
    } else {
      scheduleBackgroundSleep(scope)
    }
  }

  /** Keeps [dashcamId]'s connection alive while in background (e.g. active offload or Android Auto). */
  @Synchronized
  fun hold(dashcamId: String) {
    if (dashcamId.isBlank()) return
    holds[dashcamId] = (holds[dashcamId] ?: 0) + 1
    _connections.value[dashcamId]?.let {
      it.start()
      it.kick()
    }
  }

  /** Releases a previous [hold] on [dashcamId]. */
  @Synchronized
  fun release(dashcamId: String) {
    val count = (holds[dashcamId] ?: 0) - 1
    if (count <= 0) holds.remove(dashcamId) else holds[dashcamId] = count
    if (!foreground && count <= 0) {
      runScope?.let { scheduleBackgroundSleep(it) }
    }
  }

  @Synchronized
  private fun isHeld(dashcamId: String): Boolean = (holds[dashcamId] ?: 0) > 0

  @Synchronized
  private fun startIfActive(id: String, conn: DashcamConnection) {
    if (_connections.value[id] === conn && (foreground || isHeld(id))) conn.start()
  }

  private fun scheduleBackgroundSleep(scope: CoroutineScope) {
    sleepJob?.cancel()
    sleepJob =
      scope.launch {
        delay(BACKGROUND_GRACE_MS)
        val snapshot = _connections.value.entries.toList()
        for ((id, conn) in snapshot) {
          ensureActive()
          if (foreground || isHeld(id)) continue
          withContext(NonCancellable) {
            conn.stop()
            startIfActive(id, conn)
          }
        }
      }
  }

  suspend fun stop() {
    sleepJob?.cancel()
    sleepJob = null
    syncJob?.cancel()
    syncJob = null
    // Taken now: a start() while the connections below close gets its own scope, which must survive.
    val stoppedScope = runScope
    runScope = null
    val existing = _connections.value
    _connections.value = emptyMap()
    perConnJobs.values.flatten().forEach { it.cancel() }
    perConnJobs.clear()
    existing.values.forEach { it.close() }
    resetAllFlows()
    stoppedScope?.cancel()
  }

  private suspend fun reconcileConnections(ids: Set<String>, scope: CoroutineScope) {
    val current = _connections.value.toMutableMap()
    val removed = current.keys - ids
    for (id in removed) {
      perConnJobs.remove(id)?.forEach { it.cancel() }
      current.remove(id)?.close()
      markRemoved(id)
    }
    val added = mutableListOf<Pair<String, DashcamConnection>>()
    for (id in ids - current.keys) {
      val conn = DashcamConnection(id, link, peers, discovery, scope, caps, ble, hotspot, radioGate)
      current[id] = conn
      val sFlow = mutableStateFlowFor(id, conn.state.value)
      val sessFlow = mutableSessionFlowFor(id, conn.session.value)
      perConnJobs[id] =
        listOf(
          scope.launch {
            conn.state.collect { st ->
              sessFlow.value = conn.session.value
              sFlow.value = st
            }
          },
          scope.launch { conn.session.collect { sessFlow.value = it } },
        )
      added += id to conn
    }
    _connections.value = current.toMap()
    for ((id, conn) in added) startIfActive(id, conn)
  }

  @Synchronized
  private fun mutableStateFlowFor(id: String, initial: LinkState): MutableStateFlow<LinkState> =
    stateFlows.getOrPut(id) { MutableStateFlow(initial) }

  @Synchronized
  private fun mutableSessionFlowFor(id: String, initial: ClientSession?): MutableStateFlow<ClientSession?> =
    sessionFlows.getOrPut(id) { MutableStateFlow(initial) }

  @Synchronized
  private fun markRemoved(id: String) {
    sessionFlows[id]?.value = null
    stateFlows[id]?.value = LinkState.NotPaired
  }

  @Synchronized
  private fun resetAllFlows() {
    sessionFlows.values.forEach { it.value = null }
    stateFlows.forEach { (id, flow) -> flow.value = initialLinkState(id) }
  }

  @Synchronized
  private fun hasOtherLanSession(exceptId: String): Boolean =
    _connections.value.any { (id, conn) -> id != exceptId && conn.state.value is LinkState.Connected } ||
      holds.any { (id, count) -> id != exceptId && count > 0 }

  private fun initialLinkState(id: String): LinkState =
    if (peers.find(id)?.kind == PeerKind.Dashcam) LinkState.Waiting(0L) else LinkState.NotPaired

  private companion object {
    const val BACKGROUND_GRACE_MS = 30_000L
  }
}
