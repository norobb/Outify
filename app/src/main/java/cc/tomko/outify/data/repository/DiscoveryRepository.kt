package cc.tomko.outify.data.repository

import android.util.Log
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.home.HomeItem
import cc.tomko.outify.core.home.HomeSection
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.RadioResult
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.metadata.PlaylistMetadataHelper
import cc.tomko.outify.data.metadata.TrackMetadataHelper
import cc.tomko.outify.reccobeats.RecommendationConfig
import cc.tomko.outify.reccobeats.Recommendations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "New for you": tracks the user has neither liked nor played, taken from Spotify's radio mixes
 * of their most played tracks and ReccoBeats recommendations, mixed so no artist dominates.
 */
@Singleton
class DiscoveryRepository @Inject constructor(
    private val spClient: SpClient,
    private val taste: TasteProfile,
    private val likedDao: LikedDao,
    private val tracks: TrackMetadataHelper,
    private val playlists: PlaylistMetadataHelper,
    private val reccobeats: Recommendations,
    private val json: Json,
) {
    private val mutex = Mutex()
    private data class Cached(val account: String, val at: Long, val section: HomeSection)
    private var cached: Cached? = null

    /** Only real shelves are cached, per account: an empty first try (likes not synced yet) retries. */
    suspend fun section(account: String, title: String, force: Boolean = false): HomeSection? = mutex.withLock {
        cached?.takeIf { !force && it.account == account && System.currentTimeMillis() - it.at < TTL }
            ?.let { return it.section }
        val result = runCatching { build(title) }
            .onFailure { if (it is CancellationException) throw it; Log.w(TAG, "discovery failed", it) }
            .getOrNull()
        cached = result?.let { Cached(account, System.currentTimeMillis(), it) }
        result
    }

    private suspend fun build(title: String): HomeSection? = withContext(Dispatchers.IO) {
        val seeds = seedTrackUris()
        if (seeds.isEmpty()) return@withContext null
        val known = taste.playedTrackUris() + likedDao.getLikedIds().map { "spotify:track:$it" }

        val candidates = coroutineScope {
            val radio = seeds.take(3).map { seed -> async { radioTracks(seed) } }
            val recco = async {
                runCatching {
                    reccobeats.fetchRecommendations(40, seeds.take(5).map { it.substringAfterLast(':') }.toTypedArray(), RecommendationConfig())
                        .map { "spotify:track:$it" }
                }.getOrDefault(emptyList())
            }
            // Interleave sources so one radio mix doesn't fill the shelf.
            interleave(radio.awaitAll() + listOf(recco.await()))
        }.distinct().filter { it !in known && it !in seeds }

        val resolved = tracks.getTrackMetadata(candidates.take(80))
        taste.adjacentArtists = resolved.flatMap { t -> t.artists.map { it.id } }.toSet()
        val picked = spreadArtists(resolved, perArtist = 2).take(SHELF_SIZE)
        if (picked.isEmpty()) null
        else HomeSection(SECTION_ID, title, picked.map { it.toHomeItem() })
    }

    /** Most played tracks of the last 60 days; newest likes when there is no history yet. */
    private suspend fun seedTrackUris(): List<String> {
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(60)
        val played = taste.topTracks(since, 5).map { it.key }
        if (played.size >= 3) return played
        return (played + likedDao.getIdsWindow(5, 0).map { "spotify:track:$it" }).distinct()
    }

    private suspend fun radioTracks(seed: String): List<String> = runCatching {
        val raw = spClient.getRadioForTrack(seed) ?: return emptyList()
        val playlistUri = json.decodeFromString<RadioResult>(raw).mediaItems.firstOrNull()?.uri
            ?: return emptyList()
        playlists.getPlaylistMetadata(playlistUri)?.contents.orEmpty().map { it.uri }
    }.getOrDefault(emptyList())

    companion object {
        const val SECTION_ID = "outify-discovery"
        private const val SHELF_SIZE = 5
        private const val TAG = "Discovery"
        private val TTL = TimeUnit.HOURS.toMillis(6)

        fun <T> interleave(lists: List<List<T>>): List<T> = buildList {
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) lists.forEach { l -> l.getOrNull(i)?.let(::add) }
        }

        /** Keeps the order but allows at most [perArtist] tracks per primary artist. */
        fun spreadArtists(tracks: List<Track>, perArtist: Int): List<Track> {
            val seen = HashMap<String, Int>()
            return tracks.filter { t ->
                val key = t.artists.firstOrNull()?.id ?: t.id
                val n = seen.getOrDefault(key, 0)
                seen[key] = n + 1
                n < perArtist
            }
        }
    }
}

private fun Track.toHomeItem() = HomeItem(
    uri = uri,
    kind = "track",
    title = name,
    subtitle = artists.joinToString { it.name },
    imageUrl = album?.getCover(CoverSize.MEDIUM)?.let { ALBUM_COVER_URL + it.uri },
    track = this,
)
