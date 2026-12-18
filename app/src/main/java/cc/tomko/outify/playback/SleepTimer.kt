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
    /** Wall-clock time the timer fires, or null when no timer is set. */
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

    @Synchronized
    fun cancel() {
        job?.cancel()
        _endsAtMs.value = null
    }
}
