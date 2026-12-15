package io.github.raghavsatyadev.dashlink.link

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow

/** One JPEG preview frame. */
class PreviewFrame(val jpeg: ByteArray, val timestampMs: Long)

/**
 * Live preview on demand. The camera side calls [offer] with a *lazy* encoder for each analysed
 * frame; nothing is encoded unless a Client (or the Android Auto screen) is collecting [frames],
 * and frames are dropped, never queued, when a viewer is slow.
 */
class LivePreviewHub(private val minIntervalMs: Long = 100) {
  private val _frames =
    MutableSharedFlow<PreviewFrame>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
  val frames: SharedFlow<PreviewFrame> = _frames.asSharedFlow()

  /** How many viewers are watching; the camera can bind its analysis use case only while > 0. */
  val viewers: StateFlow<Int> = _frames.subscriptionCount

  private var lastMs = 0L

  val hasSubscribers: Boolean
    get() = _frames.subscriptionCount.value > 0

  val wanted: Boolean
    get() = hasSubscribers

  /** Encodes and publishes a frame only when someone is watching and the rate limit allows. */
  fun offer(nowMs: Long, encodeJpeg: () -> ByteArray?) {
    if (!hasSubscribers || nowMs - lastMs < minIntervalMs) return
    lastMs = nowMs
    val jpeg = encodeJpeg() ?: return
    _frames.tryEmit(PreviewFrame(jpeg, nowMs))
  }
}
