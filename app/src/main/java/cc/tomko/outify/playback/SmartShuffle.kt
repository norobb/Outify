package cc.tomko.outify.playback

import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.metadata.AlbumMetadataHelper
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.data.metadata.PlaylistMetadataHelper
import cc.tomko.outify.data.metadata.TrackMetadataHelper
import cc.tomko.outify.data.repository.TasteProfile
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Shuffle that feels random to people: songs by the same artist are spread evenly over the
 * whole order (Spotify's 2014 approach after Martin Fiedler), and tracks heard in the last
 * days drift towards the end ("fewer repeats", Spotify 2025).
 */
@Singleton
class SmartShuffle @Inject constructor(
    private val tracks: TrackMetadataHelper,
    private val playlists: PlaylistMetadataHelper,
    private val albums: AlbumMetadataHelper,
    private val metadata: Metadata,
    private val likedDao: LikedDao,
    private val taste: TasteProfile,
) {
    /** Full play order for [contextUri] starting with [firstTrack], or null if unsupported. */
    suspend fun orderFor(contextUri: String, firstTrack: String): List<String>? {
        val uris = contextTracks(contextUri)?.filter { it.startsWith("spotify:track:") }?.distinct()
            ?: return null
        if (uris.size < 3) return null
        // shortcut: artist info only for the first 1500 tracks; larger libraries shuffle the rest plainly.
        val known = tracks.getTrackMetadata(uris.take(MAX_RESOLVED)).associate { t ->
            t.uri to (t.artists.firstOrNull()?.id ?: t.uri)
        }
        val items = uris.map { Item(it, known[it] ?: it) }
        val recent = taste.recentTrackUris(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(3))
        val rest = order(items.filter { it.uri != firstTrack }, recent, Random.Default)
        return listOf(firstTrack) + rest
    }

    private suspend fun contextTracks(uri: String): List<String>? = when {
        uri == "outify:liked" -> likedDao.getLikedIds().map { "spotify:track:$it" }
        uri.contains(":playlist:") -> playlists.getPlaylistMetadata(uri)?.contents?.map { it.uri }
        uri.startsWith("spotify:album:") -> albums.getAlbumMetadata(uri)?.tracks
        uri.startsWith("spotify:artist:") -> metadata.getArtistMetadata(uri)?.tracks
        else -> null
    }

    data class Item(val uri: String, val artist: String)

    companion object {
        private const val MAX_RESOLVED = 1500

        /**
         * Each artist's tracks get evenly spaced positions in [0, 1) with a random start and
         * a little jitter; recently heard tracks are pushed back by a fixed offset.
         */
        fun order(items: List<Item>, recent: Set<String>, random: Random): List<String> =
            items.groupBy { it.artist }.values.flatMap { group ->
                val shuffled = group.shuffled(random)
                val gap = 1.0 / shuffled.size
                val start = random.nextDouble() * gap
                shuffled.mapIndexed { i, item ->
                    val jitter = (random.nextDouble() - 0.5) * gap * 0.2
                    val pos = start + i * gap + jitter + if (item.uri in recent) RECENT_PENALTY else 0.0
                    item.uri to pos
                }
            }.sortedBy { it.second }.map { it.first }

        private const val RECENT_PENALTY = 0.35
    }
}
