package io.github.raghavsatyadev.dashlink.ui.companion

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * The clockwise turn an MP4's video track asks for (0, 90, 180 or -90), from its `tkhd` matrix; 0 if
 * the file says nothing. Nucleus's still decoder ignores it, and its player does not report it.
 */
internal fun mp4Rotation(file: File): Int =
  runCatching { RandomAccessFile(file, "r").use { f -> rotationIn(f, f.length()) } }.getOrNull() ?: 0

private fun rotationIn(f: RandomAccessFile, end: Long): Int? {
  while (f.filePointer + 8 <= end) {
    val start = f.filePointer
    var size = f.readInt().toLong() and 0xFFFFFFFFL
    val type = String(ByteArray(4).also(f::readFully), Charsets.ISO_8859_1)
    if (size == 1L) size = f.readLong()
    val next = if (size == 0L) end else start + size
    if (next <= start) return null
    when (type) {
      "moov", "trak" -> rotationIn(f, next)?.let { return it }
      "tkhd" -> {
        val version = f.read()
        // Skip to the matrix: flags, times, ids, duration, layer, group and volume.
        f.seek(f.filePointer - 1 + if (version == 1) 52 else 40)
        val a = f.readInt()
        val b = f.readInt()
        val degrees = Math.toDegrees(atan2(b.toDouble(), a.toDouble())).roundToInt()
        if (degrees != 0) return degrees
      }
    }
    f.seek(next)
  }
  return null
}
