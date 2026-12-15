package io.github.raghavsatyadev.dashlink.server

import android.os.Process
import io.github.raghavsatyadev.dashlink.offload.LatencyWindow
import io.github.raghavsatyadev.dashlink.offload.OffloadRates
import io.github.raghavsatyadev.dashlink.offload.TokenBucket
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher

/**
 * Keeps offload from starving the recorder: segment reads run on one background-priority thread
 * and every served byte goes through one adaptive [TokenBucket] (8 MB/s, 2 MB/s while the recorder's
 * p95 write latency is above 40 ms).
 */
object OffloadThrottle {
  /** Fed by `OpenSegment` with the time each sample write took (fsync included). */
  val recorderWrites = LatencyWindow(System::nanoTime)

  val bucket = TokenBucket({ OffloadRates.rateFor(recorderWrites.p95Ms()) }, System::nanoTime)

  /** Single low-priority reader thread for `/v1/files`; lives as long as the process. */
  val readDispatcher: CoroutineDispatcher by lazy {
    Executors.newSingleThreadExecutor { r ->
        Thread(
            {
              Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
              r.run()
            },
            "dl-offload-read",
          )
          .apply { isDaemon = true }
      }
      .asCoroutineDispatcher()
  }
}
