package io.github.raghavsatyadev.dashlink.link

import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** [SecureChannel] over a Ktor WebSocket (server or client side): one binary frame per message. */
class WsSecureChannel(
  private val ws: DefaultWebSocketSession,
  private val cipher: FrameCipher,
  override val peerId: String,
  override val transport: LinkTransport = LinkTransport.Lan,
) : SecureChannel {
  override suspend fun send(message: ByteArray) {
    ws.send(Frame.Binary(true, cipher.seal(message)))
  }

  override suspend fun receive(): ByteArray {
    while (true) {
      val frame =
        try {
          ws.incoming.receive()
        } catch (e: ClosedReceiveChannelException) {
          throw LinkException("Channel closed")
        }
      if (frame is Frame.Binary) return cipher.open(frame.readBytes())
      if (frame is Frame.Close) throw LinkException("Channel closed")
    }
  }

  override suspend fun close() {
    runCatching { ws.close(CloseReason(CloseReason.Codes.NORMAL, "")) }
  }
}

/**
 * Request/response and event multiplexing over a [SecureChannel]. Any tamper or replay ends the
 * session (the caller reconnects with a fresh handshake).
 */
class LinkPeer(
  val channel: SecureChannel,
  private val onCommand: suspend (CommandMsg) -> ResponseMsg = { ResponseMsg(it.reqId, false, "unsupported") },
) {
  private val pending = HashMap<Long, CompletableDeferred<ResponseMsg>>()
  private val lock = Mutex()
  private var nextId = 1L
  private val _events = MutableSharedFlow<LinkMessage>(extraBufferCapacity = 8)

  /** Events and preview frames pushed by the other side. */
  val events: SharedFlow<LinkMessage> = _events.asSharedFlow()

  val closed = CompletableDeferred<Throwable?>()

  fun start(scope: CoroutineScope): Job =
    scope.launch {
      try {
        while (true) {
          when (val msg = channel.receive().fromCbor<LinkMessage>()) {
            is ResponseMsg -> lock.withLock { pending.remove(msg.reqId) }?.complete(msg)
            is CommandMsg -> launch { channel.send(onCommand(msg).toCbor<LinkMessage>()) }
            else -> _events.tryEmit(msg)
          }
        }
      } catch (t: Throwable) {
        closed.complete(t)
        lock.withLock {
          pending.values.forEach { it.completeExceptionally(LinkException("Link lost")) }
          pending.clear()
        }
      }
    }

  suspend fun call(env: CommandEnvelope, timeoutMs: Long = 15_000): ResponseMsg {
    val waiter = CompletableDeferred<ResponseMsg>()
    val id =
      lock.withLock {
        val id = nextId++
        pending[id] = waiter
        id
      }
    channel.send(CommandMsg(id, env).toCbor<LinkMessage>())
    return try {
      withTimeoutOrNull(timeoutMs) { waiter.await() } ?: throw LinkException("Dashcam didn't answer")
    } finally {
      lock.withLock { pending.remove(id) }
    }
  }

  suspend fun push(message: LinkMessage) = channel.send(message.toCbor())
}
