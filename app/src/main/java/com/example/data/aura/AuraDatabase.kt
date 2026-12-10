package com.example.data.aura

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

object AuraEventTypes {
  const val TRACK_SESSION = "TRACK_SESSION"
  const val FAVORITE_TOGGLE = "FAVORITE_TOGGLE"
  const val PROFILE_APPLIED = "PROFILE_APPLIED"
  const val DEVICE_CHANGED = "DEVICE_CHANGED"
  const val VIDEO_SESSION = "VIDEO_SESSION"
  const val SCREEN_VISIT = "SCREEN_VISIT"
  const val LIBRARY_SYNC = "LIBRARY_SYNC"
}

@Entity(
  tableName = "aura_events",
  indices = [
    Index(value = ["timestampMs"]),
    Index(value = ["eventType"]),
    Index(value = ["mediaId"]),
  ],
)
data class AuraEventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val eventType: String,
  val mediaId: String = "",
  val artist: String = "",
  val title: String = "",
  val reasonOrDetail: String = "",
  val pauseOrigin: String = "USER",
  val listenedMs: Long = 0L,
  val durationMs: Long = 0L,
  val completionRatio: Float = 0f,
  val timestampMs: Long,
  val hourOfDay: Int,
  val dayOfWeek: Int,
  val isWeekend: Boolean,
  val deviceKey: String = "",
  val profileId: Long? = null,
)

@Entity(
  tableName = "aura_sessions",
  indices = [Index(value = ["startedAtMs"])],
)
data class AuraSessionEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val startedAtMs: Long,
  val endedAtMs: Long,
  val totalListenedMs: Long,
  val tracksPlayed: Int,
  val tracksCompleted: Int,
  val tracksSkipped: Int,
  val hourOfDay: Int,
  val isWeekend: Boolean,
)

@Dao
interface AuraEventDao {
  @Query("SELECT * FROM aura_events ORDER BY timestampMs DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int = 500): Flow<List<AuraEventEntity>>

  @Query("SELECT * FROM aura_events ORDER BY timestampMs DESC, id DESC LIMIT :limit")
  suspend fun getRecent(limit: Int = 500): List<AuraEventEntity>

  @Insert
  suspend fun insert(event: AuraEventEntity): Long

  @Query("SELECT COUNT(*) FROM aura_events")
  suspend fun count(): Int

  @Query(
    """
    DELETE FROM aura_events WHERE id NOT IN (
      SELECT id FROM aura_events ORDER BY timestampMs DESC, id DESC LIMIT :maxRows
    )
    """
  )
  suspend fun pruneOldest(maxRows: Int)

  @Query("DELETE FROM aura_events")
  suspend fun clearAll()
}

@Dao
interface AuraSessionDao {
  @Query("SELECT * FROM aura_sessions ORDER BY endedAtMs DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int = 150): Flow<List<AuraSessionEntity>>

  @Query("SELECT * FROM aura_sessions ORDER BY endedAtMs DESC, id DESC LIMIT :limit")
  suspend fun getRecent(limit: Int = 150): List<AuraSessionEntity>

  @Query("SELECT * FROM aura_sessions ORDER BY endedAtMs DESC, id DESC LIMIT 1")
  suspend fun latest(): AuraSessionEntity?

  @Insert
  suspend fun insert(session: AuraSessionEntity): Long

  @Update
  suspend fun update(session: AuraSessionEntity)

  @Query(
    """
    DELETE FROM aura_sessions WHERE id NOT IN (
      SELECT id FROM aura_sessions ORDER BY endedAtMs DESC, id DESC LIMIT :maxRows
    )
    """
  )
  suspend fun pruneOldest(maxRows: Int)

  @Query("DELETE FROM aura_sessions")
  suspend fun clearAll()
}

@Database(
  entities = [AuraEventEntity::class, AuraSessionEntity::class],
  version = 1,
  exportSchema = false,
)
abstract class AuraDatabase : RoomDatabase() {
  abstract fun eventDao(): AuraEventDao
  abstract fun sessionDao(): AuraSessionDao

  companion object {
    const val DB_NAME = "sonva_aura.db"
    const val MAX_EVENTS = 500
    const val MAX_SESSIONS = 150

    @Volatile
    private var INSTANCE: AuraDatabase? = null

    fun getInstance(context: Context): AuraDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE ?: Room.databaseBuilder(
          context.applicationContext,
          AuraDatabase::class.java,
          DB_NAME,
        )
          .build()
          .also { INSTANCE = it }
      }
    }

    internal fun inMemory(context: Context): AuraDatabase =
      Room.inMemoryDatabaseBuilder(
        context.applicationContext,
        AuraDatabase::class.java,
      )
        .allowMainThreadQueries()
        .build()
  }
}
