package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.util.Log
import java.io.File

/** The volume clips go to: a removable SD card when there is one, else primary shared storage. */
data class StorageRoot(val dir: File, val removable: Boolean, val label: String)

/**
 * Picks the recording volume and keeps it from filling up. Before each segment it frees space by
 * deleting the oldest unlocked, closed `loop/` clips (then unlocked `parking/` ones), keeping the
 * larger of [RecordingConfig.minFreeBytes] or [RecordingConfig.minFreePercent] free for the OS.
 * Locked `events/` are never deleted; past [RecordingConfig.eventsCapPercent] a warning is raised.
 */
class StorageQuotaManager(
  private val context: Context,
  private val dao: SegmentDao,
  private val config: () -> RecordingConfig,
) {
  @Volatile var root: StorageRoot = selectRoot()
    private set

  /** Re-picks the volume (SD inserted/removed) and makes sure the category folders exist. */
  fun refreshRoot(): StorageRoot {
    root = selectRoot()
    SegmentCategory.entries.forEach { File(root.dir, it.dirName).mkdirs() }
    return root
  }

  fun dirFor(category: SegmentCategory): File? {
    val dir = File(root.dir, category.dirName)
    if (!dir.isDirectory && !dir.mkdirs()) return null
    return dir
  }

  fun allDirs(): List<File> = SegmentCategory.entries.map { File(root.dir, it.dirName) }

  /** Frees room for [incomingBytes] more; returns fresh stats (with [StorageStats.lowSpace]). */
  suspend fun ensureSpace(incomingBytes: Long): StorageStats {
    val cfg = config()
    var evicted = 0
    val prefix = root.dir.absolutePath.trimEnd(File.separatorChar) + File.separator
    for (category in listOf(SegmentCategory.LOOP, SegmentCategory.PARKING)) {
      while (free() < required(cfg) + incomingBytes) {
        val victims = dao.oldestUnlocked(category.name, prefix, EVICT_BATCH)
        if (victims.isEmpty()) break
        var deletedAny = false
        for (victim in victims) {
          if (free() >= required(cfg) + incomingBytes) break
          val file = File(victim.path)
          if (!file.exists() || file.delete()) {
            dao.delete(victim.id)
            Sidecars.delete(file)
            evicted++
            deletedAny = true
          } else {
            Log.w(TAG, "could not delete ${file.name}")
          }
        }
        if (!deletedAny) break
      }
    }
    if (evicted > 0) Log.i(TAG, "evicted $evicted clip(s); free=${free() / MB} MB")
    return stats(lowSpace = free() < required(cfg) + incomingBytes)
  }

  suspend fun stats(lowSpace: Boolean = false): StorageStats {
    val cfg = config()
    val usage = dao.usage().associateBy { it.category }
    val total = total()
    val events = usage[SegmentCategory.EVENT.name]?.bytes ?: 0
    return StorageStats(
      volumeLabel = root.label,
      removable = root.removable,
      totalBytes = total,
      freeBytes = free(),
      loopBytes = usage[SegmentCategory.LOOP.name]?.bytes ?: 0,
      eventBytes = events,
      parkingBytes = usage[SegmentCategory.PARKING.name]?.bytes ?: 0,
      segmentCount = usage.values.sumOf { it.count },
      eventsOverCap = total > 0 && events * 100 / total >= cfg.eventsCapPercent,
      lowSpace = lowSpace,
    )
  }

  private fun required(cfg: RecordingConfig): Long = maxOf(cfg.minFreeBytes, total() * cfg.minFreePercent / 100)

  private fun free(): Long = runCatching { StatFs(root.dir.path).availableBytes }.getOrDefault(0)

  private fun total(): Long = runCatching { StatFs(root.dir.path).totalBytes }.getOrDefault(0)

  private fun selectRoot(): StorageRoot {
    val dirs = context.getExternalFilesDirs(Environment.DIRECTORY_MOVIES).filterNotNull()
    val mounted = dirs.filter { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED }
    val sd = mounted.firstOrNull { runCatching { Environment.isExternalStorageRemovable(it) }.getOrDefault(false) }
    return when {
      sd != null -> StorageRoot(sd, removable = true, label = "SD card")
      mounted.isNotEmpty() -> StorageRoot(mounted.first(), removable = false, label = "Phone storage")
      // No shared storage mounted: app-private storage still records (smaller, but never nothing).
      else -> StorageRoot(File(context.filesDir, Environment.DIRECTORY_MOVIES), removable = false, label = "App storage")
    }
  }

  private companion object {
    const val TAG = "StorageQuota"
    const val EVICT_BATCH = 8
    const val MB = 1024 * 1024
  }
}
