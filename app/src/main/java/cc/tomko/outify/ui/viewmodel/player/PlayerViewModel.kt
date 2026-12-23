package cc.tomko.outify.ui.viewmodel.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.LyricLine
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.repository.LikedRepository
import cc.tomko.outify.data.repository.PlayerRepository
import cc.tomko.outify.data.repository.SettingsRepository
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.playback.model.PlaybackState
import cc.tomko.outify.playback.model.RepeatMode
import cc.tomko.outify.ui.model.player.PlayerAction
import cc.tomko.outify.ui.model.player.PlayerUIState
import coil3.ImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    val spirc: SpircWrapper,
    private val sleepTimer: cc.tomko.outify.playback.SleepTimer,
    val video: cc.tomko.outify.playback.video.VideoPlayerHolder,
    val imageLoader: ImageLoader,
    private val playerRepository: PlayerRepository,
    private val playbackStateHolder: PlaybackStateHolder,
    private val settingsRepository: SettingsRepository,
    private val likedDao: LikedDao,
    private val likedRepository: LikedRepository,
    private val spClient: SpClient,
) : ViewModel() {
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _lyrics = MutableStateFlow<List<LyricLine>>(emptyList())
    val lyrics: StateFlow<List<LyricLine>> = _lyrics

    val positionMs: StateFlow<Long> = playbackStateHolder.positionTicks()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            playbackStateHolder.estimatePosition().inWholeMilliseconds
        )

    val isShuffling = playbackStateHolder.state.map { it.shuffleEnabled }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val romanizeLyrics: StateFlow<Boolean> = settingsRepository.romanizeLyrics
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val repeatMode: Flow<RepeatMode> = playbackStateHolder.state.map { it.repeatMode }

    @OptIn(ExperimentalCoroutinesApi::class)
    val isLiked: StateFlow<Boolean> =
        playbackStateHolder.state
            .map { it.currentAudio }
            .flatMapLatest { audio ->
                when {
                    audio == null -> flowOf(false)
                    audio.isTrack() -> likedDao.observeIsTrackLiked(audio.id)
                    else -> likedDao.observeIsEpisodeLiked(audio.id)
                }
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                false
            )

    val forwardMilliseconds: Flow<Long> =
        settingsRepository.playbackSettings
            .map { it.forwardMilliseconds }

    init {
        viewModelScope.launch {
            playbackStateHolder.state.collect { playback ->
                _state.value = playback
            }
        }
    }

    val uiState: StateFlow<PlayerUIState> =
        playbackStateHolder.state
            .map { state ->
                val audio = state.currentAudio
                val position = state.position
                PlayerUIState(
                    title = audio?.name ?: "Unknown Track",
                    artists = audio?.artists ?: emptyList(),
                    albumArt = audio?.getCover(CoverSize.LARGE)?.uri,
                    isPlaying = state.isPlaying,
                    isExplicit = audio?.explicit ?: false,
                    playbackSpeed = state.playbackSpeed,
                    totalLengthMs = audio?.duration ?: 0L,
                    positionMs = position.active.inWholeMilliseconds,
                    lastUpdateTime = position.lastSync,
                    isBuffering = state.isBuffering,
                )
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlayerUIState())

    /**
     * On Player UI action - like play/pause/..
     */
    fun onAction(action: PlayerAction) {
        viewModelScope.launch {
            when (action) {
                PlayerAction.PlayPause -> {
                    spirc.playerPlayPause()
                }

                PlayerAction.Next -> spirc.playerNext()
                PlayerAction.Previous -> {
                    spirc.playerPrevious()
                }

                is PlayerAction.SeekTo -> {
                    viewModelScope.launch {
                        spirc.seekTo(action.position)
                    }
                }

                PlayerAction.RepeatToggle -> {
                    if (!playbackStateHolder.phoneControlsPlayback) return@launch
                    val current = if (playbackStateHolder.offlineActive) playbackStateHolder.state.value.repeatMode
                    else settingsRepository.repeatMode.first()
                    val next = current.next()
                    viewModelScope.launch {
                        if (!playbackStateHolder.offlineActive) {
                            settingsRepository.setRepeat(next.repeat)
                            settingsRepository.setRepeatTrack(next.repeatTrack)
                        }
                        spirc.repeat(next.repeat, next.repeatTrack)
                    }
                }

                PlayerAction.ShuffleToggle -> {
                    if (!playbackStateHolder.phoneControlsPlayback) return@launch
                    val newValue = !isShuffling.value
                    viewModelScope.launch {
                        if (!playbackStateHolder.offlineActive) settingsRepository.setShuffle(newValue)
                        spirc.shuffle(newValue)
                    }
                }
            }
        }
    }

    fun toggleFavorite() {
        val audio = currentAudio.value ?: return
        viewModelScope.launch {
            suspend fun store(liked: Boolean) {
                if (audio.isTrack()) {
                    if (liked) likedRepository.addLiked(audio.id) else likedRepository.removeLiked(audio.id)
                } else {
                    if (liked) likedRepository.addLikedEpisode(audio.id) else likedRepository.removeLikedEpisode(audio.id)
                }
            }
            val wasLiked = if (audio.isTrack()) likedRepository.isLiked(audio.id) else likedRepository.isLikedEpisode(audio.id)
            store(!wasLiked)

            val item = arrayOf("spotify:${if (audio.isTrack()) "track" else "episode"}:${audio.id}")
            val success = withContext(Dispatchers.IO) {
                if (wasLiked) spClient.deleteItems(item) else spClient.saveItems(item)
            }
            if (!success) store(wasLiked)
        }
    }

    val currentAudio: StateFlow<PlayableAudio?> = playbackStateHolder.state
        .map { it.currentAudio }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    val isPlaying: StateFlow<Boolean> = playbackStateHolder.state
        .map { it.isPlaying }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false
        )

    val sleepTimerEndsAtMs: StateFlow<Long?> = sleepTimer.endsAtMs

    /** Starts the sleep timer for [minutes], or cancels it when null. */
    fun setSleepTimer(minutes: Int?) {
        if (minutes == null) sleepTimer.cancel() else sleepTimer.start(minutes)
    }

    fun setPlaybackSpeed(speed: Float) {
        spirc.setSpeed(speed)
    }
}
