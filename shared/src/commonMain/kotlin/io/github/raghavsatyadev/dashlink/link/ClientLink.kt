package io.github.raghavsatyadev.dashlink.link

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.pingInterval
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeFully
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope

/**
 * The Client's side of the link: KK reconnect over `/v1/hs` + `/v1/ws`, enrollment redemption, and
 * DL1 file downloads. Discovery and transport choice live in [ClientLinkManager].
 */
class ClientLink(
  private val identity: DeviceIdentity,
  private val peers: PeerStore,
  private val clock: () -> Long,
  private val myName: () -> String,
) {
  internal val http =
    HttpClient(ClientCIO) {
      install(ClientWebSockets) { pingInterval = 15.seconds }
      install(HttpTimeout) {
        connectTimeoutMillis = 4_000
        requestTimeoutMillis = Long.MAX_VALUE
      }
    }

  /** First message of a KK reconnect, also used over BLE's HS characteristic. */
  fun startKk(dashcam: PeerRecord): Pair<NoiseHandshake, ByteArray> {
    val hs =
      NoiseHandshake(NoisePattern.KK, true, identity.dh, dashcam.dhPub, null, LinkServerCore.kkPrologue(identity.deviceId))
    val msg1 = hs.writeMessage(PairHello(myName(), PeerKind.Client, identity.sig.publicKey).toCbor())
    return hs to (byteArrayOf(LinkServerCore.KK) + identity.deviceId + msg1)
  }

  /** Finishes a KK reconnect from the `/v1/hs` reply; returns session id, keys and status. */
  fun finishKk(dashcam: PeerRecord, hs: NoiseHandshake, reply: ByteArray): Triple<ByteArray, HandshakeResult, StatusResult> {
    if (reply.size < 16) throw LinkException("Bad handshake reply")
    val status = hs.readMessage(reply.copyOfRange(16, reply.size)).fromCbor<StatusResult>()
    if (status.advKey.isNotEmpty() && !status.advKey.contentEquals(dashcam.advKey)) {
      peers.update(dashcam.id) { it.copy(advKey = status.advKey, lastLan = status.lan.ifEmpty { it.lastLan }) }
    }
    return Triple(reply.copyOf(16), hs.result(), status)
  }

  suspend fun connectLan(dashcam: PeerRecord, hostPort: String, scope: CoroutineScope): ClientSession {
    val (hs, body) = startKk(dashcam)
    val reply = postHs(hostPort, body)
    val (sessionId, result, _) = finishKk(dashcam, hs, reply)
    if (peers.find(dashcam.id)?.lastLan?.firstOrNull() != hostPort) {
      peers.update(dashcam.id) { it.copy(lastLan = (listOf(hostPort) + it.lastLan).distinct().take(4)) }
    }
    return openSocket(hostPort, sessionId, result, dashcam.id, scope)
  }

  /**
   * Redeems an enrollment invite (`dashlink://enroll`) made by an ADMIN Client. The Dashcam is the
   * KXpsk2 initiator here because the invite carries its static key.
   */
  suspend fun redeemEnroll(invite: PairingInvite, scope: CoroutineScope): Pair<PeerRecord, ClientSession> {
    if (invite.kind != PairingInvite.Kind.Enroll) throw LinkException("Not an enrollment code")
    var last: Throwable = LinkException("No address in the code")
    for (hostPort in invite.lan) {
      try {
        val started = postHs(hostPort, byteArrayOf(LinkServerCore.ENROLL_START) + invite.nonce)
        if (started.size < 16) throw LinkException("Bad reply")
        val hs = NoiseHandshake(NoisePattern.KXpsk2, false, identity.dh, invite.dhPub, invite.psk, invite.prologue())
        val hello = hs.readMessage(started.copyOfRange(16, started.size)).fromCbor<PairHello>()
        if (!LinkCrypto.constantTimeEquals(hello.sigPub, invite.sigPub)) throw LinkException("Dashcam key mismatch")
        val msg2 = hs.writeMessage(PairHello(myName(), PeerKind.Client, identity.sig.publicKey).toCbor())
        val sessionId = postHs(hostPort, byteArrayOf(LinkServerCore.ENROLL_FINISH) + started.copyOf(16) + msg2)
        if (sessionId.size != 16) throw LinkException("Bad reply")
        val record =
          PeerRecord(
            invite.deviceId,
            hello.name.ifBlank { "Dashcam" }.take(64),
            PeerKind.Dashcam,
            PeerRole.Viewer,
            invite.dhPub,
            invite.sigPub,
            clock(),
            lastLan = listOf(hostPort),
          )
        peers.upsert(record)
        return record to openSocket(hostPort, sessionId, hs.result(), record.id, scope)
      } catch (t: Throwable) {
        last = t
      }
    }
    throw last as? LinkException ?: LinkException("Couldn't reach the Dashcam")
  }

  private suspend fun postHs(hostPort: String, body: ByteArray): ByteArray {
    val resp = http.post("http://$hostPort/v1/hs") { setBody(body) }
    if (resp.status != HttpStatusCode.OK) throw LinkException("Dashcam refused the connection")
    return resp.body()
  }

  private suspend fun openSocket(
    hostPort: String,
    sessionId: ByteArray,
    result: HandshakeResult,
    peerId: String,
    scope: CoroutineScope,
  ): ClientSession {
    val ws = http.webSocketSession("ws://$hostPort/v1/ws?s=${sessionId.toHex()}")
    val peer = LinkPeer(WsSecureChannel(ws, FrameCipher(result, clock), peerId))
    peer.start(scope)
    return ClientSession(this, peer, result, hostPort, sessionId.toHex())
  }

  /** Wraps a non-HTTP channel (BLE) that finished [startKk]/[finishKk] as a session without files. */
  fun attach(channel: SecureChannel, result: HandshakeResult, scope: CoroutineScope): ClientSession {
    val peer = LinkPeer(channel)
    peer.start(scope)
    return ClientSession(this, peer, result, null, null)
  }

  fun cipherFor(result: HandshakeResult): FrameCipher = FrameCipher(result, clock)

  internal val signer: SigKeyPair
    get() = identity.sig

  internal fun now(): Long = clock()

  fun close() = http.close()
}

/** A connected Dashcam. [hostPort] is null when the link runs over BLE (no file transfer). */
class ClientSession(
  private val link: ClientLink,
  val peer: LinkPeer,
  private val result: HandshakeResult,
  val hostPort: String?,
  private val sessionId: String?,
) {
  val transport: LinkTransport
    get() = peer.channel.transport

  /** [command] signed with this device's own key and clock. */
  suspend fun command(type: CommandType, payload: ByteArray): ByteArray = command(type, payload, link.signer, link.now())

  /** Sends a command; destructive ones are signed with this device's `idSig`. */
  suspend fun command(type: CommandType, payload: ByteArray, signer: SigKeyPair, nowMs: Long): ByteArray {
    val env = CommandEnvelope.create(type, payload, nowMs, if (type.destructive) signer else null)
    val res = peer.call(env)
    if (!res.ok) throw LinkException(res.error ?: "Command failed")
    return res.payload
  }

  /** Streams a segment from [fromChunk] (resume) into [sink], one verified 64 KiB chunk at a time. */
  suspend fun download(segment: SegmentInfo, fromChunk: Long = 0, sink: suspend (index: Long, bytes: ByteArray) -> Unit) {
    val hp = hostPort ?: throw LinkException("Files need a Wi-Fi link")
    val dl1 = Dl1Stream(result.exporterSecret, segment.id, segment.sizeBytes)
    link.http
      .prepareGet("http://$hp/v1/files/${segment.id}?from=$fromChunk") {
        header(SESSION_HEADER, sessionId)
        timeout { socketTimeoutMillis = DOWNLOAD_SOCKET_TIMEOUT_MS }
      }
      .execute {
      if (it.status != HttpStatusCode.OK) throw LinkException("File not available")
      val ch = it.bodyAsChannel()
      val header = ByteArray(Dl1Stream.HEADER_LEN).also { h -> ch.readFully(h) }
      dl1.verifyHeader(header, fromChunk)
      for (i in fromChunk until dl1.chunkCount) {
        val len = ch.readInt()
        if (len !in (LinkCrypto.IV_LEN + LinkCrypto.TAG_LEN)..Dl1Stream.MAX_SEALED) throw LinkException("Bad chunk length")
        val sealed = ByteArray(len).also { b -> ch.readFully(b) }
        sink(i, dl1.openChunk(i, sealed))
      }
    }
  }

  /** Downloads an authenticated telemetry sidecar (`srt` or `jsonl`) using a distinct DL1 file id. */
  suspend fun downloadSidecar(segmentId: String, kind: String, sizeBytes: Long): ByteArray {
    require(kind == "srt" || kind == "jsonl") { "Unsupported sidecar kind: $kind" }
    val hp = hostPort ?: throw LinkException("Files need a Wi-Fi link")
    val resp =
      link.http.get("http://$hp/v1/files/$segmentId/$kind") {
        header(SESSION_HEADER, sessionId)
        timeout { socketTimeoutMillis = DOWNLOAD_SOCKET_TIMEOUT_MS }
      }
    if (resp.status != HttpStatusCode.OK) throw LinkException("Sidecar $kind not available")
    val dl1 = Dl1Stream(result.exporterSecret, "$segmentId.$kind", sizeBytes)
    return dl1.decode(resp.body())
  }

  suspend fun thumbnail(segmentId: String): ByteArray? {
    val hp = hostPort ?: return null
    val resp = link.http.get("http://$hp/v1/thumbs/$segmentId") { header(SESSION_HEADER, sessionId) }
    if (resp.status != HttpStatusCode.OK) return null
    val size = resp.headers[SIZE_HEADER]?.toLongOrNull() ?: return null
    return runCatching { Dl1Stream(result.exporterSecret, "thumb:$segmentId", size).decode(resp.body()) }.getOrNull()
  }

  /**
   * Authorizes a signed ADMIN `PushUpdate` command and streams the DL1-encrypted APK to
   * `POST /v1/update`. Throws [LinkException] if offline, unauthorized, or rejected.
   */
  suspend fun pushUpdate(
    versionCode: Long,
    sizeBytes: Long,
    sha256: ByteArray,
    readChunk: suspend (index: Long, size: Int) -> ByteArray,
    onProgress: (Float) -> Unit = {},
  ) {
    val hp = hostPort ?: throw LinkException("Pushing updates needs a Wi-Fi link")
    val sid = sessionId ?: throw LinkException("Pushing updates needs a Wi-Fi link")
    command(CommandType.PushUpdate, PushUpdatePayload(versionCode, sizeBytes, sha256).toCbor())
    val fileId = "update:${sha256.toHex().lowercase()}"
    val dl1 = Dl1Stream(result.exporterSecret, fileId, sizeBytes)
    val resp =
      link.http.post("http://$hp/v1/update") {
        header(SESSION_HEADER, sid)
        setBody(
          object : OutgoingContent.WriteChannelContent() {
            override val contentType: ContentType = ContentType.Application.OctetStream

            override suspend fun writeTo(channel: ByteWriteChannel) {
              channel.writeFully(dl1.header(0L))
              for (i in 0 until dl1.chunkCount) {
                val want = minOf(Dl1Stream.CHUNK.toLong(), sizeBytes - i * Dl1Stream.CHUNK).toInt()
                val plain = readChunk(i, want)
                channel.writeFully(dl1.sealChunk(i, plain))
                onProgress(((i + 1).toFloat() / dl1.chunkCount.coerceAtLeast(1)).coerceIn(0f, 1f))
              }
            }
          }
        )
      }
    if (resp.status != HttpStatusCode.OK) {
      val body = runCatching { resp.bodyAsText() }.getOrNull().orEmpty().trim()
      throw LinkException(body.ifBlank { "Dashcam rejected the update (${resp.status.value})" })
    }
  }

  suspend fun close() = peer.channel.close()

  companion object {
    const val SESSION_HEADER = "X-DL-Session"
    const val SIZE_HEADER = "X-DL-Size"
    private const val DOWNLOAD_SOCKET_TIMEOUT_MS = 30_000L
  }
}
