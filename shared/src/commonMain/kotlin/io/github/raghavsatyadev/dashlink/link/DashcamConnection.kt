package io.github.raghavsatyadev.dashlink.link

import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.appkit.lan.AddressKeeper
import io.github.raghavsatyadev.appkit.lan.LanDiscovery
import io.github.raghavsatyadev.appkit.lan.find
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps a single paired Dashcam connected, escalating through [LinkEscalation.plan] and backing
 * off between rounds. [AddressKeeper] keeps its saved LAN address fresh while disconnected.
 */
class DashcamConnection(
  val dashcamId: String,
  private val link: ClientLink,
  private val peers: PeerStore,
  private val discovery: LanDiscovery?,
  parentScope: CoroutineScope,
  private val caps: () -> TransportCaps = { TransportCaps() },
  private val ble: TransportAttempt? = null,
  private val hotspot: TransportAttempt? = null,
  private val radioGate: RadioGate? = null,
) {
  private val supervisor = SupervisorJob(parentScope.coroutineContext[Job])
  private val scope = CoroutineScope(parentScope.coroutineContext + supervisor)

  private val _state = MutableStateFlow<LinkState>(LinkState.Waiting(0L))
  val state: StateFlow<LinkState> = _state.asStateFlow()

  private val _session = MutableStateFlow<ClientSession?>(null)
  val session: StateFlow<ClientSession?> = _session.asStateFlow()

  private var job: Job? = null
  private val kick = MutableStateFlow(0)

  fun start() {
    if (job?.isActive == true) return
    job =
      scope.launch {
        discovery?.let { d ->
          val tag = MdnsTag.of(dashcamId)
          val lost = _state.map { s -> if (s is LinkState.Connected) null else tag }
          AddressKeeper(
              lost,
              d,
              onFound = { svc ->
                peers.update(dashcamId) {
                  it.copy(lastLan = (listOf("${svc.host}:${svc.port}") + it.lastLan).distinct().take(4))
                }
              },
            )
            .start(this)
        }
        var failures = 0
        while (isActive) {
          val cam = peers.find(dashcamId)?.takeIf { it.kind == PeerKind.Dashcam }
          if (cam == null) {
            _state.value = LinkState.NotPaired
            break
          }
          val k = kick.value
          val s = connectOnce(cam, this)
          if (s != null) {
            val connectedAt = TimeSource.Monotonic.markNow()
            _session.value = s
            if (peers.find(dashcamId)?.kind != PeerKind.Dashcam) {
              _session.value = null
              runCatching { s.close() }
              _state.value = LinkState.NotPaired
              break
            }
            _state.value = LinkState.Connected(s.transport, cam.name, cam.id)
            s.peer.closed.await()
            _session.value = null
            if (connectedAt.elapsedNow() >= STABLE_SESSION) {
              failures = 0
              continue
            }
          }
          if (peers.find(dashcamId)?.kind != PeerKind.Dashcam) {
            _state.value = LinkState.NotPaired
            break
          }
          val wait = LinkEscalation.backoffMs(failures++)
          _state.value = LinkState.Waiting(wait)
          withTimeoutOrNull(wait) { kick.first { it != k } }
        }
      }
  }

  /** Retry now instead of waiting out the backoff. */
  fun kick() {
    kick.value++
  }

  /** Closes the active session if any and kicks reconnect. */
  fun drop() {
    val current = _session.value ?: return
    scope.launch { runCatching { current.close() } }
    kick()
  }

  suspend fun stop() {
    val active = job
    job = null
    active?.cancel()
    val prev = _session.value
    _session.value = null
    _state.value = if (peers.find(dashcamId) == null) LinkState.NotPaired else LinkState.Waiting(0L)
    if (prev != null) {
      try {
        prev.close()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        DiagnosticsManager.log(LogLevel.WARN, "DashcamConnection", "Failed closing session for $dashcamId", e)
      }
    }
  }

  /** Permanently shuts down this connection and cancels its [supervisor] job. */
  suspend fun close() {
    try {
      stop()
    } finally {
      supervisor.cancel()
    }
  }

  private suspend fun connectOnce(cam: PeerRecord, scope: CoroutineScope): ClientSession? {
    for (stage in LinkEscalation.plan(caps())) {
      val s =
        try {
          when (stage) {
            LinkTransport.Lan -> {
              _state.value = LinkState.Searching(stage)
              lan(cam, scope)
            }
            LinkTransport.Ble -> {
              val attempt = ble ?: continue
              if (radioGate != null && !radioGate.mayUse(dashcamId)) continue
              _state.value = LinkState.Searching(stage)
              if (radioGate != null) {
                radioGate.runBle(dashcamId) { attempt.attempt(cam, link, scope) }
              } else {
                attempt.attempt(cam, link, scope)
              }
            }
            LinkTransport.Hotspot -> {
              val attempt = hotspot ?: continue
              if (radioGate != null && !radioGate.mayJoinHotspot(dashcamId)) continue
              _state.value = LinkState.Searching(stage)
              if (radioGate != null) {
                radioGate.runHotspot(dashcamId) { attempt.attempt(cam, link, scope) }
              } else {
                attempt.attempt(cam, link, scope)
              }
            }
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
    val STABLE_SESSION = 10.seconds
  }
}
