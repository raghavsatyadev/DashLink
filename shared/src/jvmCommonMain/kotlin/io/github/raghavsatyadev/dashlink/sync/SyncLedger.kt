package io.github.raghavsatyadev.dashlink.sync

import io.github.raghavsatyadev.dashlink.offload.LibraryNames
import io.github.raghavsatyadev.dashlink.offload.LocalClip
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Dashcam-folder-scoped sync ledger (`<libraryRoot>/.dashlink-synced-ids`).
 * Keys take the form `<safeFolder>/<clipId>.<provider>.video` or `<safeFolder>/<clipId>.[immich.]<kind>`.
 */
internal object SyncLedger {
  const val LEDGER_FILE = ".dashlink-synced-ids"
  private const val BACKUP_SUFFIX = ".bak"

  fun videoKey(provider: SyncProvider, folder: String, clipId: String): String =
    "${LibraryNames.safe(folder)}/${unscopedVideoKey(provider, clipId)}"

  fun sidecarKey(provider: SyncProvider, folder: String, clipId: String, kind: String): String =
    "${LibraryNames.safe(folder)}/${unscopedSidecarKey(provider, clipId, kind)}"

  private fun unscopedVideoKey(provider: SyncProvider, clipId: String): String =
    when (provider) {
      SyncProvider.IMMICH -> "$clipId.immich.video"
      SyncProvider.WEBDAV, SyncProvider.OFF -> "$clipId.webdav.video"
    }

  private fun unscopedSidecarKey(provider: SyncProvider, clipId: String, kind: String): String =
    when (provider) {
      SyncProvider.IMMICH -> "$clipId.immich.$kind"
      SyncProvider.WEBDAV, SyncProvider.OFF -> "$clipId.$kind"
    }

  fun isProviderScopedKey(key: String): Boolean {
    val tail = key.substringAfterLast('/')
    return tail.endsWith(".immich.video") ||
      tail.endsWith(".webdav.video") ||
      SyncTelemetry.SIDECAR_KINDS.any { tail.endsWith(".$it") }
  }

  /** Migrates legacy provider-agnostic bare clip IDs to [legacyProvider]-scoped video keys. */
  fun migrateLegacyVideoKeys(uploaded: MutableSet<String>, legacyProvider: SyncProvider): Boolean {
    if (legacyProvider == SyncProvider.OFF) return false
    val legacy = uploaded.filter { '/' !in it && !isProviderScopedKey(it) }
    if (legacy.isEmpty()) return false
    uploaded.removeAll(legacy.toSet())
    legacy.forEach { uploaded += unscopedVideoKey(legacyProvider, it) }
    return true
  }

  /**
   * Migrates unscoped keys (without `/`) to `<folder>/<key>`:
   * - Clip id found in exactly 1 folder on disk: rewrite to `<folder>/<key>`.
   * - Clip id found in 2+ folders on disk: drop so both dashcams are checked and uploaded.
   * - Not found on disk: keep unchanged for a future run.
   * Never marks an unsaved clip as backed up; running twice is a no-op.
   */
  fun migrateToFolderScopedKeys(uploaded: MutableSet<String>, clipsOnDisk: List<LocalClip>): Boolean {
    val unscoped = uploaded.filter { '/' !in it }
    if (unscoped.isEmpty()) return false
    val foldersByClipId =
      clipsOnDisk.groupBy({ it.id }, { LibraryNames.safe(it.dashcamName) }).mapValues { it.value.toSet() }
    var changed = false
    for (key in unscoped) {
      val clipId = extractClipId(key)
      val folders = foldersByClipId[clipId].orEmpty()
      when {
        folders.size == 1 -> {
          uploaded.remove(key)
          uploaded += "${folders.first()}/$key"
          changed = true
        }
        folders.size >= 2 -> {
          uploaded.remove(key)
          changed = true
        }
      }
    }
    return changed
  }

  /** Copies [ledgerFile] to `.dashlink-synced-ids.bak` once before the first migration rewrite. */
  fun backupOnce(ledgerFile: File) {
    if (!ledgerFile.isFile) return
    val bak = File(ledgerFile.parentFile, "${ledgerFile.name}$BACKUP_SUFFIX")
    if (bak.exists()) return
    runCatching { Files.copy(ledgerFile.toPath(), bak.toPath()) }
  }

  fun readLedger(file: File): Set<String> =
    if (!file.isFile) emptySet()
    else runCatching { file.readLines().map { it.trim() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())

  fun writeLedger(file: File, ids: Set<String>) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, "${file.name}.tmp")
    tmp.writeText(ids.sorted().joinToString("\n"))
    runCatching { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
      .onFailure { Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
  }

  private fun extractClipId(unscopedKey: String): String {
    for (suffix in listOf(".immich.video", ".webdav.video", ".immich.srt", ".immich.jsonl", ".srt", ".jsonl")) {
      if (unscopedKey.endsWith(suffix)) return unscopedKey.removeSuffix(suffix)
    }
    return unscopedKey
  }
}
