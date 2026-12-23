package cc.tomko.outify.data.repository

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The last song a followed user finished, from Spotify's buddylist. */
data class FriendActivity(
    val userUri: String,
    val userName: String,
    val userImageUrl: String?,
    val trackUri: String,
    val trackName: String,
    val artistName: String,
    val timestampMs: Long,
)

@Serializable
private data class Buddylist(val friends: List<Friend> = emptyList())

@Serializable
private data class Friend(val timestamp: Long = 0, val user: Item? = null, val track: Item? = null)

@Serializable
private data class Item(
    val uri: String = "",
    val name: String = "",
    val imageUrl: String? = null,
    val artist: Named? = null,
)

@Serializable
private data class Named(val name: String = "")

private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

/** Newest first; entries without a user or a song are left out. Throws on unreadable JSON. */
fun parseFriendActivity(body: String): List<FriendActivity> =
    json.decodeFromString<Buddylist>(body).friends.mapNotNull { friend ->
        val user = friend.user?.takeIf { it.uri.isNotEmpty() } ?: return@mapNotNull null
        val track = friend.track?.takeIf { it.uri.isNotEmpty() } ?: return@mapNotNull null
        FriendActivity(
            userUri = user.uri,
            userName = user.name,
            userImageUrl = user.imageUrl,
            trackUri = track.uri,
            trackName = track.name,
            artistName = track.artist?.name.orEmpty(),
            timestampMs = friend.timestamp,
        )
    }.sortedByDescending { it.timestampMs }.distinctBy { it.userUri }
