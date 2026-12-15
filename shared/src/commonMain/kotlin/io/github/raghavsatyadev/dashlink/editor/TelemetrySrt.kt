package io.github.raghavsatyadev.dashlink.editor

data class SrtCue(val startMs: Long, val endMs: Long, val text: String)

/** Reads and writes the Dashcam's 1 Hz telemetry `.srt` and strips location/speed for sharing. */
object TelemetrySrt {
  private val TIME = Regex("""(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""")
  private val SPEED = Regex("""(?i)\b\d+(?:[.,]\d+)?\s*(?:km/?h|kph|mph|m/s|knots?)\b""")
  private val COORD = Regex("""[-+]?\d{1,3}\.\d{3,}\s*°?\s*[NSEW]?""")
  private val LABELLED = Regex("""(?i)\b(?:gps|lat(?:itude)?|lon(?:gitude)?|lng|speed|spd|alt(?:itude)?|heading)\b\s*[:=]?\s*[^|,;\n]*""")
  private val SEPARATORS = Regex("""\s*[|,;·•]\s*(?=[|,;·•]|$)|^\s*[|,;·•]\s*""")

  fun parse(text: String): List<SrtCue> =
    text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).mapNotNull { block ->
      val lines = block.trim().lines()
      val idx = lines.indexOfFirst { TIME.containsMatchIn(it) }
      if (idx < 0) return@mapNotNull null
      val m = TIME.find(lines[idx])!!.groupValues
      fun ms(h: String, mi: String, s: String, f: String) = ((h.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 + f.padEnd(3, '0').toLong()
      SrtCue(ms(m[1], m[2], m[3], m[4]), ms(m[5], m[6], m[7], m[8]), lines.drop(idx + 1).joinToString("\n"))
    }

  fun write(cues: List<SrtCue>): String =
    cues.withIndex().joinToString("\n") { (i, c) -> "${i + 1}\n${stamp(c.startMs)} --> ${stamp(c.endMs)}\n${c.text}\n" }

  /** Drops coordinates, speed and other location fields; keeps time, date, plate and G-force. */
  fun stripGpsSpeed(text: String): String =
    text
      .lines()
      .map { line -> line.replace(LABELLED, "").replace(SPEED, "").replace(COORD, "").replace(SEPARATORS, "").trim() }
      .filter { line -> line.any { it.isLetterOrDigit() } }
      .joinToString("\n")

  private fun stamp(ms: Long): String {
    val h = ms / 3_600_000
    val m = ms / 60_000 % 60
    val s = ms / 1000 % 60
    return "${pad(h)}:${pad(m)}:${pad(s)},${(ms % 1000).toString().padStart(3, '0')}"
  }

  private fun pad(v: Long) = v.toString().padStart(2, '0')
}
