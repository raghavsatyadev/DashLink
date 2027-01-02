package io.github.raghavsatyadev.dashlink.server

import android.content.Context
import android.net.nsd.NsdManager
import io.github.raghavsatyadev.appkit.lan.LanEndpoint
import io.github.raghavsatyadev.appkit.lan.LocalNetworkAccess
import io.github.raghavsatyadev.appkit.lan.NsdAnnouncer
import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.Dl1Stream
import io.github.raghavsatyadev.dashlink.link.FrameCipher
import io.github.raghavsatyadev.dashlink.link.LinkPeer
import io.github.raghavsatyadev.dashlink.link.LinkServerCore
import io.github.raghavsatyadev.dashlink.link.LivePreviewHub
import io.github.raghavsatyadev.dashlink.link.MdnsTag
import io.github.raghavsatyadev.dashlink.link.PreviewFrameMsg
import io.github.raghavsatyadev.dashlink.link.StartPreviewPayload
import io.github.raghavsatyadev.dashlink.link.WsSecureChannel
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.localLanAddresses
import io.github.raghavsatyadev.dashlink.update.PendingUpdateManager
import io.github.raghavsatyadev.dashlink.update.UpdateUploadOutcome
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO as ServerCIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.origin
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets as ServerWebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeInt
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray

/**
 * The Dashcam's LAN endpoint (Ktor CIO). Exactly four routes exist:
 * - `POST /v1/hs` — KK reconnect and enrollment handshakes ([LinkServerCore.handshake]).
 * - `/v1/ws?s=<session>` — the encrypted command channel, one socket per session.
 * - `GET /v1/files/{id}?from=<chunk>` and `GET /v1/thumbs/{id}` — DL1 streams keyed by the session
 *   in `X-DL-Session`.
 *
 * Anything else, and every refusal, is the same padded 404 so probing can't tell a wrong session
 * from a missing file. A per-address request budget caps brute force.
 */
class DashcamLinkServer(
  context: Context,
  private val core: LinkServerCore,
  private val segments: SegmentSource,
  private val preview: LivePreviewHub,
  private val deviceIdHex: String,
  private val instanceName: String,
  private val updates: PendingUpdateManager? = null,
) {
  private val app = context.applicationContext
  private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
  private var announce: Job? = null
  private var retryJob: Job? = null
  /** Serializes bind and stop, so a bind that finishes during [stop] can't leave a server behind. */
  private val lifecycle = Mutex()
  private val endpoint = MutableStateFlow<LanEndpoint?>(null)
  private val budget = RequestBudget()
  private val sockets = HashMap<String, LinkPeer>()

  /** `host:port` for every LAN address, for pairing hellos and status. */
  fun lan(): List<String> = endpoint.value?.let { e -> localLanAddresses().map { "$it:${e.port}" } }.orEmpty()

  /** The listening port, or null while stopped. */
  fun port(): Int? = endpoint.value?.port

  /** Closes a revoked peer's WebSocket. */
  fun drop(peerId: String, scope: CoroutineScope) {
    synchronized(sockets) { sockets.remove(peerId) }?.let { p -> scope.launch { p.channel.close() } }
  }

  /** Starts the LAN server. Returns true if bound immediately; otherwise retries in [scope] until [stop]. */
  suspend fun start(scope: CoroutineScope): Boolean = lifecycle.withLock {
    if (tryBindAndAnnounce(scope)) return true
    if (retryJob?.isActive != true) {
      retryJob =
        scope.launch {
          var waitMs = BIND_RETRY_INITIAL_MS
          while (server == null) {
            delay(waitMs)
            if (lifecycle.withLock { tryBindAndAnnounce(scope) }) break
            waitMs = (waitMs * 2).coerceAtMost(BIND_RETRY_MAX_MS)
          }
        }
    }
    return false
  }

  private suspend fun tryBindAndAnnounce(scope: CoroutineScope): Boolean {
    if (server != null) return true
    val srv = bind(PREFERRED_PORT) ?: bind(0) ?: return false
    server = srv
    val port = srv.engine.resolvedConnectors().first().port
    endpoint.value = LanEndpoint("0.0.0.0", port)
    val nsd = app.getSystemService(NsdManager::class.java)
    if (nsd != null) {
      announce =
        NsdAnnouncer(nsd, SERVICE_TYPE, instanceName, endpoint, mapOf("id" to MdnsTag.of(deviceIdHex)), LocalNetworkAccess(app))
          .start(scope)
    }
    return true
  }

  suspend fun stop() {
    retryJob?.cancel()
    lifecycle.withLock {
      retryJob?.cancel()
      retryJob = null
      announce?.cancel()
      announce = null
      endpoint.value = null
      server?.let { runCatching { it.stopSuspend(200, 1_000) } }
      server = null
    }
  }

  private suspend fun bind(port: Int): EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? {
    val srv = build(port)
    return try {
      srv.startSuspend(wait = false)
      srv
    } catch (e: CancellationException) {
      withContext(NonCancellable) { runCatching { srv.stopSuspend(0, 500) } }
      currentCoroutineContext().ensureActive()
      null
    } catch (_: Throwable) {
      null
    }
  }

  private fun build(port: Int) =
    embeddedServer(ServerCIO, port = port, host = "0.0.0.0", watchPaths = emptyList()) {
      install(ServerWebSockets) {
        pingPeriod = 15.seconds
        timeout = 45.seconds
        maxFrameSize = MAX_WS_FRAME
      }
      routing {
        post("/v1/hs") { handshake(call) }
        webSocket("/v1/ws") {
          val ip = call.request.origin.remoteHost
          val session = if (budget.take(ip)) core.claimForSocket(call.request.queryParameters["s"]) else null
          if (session == null) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, ""))
            return@webSocket
          }
          val channel = WsSecureChannel(this, FrameCipher(session.result, System::currentTimeMillis), session.peerId)
          var previewJob: Job? = null
          lateinit var peer: LinkPeer
          peer =
            LinkPeer(channel) { msg ->
              val res = core.onCommand(session, msg)
              if (res.ok && msg.env.type == CommandType.StartPreview) {
                previewJob?.cancel()
                val req = runCatching { msg.env.payload.fromCbor<StartPreviewPayload>() }.getOrNull()
                val minGapMs = 1_000L / (req?.maxFps ?: 10).coerceIn(1, 10)
                previewJob = launch {
                  var lastSent = 0L
                  preview.frames.collect { f ->
                    if (f.timestampMs - lastSent >= minGapMs) {
                      lastSent = f.timestampMs
                      peer.push(PreviewFrameMsg(f.jpeg, f.timestampMs))
                    }
                  }
                }
              } else if (res.ok && msg.env.type == CommandType.StopPreview) {
                previewJob?.cancel()
              }
              res
            }
          synchronized(sockets) { sockets.put(session.peerId, peer) }?.let { old -> launch { old.channel.close() } }
          peer.start(this).join()
          previewJob?.cancel()
          synchronized(sockets) { if (sockets[session.peerId] === peer) sockets.remove(session.peerId) }
        }
        get("/v1/files/{id}") { file(call) }
        get("/v1/files/{id}/srt") { sidecar(call, "srt") }
        get("/v1/files/{id}/jsonl") { sidecar(call, "jsonl") }
        get("/v1/thumbs/{id}") { thumb(call) }
        post("/v1/update") { update(call) }
        route("{...}") { handle { notFound(call) } }
      }
    }

  private suspend fun handshake(call: ApplicationCall) {
    val started = System.nanoTime()
    val ip = call.request.origin.remoteHost
    if (!budget.take(ip)) return notFound(call, started)
    val body = call.receiveChannel().readRemaining(MAX_HS_BODY.toLong()).readByteArray()
    when (val out = withContext(Dispatchers.Default) { core.handshake(ip, body) }) {
      is LinkServerCore.HsOutcome.Ok -> call.respondBytes(out.body, ContentType.Application.OctetStream)
      LinkServerCore.HsOutcome.NotFound -> notFound(call, started)
    }
  }

  private suspend fun file(call: ApplicationCall) {
    val started = System.nanoTime()
    val ip = call.request.origin.remoteHost
    val session = if (budget.take(ip)) core.session(call.request.headers[ClientSession.SESSION_HEADER]) else null
    val id = call.parameters["id"].orEmpty()
    val f = session?.let { segments.file(id) } ?: return notFound(call, started)
    val size = f.length()
    val dl1 = Dl1Stream(session.result.exporterSecret, id, size)
    val from = call.request.queryParameters["from"]?.toLongOrNull()?.takeIf { it in 0 until dl1.chunkCount } ?: 0L
    streamDl1(call, f, dl1, size, from)
  }

  private suspend fun sidecar(call: ApplicationCall, kind: String) {
    val started = System.nanoTime()
    val ip = call.request.origin.remoteHost
    val session = if (budget.take(ip)) core.session(call.request.headers[ClientSession.SESSION_HEADER]) else null
    val id = call.parameters["id"].orEmpty()
    val f = session?.let { segments.sidecar(id, kind) } ?: return notFound(call, started)
    val size = f.length()
    val dl1 = Dl1Stream(session.result.exporterSecret, "$id.$kind", size)
    streamDl1(call, f, dl1, size, 0L)
  }

  private suspend fun streamDl1(call: ApplicationCall, f: java.io.File, dl1: Dl1Stream, size: Long, from: Long) {
    call.response.header(ClientSession.SIZE_HEADER, size.toString())
    call.respondBytesWriter(ContentType.Application.OctetStream) {
      writeFully(dl1.header(from))
      RandomAccessFile(f, "r").use { raf ->
        val buf = ByteArray(Dl1Stream.CHUNK)
        for (i in from until dl1.chunkCount) {
          val want = minOf(Dl1Stream.CHUNK.toLong(), size - i * Dl1Stream.CHUNK).toInt()
          OffloadThrottle.bucket.acquire(want)
          val n = withContext(OffloadThrottle.readDispatcher) {
            raf.seek(i * Dl1Stream.CHUNK)
            raf.readFully(buf, 0, want)
            want
          }
          // sealChunk already carries its 4-byte length prefix.
          writeFully(dl1.sealChunk(i, buf.copyOf(n)))
        }
      }
    }
  }

  private suspend fun thumb(call: ApplicationCall) {
    val started = System.nanoTime()
    val ip = call.request.origin.remoteHost
    val session = if (budget.take(ip)) core.session(call.request.headers[ClientSession.SESSION_HEADER]) else null
    val id = call.parameters["id"].orEmpty()
    val jpeg = session?.let { segments.thumbnail(id) } ?: return notFound(call, started)
    call.response.header(ClientSession.SIZE_HEADER, jpeg.size.toString())
    call.respondBytes(Dl1Stream(session.result.exporterSecret, "thumb:$id", jpeg.size.toLong()).encode(jpeg))
  }

  private suspend fun update(call: ApplicationCall) {
    val started = System.nanoTime()
    val ip = call.request.origin.remoteHost
    val mgr = updates ?: return notFound(call, started)
    val session = if (budget.take(ip)) core.session(call.request.headers[ClientSession.SESSION_HEADER]) else null
    if (session == null) return notFound(call, started)
    when (val outcome = mgr.receiveAndInstall(app, session, call.receiveChannel())) {
      UpdateUploadOutcome.Unauthorized -> notFound(call, started)
      UpdateUploadOutcome.Installed -> call.respondText("Update installed", status = HttpStatusCode.OK)
      is UpdateUploadOutcome.Rejected -> call.respondText(outcome.reason, status = HttpStatusCode.BadRequest)
    }
  }

  /** Every refusal: empty 404 after a fixed floor plus jitter, so timing doesn't say why. */
  private suspend fun notFound(call: ApplicationCall, startedNs: Long = System.nanoTime()) {
    val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
    delay((NOT_FOUND_FLOOR_MS - elapsedMs).coerceAtLeast(0) + Random.nextLong(0, NOT_FOUND_JITTER_MS))
    call.respondBytes(ByteArray(0), status = HttpStatusCode.NotFound)
  }

  companion object {
    const val SERVICE_TYPE = "_dashlink._tcp"
    const val PREFERRED_PORT = 47_820
    private const val MAX_HS_BODY = 4_096
    private const val MAX_WS_FRAME = 1L shl 20
    private const val NOT_FOUND_FLOOR_MS = 120L
    private const val NOT_FOUND_JITTER_MS = 40L
    private const val BIND_RETRY_INITIAL_MS = 5_000L
    private const val BIND_RETRY_MAX_MS = 30_000L
  }
}

/** Token bucket per remote address: [burst] requests, refilled at [perSecond]. */
private class RequestBudget(private val burst: Double = 40.0, private val perSecond: Double = 4.0) {
  private class Bucket(var tokens: Double, var atNs: Long)

  private val buckets = LinkedHashMap<String, Bucket>()

  @Synchronized
  fun take(ip: String): Boolean {
    val now = System.nanoTime()
    if (buckets.size > 1_024) buckets.entries.removeAll { now - it.value.atNs > 60_000_000_000L }
    val b = buckets.getOrPut(ip) { Bucket(burst, now) }
    b.tokens = minOf(burst, b.tokens + (now - b.atNs) / 1e9 * perSecond)
    b.atNs = now
    if (b.tokens < 1) return false
    b.tokens -= 1
    return true
  }
}
