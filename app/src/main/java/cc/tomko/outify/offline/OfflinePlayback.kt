package cc.tomko.outify.offline

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import cc.tomko.outify.core.spirc.QueueTrackDto
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.playback.MusicAudioSession
import cc.tomko.outify.playback.model.RepeatMode
import cc.tomko.outify.services.PlaybackService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays downloaded tracks with the app's own player, without Spotify: when the
 * phone is offline, or always when the user prefers downloads.
 *
 * While it plays, [PlaybackStateHolder] is owned by it ([cc.tomko.outify.playback.model.PlaybackOwner.OFFLINE]),
 * so the mini player, full player, notification and widget show it as usual;
 * [cc.tomko.outify.core.spirc.SpircWrapper] routes their commands here.
 */
@Singleton
class OfflinePlayback @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stateHolder: PlaybackStateHolder,
    private val offline: OfflineManager,
    settings: cc.tomko.outify.data.repository.SettingsRepository,
    private val taste: cc.tomko.outify.data.repository.TasteProfile,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var smartShuffle = true

    /** Tracks heard in the last three days, refreshed on every play() for [smartOrder]. */
    @Volatile
    private var recent: Set<String> = emptySet()

    init {
        scope.launch { settings.smartShuffle.collect { smartShuffle = it } }
    }

    /**
     * ExoPlayer order that plays [startIndex] first and spreads each artist's tracks evenly
     * over the rest (see [SmartShuffle]); null keeps ExoPlayer's plain random order.
     */
    private fun smartOrder(list: List<OfflineItem>, startIndex: Int): androidx.media3.exoplayer.source.ShuffleOrder? {
        if (!smartShuffle || list.size < 3) return null
        val rest = cc.tomko.outify.playback.SmartShuffle.order(
            list.withIndex().filter { it.index != startIndex }.map {
                cc.tomko.outify.playback.SmartShuffle.Item(
                    it.index.toString(), it.value.audio.artists?.firstOrNull()?.id ?: it.value.uri
                )
            },
            recent.mapNotNull { uri -> list.indexOfFirst { it.uri == uri }.takeIf { it >= 0 }?.toString() }.toSet(),
            kotlin.random.Random.Default,
        ).map { it.toInt() }
        return androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
            (listOf(startIndex) + rest).toIntArray(), kotlin.random.Random.nextLong()
        )
    }
    private var player: ExoPlayer? = null
    private var items: Map<String, OfflineItem> = emptyMap()
    private var ticker: Job? = null

    /** No working connection at all. */
    val isOfflineNetwork: Boolean get() = offline.isOffline

    /** Offline playback owns the player state right now. */
    val isActive: Boolean get() = stateHolder.offlineActive && player != null

    /**
     * Whether a play request for [contextUri] / [trackUri] should be served from
     * downloads: offline (or downloads preferred) and something of it is there.
     */
    fun shouldHandle(contextUri: String?, trackUri: String?, spotifyUsable: Boolean): Boolean {
        val (context, track) = normalize(contextUri, trackUri)
        // With a song picked, that song must be here; else any of the collection.
        val haveIt = if (track != null) offline.isDownloaded(track)
        else context != null && OfflineManager.canonical(context) in offline.playableCollections.value
        return when {
            // Without a connection, answer every request here (and say when it is not downloaded).
            offline.isOffline -> true
            !spotifyUsable || offline.settings.value.preferOffline -> haveIt
            else -> false
        }
    }

    /** A track passed as the context (search, track page) is the track itself. */
    private fun normalize(contextUri: String?, trackUri: String?): Pair<String?, String?> =
        if (contextUri?.startsWith("spotify:track:") == true) null to (trackUri ?: contextUri)
        else contextUri to trackUri

    /**
     * Plays the downloaded tracks of [contextUri] (playlist, album, `outify:liked`)
     * from [trackUri], or just [trackUri]. Returns false when nothing of it is downloaded.
     */
    suspend fun play(context: String?, track: String?, shuffle: Boolean = false): Boolean {
        val (contextUri, trackUri) = normalize(context, track)
        var list = contextUri?.let { offline.playable(it) }.orEmpty()
        if (trackUri != null && list.none { it.uri == trackUri }) {
            list = offline.playableTrack(trackUri)?.let { listOf(it) } ?: list
        }
        return start(list, trackUri, shuffle)
    }

    /** Plays those of [uris] that are downloaded, in this order. Returns false when none is. */
    suspend fun playTracks(uris: List<String>): Boolean =
        start(uris.mapNotNull { offline.playableTrack(it) }, null, shuffle = false)

    fun isDownloaded(trackUri: String): Boolean = offline.isDownloaded(trackUri)

    private suspend fun start(list: List<OfflineItem>, trackUri: String?, shuffle: Boolean): Boolean {
        if (list.isEmpty()) return false
        recent = runCatching {
            taste.recentTrackUris(System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(3))
        }.getOrDefault(emptySet())
        withContext(Dispatchers.Main.immediate) {
            val exo = ensurePlayer()
            items = list.associateBy { it.uri }
            val start = list.indexOfFirst { it.uri == trackUri }.takeIf { it >= 0 }
                ?: if (shuffle) list.indices.random() else 0
            exo.shuffleModeEnabled = shuffle
            exo.setMediaItems(
                list.map { MediaItem.Builder().setMediaId(it.uri).setUri(Uri.fromFile(it.file)).build() },
                start, 0L
            )
            if (shuffle) smartOrder(list, start)?.let(exo::setShuffleOrder)
            exo.prepare()
            exo.playWhenReady = true
            stateHolder.playbackIntent.playByUser()
            stateHolder.restorePlayer()
            publish()
            startService()
        }
        return true
    }

    init {
        // Spotify took over (a transfer to this phone, Soloist started from elsewhere): hand back.
        stateHolder.onOfflineDisplaced = { scope.launch { release() } }
    }

    @OptIn(UnstableApi::class)
    private fun ensurePlayer(): ExoPlayer = player ?: ExoPlayer.Builder(context)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()
        .also { exo ->
            exo.audioSessionId = MusicAudioSession.id(context)
            exo.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    publish()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    // The end of the downloads: online, Spotify gets the player back.
                    if (playbackState == Player.STATE_ENDED && !offline.isOffline) stop()
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w(TAG, "offline playback error: $error")
                    // A broken file: on to the next one.
                    if (exo.hasNextMediaItem()) {
                        exo.seekToNextMediaItem()
                        exo.prepare()
                    }
                }
            })
            player = exo
        }

    private fun publish() {
        val exo = player ?: return
        val uri = exo.currentMediaItem?.mediaId
        val audio = uri?.let { items[it]?.audio }
        val duration = exo.duration.takeIf { it != C.TIME_UNSET } ?: audio?.duration ?: 0L
        stateHolder.applyOffline(
            audio = audio,
            playing = exo.isPlaying || (exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING),
            buffering = exo.playbackState == Player.STATE_BUFFERING,
            positionMs = exo.currentPosition.coerceAtLeast(0),
            durationMs = duration,
            shuffle = exo.shuffleModeEnabled,
            repeat = when (exo.repeatMode) {
                Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                else -> RepeatMode.NONE
            },
            speed = exo.playbackParameters.speed,
        )
        if (exo.isPlaying) startTicker() else ticker?.cancel()
    }

    /** Keeps the position in step (the state holder extrapolates between). */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(5_000)
                publish()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun startService() {
        runCatching { context.startService(Intent(context, PlaybackService::class.java)) }
            .onFailure { Log.d(TAG, "cannot start the playback service: $it") }
    }

    // Controls, on the main thread.

    fun resume(): Boolean = onPlayer {
        if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition(0)
        if (it.playbackState == Player.STATE_IDLE) it.prepare()
        it.play()
        stateHolder.playbackIntent.playByUser()
    }

    fun pause(): Boolean = onPlayer {
        it.pause()
        stateHolder.playbackIntent.pauseByUser()
    }

    fun toggle(): Boolean = onPlayer { if (it.isPlaying) pause() else resume() }

    fun next(): Boolean = onPlayer { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }

    fun previous(): Boolean = onPlayer { it.seekToPrevious() }

    fun seekTo(positionMs: Long): Boolean = onPlayer { it.seekTo(positionMs) }

    fun setShuffle(enabled: Boolean): Boolean = onPlayer { exo ->
        if (enabled) {
            // From the player: queue edits add songs twice or remove them, and the order must fit exactly.
            val list = (0 until exo.mediaItemCount).map { items.getValue(exo.getMediaItemAt(it).mediaId) }
            exo.setShuffleOrder(
                smartOrder(list, exo.currentMediaItemIndex)
                    // Not the straight order a queue edit has left behind.
                    ?: androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(list.size)
            )
        }
        exo.shuffleModeEnabled = enabled
    }

    fun setRepeat(mode: RepeatMode): Boolean = onPlayer {
        it.repeatMode = when (mode) {
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.NONE -> Player.REPEAT_MODE_OFF
        }
    }

    fun setSpeed(speed: Float): Boolean = onPlayer { it.setPlaybackSpeed(speed.coerceIn(0.25f, 4f)) }

    /** Queues a downloaded track right after the current one. */
    suspend fun playNext(trackUri: String): Boolean {
        val item = offline.playableTrack(trackUri) ?: return false
        return withContext(Dispatchers.Main.immediate) {
            val exo = player ?: return@withContext false
            items = items + (item.uri to item)
            if (exo.shuffleModeEnabled) {
                // ExoPlayer would put it at a random place of the shuffle order.
                setUpcoming(listOf(item.uri) + around(exo, next = true).take(UPCOMING_LIMIT).map { it.mediaId })
                return@withContext true
            }
            exo.addMediaItem(
                (exo.currentMediaItemIndex + 1).coerceAtMost(exo.mediaItemCount),
                MediaItem.Builder().setMediaId(item.uri).setUri(Uri.fromFile(item.file)).build()
            )
            true
        }
    }

    /** What plays next, in playing order (shuffle included). */
    suspend fun upcoming(): List<QueueTrackDto> = withContext(Dispatchers.Main.immediate) {
        val exo = player ?: return@withContext emptyList()
        around(exo, next = true).take(UPCOMING_LIMIT).map { QueueTrackDto(it.mediaId, false) }
    }

    /** The items after or before the current one, in playing order. */
    private fun around(exo: ExoPlayer, next: Boolean): List<MediaItem> {
        val timeline = exo.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val shuffled = exo.shuffleModeEnabled
        return generateSequence(exo.currentMediaItemIndex) { index ->
            val step = if (next) timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffled)
            else timeline.getPreviousWindowIndex(index, Player.REPEAT_MODE_OFF, shuffled)
            step.takeIf { it != C.INDEX_UNSET }
        }.drop(1).map(exo::getMediaItemAt).toList().let { if (next) it else it.reversed() }
    }

    /** Replaces what [upcoming] showed; the tracks beyond its limit stay behind [uris]. */
    fun setUpcoming(uris: List<String>): Boolean = onPlayer { exo ->
        val before = around(exo, next = false)
        val after = uris.mapNotNull { uri ->
            items[uri]?.let { MediaItem.Builder().setMediaId(it.uri).setUri(Uri.fromFile(it.file)).build() }
        } + around(exo, next = true).drop(UPCOMING_LIMIT)
        val current = exo.currentMediaItemIndex
        exo.removeMediaItems(current + 1, exo.mediaItemCount)
        exo.removeMediaItems(0, current)
        exo.addMediaItems(0, before)
        exo.addMediaItems(after)
        // The list is in playing order now, so shuffle has to walk it straight.
        exo.setShuffleOrder(
            androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
                IntArray(before.size + 1 + after.size) { it }, kotlin.random.Random.nextLong()
            )
        )
    }

    /** Hands the player back to Spotify (online playback starts) or stops. Any thread. */
    fun stop() {
        if (player == null) return
        // The state at once (callers go on with Spotify), the player on its own thread.
        stateHolder.endOffline()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) release()
        else scope.launch { release() }
    }

    private fun release() {
        val exo = player ?: return
        ticker?.cancel()
        player = null
        items = emptyMap()
        exo.release()
        stateHolder.endOffline()
    }

    /** ExoPlayer is driven from the main thread; commands from elsewhere are posted there. */
    private fun onPlayer(action: (ExoPlayer) -> Unit): Boolean {
        val exo = player ?: return false
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) action(exo)
        else scope.launch { if (player === exo) action(exo) }
        return true
    }

    companion object {
        private const val TAG = "OfflinePlayback"
        private const val UPCOMING_LIMIT = 50
    }
}
