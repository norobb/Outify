package cc.tomko.outify.playback.video

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import cc.tomko.outify.core.SpClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private const val SEGMENT_HOST = "https://video-cf.spotifycdn.com/"

/**
 * The one video player of the app. A singleton, so a rotation or a second composition
 * can never start a second player (and with it a second audio stream).
 */
@OptIn(UnstableApi::class)
@Singleton
class VideoPlayerHolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val spClient: SpClient,
) {
    private val _player = MutableStateFlow<ExoPlayer?>(null)
    /** Non-null while the video is shown. */
    val player: StateFlow<ExoPlayer?> = _player

    private var checked: Pair<String, String?>? = null // episode uri to its mpd, null mpd = no video

    /** Whether [episodeUri] has a video. The answer is kept for the current episode. */
    suspend fun hasVideo(episodeUri: String): Boolean = mpd(episodeUri) != null

    private suspend fun mpd(episodeUri: String): String? {
        checked?.takeIf { it.first == episodeUri }?.let { return it.second }
        val mpd = withContext(Dispatchers.IO) {
            runCatching { spClient.getEpisodeVideoManifest(episodeUri)?.let(VideoDash::toMpd) }
                .onFailure { android.util.Log.w("VideoPlayer", "video check failed for $episodeUri", it) }.getOrNull()
        }
        android.util.Log.i("VideoPlayer", "$episodeUri has video: ${mpd != null}")
        checked = episodeUri to mpd
        return mpd
    }

    /** Starts the video of [episodeUri] at [startMs]. Main thread. */
    suspend fun start(episodeUri: String, startMs: Long): Boolean {
        stop()
        val mpd = mpd(episodeUri) ?: return false
        val manifest = DashManifestParser().parse(Uri.parse(SEGMENT_HOST), mpd.byteInputStream())
        val source = DashMediaSource.Factory(DefaultHttpDataSource.Factory())
            .createMediaSource(manifest, MediaItem.fromUri(SEGMENT_HOST))
        _player.value = ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
            setMediaSource(source)
            seekTo(startMs)
            prepare()
            playWhenReady = true
        }
        return true
    }

    /** Stops and releases the video. Returns where it was, or null if none ran. Main thread. */
    fun stop(): Long? {
        val player = _player.value ?: return null
        _player.value = null
        val position = player.currentPosition
        player.release()
        return position
    }
}
