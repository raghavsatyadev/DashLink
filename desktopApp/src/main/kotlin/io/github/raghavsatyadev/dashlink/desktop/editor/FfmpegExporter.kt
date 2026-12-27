package io.github.raghavsatyadev.dashlink.desktop.editor

import io.github.raghavsatyadev.dashlink.editor.EditSpec
import io.github.raghavsatyadev.dashlink.editor.EditedCopies
import io.github.raghavsatyadev.dashlink.editor.VideoExporter
import io.github.raghavsatyadev.dashlink.editor.findFfmpeg
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Desktop export with the system `ffmpeg`: input-side `-ss`/`-t` (so filter time starts at 0 on the
 * trimmed copy), a filtergraph file (no Windows quoting of inline filters), H.264 + AAC with
 * `-movflags +faststart`, and `-map_metadata -1` when GPS & Speed are stripped. Originals are only
 * read; the copy goes to `edited/`.
 */
class FfmpegExporter(private val ffmpeg: File? = findFfmpeg()) : VideoExporter {
  /** `-/filter_complex <file>` needs ffmpeg 7+; older builds only know `-filter_complex_script`. */
  private val modernScripts: Boolean by lazy { ffmpeg?.let(::majorVersion)?.let { it >= 7 } ?: true }

  override fun unavailableReason(): String? =
    if (ffmpeg == null) "ffmpeg isn't on PATH. Install it (for example `winget install Gyan.FFmpeg`) and restart DashLink to save edited copies." else null

  override suspend fun export(clip: LocalClip, spec: EditSpec, onProgress: (Float) -> Unit): String =
    withContext(Dispatchers.IO) {
      val exe = ffmpeg ?: error(unavailableReason()!!)
      val source = File(clip.path)
      require(source.isFile) { "The original clip is missing" }
      val out = EditedCopies.newOutput(clip)
      val work = EditedCopies.scratch(out, ".work").apply { mkdirs() }
      try {
        val video = videoInfo(exe, source)
        val graph = FfmpegGraph(spec, work, video.width, video.height, video.fps, EditedCopies.telemetry(clip, spec).takeIf { spec.burnTelemetry }.orEmpty())
        val script = File(work, "graph.txt").apply { writeText(graph.script) }
        val args = buildList {
          addAll(listOf(exe.absolutePath, "-hide_banner", "-nostdin", "-y", "-loglevel", "error"))
          addAll(listOf("-ss", FfmpegGraph.sec(spec.trimStartMs), "-t", FfmpegGraph.sec(spec.durationMs), "-i", source.absolutePath))
          graph.inputs.forEach(::addAll)
          addAll(listOf(if (modernScripts) "-/filter_complex" else "-filter_complex_script", script.absolutePath, "-map", "[vout]", "-map", "0:a?"))
          addAll(listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-c:a", "aac", "-b:a", "128k"))
          addAll(if (spec.stripGpsSpeed) listOf("-map_metadata", "-1", "-map_chapters", "-1") else listOf("-map_metadata", "0"))
          addAll(listOf("-t", FfmpegGraph.sec(spec.durationMs), "-movflags", "+faststart", "-progress", "pipe:1", "-nostats"))
          add(out.absolutePath)
        }
        run(args, spec.durationMs, graph.masks, onProgress)
        EditedCopies.writeTelemetrySidecar(clip, spec, out)
        onProgress(1f)
        out.absolutePath
      } catch (t: Throwable) {
        EditedCopies.discard(out)
        throw t
      } finally {
        work.listFiles()?.forEach { it.delete() }
        work.delete()
      }
    }

  /** Runs ffmpeg; cancelling the coroutine kills the process (which also ends the blocked pipe read). */
  private suspend fun run(args: List<String>, durationMs: Long, masks: FfmpegMasks?, onProgress: (Float) -> Unit) {
    val p = ProcessBuilder(args).start()
    val errors = StringBuffer()
    val drain = Thread { p.errorStream.bufferedReader().forEachLine { if (errors.length < 4000) errors.append(it).append('\n') } }.apply { isDaemon = true; start() }
    // Fails with a broken pipe when ffmpeg stops reading early; ffmpeg's exit code tells the story.
    val feed = Thread { runCatching { p.outputStream.buffered().use { out -> masks?.write(out) } } }.apply { isDaemon = true; start() }
    try {
      coroutineScope {
        val reader =
          launch(Dispatchers.IO) {
            p.inputStream.bufferedReader().forEachLine { line ->
              val us = line.substringAfter("out_time_us=", "").toLongOrNull() ?: return@forEachLine
              if (durationMs > 0) onProgress((us / 1000f / durationMs).coerceIn(0f, 0.99f))
            }
          }
        // A pipe read ignores interrupts: on cancel, kill ffmpeg so the read hits EOF and the scope can end.
        try {
          reader.join()
        } catch (c: CancellationException) {
          p.destroyForcibly()
          throw c
        }
      }
      val code = runInterruptible { p.waitFor() }
      drain.join(1000)
      feed.join(1000)
      if (code != 0) error("ffmpeg failed ($code): ${errors.toString().trim().lines().takeLast(3).joinToString(" ")}")
    } finally {
      if (p.isAlive) {
        p.destroy()
        if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroyForcibly()
      }
    }
  }

  private data class VideoInfo(val width: Int, val height: Int, val fps: Double)

  /** Display size after rotation and frame rate, read from `ffmpeg -i` (ffprobe may not be installed). */
  private fun videoInfo(exe: File, source: File): VideoInfo {
    val p = ProcessBuilder(exe.absolutePath, "-hide_banner", "-nostdin", "-i", source.absolutePath).redirectErrorStream(true).start()
    val info = p.inputStream.bufferedReader().readText()
    p.waitFor()
    val m = Regex("""Video: .*?, (\d{2,5})x(\d{2,5})""").find(info) ?: error("Couldn't read the clip's video size")
    val (w, h) = m.destructured.let { (a, b) -> a.toInt() to b.toInt() }
    val rot = Regex("""rotation of (-?[\d.]+) degrees""").find(info)?.groupValues?.get(1)?.toDoubleOrNull()?.toInt() ?: 0
    val fps = Regex("""([\d.]+) fps""").find(info)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it in 1.0..120.0 } ?: 30.0
    return if (rot % 180 != 0) VideoInfo(h, w, fps) else VideoInfo(w, h, fps)
  }

  companion object {
    /** Release builds print `ffmpeg version 7.1…`; git builds print a date, treated as current. */
    private fun majorVersion(exe: File): Int? =
      runCatching {
        val p = ProcessBuilder(exe.absolutePath, "-hide_banner", "-version").redirectErrorStream(true).start()
        val first = p.inputStream.bufferedReader().readLine().orEmpty()
        p.waitFor()
        Regex("""ffmpeg version n?(\d+)\.""").find(first)?.groupValues?.get(1)?.toInt()
      }.getOrNull()
  }
}
