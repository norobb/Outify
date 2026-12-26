package cc.tomko.outify.playback

import cc.tomko.outify.core.spirc.SpircWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Pauses playback once after a set time. Not persisted: a process restart cancels it. */
@Singleton
class SleepTimer @Inject constructor(
    private val spirc: SpircWrapper,
    private val playbackStateHolder: PlaybackStateHolder,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _endsAtMs = MutableStateFlow<Long?>(null)
    /** Wall-clock time the timer fires, [END_OF_SONG], or null when no timer is set. */
    val endsAtMs: StateFlow<Long?> = _endsAtMs.asStateFlow()

    @Synchronized
    fun start(minutes: Int) {
        job?.cancel()
        val endsAt = System.currentTimeMillis() + minutes * 60_000L
        _endsAtMs.value = endsAt
        job = scope.launch {
            delay(endsAt - System.currentTimeMillis())
            _endsAtMs.value = null
            if (playbackStateHolder.state.value.isPlaying) spirc.playerPause()
        }
    }

    /** Pauses when the current song or episode is over; a skip to another one moves the end there. */
    @Synchronized
    fun startEndOfSong() {
        job?.cancel()
        _endsAtMs.value = END_OF_SONG
        job = scope.launch {
            var uri: String? = null
            var leftMs = Long.MAX_VALUE
            while (true) {
                val state = playbackStateHolder.state.value
                // Nothing for a moment while Connect reconnects: go on afterwards.
                val audio = state.currentAudio
                if (audio != null) {
                    val nowLeft = if (audio.duration > 0) {
                        audio.duration - playbackStateHolder.estimatePosition().inWholeMilliseconds
                    } else Long.MAX_VALUE
                    if (songIsOver(uri, leftMs, audio.uri, nowLeft)) break
                    uri = audio.uri
                    leftMs = nowLeft
                }
                delay(TICK_MS)
            }
            _endsAtMs.value = null
            if (playbackStateHolder.state.value.isPlaying) spirc.playerPause()
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        _endsAtMs.value = null
    }

    companion object {
        const val END_OF_SONG = 0L
        private const val TICK_MS = 250L
    }
}

/**
 * Just before the end, so that the next song is not heard; or it has already moved on by itself
 * (a crossfade starts early). [leftMs] is what was left of [uri] at the last look.
 */
internal fun songIsOver(uri: String?, leftMs: Long, nowUri: String, nowLeftMs: Long): Boolean =
    if (uri == null || uri == nowUri) nowLeftMs <= 500 else leftMs <= 15_000
