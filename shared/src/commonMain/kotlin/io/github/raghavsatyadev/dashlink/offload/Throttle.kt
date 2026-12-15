package io.github.raghavsatyadev.dashlink.offload

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One shared byte budget for every offload stream on a Dashcam, so parallel downloads can't add up
 * past [rateBytesPerSec]. Callers that overdraw wait off their debt, which keeps the average rate.
 */
class TokenBucket(
  private val rateBytesPerSec: () -> Long,
  private val nowNs: () -> Long,
  private val burstSeconds: Double = 0.25,
) {
  private val mutex = Mutex()
  private var tokens = 0.0
  private var lastNs = nowNs()

  suspend fun acquire(bytes: Int) {
    val waitMs =
      mutex.withLock {
        val now = nowNs()
        val rate = rateBytesPerSec().coerceAtLeast(1).toDouble()
        tokens = minOf(rate * burstSeconds, tokens + (now - lastNs) / 1e9 * rate)
        lastNs = now
        tokens -= bytes
        if (tokens >= 0) 0L else (-tokens / rate * 1000).toLong()
      }
    if (waitMs > 0) delay(waitMs)
  }
}

/**
 * Rolling window of recent write latencies (the recorder's `writeVideo`/`writeAudio`, fsync included).
 * Samples older than [windowNs] drop out, so the p95 recovers once the recorder is idle.
 */
class LatencyWindow(private val nowNs: () -> Long, private val capacity: Int = 256, private val windowNs: Long = 10_000_000_000L) {
  private val atNs = LongArray(capacity)
  private val valueNs = LongArray(capacity)
  private var next = 0
  private var count = 0

  @Synchronized
  fun record(latencyNs: Long) {
    atNs[next] = nowNs()
    valueNs[next] = latencyNs
    next = (next + 1) % capacity
    if (count < capacity) count++
  }

  /** 95th percentile of the samples still inside the window, in ms; 0 when there are none. */
  @Synchronized
  fun p95Ms(): Double {
    val cutoff = nowNs() - windowNs
    val live = (0 until count).filter { atNs[it] >= cutoff }.map { valueNs[it] }.sorted()
    if (live.isEmpty()) return 0.0
    val idx = ((live.size - 1) * 0.95).toInt()
    return live[idx] / 1e6
  }
}

object OffloadRates {
  const val NORMAL_BYTES_PER_SEC = 8L * 1024 * 1024
  const val BUSY_BYTES_PER_SEC = 2L * 1024 * 1024
  const val BUSY_P95_MS = 40.0

  /** 8 MB/s, or 2 MB/s while the recorder's p95 write latency is above 40 ms. */
  fun rateFor(p95Ms: Double): Long = if (p95Ms > BUSY_P95_MS) BUSY_BYTES_PER_SEC else NORMAL_BYTES_PER_SEC
}
