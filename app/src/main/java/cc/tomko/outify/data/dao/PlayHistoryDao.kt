package cc.tomko.outify.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import cc.tomko.outify.data.database.history.PlayCount
import cc.tomko.outify.data.database.history.PlayHistoryEntity
import cc.tomko.outify.data.database.history.PlayRow

@Dao
interface PlayHistoryDao {
    @Insert
    suspend fun insert(play: PlayHistoryEntity)

    @Query(
        """SELECT artistId AS `key`, artistName AS name, MAX(imageUrl) AS imageUrl,
           COUNT(*) AS plays, SUM(durationMs) AS totalMs
           FROM play_history WHERE playedAt >= :since AND artistId != '' AND uri LIKE 'spotify:track:%'
           GROUP BY artistId ORDER BY plays DESC LIMIT :limit"""
    )
    suspend fun topArtists(since: Long, limit: Int): List<PlayCount>

    @Query(
        """SELECT uri AS `key`, name, MAX(imageUrl) AS imageUrl, COUNT(*) AS plays, SUM(durationMs) AS totalMs
           FROM play_history WHERE playedAt >= :since AND uri LIKE :prefix
           GROUP BY uri ORDER BY plays DESC LIMIT :limit"""
    )
    suspend fun topItems(since: Long, limit: Int, prefix: String = "spotify:track:%"): List<PlayCount>

    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM play_history WHERE playedAt >= :since")
    suspend fun totalMs(since: Long): Long

    @Query("SELECT COUNT(*) FROM play_history WHERE playedAt >= :since")
    suspend fun count(since: Long): Int

    @Query("SELECT * FROM play_history ORDER BY playedAt DESC LIMIT :limit")
    suspend fun latest(limit: Int): List<PlayHistoryEntity>

    @Query("SELECT playedAt, uri, artistId FROM play_history WHERE playedAt >= :since AND uri LIKE 'spotify:track:%'")
    suspend fun trackRows(since: Long): List<PlayRow>

    @Query("SELECT DISTINCT uri FROM play_history WHERE uri LIKE 'spotify:track:%'")
    suspend fun playedTrackUris(): List<String>

    @Query(
        """SELECT uri FROM play_history WHERE uri LIKE 'spotify:track:%'
           GROUP BY uri ORDER BY MAX(playedAt) DESC LIMIT :limit"""
    )
    suspend fun lastPlayedTrackUris(limit: Int): List<String>

    /** Liked songs per artist, the second taste signal next to plays. */
    @Query(
        """SELECT ta.artistId AS `key`, '' AS name, NULL AS imageUrl, COUNT(*) AS plays, 0 AS totalMs
           FROM liked_songs l JOIN track_artists ta ON ta.trackId = l.trackId
           GROUP BY ta.artistId"""
    )
    suspend fun likedArtistCounts(): List<PlayCount>

    @Query("SELECT DISTINCT uri FROM play_history WHERE playedAt >= :since")
    suspend fun recentUris(since: Long): List<String>

    @Query("DELETE FROM play_history WHERE playedAt < :before")
    suspend fun prune(before: Long)
}
