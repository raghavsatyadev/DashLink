package io.github.raghavsatyadev.dashlink.recording

import java.io.File

/** The telemetry files that travel with a clip: `<id>.srt` and `<id>.jsonl` next to `<id>.mp4`. */
object Sidecars {
  private const val TEMP_SUFFIX = ".tmp"

  fun srt(mp4: File): File = File(mp4.parentFile, mp4.nameWithoutExtension + ".srt")

  fun jsonl(mp4: File): File = File(mp4.parentFile, mp4.nameWithoutExtension + ".jsonl")

  /** Where a sidecar is built before it is renamed into place. */
  fun temp(sidecar: File): File = File(sidecar.parentFile, sidecar.name + TEMP_SUFFIX)

  /** Removes half-written sidecars a crash left in [dir]. */
  fun deleteStaleTemps(dir: File) {
    dir.listFiles { f -> f.isFile && (f.name.endsWith(".srt$TEMP_SUFFIX") || f.name.endsWith(".jsonl$TEMP_SUFFIX")) }
      ?.forEach { it.delete() }
  }

  /** Removes both sidecars once their clip is gone (eviction or verified offload). */
  fun delete(mp4: File) {
    srt(mp4).delete()
    jsonl(mp4).delete()
  }
}
