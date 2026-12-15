package io.github.raghavsatyadev.dashlink.recording

import java.io.File

/** The telemetry files that travel with a clip: `<id>.srt` and `<id>.jsonl` next to `<id>.mp4`. */
object Sidecars {
  fun srt(mp4: File): File = File(mp4.parentFile, mp4.nameWithoutExtension + ".srt")

  fun jsonl(mp4: File): File = File(mp4.parentFile, mp4.nameWithoutExtension + ".jsonl")

  /** Removes both sidecars once their clip is gone (eviction or verified offload). */
  fun delete(mp4: File) {
    srt(mp4).delete()
    jsonl(mp4).delete()
  }
}
