package io.github.raghavsatyadev.dashlink.offload

/** Folder names used by the clip library, safe on Windows and Android. */
object LibraryNames {
  private val UNSAFE = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
  private val RESERVED = Regex("^(con|prn|aux|nul|com[0-9]|lpt[0-9])$", RegexOption.IGNORE_CASE)

  /** No reserved characters, trailing dots/spaces or device names; never the `edited` folder. */
  fun safe(name: String): String {
    val cleaned = name.map { if (it in UNSAFE || it.code < 32) '_' else it }.joinToString("").trim()
    val base = cleaned.take(64).trimEnd('.', ' ').ifBlank { "Dashcam" }
    val stem = base.substringBefore('.')
    return if (RESERVED.matches(stem) || base.equals("edited", ignoreCase = true)) "${base}_" else base
  }

  fun isReservedStem(name: String): Boolean = RESERVED.matches(name.substringBefore('.'))
}

/** A `file:` URI for a local path that the platform media player can open. */
expect fun localFileUri(path: String): String

/** "15 Dec 08:42" in the device's time zone, for clip lists. */
expect fun formatLocalTime(epochMs: Long): String
