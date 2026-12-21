package cc.tomko.outify.data.repository

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.playback.PlaybackStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Where the user stopped in an audio drama (Hörspiel) album. */
@Serializable
data class AudioDramaProgress(
    val albumUri: String,
    val albumName: String,
    val artistUri: String? = null,
    val artistName: String = "",
    val coverUrl: String? = null,
    val trackUri: String,
    val trackName: String,
    val trackIndex: Int = -1,
    val trackCount: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0,
) {
    val finished: Boolean
        get() = trackCount > 0 && trackIndex == trackCount - 1 &&
                durationMs > 0 && positionMs >= durationMs - END_SLACK_MS

    /** 0..1 over the whole album, so the bar means "how much of the story". */
    val overallProgress: Float
        get() = if (trackCount <= 0 || trackIndex < 0) 0f
        else ((trackIndex + positionMs.toFloat() / durationMs.coerceAtLeast(1)) / trackCount).coerceIn(0f, 1f)

    companion object {
        const val END_SLACK_MS = 15_000L
    }
}

/**
 * Spotify files audio dramas (Die drei ???, TKKG, …) as plain albums, so they are recognised by
 * how they are named. The user can override the guess per artist, which covers a whole series.
 */
object AudioDramaDetector {
    private val albumPattern = Regex(
        """\b(folge|fall|episode)\s*\d+|^\s*\d{1,3}\s*/|hörspiel|hoerspiel|hörbuch|hoerbuch|audiobook|ungekürzt""",
        RegexOption.IGNORE_CASE,
    )
    private val chapterPattern = Regex("""\b(kapitel|chapter|teil|part)\s*\d+""", RegexOption.IGNORE_CASE)

    fun albumNameMatches(albumName: String) = albumPattern.containsMatchIn(albumName)
    fun trackNameMatches(trackName: String) = chapterPattern.containsMatchIn(trackName)

    /** Album name says so, or at least half of the tracks are numbered chapters. */
    fun looksLike(albumName: String, trackNames: List<String>): Boolean =
        albumNameMatches(albumName) ||
                (trackNames.isNotEmpty() && trackNames.count(::trackNameMatches) * 2 >= trackNames.size)
}

@Singleton
class AudioDramaRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
    private val playback: PlaybackStateHolder,
    private val metadata: dagger.Lazy<Metadata>,
    private val spirc: dagger.Lazy<SpircWrapper>,
) {
    private val scope = CoroutineScope(Dispatchers.IO)

    private val _progress = MutableStateFlow<List<AudioDramaProgress>>(emptyList())
    /** Newest first. */
    val progress: StateFlow<List<AudioDramaProgress>> = _progress.asStateFlow()

    private val _overrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** artistUri → user's choice; beats the name heuristic. */
    val overrides: StateFlow<Map<String, Boolean>> = _overrides.asStateFlow()

    private val albumTrackUris = HashMap<String, List<String>>()
    private val albumTrackNames = HashMap<String, List<String>>()

    @Volatile
    private var resuming = false

    init {
        scope.launch {
            val prefs = dataStore.data.first()
            _progress.value = decode(prefs[PROGRESS]) ?: emptyList()
            _overrides.value = decode(prefs[OVERRIDES]) ?: emptyMap()
        }
    }

    fun isDrama(albumName: String, artistUri: String?, trackNames: List<String>): Boolean =
        artistUri?.let { _overrides.value[it] } ?: AudioDramaDetector.looksLike(albumName, trackNames)

    fun setDrama(artistUri: String, drama: Boolean) {
        _overrides.value += artistUri to drama
        scope.launch { dataStore.edit { it[OVERRIDES] = json.encodeToString(_overrides.value) } }
    }

    fun progressFor(albumUri: String): AudioDramaProgress? = _progress.value.firstOrNull { it.albumUri == albumUri }

    fun forget(albumUri: String) {
        _progress.value = _progress.value.filterNot { it.albumUri == albumUri }
        persistProgress()
    }

    /** Saves the position every few seconds while playing and once more on pause. */
    fun startTracking(scope: CoroutineScope) = scope.launch {
        var last: Pair<Boolean, String?>? = null
        playback.state.map { it.isPlaying to it.currentAudio?.uri }
            .distinctUntilChanged()
            .collectLatest { now ->
                val prev = last
                last = now
                // Only on a pause of the same track: right after a track change the position may still be the old one.
                if (prev != null && prev.first && !now.first && prev.second == now.second) record()
                while (now.first) {
                    delay(SAVE_EVERY_MS)
                    record()
                }
            }
    }

    /** Loads the album at the saved chapter and seeks to the saved position. */
    suspend fun resume(p: AudioDramaProgress) {
        resuming = true
        try {
            val wrapper = spirc.get()
            if (playback.state.value.shuffleEnabled) wrapper.shuffle(false)
            val target = p.positionMs.takeIf { it > 0 && !p.finished }
            if (playback.state.value.currentAudio?.uri == p.trackUri) {
                // Chapter still loaded: a reload would restart it at 0, so only seek and play.
                target?.let { wrapper.seekTo(it) }
                if (!playback.state.value.isPlaying) wrapper.playerPlay()
            } else {
                wrapper.load(OutifyUri.fromUriString(p.albumUri), OutifyUri.fromUriString(p.trackUri))
                withTimeoutOrNull(10_000) {
                    playback.state.first { it.currentAudio?.uri == p.trackUri && it.isPlaying }
                } ?: return // never arrived: keep the saved position untouched
                target?.let { wrapper.seekTo(it) }
            }
            // Seeks right after a load can be dropped; retry once, and only then allow saving again.
            if (target != null && !landedNear(target)) {
                wrapper.seekTo(target)
                landedNear(target)
            }
        } finally {
            resuming = false
        }
    }

    private suspend fun landedNear(targetMs: Long): Boolean = withTimeoutOrNull(3_000) {
        while (kotlin.math.abs(playback.estimatePosition().inWholeMilliseconds - targetMs) > 5_000) delay(250)
        true
    } ?: false

    private suspend fun record() {
        if (resuming) return
        try {
            val state = playback.state.value
            val audio = state.currentAudio ?: return
            val track = audio.sourceTrack ?: return
            val album = track.album ?: return
            if (audio.name == audio.uri) return // remote placeholder, filled in later
            val position = playback.estimatePosition().inWholeMilliseconds
            val duration = track.duration.takeIf { it > 0 } ?: state.position.duration.inWholeMilliseconds
            if (position <= 0 || (duration > 0 && position > duration)) return

            val artist = album.artists.firstOrNull() ?: track.artists.firstOrNull()
            val override = artist?.uri?.let { _overrides.value[it] }
            val drama = override ?: when {
                AudioDramaDetector.albumNameMatches(album.name) -> true
                !AudioDramaDetector.trackNameMatches(track.name) -> false
                else -> AudioDramaDetector.looksLike(album.name, trackNames(album.uri))
            }
            if (!drama) return

            val uris = trackUris(album.uri)
            val entry = AudioDramaProgress(
                albumUri = album.uri,
                albumName = album.name,
                artistUri = artist?.uri,
                artistName = artist?.name.orEmpty(),
                coverUrl = (album.getCover(CoverSize.LARGE) ?: album.covers.firstOrNull())
                    ?.let { ALBUM_COVER_URL + it.uri }
                    ?: progressFor(album.uri)?.coverUrl,
                trackUri = track.uri,
                trackName = track.name,
                trackIndex = uris.indexOf(track.uri),
                trackCount = uris.size,
                positionMs = position,
                durationMs = duration,
                updatedAt = System.currentTimeMillis(),
            )
            _progress.value = (listOf(entry) + _progress.value.filterNot { it.albumUri == album.uri }).take(MAX_ENTRIES)
            persistProgress()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("AudioDrama", "Could not save audio drama position", error)
        }
    }

    // Offline the lookups fail; the position is still saved, just without chapter numbers.
    private suspend fun trackUris(albumUri: String): List<String> =
        albumTrackUris[albumUri] ?: lookup { metadata.get().getAlbumMetadata(albumUri)?.tracks }
            .also { if (it.isNotEmpty()) albumTrackUris[albumUri] = it }

    private suspend fun trackNames(albumUri: String): List<String> =
        albumTrackNames[albumUri] ?: trackUris(albumUri)
            .let { uris -> if (uris.isEmpty()) emptyList() else lookup { metadata.get().getTrackMetadata(uris).map { it.name } } }
            .also { if (it.isNotEmpty()) albumTrackNames[albumUri] = it }

    private inline fun lookup(block: () -> List<String>?): List<String> = try {
        block() ?: emptyList()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Log.w("AudioDrama", "Album lookup failed", error)
        emptyList()
    }

    private fun persistProgress() {
        // Reads the list inside edit, so a late write never stores an older snapshot.
        scope.launch { dataStore.edit { it[PROGRESS] = json.encodeToString(_progress.value) } }
    }

    private inline fun <reified T> decode(raw: String?): T? =
        raw?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() }

    companion object {
        private val PROGRESS = stringPreferencesKey("audio_drama_progress")
        private val OVERRIDES = stringPreferencesKey("audio_drama_overrides")
        private const val SAVE_EVERY_MS = 10_000L
        private const val MAX_ENTRIES = 30
    }
}
