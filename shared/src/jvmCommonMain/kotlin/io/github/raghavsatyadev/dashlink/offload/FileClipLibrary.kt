package io.github.raghavsatyadev.dashlink.offload

import io.github.raghavsatyadev.dashlink.editor.EditedCopies
import io.github.raghavsatyadev.dashlink.link.Dl1Stream
import io.github.raghavsatyadev.dashlink.link.SegmentInfo
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * [ClipLibrary] on a real folder: `<root>/<dashcamName>/<yyyy-mm-dd>/<id>.mp4` with a
 * `sha256sum`-format sidecar (`<hex>  <id>.mp4`). Partial downloads (`.dlpart`) live next to their
 * final file so the commit is a same-volume atomic rename. Originals are never overwritten.
 */
class FileClipLibrary(private val root: File) : ClipLibrary {
  override val rootPath: String
    get() = root.absolutePath

  override fun isCommitted(dashcamName: String, segment: SegmentInfo): Boolean =
    committedFile(dashcamName, segment) != null

  override fun hasSidecar(dashcamName: String, segment: SegmentInfo, kind: String): Boolean {
    if (kind != "srt" && kind != "jsonl") return true
    val expected = segment.sidecars[kind] ?: return true
    val mp4 = committedFile(dashcamName, segment) ?: finalFile(dashcamName, segment)
    val sc = File(mp4.parentFile, "${mp4.nameWithoutExtension}.$kind")
    return sc.isFile && sc.length() == expected
  }

  override fun saveSidecar(dashcamName: String, segment: SegmentInfo, kind: String, bytes: ByteArray) {
    require(kind == "srt" || kind == "jsonl") { "Unsupported sidecar kind: $kind" }
    val mp4 = committedFile(dashcamName, segment) ?: finalFile(dashcamName, segment)
    mp4.parentFile.mkdirs()
    val sc = File(mp4.parentFile, "${mp4.nameWithoutExtension}.$kind")
    val tmp = File(mp4.parentFile, "${sc.name}.tmp")
    RandomAccessFile(tmp, "rw").use {
      it.setLength(0)
      it.write(bytes)
      it.fd.sync()
    }
    Files.move(tmp.toPath(), sc.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    syncDir(mp4.parentFile)
  }

  override fun openPart(dashcamName: String, segment: SegmentInfo): PartFile {
    val base = finalFile(dashcamName, segment)
    base.parentFile.mkdirs()
    // Repair a missing/stale checksum sidecar on an existing intact file instead of re-downloading.
    for (candidate in existingCandidates(base)) {
      if (candidate.isFile && candidate.length() == segment.sizeBytes && segment.sha256Hex.isNotBlank()) {
        val hex = sha256File(candidate)
        if (hex.equals(segment.sha256Hex, ignoreCase = true)) {
          writeSidecar(candidate, hex)
          writeKind(candidate, segment)
          val chunks = (segment.sizeBytes + Dl1Stream.CHUNK - 1) / Dl1Stream.CHUNK
          return AlreadyCommittedPart(hex, chunks)
        }
      }
    }
    // Never overwrite a different/altered file: pick a free sibling name `<id> (2).mp4`.
    val target = if (base.exists()) nextFreeFile(base) else base
    return FilePart(File(target.parentFile, target.name + PART_SUFFIX), target, segment.sizeBytes, segment)
  }

  private fun committedFile(dashcamName: String, segment: SegmentInfo): File? {
    val base = finalFile(dashcamName, segment)
    for (candidate in existingCandidates(base)) {
      if (!candidate.isFile || candidate.length() != segment.sizeBytes) continue
      val recorded = readSidecar(candidate) ?: continue
      if (segment.sha256Hex.isBlank() || recorded.equals(segment.sha256Hex, ignoreCase = true)) {
        return candidate
      }
    }
    return null
  }

  private fun existingCandidates(base: File): List<File> = buildList {
    if (base.exists()) add(base)
    val stem = base.nameWithoutExtension
    // Numbers can have gaps once a copy is deleted.
    val names = base.parentFile?.list().orEmpty().toHashSet()
    for (n in 2..MAX_COLLISION_INDEX) {
      val name = "$stem ($n).mp4"
      if (name in names) add(File(base.parentFile, name))
    }
  }

  private fun nextFreeFile(base: File): File {
    val stem = base.nameWithoutExtension
    var n = 2
    while (n <= MAX_COLLISION_INDEX) {
      val sib = File(base.parentFile, "$stem ($n).mp4")
      if (!sib.exists()) return sib
      n++
    }
    throw OffloadException("Too many copies of ${base.name}")
  }

  private class AlreadyCommittedPart(private val hex: String, override val resumeChunk: Long) : PartFile {
    override fun write(bytes: ByteArray) {}

    override fun commit(expectedSha: String): String = hex

    override fun close() {}
  }

  override fun clips(): List<LocalClip> =
    (root.listFiles()?.filter { it.isDirectory } ?: emptyList())
      .flatMap { cam -> (cam.listFiles()?.filter { it.isDirectory } ?: emptyList()).map { cam to it } }
      .flatMap { (cam, day) ->
        mp4s(day).map { clip(cam.name, it, edited = false) } + mp4s(File(day, EditedCopies.DIR)).map { clip(cam.name, it, edited = true) }
      }
      .sortedByDescending { it.startMs }

  override fun find(folder: String, segmentId: String): LocalClip? {
    val safeFolder = safeName(folder)
    return clips().firstOrNull { it.dashcamName == safeFolder && it.id == segmentId }
  }

  override fun freeBytes(): Long = root.apply { mkdirs() }.usableSpace

  private fun mp4s(dir: File): List<File> =
    dir.listFiles { f -> f.isFile && f.name.endsWith(".mp4") }?.toList().orEmpty()

  private fun clip(cam: String, f: File, edited: Boolean): LocalClip {
    val id = f.name.removeSuffix(".mp4")
    val srt = File(f.parentFile, "$id.srt").takeIf { it.isFile }?.absolutePath
    val (category, locked) = readKind(f)
    val startMs = parseIdStartMs(id) ?: f.lastModified()
    return LocalClip(id, cam, f.absolutePath, startMs, f.length(), readSidecar(f).orEmpty(), srt, edited, category, locked)
  }

  private fun finalFile(dashcamName: String, segment: SegmentInfo): File {
    require(
      segment.id.isNotBlank() &&
        segment.id.none { it in UNSAFE_ID || it.code < 32 } &&
        !segment.id.contains("..") &&
        !LibraryNames.isReservedStem(segment.id)
    ) { "Bad clip id" }
    val day = DAY.format(Instant.ofEpochMilli(segment.startMs).atZone(ZoneId.systemDefault()))
    val dayDir = File(File(root, safeName(dashcamName)), day)
    val out = File(dayDir, "${segment.id}.mp4")
    require(out.canonicalFile.parentFile == dayDir.canonicalFile) { "Bad clip path" }
    return out
  }

  private class FilePart(private val part: File, private val target: File, private val size: Long, private val segment: SegmentInfo) : PartFile {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val raf = RandomAccessFile(part, "rw")
    private var closed = false
    override val resumeChunk: Long

    init {
      val chunks = (size + Dl1Stream.CHUNK - 1) / Dl1Stream.CHUNK
      val len = raf.length()
      // Each chunk is AEAD-verified before it is written, so whole chunks on disk are trusted;
      // a torn tail is cut back to the last chunk boundary.
      resumeChunk = if (len >= size) chunks else len / Dl1Stream.CHUNK
      val keep = minOf(size, resumeChunk * Dl1Stream.CHUNK)
      raf.setLength(keep)
      rehash(keep)
      raf.seek(keep)
    }

    private fun rehash(bytes: Long) {
      val buf = ByteArray(Dl1Stream.CHUNK)
      raf.seek(0)
      var left = bytes
      while (left > 0) {
        val n = raf.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
        if (n < 0) break
        digest.update(buf, 0, n)
        left -= n
      }
    }

    override fun write(bytes: ByteArray) {
      raf.write(bytes)
      digest.update(bytes)
    }

    override fun commit(expectedSha: String): String {
      raf.fd.sync()
      close()
      val hex = digest.digest().toHexString()
      if (part.length() != size || (expectedSha.isNotBlank() && !hex.equals(expectedSha, ignoreCase = true))) {
        part.delete()
        throw OffloadException("Checksum mismatch — the clip will be downloaded again")
      }
      if (target.exists()) throw OffloadException("${target.name} already exists; the original is never overwritten")
      // Write sidecars BEFORE the atomic .mp4 move so a crash in between never leaves an orphan .mp4 without a sidecar.
      writeSidecar(target, hex)
      writeKind(target, segment)
      if (segment.startMs > 0L) part.setLastModified(segment.startMs)
      Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
      syncDir(target.parentFile)
      return hex
    }

    override fun close() {
      if (closed) return
      closed = true
      raf.close()
    }
  }

  companion object {
    const val PART_SUFFIX = ".dlpart"
    const val SIDECAR_SUFFIX = ".sha256"
    private const val KIND_SUFFIX = ".kind"
    private const val MAX_COLLISION_INDEX = 99
    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    private fun sha256File(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      file.inputStream().use { input ->
        val buf = ByteArray(Dl1Stream.CHUNK)
        while (true) {
          val n = input.read(buf)
          if (n < 0) break
          digest.update(buf, 0, n)
        }
      }
      return digest.digest().toHexString()
    }
    private val ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS")
    private val ID_TIME_PREFIX = Regex("^\\d{8}_\\d{6}_\\d{3}")
    private val UNSAFE_ID = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
    fun safeName(name: String): String = LibraryNames.safe(name)

    /** Parses the `yyyyMMdd_HHmmss_SSS` recording timestamp from a segment id if present. */
    private fun parseIdStartMs(id: String): Long? {
      val match = ID_TIME_PREFIX.find(id)?.value ?: return null
      return runCatching { LocalDateTime.parse(match, ID_TIME).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
    }

    fun readSidecar(mp4: File): String? =
      File(mp4.parentFile, mp4.name + SIDECAR_SUFFIX).takeIf { it.isFile }?.readText()?.trim()?.substringBefore(' ')?.takeIf { it.length == 64 }

    private fun writeSidecar(mp4: File, hex: String) {
      val side = File(mp4.parentFile, mp4.name + SIDECAR_SUFFIX)
      val tmp = File(mp4.parentFile, side.name + ".tmp")
      RandomAccessFile(tmp, "rw").use {
        it.setLength(0)
        it.write("$hex  ${mp4.name}\n".toByteArray())
        it.fd.sync()
      }
      Files.move(tmp.toPath(), side.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * `<id>.mp4.kind` remembers the Dashcam's category (`EVENT locked`) so the Events tab survives
     * offload. Kept apart from the `.sha256` sidecar, which stays plain `sha256sum -c` evidence.
     */
    private fun writeKind(mp4: File, segment: SegmentInfo) {
      if (segment.category == "LOOP" && !segment.locked) return
      runCatching { File(mp4.parentFile, mp4.name + KIND_SUFFIX).writeText(segment.category + if (segment.locked) " locked" else "") }
    }

    private fun readKind(mp4: File): Pair<String, Boolean> {
      val words = File(mp4.parentFile, mp4.name + KIND_SUFFIX).takeIf { it.isFile }?.readText()?.trim()?.split(' ').orEmpty()
      return (words.firstOrNull()?.takeIf { it.isNotBlank() } ?: "LOOP") to ("locked" in words)
    }

    /** Persists the rename; directories can't be opened for sync on Windows, so failures are ignored. */
    private fun syncDir(dir: File) {
      runCatching { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }

    private fun ByteArray.toHexString(): String = joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
  }
}
