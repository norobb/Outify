package cc.tomko.outify.data.repository

import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.data.dao.PlayHistoryDao
import cc.tomko.outify.data.database.history.PlayHistoryEntity
import cc.tomko.outify.playback.PlaybackStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ln

/**
 * What the user listens to: records plays locally and turns plays + liked songs into
 * per-artist affinity scores used to rank search results and seed discovery.
 */
@Singleton
class TasteProfile @Inject constructor(
    private val dao: PlayHistoryDao,
    private val playback: PlaybackStateHolder,
) {
    /** Artists Spotify's radio mixes put next to the user's favourites; filled by discovery. */
    @Volatile
    var adjacentArtists: Set<String> = emptySet()

    @Volatile
    private var cache: Pair<Long, Map<String, Double>>? = null

    /** Counts a play once a track or episode has been playing for 30 seconds, pauses not included. */
    fun startRecording(scope: CoroutineScope) = scope.launch {
        playback.state.map { it.currentAudio }
            .distinctUntilChanged { a, b -> a?.uri == b?.uri }
            .collectLatest { audio ->
                audio ?: return@collectLatest
                awaitPlayed(playback.state.map { it.isPlaying }, MIN_PLAY_MS)
                // Re-read: remote playback first shows a placeholder (name = uri, no artists)
                // that is filled in later under the same uri.
                val now = playback.state.value.currentAudio
                if (now?.uri != audio.uri || now.name == now.uri) return@collectLatest
                dao.insert(now.toHistory(System.currentTimeMillis()))
                cache = null
            }
    }

    /** artistId → score; log-damped so one binge doesn't drown everything else. */
    suspend fun artistAffinity(): Map<String, Double> {
        cache?.takeIf { System.currentTimeMillis() - it.first < CACHE_MS }?.let { return it.second }
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(180)
        val scores = HashMap<String, Double>()
        dao.topArtists(since, 500).forEach { scores.merge(it.key, ln(1.0 + it.plays) * 2, Double::plus) }
        dao.likedArtistCounts().forEach { scores.merge(it.key, ln(1.0 + it.plays), Double::plus) }
        adjacentArtists.forEach { scores.merge(it, 0.5, Double::plus) }
        cache = System.currentTimeMillis() to scores
        return scores
    }

    suspend fun topArtists(sinceMs: Long, limit: Int) = dao.topArtists(sinceMs, limit)
    suspend fun topTracks(sinceMs: Long, limit: Int) = dao.topItems(sinceMs, limit)
    suspend fun topShows(sinceMs: Long, limit: Int) = dao.topItems(sinceMs, limit, "spotify:episode:%")
    suspend fun latestPlays(limit: Int) = dao.latest(limit)
    suspend fun trackRows(sinceMs: Long) = dao.trackRows(sinceMs)
    suspend fun totalMs(sinceMs: Long) = dao.totalMs(sinceMs)
    suspend fun playCount(sinceMs: Long) = dao.count(sinceMs)
    suspend fun playedTrackUris() = dao.playedTrackUris().toSet()
    suspend fun recentTrackUris(sinceMs: Long) = dao.recentUris(sinceMs).toSet()

    companion object {
        const val MIN_PLAY_MS = 30_000L
        private const val CACHE_MS = 10 * 60_000L
    }
}

/** Returns once [playing] has been true for [ms] in total, counted in whole seconds. */
internal suspend fun awaitPlayed(playing: Flow<Boolean>, ms: Long) {
    var left = ms
    playing.distinctUntilChanged().transformLatest { now ->
        while (now && left > 0) {
            delay(1_000)
            left -= 1_000
        }
        if (left <= 0) emit(Unit)
    }.first()
}

private fun PlayableAudio.toHistory(now: Long): PlayHistoryEntity {
    val artist = artists?.firstOrNull()
    return PlayHistoryEntity(
        uri = uri,
        name = name,
        artistId = artist?.id.orEmpty(),
        artistName = artist?.name ?: showName.orEmpty(),
        imageUrl = getCover(CoverSize.MEDIUM)?.let { ALBUM_COVER_URL + it.uri },
        durationMs = duration,
        playedAt = now,
    )
}
