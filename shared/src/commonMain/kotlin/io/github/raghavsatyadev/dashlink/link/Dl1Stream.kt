package io.github.raghavsatyadev.dashlink.link

/**
 * DL1: how a file goes over `/v1/files/{id}?from=<chunk>`.
 *
 * ```
 * "DL1" (3) || HMAC-SHA256(macKey, "DL1" || fileId || totalSize || fromChunk || chunkSize) (32)
 * then per chunk i = fromChunk..last:  len(4, big-endian) || iv(12) || ct || tag(16)
 * ```
 * Each chunk is AES-256-GCM over at most [CHUNK] plain bytes with AAD `"DL1C" || fileId || i ||
 * final`. The explicit length makes the final short chunk unambiguous, and `final` in the AAD stops
 * truncation at a chunk boundary. Keys are per file, derived from the session's exporter secret.
 */
class Dl1Stream(exporterSecret: ByteArray, private val fileId: String, val totalSize: Long) {
  private val idBytes = fileId.encodeToByteArray()
  private val encKey = LinkCrypto.hkdf(exporterSecret, idBytes, "dl1-enc".encodeToByteArray())
  private val macKey = LinkCrypto.hkdf(exporterSecret, idBytes, "dl1-mac".encodeToByteArray())

  init {
    require(totalSize >= 0)
  }

  val chunkCount: Long
    get() = if (totalSize == 0L) 1 else (totalSize + CHUNK - 1) / CHUNK

  private val lastIndex: Long
    get() = chunkCount - 1

  fun header(fromChunk: Long): ByteArray = MAGIC + headerMac(fromChunk)

  /** Throws when the header is not for this file, size and start chunk. */
  fun verifyHeader(header: ByteArray, fromChunk: Long) {
    if (header.size != HEADER_LEN) throw LinkException("Bad DL1 header")
    val magicOk = LinkCrypto.constantTimeEquals(header.copyOfRange(0, 3), MAGIC)
    val macOk = LinkCrypto.constantTimeEquals(header.copyOfRange(3, HEADER_LEN), headerMac(fromChunk))
    if (!(magicOk and macOk)) throw LinkException("Bad DL1 header")
  }

  /** Seals one chunk, framed with its length. [plain] is at most [CHUNK] bytes. */
  fun sealChunk(index: Long, plain: ByteArray): ByteArray {
    require(index in 0..lastIndex && plain.size <= CHUNK)
    val sealed = LinkCrypto.seal(encKey, plain, chunkAad(index))
    return sealed.size.toBytesBE() + sealed
  }

  /** Opens one chunk body (without the length prefix). */
  fun openChunk(index: Long, sealed: ByteArray): ByteArray {
    if (index !in 0..lastIndex) throw LinkException("Chunk out of range")
    val plain = LinkCrypto.open(encKey, sealed, chunkAad(index)) ?: throw LinkException("Chunk authentication failed")
    val expected = if (index == lastIndex) (totalSize - index * CHUNK).toInt() else CHUNK
    if (plain.size != expected) throw LinkException("Chunk size mismatch")
    return plain
  }

  /** Whole stream from [fromChunk] for in-memory data (tests and thumbnails). */
  fun encode(data: ByteArray, fromChunk: Long = 0): ByteArray {
    require(data.size.toLong() == totalSize)
    val parts = ArrayList<ByteArray>()
    parts += header(fromChunk)
    for (i in fromChunk..lastIndex) {
      val start = (i * CHUNK).toInt()
      parts += sealChunk(i, data.copyOfRange(start, minOf(start + CHUNK, data.size)))
    }
    return concat(*parts.toTypedArray())
  }

  /** Inverse of [encode]; fails on any tamper, truncation or trailing bytes. */
  fun decode(stream: ByteArray, fromChunk: Long = 0): ByteArray {
    if (stream.size < HEADER_LEN) throw LinkException("Short DL1 stream")
    verifyHeader(stream.copyOfRange(0, HEADER_LEN), fromChunk)
    var at = HEADER_LEN
    val parts = ArrayList<ByteArray>()
    for (i in fromChunk..lastIndex) {
      if (at + 4 > stream.size) throw LinkException("Truncated DL1 stream")
      val len = stream.readIntBE(at)
      if (len < LinkCrypto.IV_LEN + LinkCrypto.TAG_LEN || len > MAX_SEALED || at + 4 + len > stream.size) {
        throw LinkException("Bad chunk length")
      }
      parts += openChunk(i, stream.copyOfRange(at + 4, at + 4 + len))
      at += 4 + len
    }
    if (at != stream.size) throw LinkException("Trailing bytes after final chunk")
    return concat(*parts.toTypedArray())
  }

  private fun headerMac(fromChunk: Long): ByteArray =
    LinkCrypto.hmac(macKey, MAGIC, idBytes, totalSize.toBytesBE(), fromChunk.toBytesBE(), CHUNK.toBytesBE())

  private fun chunkAad(index: Long): ByteArray =
    concat(CHUNK_MAGIC, idBytes, index.toBytesBE(), byteArrayOf(if (index == lastIndex) 1 else 0))

  companion object {
    const val CHUNK = 64 * 1024
    const val HEADER_LEN = 3 + 32
    const val MAX_SEALED = CHUNK + LinkCrypto.IV_LEN + LinkCrypto.TAG_LEN
    private val MAGIC = "DL1".encodeToByteArray()
    private val CHUNK_MAGIC = "DL1C".encodeToByteArray()
  }
}
