package cc.tomko.outify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.core.AuthManager
import cc.tomko.outify.core.AuthStateEvent
import cc.tomko.outify.core.AuthStateEventBus
import cc.tomko.outify.core.UserProfile
import cc.tomko.outify.core.home.HomeItem
import cc.tomko.outify.core.home.NativeHomeFeedClient
import cc.tomko.outify.core.jam.JamClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.model.Profile
import cc.tomko.outify.core.spirc.SpircController
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.metadata.TrackMetadataHelper
import cc.tomko.outify.data.repository.CollectionLease
import cc.tomko.outify.data.repository.CollectionSessionState
import cc.tomko.outify.data.repository.HomeFeedCoordinator
import cc.tomko.outify.data.repository.HomeLibraryPicks
import cc.tomko.outify.data.repository.HomeTrackMetadata
import cc.tomko.outify.playback.PlaybackStateHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.glance.appwidget.updateAll
import cc.tomko.outify.ui.widgets.RecommendationsWidget
import kotlinx.serialization.json.Json
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    client: NativeHomeFeedClient,
    library: HomeLibraryPicks,
    private val sessions: CollectionSessionState,
    private val spirc: SpircWrapper,
    private val spircController: SpircController,
    playback: PlaybackStateHolder,
    private val userProfile: UserProfile,
    private val authManager: AuthManager,
    private val json: Json,
    jamClient: JamClient,
    metadata: TrackMetadataHelper,
    likedDao: LikedDao,
    private val settingsRepository: cc.tomko.outify.data.repository.SettingsRepository,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val discoveryRepository: cc.tomko.outify.data.repository.DiscoveryRepository,
    private val audioDramaRepository: cc.tomko.outify.data.repository.AudioDramaRepository,
) : ViewModel() {
    private val coordinator =
        HomeFeedCoordinator(client, sessions, viewModelScope, library::observe)
    private val discovery = MutableStateFlow<cc.tomko.outify.core.home.HomeSection?>(null)

    /** Spotify's feed with Outify's own "New for you" shelf on top. */
    val uiState = kotlinx.coroutines.flow.combine(coordinator.state, discovery) { feed, mine ->
        if (mine == null || feed.lease == null) feed
        else feed.copy(sections = listOf(mine) + feed.sections.filter { it.id != mine.id })
    }.stateIn(viewModelScope, SharingStarted.Eagerly, coordinator.state.value)
    val trackMetadata = HomeTrackMetadata(uiState, sessions, viewModelScope) { uris ->
        withContext(Dispatchers.IO) { metadata.getTrackMetadata(uris) }
    }.state

    @OptIn(ExperimentalCoroutinesApi::class)
    val likedIds = sessions.current.flatMapLatest { lease ->
        if (lease == null) flowOf(emptySet<String>()) else
            likedDao.observeHomeLikedIds(
                lease.session.accountId,
                lease.session.sessionId,
                lease.generation
            ).map { it.toSet() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val jam = jamClient.state
    private val _username = MutableStateFlow<String?>(null)
    val username = _username.asStateFlow()
    private val _userImageUrl = MutableStateFlow<String?>(null)
    val userImageUrl = _userImageUrl.asStateFlow()
    private val _isPlaybackLoggedIn = MutableStateFlow(false)
    val isPlaybackLoggedIn = _isPlaybackLoggedIn.asStateFlow()
    val currentAudio = playback.state.map { it.currentAudio }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val isPlaying = playback.state.map { it.isPlaying }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Audio dramas started but not finished, newest first; also works offline. */
    val audioDramas = kotlinx.coroutines.flow.combine(
        audioDramaRepository.progress, audioDramaRepository.overrides
    ) { list, overrides ->
        // Only dramas are recorded; hide the ones whose artist the user since marked as music.
        list.filter { !it.finished && it.artistUri?.let(overrides::get) != false }.take(3)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun forgetAudioDrama(albumUri: String) = audioDramaRepository.forget(albumUri)

    fun resumeAudioDrama(progress: cc.tomko.outify.data.repository.AudioDramaProgress) {
        viewModelScope.launch { audioDramaRepository.resume(progress) }
    }

    init {
        refreshPlaybackLoginState()
        // Dealer pushes can be missed (reconnects, doze); re-read membership regularly.
        viewModelScope.launch {
            while (true) {
                try {
                    jamClient.current()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                }
                kotlinx.coroutines.delay(30_000)
            }
        }
        // Discovery needs a logged-in session for its Spotify calls.
        viewModelScope.launch {
            sessions.current.collect { if (it != null) loadDiscovery(force = false) }
        }
        // Keeps the home screen recommendations widget in step with the feed shown in the app.
        viewModelScope.launch {
            uiState.map { it.pickedAlbums + it.sections.flatMap { s -> s.items } }
                .distinctUntilChanged()
                .collect { items ->
                    if (items.isEmpty()) return@collect
                    RecommendationsWidget.cached = items
                    RecommendationsWidget().updateAll(appContext)
                }
        }
        viewModelScope.launch {
            AuthStateEventBus.events.collect { event ->
                if (event is AuthStateEvent.PlaybackLoggedIn || event is AuthStateEvent.PlaybackLoggedOut) {
                    refreshPlaybackLoginState()
                }
            }
        }
        viewModelScope.launch {
            sessions.current.onEach { lease ->
                // The profile saved last time (shown offline and until the fresh one arrives),
                // not the bare account ID.
                val accountId = lease?.session?.accountId
                val cachedFor = settingsRepository.userId.first()
                val cached = accountId == null || cachedFor == null || cachedFor == accountId
                _username.value = (if (cached) settingsRepository.username.first() else null) ?: accountId
                _userImageUrl.value = if (cached) settingsRepository.userImageUrl.first() else null
            }.collectLatest { lease ->
                if (lease == null) return@collectLatest
                _isPlaybackLoggedIn.value = true
                try {
                    val raw =
                        withContext(Dispatchers.IO) { userProfile.getUserProfile(lease.session.accountId) }
                    sessions.ensureCurrent(lease)
                    val profile = raw?.let { json.decodeFromString<Profile>(it) }
                    profile?.name?.takeIf { it.isNotBlank() }?.let { _username.value = it }
                    profile?.imageUrl?.let { _userImageUrl.value = it }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { /* A profile failure does not gate recommendations. */
                }
            }
        }
    }

    fun refreshPlaybackLoginState() {
        viewModelScope.launch {
            _isPlaybackLoggedIn.value =
                withContext(Dispatchers.IO) { authManager.hasCachedCredentials() }
        }
    }

    fun refresh() {
        coordinator.refresh()
        loadDiscovery(force = true)
    }

    private var discoveryAccount: String? = null

    private fun loadDiscovery(force: Boolean) = viewModelScope.launch {
        val account = sessions.current.value?.session?.accountId ?: return@launch
        // Another account must not see the previous one's shelf while its own loads.
        if (account != discoveryAccount) discovery.value = null
        discoveryAccount = account
        discovery.value = discoveryRepository.section(
            account, appContext.getString(cc.tomko.outify.R.string.home_discovery), force
        )
    }

    fun retry() {
        if (sessions.current.value == null) viewModelScope.launch {
            spircController.restartAndAwaitReady("home retry")
        } else coordinator.refresh()
    }

    fun isCurrent(lease: CollectionLease?): Boolean =
        lease != null && sessions.current.value == lease

    fun play(item: HomeItem, displayedLease: CollectionLease?) {
        if (!isCurrent(displayedLease)) return
        // The shared loader follows the active Connect device; browsing home never activates Outify.
        spirc.load(OutifyUri.fromUriString(item.uri))
    }
}
