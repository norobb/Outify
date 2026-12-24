package cc.tomko.outify.core.spirc

import android.content.Context
import android.media.AudioManager
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.soloist.SoloistManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VolumeController @Inject constructor(
    private val spirc: SpircWrapper,
    private val playbackStateHolder: PlaybackStateHolder,
    @ApplicationContext context: Context,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var syncJob: Job? = null

    companion object {
        const val SPOTIFY_MAX_VOLUME = 65535
    }

    fun start() {
        val initial = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val spotifyVolume = (initial.toDouble() / max * SPOTIFY_MAX_VOLUME).toInt()
        playbackStateHolder.setVolume(spotifyVolume)
    }

    fun onRemoteVolumeChanged(spotifyVolume: Int) {
        if (!playbackStateHolder.localPlaybackAllowed) return
        playbackStateHolder.setVolume(spotifyVolume)

        if (!playbackStateHolder.state.value.isPlaying) return

        val androidVolume = mapSpotifyToAndroid(spotifyVolume)
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) != androidVolume) {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                androidVolume,
                0,
            )
        }
    }

    /** A volume key while another device plays steps that device. false: not ours. */
    fun onVolumeKey(up: Boolean): Boolean = spirc.stepRemoteVolume(up)

    fun onAndroidVolumeChanged() {
        // Soloist plays on the media stream itself: the key already changed what is heard,
        // SoloistManager only tells Spotify (locally, no round trip through Connect).
        if (SoloistManager.isSoloistDevice(playbackStateHolder.state.value.remoteTarget?.deviceId)) {
            SoloistManager.onSystemVolumeChanged()
            return
        }
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val spotifyVolume =
            (current.toDouble() / max * SPOTIFY_MAX_VOLUME).toInt().coerceIn(0, SPOTIFY_MAX_VOLUME)

        // Another device has playback: never send it the phone's level (see onVolumeKey).
        if (!playbackStateHolder.localPlaybackAllowed) return
        playbackStateHolder.setVolume(spotifyVolume)

        if (!playbackStateHolder.state.value.isPlaying) return

        syncJob?.cancel()
        syncJob = scope.launch {
            delay(50)
            if (playbackStateHolder.localPlaybackAllowed) spirc.setVolume(spotifyVolume)
        }
    }

    private fun mapSpotifyToAndroid(spotifyVolume: Int): Int {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return (spotifyVolume.toDouble() / SPOTIFY_MAX_VOLUME * max).toInt().coerceIn(0, max)
    }
}
