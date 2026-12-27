package io.github.raghavsatyadev.dashlink.editor

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [files] kept in [dir], which must be private to the app. Nothing is unpacked or loaded unless the
 * download matches its pinned SHA-256. Keep one instance per process. [readOnly] is for Android,
 * which refuses to load a library the app could still write to.
 */
class DownloadedFacePack(
  private val dir: File,
  private val files: List<FacePackFile>,
  private val readOnly: Boolean,
  private val baseUrl: String = FacePackAssets.BASE_URL,
) : FacePack {
  private val mutex = Mutex()
  private var loaded = false
  /** Left by [remove] when a library was still in use (Windows locks a loaded DLL). */
  private val removeMarker = File(dir, "remove-at-start")

  val model: File
    get() = File(dir, FacePackAssets.MODEL)

  init {
    if (removeMarker.exists()) remove()
  }

  private fun present(file: FacePackFile) = File(dir, file.name).length() == file.bytes

  override val downloadBytes: Long
    get() = files.filterNot(::present).sumOf { it.downloadBytes }

  override val installedBytes: Long
    get() = if (removeMarker.exists()) 0 else dir.listFiles().orEmpty().sumOf { it.length() }

  override suspend fun install(onProgress: (Float) -> Unit) =
    mutex.withLock {
      withContext(Dispatchers.IO) {
        dir.mkdirs()
        removeMarker.delete()
        val missing = files.filterNot(::present)
        val total = missing.sumOf { it.downloadBytes }
        var done = 0L
        missing.forEach { file ->
          fetch(file) { read ->
            done += read
            onProgress(done.toFloat() / total)
          }
        }
      }
    }

  private suspend fun fetch(file: FacePackFile, onRead: (Int) -> Unit) {
    val part = File(dir, "${file.asset}.part")
    val unpacked = File(dir, "${file.name}.tmp")
    try {
      download(file, part, onRead)
      unpacked.delete()
      if (file.asset.endsWith(".gz")) {
        GZIPInputStream(part.inputStream()).use { input -> unpacked.outputStream().use { input.copyTo(it) } }
      } else {
        part.copyTo(unpacked)
      }
      check(unpacked.length() == file.bytes) { "The downloaded file is the wrong size. Try again." }
      if (readOnly) unpacked.setReadOnly()
      Files.move(unpacked.toPath(), File(dir, file.name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: IOException) {
      throw IOException("Couldn't download face detection. Check the connection and free space, then try again.", e)
    } finally {
      part.delete()
      unpacked.delete()
    }
  }

  private suspend fun download(file: FacePackFile, to: File, onRead: (Int) -> Unit) {
    val connection = URI("$baseUrl/${file.asset}").toURL().openConnection() as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    try {
      if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
      val digest = MessageDigest.getInstance("SHA-256")
      var count = 0L
      connection.inputStream.use { input ->
        to.outputStream().use { output ->
          val buffer = ByteArray(64 * 1024)
          while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            count += read
            if (count > file.downloadBytes) break
            digest.update(buffer, 0, read)
            output.write(buffer, 0, read)
            onRead(read)
          }
        }
      }
      if (count < file.downloadBytes) throw IOException("The download stopped early")
      val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
      check(count == file.downloadBytes && sha256 == file.sha256) { "The download didn't match its checksum, so it wasn't used." }
    } finally {
      connection.disconnect()
    }
  }

  /** Loads the downloaded libraries, once. Call before touching any OpenCV class. */
  @Synchronized
  fun load() {
    if (loaded) return
    try {
      files.filter { it.name != FacePackAssets.MODEL }.forEach { System.load(File(dir, it.name).absolutePath) }
    } catch (e: UnsatisfiedLinkError) {
      remove()
      throw IOException("Face detection couldn't start on this device. Tap Hide faces to download it again.", e)
    }
    loaded = true
  }

  override fun remove(): Boolean {
    dir.listFiles().orEmpty().forEach {
      it.setWritable(true)
      it.delete()
    }
    if (dir.listFiles().isNullOrEmpty()) return true
    removeMarker.createNewFile()
    return false
  }
}
