package io.github.raghavsatyadev.dashlink.editor

import io.github.raghavsatyadev.dashlink.offload.LocalClip
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Where edited copies go: `<clip folder>/edited/<id>_edited_<yyyyMMdd-HHmmss>.mp4`. The file is
 * created exclusively (never replaces anything) and can never be an original `.mp4`, `.srt` or
 * `.sha256`.
 */
object EditedCopies {
  private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

  fun newOutput(clip: LocalClip, now: LocalDateTime = LocalDateTime.now()): File {
    val original = File(clip.path).canonicalFile
    // Editing an edited copy writes next to it rather than into edited/edited/.
    val parent = original.parentFile
    val dir = (if (parent.name == DIR) parent else File(parent, DIR)).apply { mkdirs() }
    val base = "${clip.id}_edited_${STAMP.format(now)}"
    var n = 0
    while (true) {
      val out = File(dir, if (n == 0) "$base.mp4" else "$base-$n.mp4")
      checkNotOriginal(out, original)
      if (out.createNewFile()) return out
      n++
    }
  }

  /** Throws when [out] would touch an original or its evidence sidecars. */
  fun checkNotOriginal(out: File, original: File) {
    val o = out.canonicalFile
    val protected =
      listOf(original, File(original.path + ".sha256"), File(original.parentFile, original.nameWithoutExtension + ".srt")).map {
        it.canonicalFile
      }
    require(o !in protected && o.parentFile.name == DIR) { "Edits are only saved as a new copy in $DIR/" }
  }

  /** Temporary files the exporters need (burned-in telemetry text, filter scripts). */
  fun scratch(out: File, suffix: String): File = File(out.parentFile, "." + out.nameWithoutExtension + suffix)

  /** The clip's telemetry cues on the trimmed timeline (GPS/speed removed when the spec says so). */
  fun telemetry(clip: LocalClip, spec: EditSpec): List<SrtCue> =
    clip.srtPath?.let(::File)?.takeIf { it.isFile }?.let { spec.telemetryForOutput(TelemetrySrt.parse(it.readText())) }.orEmpty()

  /**
   * Writes `<copy>.srt` next to an exported copy, re-timed to the trim. Skipped when "Strip GPS &
   * Speed" is on, so the copy carries no trip data beyond what was burned in.
   */
  fun writeTelemetrySidecar(clip: LocalClip, spec: EditSpec, out: File) {
    if (spec.stripGpsSpeed) return
    val cues = telemetry(clip, spec).takeIf { it.isNotEmpty() } ?: return
    File(out.parentFile, out.nameWithoutExtension + ".srt").writeText(TelemetrySrt.write(cues))
  }

  /** Removes a failed or cancelled export; only ever files this exporter created under `edited/`. */
  fun discard(out: File) {
    if (out.parentFile?.name == DIR) out.delete()
  }

  const val DIR = "edited"
}
