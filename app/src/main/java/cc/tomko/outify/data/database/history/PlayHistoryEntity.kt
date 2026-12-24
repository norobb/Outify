package cc.tomko.outify.data.database.history

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One local play (counted after 30 s of listening). Feeds taste ranking, discovery and the yearly recap. */
@Entity(tableName = "play_history", indices = [Index("playedAt"), Index("artistId")])
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val name: String,
    /** Primary artist (tracks) or show (episodes). */
    val artistId: String,
    val artistName: String,
    val imageUrl: String?,
    val durationMs: Long,
    val playedAt: Long,
)

data class PlayCount(val key: String, val name: String, val imageUrl: String?, val plays: Int, val totalMs: Long)

data class PlayRow(val playedAt: Long, val uri: String, val artistId: String)
