package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.DeviceIdentity
import io.github.raghavsatyadev.dashlink.link.FrameCipher
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.NoiseHandshake
import io.github.raghavsatyadev.dashlink.link.NoisePattern
import io.github.raghavsatyadev.dashlink.link.PairConfirm
import io.github.raghavsatyadev.dashlink.link.PairHello
import io.github.raghavsatyadev.dashlink.link.PairingInvite
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.PeerRole
import io.github.raghavsatyadev.dashlink.link.PeerStore
import io.github.raghavsatyadev.dashlink.link.WsSecureChannel
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.toCbor
import io.github.raghavsatyadev.dashlink.link.toHex
import io.ktor.server.application.install
import io.ktor.server.cio.CIO as ServerCIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Where the Client's "Show QR" flow is. */
sealed interface ClientPairStatus {
  data object Idle : ClientPairStatus

  data object Starting : ClientPairStatus

  class ShowingCode(val uri: String, val expiresAtMs: Long) : ClientPairStatus

  data object Handshaking : ClientPairStatus

  class ConfirmSas(val sas: String, val dashcamName: String) : ClientPairStatus

  class Done(val dashcam: PeerRecord) : ClientPairStatus

  class Failed(val reason: String) : ClientPairStatus

  data object Expired : ClientPairStatus
}

/**
 * The Client side of first pairing. It serves `ws://<lan>/v1/pair` only while its QR is on screen
 * (10 minutes at most) and handles one Dashcam at a time:
 *
 * 1. Client → `KXpsk2 msg1` (`-> e`, no secrets in its payload).
 * 2. Dashcam → `msg2` with its [PairHello]; a Dashcam without the QR's PSK fails here.
 * 3. Both sides show the SAS from the handshake hash; the Client sends its [PairHello] encrypted,
 *    then a [PairConfirm] once the user compares the codes. Only then does either side store the peer.
 */
class ClientPairingListener(
  private val identity: DeviceIdentity,
  private val peers: PeerStore,
  private val clock: () -> Long,
  private val myName: () -> String,
  private val lanAddresses: () -> List<String>,
) {
  private val _status = MutableStateFlow<ClientPairStatus>(ClientPairStatus.Idle)
  val status: StateFlow<ClientPairStatus> = _status.asStateFlow()

  private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
  private var invite: PairingInvite? = null
  private var confirm: CompletableDeferred<Boolean>? = null
  private var ttlJob: Job? = null
  private var failures = 0
  private val busy = Mutex()

  /** Starts listening and shows a fresh QR; any earlier attempt is dropped. */
  suspend fun start(scope: CoroutineScope) {
    stop()
    _status.value = ClientPairStatus.Starting
    failures = 0
    try {
      val srv =
        embeddedServer(ServerCIO, port = 0, host = "0.0.0.0") {
          install(ServerWebSockets) { maxFrameSize = 64 * 1024L }
          routing { webSocket(PATH) { handle(this) } }
        }
      srv.startSuspend(wait = false)
      server = srv
      val port = srv.engine.resolvedConnectors().first().port
      val lan = lanAddresses().map { "$it:$port" }
      if (lan.isEmpty()) {
        stopServer()
        _status.value = ClientPairStatus.Failed("Connect this device to Wi-Fi or turn on its hotspot, then try again.")
        return
      }
      val inv = PairingInvite.create(PairingInvite.Kind.Pair, identity, lan, clock())
      invite = inv
      _status.value = ClientPairStatus.ShowingCode(inv.toUri(), inv.expiresAtMs)
      ttlJob =
        scope.launch {
          delay((inv.expiresAtMs - clock()).coerceAtLeast(0))
          if (_status.value !is ClientPairStatus.Done) {
            confirm?.complete(false)
            stopServer()
            _status.value = ClientPairStatus.Expired
          }
        }
    } catch (t: Throwable) {
      stopServer()
      _status.value = 
        ClientPairStatus.Failed("Couldn't start pairing. Check the Wi-Fi connection and try again.")
    }
  }

  /** The user's answer to "do both codes match?". */
  fun confirmSas(accepted: Boolean) {
    confirm?.complete(accepted)
  }

  suspend fun stop() {
    confirm?.complete(false)
    ttlJob?.cancel()
    ttlJob = null
    stopServer()
    _status.value = ClientPairStatus.Idle
  }

  private suspend fun stopServer() {
    invite = null
    server?.let { runCatching { it.stopSuspend(200, 1_000) } }
    server = null
  }

  private suspend fun handle(ws: DefaultWebSocketSession) {
    val inv = invite ?: return
    if (!busy.tryLock()) return
    try {
      if (clock() > inv.expiresAtMs) return
      _status.value = ClientPairStatus.Handshaking
      val hs = NoiseHandshake(NoisePattern.KXpsk2, true, identity.dh, null, inv.psk, inv.prologue())
      ws.send(Frame.Binary(true, hs.writeMessage(ByteArray(0))))
      val hello = hs.readMessage(withTimeout(STEP_TIMEOUT_MS) { ws.receiveBinary() }).fromCbor<PairHello>()
      val dhPub = hs.remoteStatic ?: throw LinkException("No dashcam key")
      if (hello.kind != PeerKind.Dashcam || hello.sigPub.size != 65) throw LinkException("Not a dashcam")
      val result = hs.result()
      val dashId = DeviceIdentity.deviceIdOf(hello.sigPub, dhPub).toHex()
      val channel = WsSecureChannel(ws, FrameCipher(result, clock), dashId)
      channel.send(PairHello(myName(), PeerKind.Client, identity.sig.publicKey).toCbor())
      val waiter = CompletableDeferred<Boolean>()
      confirm = waiter
      val name = hello.name.ifBlank { "Dashcam" }.take(64)
      _status.value = ClientPairStatus.ConfirmSas(result.sas, name)
      val accepted = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { waiter.await() } ?: false
      channel.send(PairConfirm(accepted).toCbor())
      if (!accepted) {
        _status.value = ClientPairStatus.Failed("Pairing cancelled. Nothing was saved on either device.")
        stopServer()
        return
      }
      val record =
        PeerRecord(
          dashId,
          name,
          PeerKind.Dashcam,
          PeerRole.Admin,
          dhPub,
          hello.sigPub,
          clock(),
          lastLan = hello.lan.take(4),
          advKey = hello.advKey,
        )
      peers.upsert(record)
      // The Dashcam acknowledges once it has stored us; a lost ack still leaves a usable pairing.
      withTimeoutOrNull(ACK_TIMEOUT_MS) { runCatching { channel.receive() } }
      _status.value = ClientPairStatus.Done(record)
      stopServer()
    } catch (t: Throwable) {
      if (_status.value is ClientPairStatus.Handshaking && invite != null && ++failures < MAX_FAILURES) {
        // A stray or wrong-PSK connection: keep the same QR on screen for the real dashcam.
        _status.value = ClientPairStatus.ShowingCode(inv.toUri(), inv.expiresAtMs)
      } else if (_status.value !is ClientPairStatus.Done && _status.value !is ClientPairStatus.Expired) {
        _status.value = ClientPairStatus.Failed("Pairing failed. Show a new code and try again.")
        stopServer()
      }
    } finally {
      confirm = null
      busy.unlock()
    }
  }

  companion object {
    const val PATH = "/v1/pair"
    private const val STEP_TIMEOUT_MS = 20_000L
    private const val CONFIRM_TIMEOUT_MS = 180_000L
    private const val ACK_TIMEOUT_MS = 5_000L
    private const val MAX_FAILURES = 5
  }
}

/** Next binary frame, skipping pings; throws when the socket closes. */
internal suspend fun DefaultWebSocketSession.receiveBinary(): ByteArray {
  while (true) {
    when (val f = incoming.receive()) {
      is Frame.Binary -> return f.readBytes()
      is Frame.Close -> throw LinkException("Closed")
      else -> Unit
    }
  }
}
