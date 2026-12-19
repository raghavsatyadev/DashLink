package io.github.raghavsatyadev.dashlink.recording

import android.content.Context
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import io.github.raghavsatyadev.appkit.database.EncryptedDatabaseDriver
import io.github.raghavsatyadev.dashlink.recording.SegmentCategory
import io.github.raghavsatyadev.dashlink.recording.SegmentRecord
import io.github.raghavsatyadev.dashlink.recording.VideoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow

/**
 * One clip on disk. [closed] is false while the segment is still a `.mp4.part` being written; boot
 * recovery closes (or drops) any row left open by a crash.
 */
@Entity(
  tableName = "segments",
  indices = [Index("category", "locked", "closed", "startEpochMs"), Index(value = ["path"], unique = true)],
)
data class SegmentEntity(
  @PrimaryKey val id: String,
  val path: String,
  val category: String,
  val startEpochMs: Long,
  val durationMs: Long,
  val sizeBytes: Long,
  @ColumnInfo(defaultValue = "") val sha256Hex: String,
  val locked: Boolean,
  val cameraId: String,
  val codec: String,
  val recovered: Boolean,
  val closed: Boolean,
  @ColumnInfo(defaultValue = "") val sessionGroupId: String = "",
) {
  fun toRecord(): SegmentRecord =
    SegmentRecord(
      id = id,
      path = path,
      category = SegmentCategory.entries.find { it.name == category } ?: SegmentCategory.LOOP,
      startEpochMs = startEpochMs,
      durationMs = durationMs,
      sizeBytes = sizeBytes,
      sha256Hex = sha256Hex,
      locked = locked,
      cameraId = cameraId,
      codec = VideoCodec.entries.find { it.name == codec } ?: VideoCodec.H264,
      recovered = recovered,
      sessionGroupId = sessionGroupId,
    )

  companion object {
    fun from(record: SegmentRecord, closed: Boolean): SegmentEntity =
      SegmentEntity(
        id = record.id,
        path = record.path,
        category = record.category.name,
        startEpochMs = record.startEpochMs,
        durationMs = record.durationMs,
        sizeBytes = record.sizeBytes,
        sha256Hex = record.sha256Hex,
        locked = record.locked,
        cameraId = record.cameraId,
        codec = record.codec.name,
        recovered = record.recovered,
        closed = closed,
        sessionGroupId = record.sessionGroupId,
      )
  }
}

/** Bytes and count per category, for quota and the status overlay. */
data class CategoryUsage(val category: String, val bytes: Long, val count: Int)

@Dao
interface SegmentDao {
  @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(segment: SegmentEntity)

  @Query("SELECT * FROM segments WHERE id = :id") suspend fun byId(id: String): SegmentEntity?

  @Query("SELECT * FROM segments WHERE path = :path") suspend fun byPath(path: String): SegmentEntity?

  @Query("SELECT * FROM segments WHERE closed = 1 ORDER BY startEpochMs DESC")
  fun closedSegments(): Flow<List<SegmentEntity>>

  @Query("SELECT * FROM segments WHERE closed = 0") suspend fun openSegments(): List<SegmentEntity>

  @Query("SELECT * FROM segments WHERE category = 'EVENT' AND locked = 1 ORDER BY startEpochMs DESC")
  fun lockedEvents(): Flow<List<SegmentEntity>>

  /** Eviction candidates: oldest closed, unlocked clips of [category] under the active volume. */
  @Query(
    "SELECT * FROM segments WHERE category = :category AND locked = 0 AND closed = 1 " +
      "AND path LIKE :pathPrefix || '%' ORDER BY startEpochMs ASC LIMIT :limit"
  )
  suspend fun oldestUnlocked(category: String, pathPrefix: String, limit: Int): List<SegmentEntity>

  @Query(
    "SELECT category, COALESCE(SUM(sizeBytes), 0) AS bytes, COUNT(*) AS count FROM segments " +
      "WHERE closed = 1 GROUP BY category"
  )
  suspend fun usage(): List<CategoryUsage>

  @Query("UPDATE segments SET locked = :locked WHERE id = :id") suspend fun setLocked(id: String, locked: Boolean)

  /** Locks closed loop/parking clips that overlap an event's wall-clock window (they hold its context). */
  @Query(
    "UPDATE segments SET locked = 1 WHERE category IN ('LOOP', 'PARKING') AND closed = 1 " +
      "AND startEpochMs < :endEpochMs AND startEpochMs + durationMs > :startEpochMs"
  )
  suspend fun lockOverlapping(startEpochMs: Long, endEpochMs: Long): Int

  @Query("DELETE FROM segments WHERE id = :id") suspend fun delete(id: String)
}

@Database(entities = [SegmentEntity::class], version = 2, exportSchema = true)
abstract class SegmentIndexDb : RoomDatabase() {
  abstract fun segments(): SegmentDao

  companion object {
    private const val NAME = "segment-index-encrypted.db"

    /** Versions up to 0.1.2 kept the index here unencrypted; the driver moves it across. */
    private const val PLAIN_NAME = "segment-index.db"
    @Volatile private var instance: SegmentIndexDb? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override suspend fun migrate(connection: SQLiteConnection) {
          connection.execSQL("ALTER TABLE segments ADD COLUMN sessionGroupId TEXT NOT NULL DEFAULT ''")
        }
      }

    /** Credential-encrypted storage: only call after the user has unlocked once since boot. */
    fun get(context: Context): SegmentIndexDb =
      instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder<SegmentIndexDb>(
                context.applicationContext,
                name = context.applicationContext.getDatabasePath(NAME).absolutePath,
              )
              .setDriver(
                EncryptedDatabaseDriver(
                  context.applicationContext,
                  plainFile = context.applicationContext.getDatabasePath(PLAIN_NAME),
                )
              )
              .setQueryCoroutineContext(Dispatchers.IO)
              .addMigrations(MIGRATION_1_2)
              .build()
              .also { instance = it }
        }
  }
}
