package io.github.raghavsatyadev.dashlink.editor

/**
 * The detector's native library and model. They are too big to ship in the app, so they are
 * downloaded the first time faces are looked for.
 */
interface FacePack {
  /** Bytes still to download; 0 once everything is here. */
  val downloadBytes: Long
  /** Disk space the pack takes now. */
  val installedBytes: Long

  /** Downloads what is missing; does nothing when it is all here. */
  suspend fun install(onProgress: (Float) -> Unit)

  /** Frees the space. False when files are in use and go at the next start instead. */
  fun remove(): Boolean
}
