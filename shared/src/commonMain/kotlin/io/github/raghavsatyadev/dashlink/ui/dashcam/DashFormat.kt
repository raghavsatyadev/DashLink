package io.github.raghavsatyadev.dashlink.ui.dashcam

import io.github.raghavsatyadev.dashlink.recording.RecordingStatus
import io.github.raghavsatyadev.dashlink.recording.StorageStats

/** Small, locale-free formatters shared by the dashcam screens (common code has no String.format). */
object DashFormat {
  /** `h:mm:ss` (or `mm:ss` under an hour). */
  fun elapsed(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    val mmss = "${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    return if (h > 0) "$h:$mmss" else mmss
  }

  /** Decimal gigabytes with one decimal under 100 GB: "38.4 GB". */
  fun gb(bytes: Long): String {
    val tenths = (bytes + 50_000_000) / 100_000_000
    return if (tenths >= 1000) "${tenths / 10} GB" else "${tenths / 10}.${tenths % 10} GB"
  }

  fun storage(stats: StorageStats): String =
    if (stats.totalBytes <= 0) "Storage —" else "${gb(stats.usedBytes)} / ${gb(stats.totalBytes)}"

  fun temperature(c: Float): String = if (c.isNaN()) "— °C" else "${(c + 0.5f).toInt()} °C"

  fun battery(status: RecordingStatus): String =
    when {
      status.batteryPercent < 0 -> "Battery —"
      status.charging -> "${status.batteryPercent}% charging"
      else -> "${status.batteryPercent}% battery"
    }
}
