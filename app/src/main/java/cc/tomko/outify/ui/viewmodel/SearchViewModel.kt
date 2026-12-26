package cc.tomko.outify.ui.viewmodel

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.tomko.outify.R
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.UserProfile
import cc.tomko.outify.core.model.Album
import cc.tomko.outify.core.model.Artist
import cc.tomko.outify.core.model.Episode
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.core.model.Playlist
import cc.tomko.outify.core.model.Profile
import cc.tomko.outify.core.model.Show
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.data.repository.CollectionLease
import cc.tomko.outify.data.repository.CollectionSessionState
import cc.tomko.outify.data.repository.SearchRepository
import cc.tomko.outify.data.repository.SettingsRepository
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.reccobeats.RecommendationConfig
import cc.tomko.outify.reccobeats.Recommendations
import cc.tomko.outify.ui.model.search.SearchHistoryItem
import cc.tomko.outify.ui.model.search.SearchResultType
import cc.tomko.outify.ui.notifications.InAppNotificationController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    val metadata: Metadata,
    val spirc: SpircWrapper,
    val spClient: SpClient,
    private val repository: SearchRepository,
    private val playbackStateHolder: PlaybackStateHolder,
    private val settingsRepository: SettingsRepository,
    private val recommendations: Recommendations,
    private val likedDao: LikedDao,
    private val json: Json,
    private val userProfile: UserProfile,
    private val collectionSessions: CollectionSessionState,
    private val tasteProfile: cc.tomko.outify.data.repository.TasteProfile,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val queryFlow = MutableStateFlow("")

    private val _results = MutableStateFlow<List<SearchUiModel>>(emptyList())
    val results: StateFlow<List<SearchUiModel>> = _results

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    val isLoggedIn: StateFlow<Boolean> = collectionSessions.current
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, collectionSessions.current.value != null)

    private val _isRecommendationMode = MutableStateFlow(false)
    val isRecommendationMode: StateFlow<Boolean> = _isRecommendationMode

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

    val searchHistory: StateFlow<List<SearchHistoryItem>> = settingsRepository.searchHistory
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val historyResults: StateFlow<List<SearchUiModel>> = searchHistory
        .mapLatest { items -> resolveHistoryItems(items) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val authorsCache = mutableMapOf<String, List<Profile>>()

    /** Last finished searches, oldest dropped first. */
    private val resultCache = object : LinkedHashMap<String, List<SearchUiModel>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SearchUiModel>>) = size > 30
    }
    /** Whether the running search treats the query as a podcast search. */
    private var podcastMode = false

    private val _authors = MutableStateFlow<Map<String, Profile>>(emptyMap())
    val authors: StateFlow<Map<String, Profile>> = _authors

    init {
        // The first search after app start also fetches Spotify's query ids (~1 s): do it while typing.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { spClient.search("a", "track", 0, 1) }
        }
        viewModelScope.launch {
            queryFlow
                .debounce(250)
                .distinctUntilChanged()
                .combine(collectionSessions.current) { query, lease -> query to lease }
                .collectLatest { (query, lease) ->

                    if (query.isBlank() || lease == null) {
                        _results.value = emptyList()
                        return@collectLatest
                    }
                    // Typing back to an earlier query (backspace) shows it at once.
                    val cacheKey = "${System.identityHashCode(lease)}|$query"
                    resultCache[cacheKey]?.let {
                        _results.value = it
                        return@collectLatest
                    }

                    // "… podcast" puts shows/episodes first and searches them without the keyword.
                    val (intentTypes, cleaned) = cc.tomko.outify.services.SearchIntent.detect(query)
                    val podcast = intentTypes.startsWith("show")
                    podcastMode = podcast
                    val podcastQuery = if (podcast) cleaned else query
                    val music = listOf(
                        R.string.search_section_tracks,
                        R.string.search_section_artists,
                        R.string.search_section_albums,
                        R.string.search_section_playlists,
                    )
                    val talk = listOf(R.string.search_section_shows, R.string.search_section_episodes)
                    _results.value = ((if (podcast) talk + music else music + talk) + R.string.search_section_profiles)
                        .flatMapIndexed { i, res ->
                            listOf(SearchUiModel.SectionHeader(res), SearchUiModel.SkeletonItem(i))
                        }

                    coroutineScope {
                        launch {
                            searchSection(
                                query,
                                lease,
                                "track",
                                R.string.search_section_tracks
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    metadata.getTrackMetadata(uris).map { track ->
                                        SearchUiModel.TrackItem(track.uri, track)
                                    }
                                }
                            }
                        }

                        launch {
                            searchSection(
                                query,
                                lease,
                                "artist",
                                R.string.search_section_artists
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    // One request each: in parallel, not one after another.
                                    uris.map { uri ->
                                        async {
                                            runCatching {
                                                metadata.getArtistMetadata(uri)
                                            }.getOrNull()?.let { artist ->
                                                SearchUiModel.ArtistItem(uri, artist)
                                            }
                                        }
                                    }.awaitAll().filterNotNull()
                                }
                            }
                        }

                        launch {
                            searchSection(
                                query,
                                lease,
                                "album",
                                R.string.search_section_albums
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    // One request each: in parallel, not one after another.
                                    uris.map { uri ->
                                        async {
                                            runCatching {
                                                metadata.getAlbumMetadata(uri)
                                            }.getOrNull()?.let { album ->
                                                SearchUiModel.AlbumItem(uri, album)
                                            }
                                        }
                                    }.awaitAll().filterNotNull()
                                }
                            }
                        }

                        launch {
                            searchSection(
                                query,
                                lease,
                                "playlist",
                                R.string.search_section_playlists
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    // One request each: in parallel, not one after another.
                                    uris.map { uri ->
                                        async {
                                            runCatching {
                                                metadata.getPlaylistMetadata(uri, true)
                                            }.getOrNull()?.let { playlist ->
                                                SearchUiModel.PlaylistItem(uri, playlist)
                                            }
                                        }
                                    }.awaitAll().filterNotNull()
                                }
                            }
                        }

                        launch {
                            searchSection(
                                podcastQuery,
                                lease,
                                "show",
                                R.string.search_section_shows
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    // One request each: in parallel, not one after another.
                                    uris.map { uri ->
                                        async {
                                            runCatching {
                                                metadata.getShowMetadata(uri)
                                            }.getOrNull()?.let { show ->
                                                SearchUiModel.ShowItem(uri, show)
                                            }
                                        }
                                    }.awaitAll().filterNotNull()
                                }
                            }
                        }

                        launch {
                            searchSection(
                                podcastQuery,
                                lease,
                                "episode",
                                R.string.search_section_episodes
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        metadata.getEpisodeMetadata(uris)
                                    }.getOrNull()
                                        ?.map { episode ->
                                            SearchUiModel.EpisodeItem(episode.uri, episode)
                                        }
                                        ?: emptyList()
                                }
                            }
                        }

                        launch {
                            searchSection(
                                query,
                                lease,
                                "user",
                                R.string.search_section_profiles
                            ) { uris ->
                                withContext(Dispatchers.IO) {
                                    uris.take(8).map { uri ->
                                        async {
                                            runCatching {
                                                userProfile.getUserProfile(uri.substringAfterLast(':'))
                                                    ?.let { json.decodeFromString<Profile>(it) }
                                            }.getOrNull()?.let { SearchUiModel.ProfileItem(uri, it) }
                                        }
                                    }.awaitAll().filterNotNull()
                                }
                            }
                        }
                    }
                    rankResults(query, podcast)
                    if (queryFlow.value == query && _results.value.none { it is SearchUiModel.SkeletonItem }) {
                        resultCache[cacheKey] = _results.value
                    }
                }
        }
    }

    /**
     * Resolves [items] into display models, preserving history order.
     */
    private suspend fun resolveHistoryItems(
        items: List<SearchHistoryItem>
    ): List<SearchUiModel> = coroutineScope {
        if (items.isEmpty()) return@coroutineScope emptyList()

        val urisByType = items.groupBy { it.type }

        val trackModels = async(Dispatchers.IO) {
            loadTrackHistoryModels(urisByType[SearchResultType.TRACK].orEmpty().map { it.uri })
        }
        val episodeModels = async(Dispatchers.IO) {
            loadEpisodeHistoryModels(urisByType[SearchResultType.EPISODE].orEmpty().map { it.uri })
        }
        val artistModels = async(Dispatchers.IO) {
            loadHistoryByType(urisByType, SearchResultType.ARTIST) { uri ->
                metadata.getArtistMetadata(uri)?.let { SearchUiModel.ArtistItem(uri, it) }
            }
        }
        val albumModels = async(Dispatchers.IO) {
            loadHistoryByType(urisByType, SearchResultType.ALBUM) { uri ->
                metadata.getAlbumMetadata(uri)?.let { SearchUiModel.AlbumItem(uri, it) }
            }
        }
        val playlistModels = async(Dispatchers.IO) {
            loadHistoryByType(urisByType, SearchResultType.PLAYLIST) { uri ->
                metadata.getPlaylistMetadata(uri, true)?.let { SearchUiModel.PlaylistItem(uri, it) }
            }
        }
        val showModels = async(Dispatchers.IO) {
            loadHistoryByType(urisByType, SearchResultType.SHOW) { uri ->
                metadata.getShowMetadata(uri)?.let { SearchUiModel.ShowItem(uri, it) }
            }
        }

        val modelsByUri = buildMap<String, SearchUiModel> {
            putAll(trackModels.await())
            putAll(episodeModels.await())
            putAll(artistModels.await())
            putAll(albumModels.await())
            putAll(playlistModels.await())
            putAll(showModels.await())
        }

        items.mapNotNull { modelsByUri[it.uri] }
    }

    private suspend fun loadTrackHistoryModels(uris: List<String>): Map<String, SearchUiModel> {
        if (uris.isEmpty()) return emptyMap()

        val tracks = runCatching { metadata.getTrackMetadata(uris) }
            .onFailure { Log.w("SearchViewModel", "Failed to load history tracks", it) }
            .getOrDefault(emptyList())

        return tracks.associate { track ->
            val model: SearchUiModel = SearchUiModel.TrackItem(track.uri, track)
            track.uri to model
        }
    }

    private suspend fun loadEpisodeHistoryModels(uris: List<String>): Map<String, SearchUiModel> {
        if (uris.isEmpty()) return emptyMap()

        val episodes = runCatching { metadata.getEpisodeMetadata(uris) }
            .onFailure { Log.w("SearchViewModel", "Failed to load history episodes", it) }
            .getOrDefault(emptyList())

        return episodes.associate { episode ->
            val model: SearchUiModel = SearchUiModel.EpisodeItem(episode.uri, episode)
            episode.uri to model
        }
    }

    /**
     * Resolves every history entry of [type] concurrently. Each failure is logged and dropped
     */
    private suspend fun loadHistoryByType(
        urisByType: Map<SearchResultType, List<SearchHistoryItem>>,
        type: SearchResultType,
        load: suspend (String) -> SearchUiModel?
    ): Map<String, SearchUiModel> = coroutineScope {
        urisByType[type].orEmpty().map { item ->
            async(Dispatchers.IO) {
                item.uri to runCatching { load(item.uri) }
                    .onFailure {
                        Log.w(
                            "SearchViewModel",
                            "Failed to load history $type for ${item.uri}",
                            it
                        )
                    }
                    .getOrNull()
            }
        }.awaitAll().mapNotNull { (uri, model) -> model?.let { uri to it } }.toMap()
    }

    private suspend fun searchSection(
        searchText: String,
        lease: CollectionLease,
        type: String,
        headerRes: Int,
        fetch: suspend (List<String>) -> List<SearchUiModel>,
    ) {
        val query = queryFlow.value
        try {
            val results = repository.searchByType(searchText, type)
            currentCoroutineContext().ensureActive()
            collectionSessions.ensureCurrent(lease)
            if (queryFlow.value != query) return
            val items = if (results.isNotEmpty()) {
                fetch(results.map { it.uri })
            } else emptyList()
            currentCoroutineContext().ensureActive()
            collectionSessions.ensureCurrent(lease)
            if (queryFlow.value == query) {
                replaceSkeleton(headerRes, items)
                rankResults(query, podcastMode, final = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.w("SearchViewModel", "$type search failed", e)
            if (queryFlow.value == query && collectionSessions.current.value == lease) {
                replaceSkeleton(headerRes, emptyList())
                rankResults(query, podcastMode, final = false)
            }
        }
    }

    /**
     * Sorts items by relevance + taste, orders the sections by how well they match, and lifts the
     * single best hit into a "Top result" section. Not [final]: runs as soon as the sections a top
     * result usually comes from have arrived, so it does not wait for the slow ones; sections
     * still loading keep their place and skeleton.
     */
    private suspend fun rankResults(query: String, podcast: Boolean, final: Boolean = true) {
        val affinity = runCatching { tasteProfile.artistAffinity() }.getOrDefault(emptyMap())
        if (queryFlow.value != query) return
        val core = if (podcast) listOf(R.string.search_section_shows)
        else listOf(R.string.search_section_tracks, R.string.search_section_artists, R.string.search_section_albums)
        val topHeader = SearchUiModel.SectionHeader(R.string.search_section_top)
        _results.update { current ->
            val sections = linkedMapOf<Int, List<SearchUiModel>>()
            val skeletons = mutableMapOf<Int, SearchUiModel>()
            var header: Int? = null
            for (m in current) when (m) {
                is SearchUiModel.SectionHeader -> {
                    header = m.titleRes
                    if (m.titleRes != R.string.search_section_top) sections.getOrPut(m.titleRes) { emptyList() }
                }
                is SearchUiModel.SkeletonItem -> header?.let { skeletons[it] = m }
                else -> {
                    // An earlier top result goes back into its own section before ranking again.
                    val h = (if (header == R.string.search_section_top) sectionOf(m) else header) ?: continue
                    sections[h] = sections[h].orEmpty() + m
                }
            }
            if (final && skeletons.isNotEmpty()) return@update current // still loading
            // The early top result is shown once; only the final ranking may change it.
            if (!final && (core.any { it in skeletons } || current.firstOrNull() == topHeader)) return@update current

            val ranked = sections.filterKeys { it !in skeletons }.map { (res, items) ->
                val sorted = SearchRanker.rank(items.map { it.toCandidate() }, query, affinity)
                val talk = res == R.string.search_section_shows || res == R.string.search_section_episodes
                // Playlists match almost any query by name; they only lead when nothing else fits.
                val bias = when {
                    podcast && talk -> 10.0
                    res == R.string.search_section_playlists -> -1.5
                    // Episode titles quote songs and artists; without "podcast" the music is meant.
                    res == R.string.search_section_episodes -> -2.0
                    res == R.string.search_section_profiles -> -2.0
                    else -> 0.0
                }
                val best = sorted.take(3).withIndex().maxOfOrNull { (i, it) ->
                    SearchRanker.score(it.toCandidate(), i, query, affinity)
                } ?: Double.NEGATIVE_INFINITY
                Triple(res, sorted, best + bias)
            }.let { if (final) it.sortedByDescending { r -> r.third } else it }

            val top = dominantAlbum(sections[R.string.search_section_tracks].orEmpty(), ranked.flatMap { it.second })
                ?: ranked.maxByOrNull { it.third }?.second?.firstOrNull()
                    ?.takeIf { SearchRanker.match(it.toCandidate(), query) >= 1 }
            val byRes = ranked.associate { it.first to it.second }
            buildList {
                if (top != null) {
                    add(SearchUiModel.SectionHeader(R.string.search_section_top))
                    add(top)
                }
                val order = if (final) ranked.map { it.first } else sections.keys.toList()
                order.forEach { res ->
                    val skeleton = skeletons[res]
                    val rest = byRes[res].orEmpty().filter { it !== top }
                    if (skeleton != null) {
                        add(SearchUiModel.SectionHeader(res)); add(skeleton)
                    } else if (rest.isNotEmpty()) {
                        add(SearchUiModel.SectionHeader(res)); addAll(rest)
                    }
                }
            }
        }
    }

    private fun sectionOf(m: SearchUiModel): Int? = when (m) {
        is SearchUiModel.TrackItem -> R.string.search_section_tracks
        is SearchUiModel.ArtistItem -> R.string.search_section_artists
        is SearchUiModel.AlbumItem -> R.string.search_section_albums
        is SearchUiModel.PlaylistItem -> R.string.search_section_playlists
        is SearchUiModel.ShowItem -> R.string.search_section_shows
        is SearchUiModel.EpisodeItem -> R.string.search_section_episodes
        is SearchUiModel.ProfileItem -> R.string.search_section_profiles
        else -> null
    }

    /**
     * Many track hits from one album (the chapters of an audio drama, a whole record) mean the
     * album is what was searched for: it becomes the top result instead of one of its tracks.
     */
    private fun dominantAlbum(
        trackSection: List<SearchUiModel>,
        all: List<SearchUiModel>,
    ): SearchUiModel? {
        val tracks = trackSection.filterIsInstance<SearchUiModel.TrackItem>()
        val (albumUri, count) = tracks.mapNotNull { it.track.album?.uri }
            .groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        if (count < 3 || count * 2 < tracks.size) return null
        return all.firstOrNull { it is SearchUiModel.AlbumItem && it.uri == albumUri }
            ?: tracks.first { it.track.album?.uri == albumUri }.track.album?.let { SearchUiModel.AlbumItem(it.uri, it) }
    }

    private fun SearchUiModel.toCandidate(): SearchRanker.Candidate<SearchUiModel> = when (this) {
        is SearchUiModel.TrackItem -> SearchRanker.Candidate(this, track.name, track.artists.map { it.id }, track.artists.map { it.name })
        is SearchUiModel.ArtistItem -> SearchRanker.Candidate(this, artist.name, listOf(artist.id))
        is SearchUiModel.AlbumItem -> SearchRanker.Candidate(this, album.name, album.artists.map { it.id }, album.artists.map { it.name })
        is SearchUiModel.PlaylistItem -> SearchRanker.Candidate(this, playlist.attributes.name, emptyList())
        is SearchUiModel.ShowItem -> SearchRanker.Candidate(this, show.name, emptyList())
        is SearchUiModel.EpisodeItem -> SearchRanker.Candidate(this, episode.name, emptyList())
        is SearchUiModel.ProfileItem -> SearchRanker.Candidate(this, profile.name.orEmpty(), emptyList())
        else -> SearchRanker.Candidate(this, "", emptyList())
    }

    private fun replaceSkeleton(headerRes: Int, items: List<SearchUiModel>) {
        _results.update { current ->
            val out = current.toMutableList()
            val headerIdx =
                out.indexOfLast { it is SearchUiModel.SectionHeader && it.titleRes == headerRes }
            if (headerIdx < 0) return@update current
            val skeletonIdx = headerIdx + 1
            if (skeletonIdx >= out.size || out[skeletonIdx] !is SearchUiModel.SkeletonItem) return@update current

            if (items.isEmpty()) {
                out.removeAt(skeletonIdx)
                out.removeAt(headerIdx)
            } else {
                out[skeletonIdx] = items.first()
                out.addAll(skeletonIdx + 1, items.drop(1))
            }
            out
        }
    }

    fun onQueryChange(query: String) {
        queryFlow.value = query
    }

    fun fetchRecommendations(seedIds: List<String>, config: RecommendationConfig) {
        viewModelScope.launch {
            _isLoading.value = true
            val tracks = try {
                val uris = recommendations.fetchRecommendations(50, seedIds.toTypedArray(), config)
                    .map { "spotify:track:$it" }
                withContext(Dispatchers.IO) { metadata.getTrackMetadata(uris) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("SearchViewModel", "recommendations failed", e)
                emptyList()
            }
            if (tracks.isEmpty()) InAppNotificationController.show(context.getString(R.string.home_feed_error))
            loadTrackResults(tracks)
        }
    }

    fun loadTrackResults(tracks: List<Track>) {
        _results.value = tracks.map { SearchUiModel.TrackItem(it.uri, it) }
        _isRecommendationMode.value = true
        _isLoading.value = false
    }

    suspend fun getArtworkUrl(playlist: Playlist): String? {
        return playlist.getCover(metadata)
    }

    suspend fun getAuthors(playlist: Playlist): List<Profile> = coroutineScope {
        authorsCache[playlist.uri]?.let { return@coroutineScope it }

        val ids = playlist.contents
            .map { it.attributes.addedBy }
            .distinct()

        val profiles = ids.map { id ->
            async(Dispatchers.IO) {
                _authors.value[id]?.let { return@async it }

                val jsonRaw = try {
                    userProfile.getUserProfile(id)
                } catch (e: Exception) {
                    e.printStackTrace()
                    null
                } ?: return@async null

                val profile = try {
                    json.decodeFromString<Profile>(jsonRaw)
                } catch (e: Exception) {
                    e.printStackTrace()
                    return@async null
                }

                _authors.update { current -> current + (id to profile) }
                profile
            }
        }.awaitAll()
            .filterNotNull()

        authorsCache[playlist.uri] = profiles
        profiles
    }

    fun saveItem(uri: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!spClient.saveItems(arrayOf(uri))) {
                Log.w("SearchViewModel", "saveItem failed")
            }
        }
    }

    fun isLiked(uri: OutifyUri): Flow<Boolean> {
        val id = uri.id
        return if (uri.isTrack) {
            likedDao.observeIsTrackLiked(id)
        } else {
            likedDao.observeIsEpisodeLiked(id)
        }
    }

    fun setAudio(audio: PlayableAudio) {
        playbackStateHolder.setAudio(audio)
    }

    fun addToHistory(item: SearchUiModel) {
        val historyItem = when (item) {
            is SearchUiModel.TrackItem -> SearchHistoryItem(item.uri, SearchResultType.TRACK)
            is SearchUiModel.ArtistItem -> SearchHistoryItem(item.uri, SearchResultType.ARTIST)
            is SearchUiModel.AlbumItem -> SearchHistoryItem(item.uri, SearchResultType.ALBUM)
            is SearchUiModel.PlaylistItem -> SearchHistoryItem(item.uri, SearchResultType.PLAYLIST)
            is SearchUiModel.ShowItem -> SearchHistoryItem(item.uri, SearchResultType.SHOW)
            is SearchUiModel.EpisodeItem -> SearchHistoryItem(item.uri, SearchResultType.EPISODE)
            else -> return
        }
        viewModelScope.launch {
            settingsRepository.addSearchHistoryItems(listOf(historyItem))
        }
    }

    fun removeFromHistory(uri: String) {
        viewModelScope.launch {
            settingsRepository.removeSearchHistoryItem(uri)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            settingsRepository.clearSearchHistory()
        }
    }
}

sealed class SearchUiModel {
    abstract val uri: String

    data class SectionHeader(
        @StringRes val titleRes: Int
    ) : SearchUiModel() {
        override val uri: String = "header_$titleRes"
    }

    data class SkeletonItem(
        val id: Int
    ) : SearchUiModel() {
        override val uri: String = "skeleton_$id"
    }

    data class ProfileItem(
        override val uri: String,
        val profile: Profile
    ) : SearchUiModel()

    data class TrackItem(
        override val uri: String,
        val track: Track
    ) : SearchUiModel()

    data class ArtistItem(
        override val uri: String,
        val artist: Artist
    ) : SearchUiModel()

    data class AlbumItem(
        override val uri: String,
        val album: Album
    ) : SearchUiModel()

    data class PlaylistItem(
        override val uri: String,
        val playlist: Playlist
    ) : SearchUiModel()

    data class ShowItem(
        override val uri: String,
        val show: Show
    ) : SearchUiModel()

    data class EpisodeItem(
        override val uri: String,
        val episode: Episode
    ) : SearchUiModel()
}
