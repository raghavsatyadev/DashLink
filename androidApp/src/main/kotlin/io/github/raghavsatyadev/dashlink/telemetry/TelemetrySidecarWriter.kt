package io.github.raghavsatyadev.dashlink.telemetry

import io.github.raghavsatyadev.dashlink.recording.RecordingConfig
import io.github.raghavsatyadev.dashlink.recording.SegmentRecord
import io.github.raghavsatyadev.dashlink.recording.SidecarSink
import io.github.raghavsatyadev.dashlink.recording.Sidecars
import io.github.raghavsatyadev.dashlink.recording.SpeedUnit
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes sibling `<segment>.srt` (1 Hz timestamp, GPS speed, coordinates, optional vehicle plate)
 * and `<segment>.jsonl` (`lat`, `lon`, `speedMps`, `heading`, `gPeak`, `epochMs`) whenever a loop,
 * parking, or event clip closes. Runs on the session's single-threaded DB/IO dispatcher.
 */
class TelemetrySidecarWriter(
  private val tracker: GpsTelemetryTracker,
  private val config: () -> RecordingConfig,
) : SidecarSink {
  override fun write(record: SegmentRecord, basePtsUs: Long) {
    val cfg = config()
    if (!cfg.telemetryEnabled) return
    val mp4 = File(record.path)
    if (!mp4.exists()) return
    val durationMs = record.durationMs.coerceAtLeast(1_000L)
    val endPtsUs = basePtsUs + durationMs * 1_000L
    val padded = tracker.samplesFor(basePtsUs, endPtsUs)
    // Only the newest sample from before the clip describes its first frame; older ones would
    // stack up as extra cues at 00:00.
    val firstIndex = padded.indexOfLast { it.ptsUs <= basePtsUs }.coerceAtLeast(0)
    val samples =
      padded.drop(firstIndex).ifEmpty {
        listOf(tracker.snapshot().copy(ptsUs = basePtsUs, epochMs = record.startEpochMs))
      }
    writeSrt(Sidecars.srt(mp4), samples, basePtsUs, durationMs, cfg)
    writeJsonl(Sidecars.jsonl(mp4), samples)
  }

  private fun writeSrt(
    file: File,
    samples: List<TelemetrySample>,
    basePtsUs: Long,
    durationMs: Long,
    cfg: RecordingConfig,
  ) {
    val plate = cfg.vehiclePlate.trim()
    val inBounds = samples.filter { (it.ptsUs - basePtsUs) / 1_000L < durationMs }
    val cues = inBounds.ifEmpty { samples.take(1) }
    val sb = StringBuilder(cues.size * 96)
    cues.forEachIndexed { idx, s ->
      val rawStartMs = (s.ptsUs - basePtsUs) / 1_000L
      val startMs =
        if (rawStartMs >= durationMs) (durationMs - 250L).coerceAtLeast(0L) else rawStartMs.coerceIn(0L, durationMs - 1L)
      val nextMs =
        cues
          .getOrNull(idx + 1)
          ?.let { ((it.ptsUs - basePtsUs) / 1_000L).coerceIn(startMs + 1L, durationMs) }
          ?: minOf(startMs + 1_000L, durationMs).coerceAtLeast(startMs + 1L)
      sb.append(idx + 1).append('\n')
      sb.append(srtTime(startMs)).append(" --> ").append(srtTime(nextMs)).append('\n')
      sb.append(formatWallClock(s.epochMs))
      if (plate.isNotEmpty()) sb.append(" · ").append(plate)
      sb.append('\n')
      sb.append(formatSpeed(s.speedMps, s.hasFix, cfg.speedUnit))
      if (s.hasFix && !s.lat.isNaN() && !s.lon.isNaN()) {
        sb.append(String.format(Locale.US, " · %.5f, %.5f", s.lat, s.lon))
      }
      sb.append("\n\n")
    }
    atomicWrite(file, sb.toString())
  }

  private fun writeJsonl(file: File, samples: List<TelemetrySample>) {
    val sb = StringBuilder(samples.size * 112)
    for (s in samples) {
      val lat = if (s.hasFix && !s.lat.isNaN()) String.format(Locale.US, "%.6f", s.lat) else "null"
      val lon = if (s.hasFix && !s.lon.isNaN()) String.format(Locale.US, "%.6f", s.lon) else "null"
      val speed = String.format(Locale.US, "%.2f", s.speedMps)
      val heading = if (s.hasFix && !s.heading.isNaN()) String.format(Locale.US, "%.1f", s.heading) else "null"
      val gPeak = String.format(Locale.US, "%.2f", s.gPeak)
      sb.append("{\"lat\":").append(lat)
        .append(",\"lon\":").append(lon)
        .append(",\"speedMps\":").append(speed)
        .append(",\"heading\":").append(heading)
        .append(",\"gPeak\":").append(gPeak)
        .append(",\"epochMs\":").append(s.epochMs)
        .append("}\n")
    }
    atomicWrite(file, sb.toString())
  }

  private fun atomicWrite(target: File, text: String) {
    val tmp = Sidecars.temp(target)
    try {
      FileOutputStream(tmp).use {
        it.write(text.toByteArray(Charsets.UTF_8))
        it.fd.sync()
      }
      if (!tmp.renameTo(target)) {
        // Some SD card file systems refuse to rename over an existing file.
        target.delete()
        if (!tmp.renameTo(target)) throw IOException("rename failed: ${tmp.name}")
      }
    } finally {
      tmp.delete()
    }
  }

  companion object {
    private val WALL_FORMAT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun formatWallClock(epochMs: Long): String = synchronized(WALL_FORMAT) { WALL_FORMAT.format(Date(epochMs)) }

    fun formatSpeed(speedMps: Float, hasFix: Boolean, unit: SpeedUnit): String {
      if (!hasFix) return "-- ${unit.label}"
      val value =
        when (unit) {
          SpeedUnit.KMH -> speedMps * 3.6f
          SpeedUnit.MPH -> speedMps * 2.2369363f
        }
      return String.format(Locale.US, "%.0f %s", value, unit.label)
    }

    private fun srtTime(ms: Long): String {
      val clamped = ms.coerceAtLeast(0L)
      val h = clamped / 3_600_000L
      val m = (clamped % 3_600_000L) / 60_000L
      val s = (clamped % 60_000L) / 1_000L
      val rem = clamped % 1_000L
      return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, rem)
    }
  }
}
