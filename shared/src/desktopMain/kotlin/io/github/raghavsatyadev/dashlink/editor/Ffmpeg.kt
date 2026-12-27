package io.github.raghavsatyadev.dashlink.editor

import java.io.File

/** The system `ffmpeg` (desktop export and smooth clip playback use it), or null. */
fun findFfmpeg(): File? {
  val name = if (System.getProperty("os.name").lowercase().startsWith("windows")) "ffmpeg.exe" else "ffmpeg"
  return System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).asSequence()
    .filter { it.isNotBlank() }
    .map { File(it.trim('"'), name) }
    .firstOrNull { it.isFile && it.canExecute() }
}
