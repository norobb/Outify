package cc.tomko.outify.ui.viewmodel

import android.app.Application
import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Queue
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.R
import cc.tomko.outify.core.EpisodeDetails
import cc.tomko.outify.core.RadioResult
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.toPlayableAudio
import cc.tomko.outify.core.model.toSpotifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.repository.InterfaceSettings
import cc.tomko.outify.data.repository.LikedRepository
import cc.tomko.outify.data.repository.SettingsRepository
import cc.tomko.outify.data.setting.EpisodeSwipeActionHandler
import cc.tomko.outify.data.setting.GestureSetting
import cc.tomko.outify.data.setting.SwipeActionHandler
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.ui.GlobalPopupController
import cc.tomko.outify.ui.PopupSpec
import cc.tomko.outify.ui.notifications.InAppNotificationController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
    application: Application,
    private val playbackStateHolder: PlaybackStateHolder,
    private val spirc: SpircWrapper,
    private val settingsRepository: SettingsRepository,
    private val spClient: SpClient,
    private val likedRepository: LikedRepository,
    private val json: Json,
    private val metadata: cc.tomko.outify.data.metadata.Metadata,
) : AndroidViewModel(application) {
    /** A link can start the app; its page would load before there is a connection. */
    suspend fun awaitConnection() { spirc.awaitUsable(10_000) }

    val swipeSettings: Flow<List<GestureSetting>> =
        settingsRepository.interfaceSettings.map { it.gestureSettings }

    val interfaceSettings: Flow<InterfaceSettings> =
        settingsRepository.interfaceSettings

    val episodeSwipeActionHandler = object : EpisodeSwipeActionHandler {
        override fun addToQueue(uri: String) {
            this@MainViewModel.addToQueue(uri)
        }

        override fun playNext(uri: String) {
            this@MainViewModel.playNext(uri)
        }

        override fun favorite(episodeUri: String) {
            this@MainViewModel.favorite(episodeUri)
        }
    }

    val swipeActionHandler = object : SwipeActionHandler {
        override fun addToQueue(uri: String) {
            this@MainViewModel.addToQueue(uri)
        }

        override fun playNext(uri: String) {
            this@MainViewModel.playNext(uri)
        }

        override fun startRadio(track: Track) {
            this@MainViewModel.startRadio(track)
        }

        override fun favorite(trackUri: String) {
            this@MainViewModel.favorite(trackUri)
        }

        override fun addToPlaylist(track: Track) {
            this@MainViewModel.addToPlaylist(track)
        }

        override fun trackInfo(track: Track) {
            openTrackInfo(track)
        }
    }

    val currentAudio: StateFlow<PlayableAudio?> = combine(
        playbackStateHolder.state.map { it.currentAudio },
        playbackStateHolder.playerDismissed,
    ) { audio, dismissed -> audio?.takeIf { !dismissed } }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    fun addToQueue(uri: String) = changeQueue(uri, R.string.toast_added_to_queue) { spirc.addToQueue(it) }

    fun playNext(uri: String) = changeQueue(uri, R.string.toast_inserted_to_queue) { spirc.playNext(it) }

    private fun changeQueue(uri: String, success: Int, change: suspend (List<String>) -> Boolean) {
        viewModelScope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { change(playableIn(uri)) }.getOrDefault(false) }
            val message = getApplication<Application>().getString(if (done) success else R.string.toast_queue_failed)
            InAppNotificationController.show(
                message,
                { Icon(Icons.Default.Queue, contentDescription = message) },
                if (done) 1000L else 2000L
            )
        }
    }

    /** The queue takes single songs: a playlist or artist is unfolded into its own. */
    private suspend fun playableIn(uri: String): List<String> = when {
        ":playlist:" in uri -> metadata.getPlaylistMetadata(uri, true)?.contents.orEmpty().map { it.uri }
        ":artist:" in uri -> metadata.getArtistMetadata(uri)?.tracks.orEmpty()
        ":album:" in uri -> metadata.getAlbumMetadata(uri)?.tracks.orEmpty()
        else -> listOf(uri)
        // shortcut: the first 100, what the queue shows; page them in if someone queues longer lists.
    }.filter { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }.take(100)

    fun startRadio(track: Track) {
        viewModelScope.launch(Dispatchers.IO) {
            spirc.startRadio(track.toSpotifyUri(), false)
        }
        playbackStateHolder.setAudio(track.toPlayableAudio())
        val message = getApplication<Application>().getString(R.string.toast_radio_started)
        InAppNotificationController.show(
            message,
            { Icon(Icons.Default.Radio, contentDescription = message) },
            1000L
        )
    }

    suspend fun getRadioUri(track: Track): String? = withContext(Dispatchers.IO) {
        runCatching {
            spClient.getRadioForTrack(track.uri)?.let { json.decodeFromString<RadioResult>(it) }
        }.onFailure { Log.w("MainViewModel", "radio failed", it) }.getOrNull()
            ?.mediaItems?.firstOrNull()?.uri
    }

    fun addToPlaylist(track: Track) {
        GlobalPopupController.show(PopupSpec.AddToPlaylist(listOf(track)))
    }

    fun addToPlaylist(tracks: List<Track>) {
        GlobalPopupController.show(PopupSpec.AddToPlaylist(tracks))
    }

    fun observeIsPlaylistLiked(uri: String) = metadata.observeIsPlaylistLiked(uri)

    fun favorite(rawUri: String) {
        viewModelScope.launch {
            val uri = OutifyUri.fromUriString(rawUri)
            val id = uri.id
            val wasLiked = when {
                uri.isTrack -> likedRepository.isLiked(id)
                uri.isPlaylist -> metadata.isLikedPlaylist(rawUri)
                else -> likedRepository.isLikedEpisode(id)
            }
            suspend fun store(liked: Boolean) {
                when {
                    uri.isTrack -> if (liked) likedRepository.addLiked(id) else likedRepository.removeLiked(id)
                    uri.isPlaylist -> if (liked) metadata.addLikedPlaylist(rawUri) else metadata.removeLikedPlaylist(rawUri)
                    else -> if (liked) likedRepository.addLikedEpisode(id) else likedRepository.removeLikedEpisode(id)
                }
            }
            store(!wasLiked)

            val success = withContext(Dispatchers.IO) {
                if (wasLiked) {
                    spClient.deleteItems(arrayOf(rawUri))
                } else {
                    spClient.saveItems(arrayOf(rawUri))
                }
            }

            if (!success) {
                store(wasLiked)
                InAppNotificationController.show(
                    "Failed to update favorite",
                    durationMillis = 2000L
                )
            }
        }
    }

    fun openTrackInfo(track: Track) {
        viewModelScope.launch {
            val likedIndex = try {
                likedRepository.getTrackIndex(track.uri)
            } catch (_: Exception) {
                -1
            }

            val isLiked = likedRepository.isLiked(track.id)

            GlobalPopupController.show(
                PopupSpec.TrackInfo(
                    track,
                    likedTrackIndex = if (likedIndex >= 0) likedIndex else null,
                    isLiked = isLiked
                )
            )
        }
    }

    fun getEpisodeDetails(episodeId: String): EpisodeDetails {
        val raw = spClient.getEpisodeDetails(episodeId)
        return json.decodeFromString<EpisodeDetails>(raw)
    }
}
