package io.github.raghavsatyadev.dashlink.update

import io.github.raghavsatyadev.dashlink.link.Dl1Stream
import io.github.raghavsatyadev.dashlink.pairing.LinkController
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Streams a local APK file over the encrypted Dashcam link via `PushUpdate` + `POST /v1/update`. */
object ApkUpdatePusher {
  suspend fun pushFile(
    link: LinkController,
    dashcamId: String,
    apkFile: File,
    versionCode: Long = 1L,
    onProgress: (Float) -> Unit = {},
  ) {
    require(apkFile.isFile && apkFile.length() > 0L) { "Selected APK file is empty or missing" }
    val sizeBytes = apkFile.length()
    require(sizeBytes <= MAX_APK_BYTES) { "Selected APK exceeds 256 MB limit" }
    val sha256 = withContext(Dispatchers.IO) { sha256(apkFile) }
    RandomAccessFile(apkFile, "r").use { raf ->
      link.pushUpdate(
        dashcamId = dashcamId,
        versionCode = versionCode,
        sizeBytes = sizeBytes,
        sha256 = sha256,
        readChunk = { index, want ->
          withContext(Dispatchers.IO) {
            val buf = ByteArray(want)
            raf.seek(index * Dl1Stream.CHUNK)
            raf.readFully(buf, 0, want)
            buf
          }
        },
        onProgress = onProgress,
      )
    }
  }

  private fun sha256(file: File): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
      val buf = ByteArray(256 * 1024)
      while (true) {
        val n = input.read(buf)
        if (n < 0) break
        md.update(buf, 0, n)
      }
    }
    return md.digest()
  }

  private const val MAX_APK_BYTES = 256L * 1024 * 1024
}
