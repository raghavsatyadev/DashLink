package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.lan.AddressKeeper
import io.github.raghavsatyadev.appkit.lan.LanDiscovery
import io.github.raghavsatyadev.appkit.lan.find
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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

  data class Connected(val transport: LinkTransport, val dashcamName: String) : LinkState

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
 * Keeps the Client connected to its paired Dashcam, escalating through [LinkEscalation.plan] and
 * backing off between rounds. [AddressKeeper] keeps the saved LAN address fresh while disconnected.
 */
class ClientLinkManager(
  private val link: ClientLink,
  private val peers: PeerStore,
  private val discovery: LanDiscovery?,
  private val caps: () -> TransportCaps = { TransportCaps() },
  private val ble: TransportAttempt? = null,
  private val hotspot: TransportAttempt? = null,
) {
  private val _state = MutableStateFlow<LinkState>(LinkState.NotPaired)
  val state: StateFlow<LinkState> = _state.asStateFlow()

  private val _session = MutableStateFlow<ClientSession?>(null)
  val session: StateFlow<ClientSession?> = _session.asStateFlow()

  private var job: Job? = null
  private val kick = MutableStateFlow(0)

  fun dashcam(): PeerRecord? = peers.peers.value.firstOrNull { it.kind == PeerKind.Dashcam }

  fun start(scope: CoroutineScope) {
    if (job?.isActive == true) return
    job =
      scope.launch {
        discovery?.let { d ->
          val lost = _state.map { s -> if (s is LinkState.Connected) null else dashcam()?.let { MdnsTag.of(it.id) } }
          AddressKeeper(lost, d, onFound = { svc ->
              dashcam()?.let { peers.upsert(it.copy(lastLan = (listOf("${svc.host}:${svc.port}") + it.lastLan).distinct().take(4))) }
            })
            .start(this)
        }
        var failures = 0
        while (isActive) {
          val cam = dashcam()
          if (cam == null) {
            _state.value = LinkState.NotPaired
            peers.peers.first { list -> list.any { it.kind == PeerKind.Dashcam } }
            continue
          }
          val s = connectOnce(cam, this)
          if (s != null) {
            failures = 0
            _session.value = s
            _state.value = LinkState.Connected(s.transport, cam.name)
            s.peer.closed.await()
            _session.value = null
            continue
          }
          val wait = LinkEscalation.backoffMs(failures++)
          _state.value = LinkState.Waiting(wait)
          val k = kick.value
          withTimeoutOrNull(wait) { kick.first { it != k } }
        }
      }
  }

  /** Retry now instead of waiting out the backoff (pull-to-refresh, network change). */
  fun reconnectNow() {
    kick.value++
  }

  suspend fun stop() {
    val active = job
    job = null
    active?.cancel()
    _session.value?.close()
    _session.value = null
    if (_state.value is LinkState.Connected) {
      _state.value = if (dashcam() == null) LinkState.NotPaired else LinkState.Waiting(0L)
    }
  }

  private suspend fun connectOnce(cam: PeerRecord, scope: CoroutineScope): ClientSession? {
    for (stage in LinkEscalation.plan(caps())) {
      _state.value = LinkState.Searching(stage)
      val s =
        try {
          when (stage) {
            LinkTransport.Lan -> lan(cam, scope)
            LinkTransport.Ble -> ble?.attempt(cam, link, scope)
            LinkTransport.Hotspot -> hotspot?.attempt(cam, link, scope)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          null
        }
      if (s != null) return s
    }
    return null
  }

  private suspend fun lan(cam: PeerRecord, scope: CoroutineScope): ClientSession? {
    for (hp in cam.lastLan) {
      withTimeoutOrNull(ATTEMPT_MS) {
          try {
            link.connectLan(cam, hp, scope)
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            null
          }
        }
        ?.let {
          return it
        }
    }
    val found = discovery?.find(MdnsTag.of(cam.id)) ?: return null
    return withTimeoutOrNull(ATTEMPT_MS) { link.connectLan(cam, "${found.host}:${found.port}", scope) }
  }

  private companion object {
    const val ATTEMPT_MS = 6_000L
  }
}
