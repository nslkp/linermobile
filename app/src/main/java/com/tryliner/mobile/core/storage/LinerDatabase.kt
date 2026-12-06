package com.tryliner.mobile.core.storage

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "audio_cache")
data class AudioCacheEntity(
    @PrimaryKey val trackId: String,
    val filePath: String,
    val mimeType: String,
    val codec: String,
    val bitrate: Int,
    val sizeBytes: Long,
    val lastPlayedAtMs: Long,
    val createdAtMs: Long,
)

@Entity(tableName = "track_metadata")
data class TrackMetadataEntity(
    @PrimaryKey val id: String,
    val trackJson: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey val trackId: String,
    val etag: String?,
    val instrumental: Boolean,
    val preferredProvider: String?,
    val offsetMs: Long,
    val candidatesJson: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "artist_cache")
data class ArtistCacheEntity(
    @PrimaryKey val id: String,
    val artistJson: String,
    val updatedAtMs: Long,
)

@Entity(tableName = "local_tracks")
data class LocalTrackEntity(
    @PrimaryKey val id: String,
    val hash: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val audioPath: String,
    val coverPath: String?,
    val mimeType: String,
    val sizeBytes: Long,
    val addedAtMs: Long,
)

@Entity(tableName = "saved_offline_tracks")
data class SavedOfflineTrackEntity(
    @PrimaryKey val trackId: String,
    val filePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val trackJson: String,
    val savedAtMs: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val id: String,
    val type: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String,
    val explicit: Boolean,
    val durationMs: Long?,
    val timestampMs: Long,
)

@Dao
interface AudioCacheDao {
    @Query("SELECT * FROM audio_cache ORDER BY lastPlayedAtMs DESC")
    fun observeAll(): Flow<List<AudioCacheEntity>>

    @Query("SELECT * FROM audio_cache ORDER BY lastPlayedAtMs ASC")
    suspend fun getAllOldestFirst(): List<AudioCacheEntity>

    @Query("SELECT * FROM audio_cache WHERE trackId = :trackId")
    suspend fun get(trackId: String): AudioCacheEntity?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM audio_cache")
    suspend fun totalBytes(): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AudioCacheEntity)

    @Query("UPDATE audio_cache SET lastPlayedAtMs = :nowMs WHERE trackId = :trackId")
    suspend fun touch(trackId: String, nowMs: Long)

    @Query("DELETE FROM audio_cache WHERE trackId = :trackId")
    suspend fun delete(trackId: String)

    @Query("DELETE FROM audio_cache")
    suspend fun deleteAll()
}

@Dao
interface TrackMetadataDao {
    @Query("SELECT * FROM track_metadata WHERE id = :id")
    suspend fun get(id: String): TrackMetadataEntity?

    @Query("SELECT * FROM track_metadata WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TrackMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TrackMetadataEntity)

    @Query("DELETE FROM track_metadata")
    suspend fun deleteAll()
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics_cache WHERE trackId = :trackId")
    suspend fun get(trackId: String): LyricsCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LyricsCacheEntity)

    @Query("UPDATE lyrics_cache SET offsetMs = :offsetMs WHERE trackId = :trackId")
    suspend fun updateOffset(trackId: String, offsetMs: Long)

    @Query("UPDATE lyrics_cache SET preferredProvider = :provider WHERE trackId = :trackId")
    suspend fun updatePreferredProvider(trackId: String, provider: String)

    @Query("DELETE FROM lyrics_cache WHERE trackId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM lyrics_cache")
    suspend fun deleteAll()
}

@Dao
interface ArtistCacheDao {
    @Query("SELECT * FROM artist_cache WHERE id = :id")
    suspend fun get(id: String): ArtistCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ArtistCacheEntity)

    @Query("DELETE FROM artist_cache")
    suspend fun deleteAll()
}

@Dao
interface LocalTrackDao {
    @Query("SELECT * FROM local_tracks ORDER BY addedAtMs DESC")
    fun observeAll(): Flow<List<LocalTrackEntity>>

    @Query("SELECT * FROM local_tracks WHERE id = :id")
    suspend fun get(id: String): LocalTrackEntity?

    @Query("SELECT * FROM local_tracks WHERE hash = :hash")
    suspend fun getByHash(hash: String): LocalTrackEntity?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM local_tracks")
    suspend fun totalBytes(): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LocalTrackEntity)

    @Query("DELETE FROM local_tracks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM local_tracks")
    suspend fun deleteAll()
}

@Dao
interface SavedOfflineDao {
    @Query("SELECT * FROM saved_offline_tracks ORDER BY savedAtMs DESC")
    fun observeAll(): Flow<List<SavedOfflineTrackEntity>>

    @Query("SELECT * FROM saved_offline_tracks WHERE trackId = :trackId")
    suspend fun get(trackId: String): SavedOfflineTrackEntity?

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM saved_offline_tracks")
    suspend fun totalBytes(): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedOfflineTrackEntity)

    @Query("DELETE FROM saved_offline_tracks WHERE trackId = :trackId")
    suspend fun delete(trackId: String)

    @Query("DELETE FROM saved_offline_tracks")
    suspend fun deleteAll()
}

@Dao
interface SearchHistoryDao {
    @Query("SELECT * FROM search_history ORDER BY timestampMs DESC LIMIT 30")
    fun observeRecent(): Flow<List<SearchHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM search_history")
    suspend fun deleteAll()
}

/**
 * 1:1 port of Liner Desktop's `liner_db_v1` IndexedDB + local/saved track indices.
 */
@Database(
    entities = [
        AudioCacheEntity::class,
        TrackMetadataEntity::class,
        LyricsCacheEntity::class,
        ArtistCacheEntity::class,
        LocalTrackEntity::class,
        SavedOfflineTrackEntity::class,
        SearchHistoryEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class LinerDatabase : RoomDatabase() {
    abstract fun audioCacheDao(): AudioCacheDao
    abstract fun trackMetadataDao(): TrackMetadataDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun artistCacheDao(): ArtistCacheDao
    abstract fun localTrackDao(): LocalTrackDao
    abstract fun savedOfflineDao(): SavedOfflineDao
    abstract fun searchHistoryDao(): SearchHistoryDao

    companion object {
        fun create(context: Context): LinerDatabase =
            Room.databaseBuilder(context.applicationContext, LinerDatabase::class.java, "liner_db_v1")
                .fallbackToDestructiveMigration()
                .build()
    }
}
