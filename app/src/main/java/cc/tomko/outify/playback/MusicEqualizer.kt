package cc.tomko.outify.playback

import android.content.Context
import android.media.audiofx.Equalizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Outify's own equalizer on [MusicAudioSession]. No effect object exists while it is off. */
object MusicEqualizer {
    data class State(
        /** Center frequency of each device band in millihertz; empty while off. */
        val bands: List<Int> = emptyList(),
        val minLevel: Int = 0,
        val maxLevel: Int = 0,
        val unsupported: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private var effect: Equalizer? = null

    @Synchronized
    fun apply(context: Context, enabled: Boolean, curve: List<EqPoint>) {
        if (!enabled) {
            release()
            _state.value = State()
            return
        }
        try {
            val equalizer = effect ?: create(context)
            val (bands, min, max) = _state.value
            bands.forEachIndexed { band, center ->
                equalizer.setBandLevel(band.toShort(), curve.bandLevel(center, min, max).toShort())
            }
            equalizer.enabled = true
        } catch (e: RuntimeException) {
            // The effect framework refuses in several ways; playback must go on without it.
            Log.w("MusicEqualizer", "Equalizer unavailable", e)
            release()
            _state.value = State(unsupported = true)
        }
    }

    private fun create(context: Context): Equalizer {
        val session = MusicAudioSession.id(context)
        // Session 0 is the global mix and would equalize other apps.
        check(session > 0) { "No audio session" }
        // shortcut: priority 0, so another effect app can take control silently; show a notice if users hit that.
        val equalizer = Equalizer(0, session)
        effect = equalizer
        val (min, max) = equalizer.bandLevelRange
        _state.value = State(
            bands = List(equalizer.numberOfBands.toInt()) { equalizer.getCenterFreq(it.toShort()) },
            minLevel = min.toInt(),
            maxLevel = max.toInt(),
        )
        return equalizer
    }

    private fun release() {
        effect?.release()
        effect = null
    }
}
