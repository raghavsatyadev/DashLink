package io.github.raghavsatyadev.dashlink.pairing

import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.CommandType
import io.github.raghavsatyadev.dashlink.link.DeviceIdentity
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.link.PreviewFrameMsg
import io.github.raghavsatyadev.dashlink.link.StartPreviewPayload
import io.github.raghavsatyadev.dashlink.link.StatusResult
import io.github.raghavsatyadev.dashlink.link.fromCbor
import io.github.raghavsatyadev.dashlink.link.toCbor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Per-dashcam runtime state on the Client: last known [StatusResult], timestamp when status was
 * last received, and a shared live preview stream that starts/stops automatically with collectors.
 * Dropping a connection preserves the last known status rather than wiping it.
 */
internal class DashcamRuntime(
  val dashcamId: String,
  private val sessionFlow: StateFlow<ClientSession?>,
  private val identity: () -> DeviceIdentity,
  private val clock: () -> Long,
  private val scope: CoroutineScope,
) {
  private val _status = MutableStateFlow<StatusResult?>(null)
  val status: StateFlow<StatusResult?> = _status.asStateFlow()

  private val _lastSeenMs = MutableStateFlow<Long?>(null)
  val lastSeenMs: StateFlow<Long?> = _lastSeenMs.asStateFlow()

  private var watchJob: Job? = null

  private val sharedPreview: Flow<PreviewFrame> by lazy {
    channelFlow {
        sessionFlow.collectLatest { session ->
          if (session == null) return@collectLatest
          val id = identity()
          val started =
            runCatching {
                session.command(
                  CommandType.StartPreview,
                  StartPreviewPayload(maxFps = 10, maxWidth = 640).toCbor(),
                  id.sig,
                  clock(),
                )
              }
              .isSuccess
          if (!started) return@collectLatest
          try {
            session.peer.events.filterIsInstance<PreviewFrameMsg>().collect { msg ->
              trySend(PreviewFrame(msg.jpeg, msg.timestampMs))
            }
          } finally {
            withContext(NonCancellable) {
              withTimeoutOrNull(1_500L) {
                runCatching { session.command(CommandType.StopPreview, ByteArray(0), id.sig, clock()) }
              }
            }
          }
        }
      }
      .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 500L), replay = 0)
  }

  fun previewStream(): Flow<PreviewFrame> = sharedPreview

  fun start() {
    if (watchJob?.isActive == true) return
    watchJob =
      scope.launch {
        sessionFlow.collectLatest { s ->
          if (s == null) return@collectLatest
          fetchStatus(s)
        }
      }
  }

  fun stop() {
    watchJob?.cancel()
    watchJob = null
  }

  fun clear() {
    stop()
    _status.value = null
    _lastSeenMs.value = null
  }

  suspend fun refreshStatus(): StatusResult? {
    val s = sessionFlow.value ?: return null
    return fetchStatus(s)
  }

  private suspend fun fetchStatus(session: ClientSession): StatusResult? {
    val fresh =
      runCatching {
          session.command(CommandType.GetStatus, ByteArray(0), identity().sig, clock()).fromCbor<StatusResult>()
        }
        .getOrNull()
    if (fresh != null) {
      _status.value = fresh
      _lastSeenMs.value = clock()
    }
    return fresh
  }
}
