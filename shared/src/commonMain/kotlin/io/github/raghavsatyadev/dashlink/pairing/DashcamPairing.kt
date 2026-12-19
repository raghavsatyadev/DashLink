package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.DeviceIdentity
import io.github.raghavsatyadev.dashlink.link.FrameCipher
import io.github.raghavsatyadev.dashlink.link.LinkCrypto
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
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout

/**
 * The Dashcam side of first pairing, after it scanned the Client's `dashlink://pair` QR: it dials
 * the Client's `/v1/pair` listener and answers KXpsk2 as responder (it knows the Client's static
 * key from the QR; the Client learns the Dashcam's from msg2).
 */
class DashcamPairing(
  private val identity: DeviceIdentity,
  private val peers: PeerStore,
  private val clock: () -> Long,
  private val myName: () -> String,
  /** This Dashcam's own `/v1/hs` addresses, so the Client can reconnect without mDNS. */
  private val myLan: () -> List<String>,
) {
  /**
   * Runs the handshake and returns the stored Client. [onSas] fires once the code is known (speak
   * it); the call then waits up to [confirmTimeoutMs] for the user's answer on the Client.
   */
  suspend fun pair(
    invite: PairingInvite,
    onSas: suspend (sas: String, clientName: String) -> Unit,
    confirmTimeoutMs: Long = 180_000,
  ): PeerRecord {
    if (invite.kind != PairingInvite.Kind.Pair) throw LinkException("That is not a pairing code")
    if (invite.lan.isEmpty()) throw LinkException("Put both devices on the same Wi-Fi or hotspot and show a new code.")
    val http =
      HttpClient(ClientCIO) {
        install(ClientWebSockets)
        install(HttpTimeout) { connectTimeoutMillis = 4_000 }
      }
    try {
      for (hostPort in invite.lan) {
        val ws =
          try {
            http.webSocketSession("ws://$hostPort${ClientPairingListener.PATH}")
          } catch (e: CancellationException) {
            throw e
          } catch (_: Throwable) {
            continue
          }
        try {
          return run(ws, invite, onSas, confirmTimeoutMs)
        } finally {
          runCatching { ws.close() }
        }
      }
      throw LinkException("Couldn't reach the other device. Put both on the same Wi-Fi or hotspot and try again.")
    } finally {
      http.close()
    }
  }

  private suspend fun run(
    ws: DefaultWebSocketSession,
    invite: PairingInvite,
    onSas: suspend (String, String) -> Unit,
    confirmTimeoutMs: Long,
  ): PeerRecord {
    val hs = NoiseHandshake(NoisePattern.KXpsk2, false, identity.dh, invite.dhPub, invite.psk, invite.prologue())
    hs.readMessage(withTimeout(STEP_TIMEOUT_MS) { ws.receiveBinary() })
    val hello = PairHello(myName(), PeerKind.Dashcam, identity.sig.publicKey, myLan(), peers.advKey())
    ws.send(Frame.Binary(true, hs.writeMessage(hello.toCbor())))
    val result = hs.result()
    val channel = WsSecureChannel(ws, FrameCipher(result, clock), invite.deviceId)
    val client = withTimeout(STEP_TIMEOUT_MS) { channel.receive() }.fromCbor<PairHello>()
    if (client.kind != PeerKind.Client || !LinkCrypto.constantTimeEquals(client.sigPub, invite.sigPub)) {
      throw LinkException("The other device doesn't match its code. Show a new code and try again.")
    }
    val name = client.name.ifBlank { "Client" }.take(64)
    onSas(result.sas, name)
    val answer = withTimeout(confirmTimeoutMs) { channel.receive() }.fromCbor<PairConfirm>()
    if (!answer.accepted) throw LinkException("Pairing was declined on the other device, so nothing was saved.")
    val record =
      PeerRecord(invite.deviceId, name, PeerKind.Client, PeerRole.Admin, invite.dhPub, invite.sigPub, clock())
    peers.upsert(record)
    runCatching { channel.send(PairConfirm(true).toCbor()) }
    return record
  }

  private companion object {
    const val STEP_TIMEOUT_MS = 20_000L
  }
}
