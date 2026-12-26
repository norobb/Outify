package cc.tomko.outify.offline

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** Where a track is in the download pipeline. */
object OfflineState {
    const val QUEUED = 0
    const val DOWNLOADING = 1
    const val DONE = 2
    const val FAILED = 3
}

/**
 * One track kept for offline listening. [trackJson] is the full [cc.tomko.outify.core.model.Track]
 * at download time, so the player can show it without the network or the main database.
 */
@Entity(tableName = "offline_tracks", indices = [Index("state")])
data class OfflineTrackEntity(
    @PrimaryKey val uri: String,
    val name: String,
    val artists: String,
    val trackJson: String,
    val durationMs: Long,
    val state: Int = OfflineState.QUEUED,
    val filePath: String? = null,
    val sizeBytes: Long = 0,
    val source: String? = null,
    val error: String? = null,
    val attempts: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
)

/** A playlist, album or the liked songs the user chose to keep offline. */
@Entity(tableName = "offline_collections")
data class OfflineCollectionEntity(
    @PrimaryKey val uri: String,
    val kind: String,
    val name: String,
    val coverUrl: String?,
    val addedAt: Long = System.currentTimeMillis(),
    val syncedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "offline_collection_tracks",
    primaryKeys = ["collectionUri", "trackUri"],
    indices = [Index("trackUri")],
)
data class OfflineCollectionTrackEntity(
    val collectionUri: String,
    val trackUri: String,
    val position: Int,
)

/** Per collection: how many of its tracks are there, done, failed. */
data class OfflineCollectionProgress(
    val uri: String,
    val kind: String,
    val name: String,
    val coverUrl: String?,
    val addedAt: Long,
    val total: Int,
    val done: Int,
    val failed: Int,
    val bytes: Long,
)

@Dao
interface OfflineDao {
    // Tracks

    @Query("SELECT * FROM offline_tracks WHERE uri = :uri")
    suspend fun track(uri: String): OfflineTrackEntity?

    @Query("SELECT * FROM offline_tracks WHERE uri IN (:uris)")
    suspend fun tracksChunk(uris: List<String>): List<OfflineTrackEntity>

    /** SQLite before Android 11 takes at most 999 variables per query. */
    suspend fun tracks(uris: List<String>): List<OfflineTrackEntity> =
        uris.chunked(500).flatMap { tracksChunk(it) }

    @Query("SELECT uri FROM offline_tracks WHERE state = 2")
    fun observeDoneUris(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<OfflineTrackEntity>)

    @Query("UPDATE offline_tracks SET trackJson = :json, name = :name, artists = :artists, durationMs = :durationMs WHERE uri = :uri")
    suspend fun updateMetadata(uri: String, json: String, name: String, artists: String, durationMs: Long)

    /**
     * Next tracks to fetch: in the order of their collections (the first songs of
     * every downloaded playlist first, so each becomes playable early), the
     * failed ones last.
     */
    @Query(
        """SELECT * FROM offline_tracks t WHERE t.state = 0
           OR (t.state = 3 AND t.attempts < :maxAttempts)
           ORDER BY t.state ASC, t.attempts ASC,
             (SELECT MIN(c.position) FROM offline_collection_tracks c WHERE c.trackUri = t.uri) ASC,
             t.addedAt ASC
           LIMIT :limit"""
    )
    suspend fun pending(limit: Int, maxAttempts: Int): List<OfflineTrackEntity>

    @Query("SELECT COUNT(*) FROM offline_tracks WHERE state = 0 OR state = 1 OR (state = 3 AND attempts < :maxAttempts)")
    fun observePendingCount(maxAttempts: Int): Flow<Int>

    @Query("SELECT COUNT(*) FROM offline_tracks WHERE state = 3 AND attempts >= :maxAttempts")
    fun observeFailedCount(maxAttempts: Int): Flow<Int>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM offline_tracks WHERE state = 2")
    fun observeBytes(): Flow<Long>

    @Query("UPDATE offline_tracks SET state = 1 WHERE uri = :uri")
    suspend fun markDownloading(uri: String)

    @Query("UPDATE offline_tracks SET state = 2, filePath = :path, sizeBytes = :size, source = :source, error = NULL, completedAt = :at WHERE uri = :uri")
    suspend fun markDone(uri: String, path: String, size: Long, source: String, at: Long = System.currentTimeMillis())

    @Query("UPDATE offline_tracks SET state = 3, error = :error, attempts = attempts + 1 WHERE uri = :uri")
    suspend fun markFailed(uri: String, error: String)

    /** Back in the queue without counting as an attempt (stopped, network gone). */
    @Query("UPDATE offline_tracks SET state = 0 WHERE uri = :uri AND state = 1")
    suspend fun requeue(uri: String)

    @Query("UPDATE offline_tracks SET state = 0 WHERE state = 1")
    suspend fun requeueInterrupted()

    @Query("UPDATE offline_tracks SET state = 0, attempts = 0, error = NULL WHERE state = 3")
    suspend fun retryFailed()

    /** Tracks no collection refers to any more. */
    @Query("SELECT * FROM offline_tracks WHERE uri NOT IN (SELECT trackUri FROM offline_collection_tracks)")
    suspend fun orphans(): List<OfflineTrackEntity>

    @Query("DELETE FROM offline_tracks WHERE uri IN (:uris)")
    suspend fun deleteTracksChunk(uris: List<String>)

    suspend fun deleteTracks(uris: List<String>) = uris.chunked(500).forEach { deleteTracksChunk(it) }

    @Query("SELECT * FROM offline_tracks WHERE state = 2")
    suspend fun doneTracks(): List<OfflineTrackEntity>

    // Collections

    @Query("SELECT * FROM offline_collections WHERE uri = :uri")
    suspend fun collection(uri: String): OfflineCollectionEntity?

    @Query("SELECT * FROM offline_collections")
    suspend fun collections(): List<OfflineCollectionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCollection(collection: OfflineCollectionEntity)

    @Query("DELETE FROM offline_collections WHERE uri = :uri")
    suspend fun deleteCollection(uri: String)

    @Query("DELETE FROM offline_collection_tracks WHERE collectionUri = :uri")
    suspend fun deleteCollectionTracks(uri: String)

    @Query("DELETE FROM offline_collection_tracks")
    suspend fun deleteAllCollectionTracks()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCollectionTracks(rows: List<OfflineCollectionTrackEntity>)

    @Transaction
    suspend fun replaceCollectionTracks(uri: String, rows: List<OfflineCollectionTrackEntity>) {
        deleteCollectionTracks(uri)
        insertCollectionTracks(rows)
    }

    @Query("SELECT trackUri FROM offline_collection_tracks WHERE collectionUri = :uri ORDER BY position ASC")
    suspend fun collectionTrackUris(uri: String): List<String>

    /** The collection's tracks that can be played offline, in its order. */
    @Query(
        """SELECT t.* FROM offline_collection_tracks c
           JOIN offline_tracks t ON t.uri = c.trackUri
           WHERE c.collectionUri = :uri AND t.state = 2
           ORDER BY c.position ASC"""
    )
    suspend fun playableTracks(uri: String): List<OfflineTrackEntity>

    @Query(
        """SELECT col.uri AS uri, col.kind AS kind, col.name AS name, col.coverUrl AS coverUrl,
                  col.addedAt AS addedAt,
                  COUNT(t.uri) AS total,
                  COALESCE(SUM(CASE WHEN t.state = 2 THEN 1 ELSE 0 END), 0) AS done,
                  COALESCE(SUM(CASE WHEN t.state = 3 AND t.attempts >= :maxAttempts THEN 1 ELSE 0 END), 0) AS failed,
                  COALESCE(SUM(CASE WHEN t.state = 2 THEN t.sizeBytes ELSE 0 END), 0) AS bytes
           FROM offline_collections col
           LEFT JOIN offline_collection_tracks c ON c.collectionUri = col.uri
           LEFT JOIN offline_tracks t ON t.uri = c.trackUri
           GROUP BY col.uri
           ORDER BY col.addedAt DESC"""
    )
    fun observeCollections(maxAttempts: Int): Flow<List<OfflineCollectionProgress>>
}

@Database(
    entities = [
        OfflineTrackEntity::class,
        OfflineCollectionEntity::class,
        OfflineCollectionTrackEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class OfflineDatabase : RoomDatabase() {
    abstract fun dao(): OfflineDao

    companion object {
        /** Kept apart from the library database: a library resync or logout must not drop downloads. */
        fun create(context: Context): OfflineDatabase =
            Room.databaseBuilder(context, OfflineDatabase::class.java, "offline.db").build()
    }
}
