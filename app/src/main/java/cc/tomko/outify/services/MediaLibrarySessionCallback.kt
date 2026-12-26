package cc.tomko.outify.services

import android.content.Context
import android.util.Log
import kotlinx.coroutines.withContext
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_MUSIC
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.MediaSessionConstants
import cc.tomko.outify.R
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.home.HomeItem
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.spirc.SpircController
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.core.home.NativeHomeFeedClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.dao.PlayHistoryDao
import cc.tomko.outify.data.metadata.AlbumMetadataHelper
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.data.metadata.PlaylistMetadataHelper
import cc.tomko.outify.data.metadata.TrackMetadataHelper
import androidx.media3.common.C
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import jakarta.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@UnstableApi
class MediaLibrarySessionCallback @Inject constructor(
    @ApplicationContext private val context: Context,
    private val spClient: SpClient,
    private val spircController: SpircController,
    private val spirc: SpircWrapper,
    private val metadata: Metadata,
    private val homeFeed: NativeHomeFeedClient,
    private val trackHelper: TrackMetadataHelper,
    private val albumHelper: AlbumMetadataHelper,
    private val playlistHelper: PlaylistMetadataHelper,
    private val likedDao: LikedDao,
    private val playHistoryDao: PlayHistoryDao,
    private val settings: cc.tomko.outify.data.repository.SettingsRepository,
) : MediaLibraryService.MediaLibrarySession.Callback {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    lateinit var service: PlaybackService
    var toggleLike: () -> Unit = {}
    var toggleStartRadio: () -> Unit = {}
    var toggleRepeatMode: () -> Unit = {}
    var toggleShuffle: () -> Unit = {}

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): MediaSession.ConnectionResult {
        val connectionResult = super.onConnect(session, controller)
        return MediaSession.ConnectionResult.accept(
            connectionResult.availableSessionCommands
                .buildUpon()
                .add(MediaSessionConstants.CommandToggleLike)
                .add(MediaSessionConstants.CommandToggleStartRadio)
                .add(MediaSessionConstants.CommandToggleShuffle)
                .add(MediaSessionConstants.CommandToggleRepeatMode)
                .build(),
            connectionResult.availablePlayerCommands
        )
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        scope.launch {
            if (settings.keepalive.first()) spircController.restart()
        }
        return super.onPlaybackResumption(mediaSession, controller, isForPlayback)
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle
    ): ListenableFuture<SessionResult> {
        when (customCommand.customAction) {
            MediaSessionConstants.ACTION_TOGGLE_LIKE -> toggleLike()
            MediaSessionConstants.ACTION_TOGGLE_START_RADIO -> toggleStartRadio()
            MediaSessionConstants.ACTION_TOGGLE_REPEAT_MODE -> toggleRepeatMode()
            MediaSessionConstants.ACTION_TOGGLE_SHUFFLE -> toggleShuffle()
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> {
        // Android Auto asks for a "suggested" root (its recommendation row) and a "recent" root
        // (resume what was playing) besides the normal browse root.
        val rootId = when {
            params?.isSuggested == true -> SUGGESTED
            params?.isRecent == true -> PlaybackService.RECENT
            else -> PlaybackService.ROOT
        }
        val rootItem = MediaItem.Builder()
            .setMediaId(rootId)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setIsPlayable(false)
                    .setIsBrowsable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setTitle("Outify")
                    .build()
            )
            .build()

        val libraryParams = MediaLibraryService.LibraryParams.Builder()
            .setSuggested(params?.isSuggested == true)
            .setRecent(params?.isRecent == true)
            .build()

        return Futures.immediateFuture(LibraryResult.ofItem(rootItem, libraryParams))
    }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        spircController.restartIfFailed("media browser")
        // Legacy browsers (Android Auto) ask without paging, i.e. pageSize = Int.MAX_VALUE.
        val size = pageSize.coerceIn(1, MAX_PAGE)
        val from = page.toLong() * size
        if (from > Int.MAX_VALUE) return@future LibraryResult.ofItemList(emptyList(), params)
        val offset = from.toInt()
        // Track lists are cut before their metadata is resolved; short folder lists after.
        val items = when {
            parentId == PlaybackService.ROOT -> getRootChildren().window(offset, size)
            parentId == HOME -> getHome().window(offset, size)
            parentId == SUGGESTED -> getSuggested().window(offset, size)
            parentId == PlaybackService.PLAYLIST -> getPlaylists(offset, size)
            parentId == PlaybackService.LIKED -> getLikedTracks(offset, size)
            parentId == PlaybackService.RECENT -> getRecentTracks().window(offset, size)
            else -> getPage(parentId, offset, size).ifEmpty {
                // Not stored on the phone: it needs the session, which may just be starting.
                if (spirc.isUsable) emptyList()
                else {
                    withTimeoutOrNull(ONLINE_WAIT_MS) { spircController.awaitSettled() }
                    getPage(parentId, offset, size)
                }
            }
        }
        LibraryResult.ofItemList(items, params)
    }

    private suspend fun getPage(uri: String, offset: Int, size: Int): List<MediaItem> = when {
        uri.startsWith("spotify:album:") ->
            tracksOf(albumHelper.getAlbumMetadata(uri)?.tracks.orEmpty().window(offset, size), uri)
        uri.startsWith("spotify:artist:") -> getArtistPage(uri).window(offset, size)
        uri.contains(":playlist:") -> tracksOf(
            playlistHelper.getPlaylistMetadata(uri)?.contents.orEmpty().map { it.uri }.window(offset, size),
            uri
        )
        else -> emptyList()
    }

    /**
     * What Spotify answers, or null when there is no session or it takes too long for a car screen.
     * The JNI calls block and cannot be cancelled, so a late one is left behind.
     */
    private suspend fun <T> online(block: suspend () -> T): T? = withTimeoutOrNull(ONLINE_WAIT_MS) {
        scope.async(Dispatchers.IO) {
            spircController.awaitSettled()
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MediaLibrary", "Spotify request failed", e)
                null
            }
        }.await()
    }

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String
    ): ListenableFuture<LibraryResult<MediaItem>> {
        // Media3 drops a tab's subscription, and with it later updates, when its item is unknown.
        val item = getRootChildren().find { it.mediaId == mediaId } ?: service.player.currentMediaItem
        return if (item != null && item.mediaId == mediaId) {
            Futures.immediateFuture(LibraryResult.ofItem(item, null))
        } else {
            Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
        }
    }

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> = future {
        spircController.restartIfFailed("media search")
        val count = cachedSearch(query).size
        // Media3 answers legacy browsers synchronously from this call; keep it on the main thread.
        withContext(Dispatchers.Main) { session.notifySearchResultChanged(browser, query, count, params) }
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val size = pageSize.coerceIn(1, MAX_PAGE)
        LibraryResult.ofItemList(cachedSearch(query).window((page.toLong() * size).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), size), params)
    }

    // The player mirrors Spotify's state, so "set items" means "load this context".
    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
        mediaItems.firstOrNull()?.let { play(it) }
        MediaSession.MediaItemsWithStartPosition(emptyList(), C.INDEX_UNSET, C.TIME_UNSET)
    }

    private suspend fun play(item: MediaItem) {
        val request = item.requestMetadata
        spircController.restartIfFailed("media play")
        val target = if (request.searchQuery != null || request.extras != null && item.mediaId.isEmpty()) {
            // Voice command (Gemini / Assistant); empty query → shuffle liked songs.
            spirc.awaitPlayable()
            val uri = withContext(Dispatchers.IO) { VoiceSearch.resolve(spClient, request.searchQuery, request.extras) }
            if (uri == null) {
                withContext(Dispatchers.IO) { spirc.shuffleLoad(OutifyUri.Liked.toUriString()) }
                return
            }
            uri.toTarget()
        } else item.mediaId.toTarget()
        val (context, track) = target ?: return
        withContext(Dispatchers.IO) {
            val ready = spirc.isPlayable
            // Refused while the session starts (unless downloaded): play it once it is there.
            if (!spirc.load(context, track) && !ready && spirc.awaitPlayable()) spirc.load(context, track)
        }
    }

    /** "context#track" plays the track inside its context; a lone URI is its own context. */
    private fun String.toTarget(): Pair<OutifyUri, OutifyUri?>? {
        if (!contains(':')) return null
        val (ctx, track) = if (contains('#')) substringBefore('#') to substringAfter('#') else this to null
        return OutifyUri.fromUriString(ctx) to track?.let { OutifyUri.fromUriString(it) }
    }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        scope.launch(Dispatchers.IO) {
            try {
                result.set(block())
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            } catch (e: Exception) {
                Log.w("MediaLibrary", "Browse request failed", e)
                result.setException(e)
            }
        }
        return result
    }

    private fun folder(id: String, title: String, subtitle: String? = null, art: String? = null) =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setIsPlayable(false)
                    .setIsBrowsable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setArtworkUri(art?.toUri())
                    .setExtras(Bundle().apply {
                        // Android Auto content style: grid for browsable, list for playable.
                        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
                        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
                    })
                    .build()
            )
            .build()

    private fun getRootChildren(): List<MediaItem> = listOf(
        folder(HOME, context.getString(R.string.media_recommended)),
        folder(PlaybackService.RECENT, context.getString(R.string.media_recently_played)),
        folder(PlaybackService.LIKED, context.getString(R.string.media_liked_songs)),
        folder(PlaybackService.PLAYLIST, context.getString(R.string.search_section_playlists)),
    )

    private suspend fun getHome(): List<MediaItem> {
        val items = online {
            val feed = homeFeed.home(metadata.getCollectionSession())
            (feed.recent + feed.pickedAlbums + feed.sections.flatMap { it.items }).toMediaItems()
        }
        // Without Spotify: what is on the phone, until PlaybackService announces the session.
        return items.orEmpty().ifEmpty { getPlayedTracks() + getPlaylists(0, MAX_PAGE) }.take(40)
    }

    private fun List<HomeItem>.toMediaItems(): List<MediaItem> = distinctBy { it.uri }.mapNotNull {
        when (it.kind) {
            "album", "playlist" -> folder(it.uri, it.title, it.subtitle, it.imageUrl)
            "track" -> it.track?.toMediaItem(it.uri)
            else -> null
        }
    }

    /** The suggestion row cannot browse into folders, so every entry must be directly playable. */
    private suspend fun getSuggested(): List<MediaItem> = getHome().map {
        if (it.mediaMetadata.isPlayable == true) it else it.buildUpon()
            .setMediaMetadata(it.mediaMetadata.buildUpon().setIsPlayable(true).build()).build()
    }.take(10)

    private suspend fun getLikedTracks(offset: Int, size: Int): List<MediaItem> {
        val ids = likedDao.getIdsWindow(size, offset)
        return tracksOf(ids.map { "spotify:track:$it" }, OutifyUri.Liked.toUriString())
    }

    /** Played while Outify was running, here or on another device; Spotify's own list for a new install. */
    private suspend fun getRecentTracks(): List<MediaItem> = getPlayedTracks().ifEmpty {
        online { homeFeed.home(metadata.getCollectionSession()).recent.toMediaItems() }.orEmpty()
    }

    private suspend fun getPlayedTracks(): List<MediaItem> =
        tracksOf(playHistoryDao.lastPlayedTrackUris(30), null)

    /** Artist page: top tracks (playing inside the artist context), then albums and singles. */
    private suspend fun getArtistPage(uri: String): List<MediaItem> = coroutineScope {
        val artist = metadata.getArtistMetadata(uri) ?: return@coroutineScope emptyList()
        val albums = (artist.albums + artist.singles).take(20).map { albumUri ->
            async {
                albumHelper.getAlbumMetadata(albumUri)?.let {
                    folder(albumUri, it.name, it.date.year?.toString(),
                        it.getCover(CoverSize.LARGE)?.let { c -> ALBUM_COVER_URL + c.uri })
                }
            }
        }
        tracksOf(artist.tracks.take(10), uri) + albums.awaitAll().filterNotNull()
    }

    private suspend fun getPlaylists(offset: Int, size: Int): List<MediaItem> = coroutineScope {
        val known = settings.cachedUris.first()
        // The stored list is there at once; the session, when it is back, brings the current one.
        val all = if (!spirc.isUsable && known.isNotEmpty()) known
        else online { metadata.getPlaylistUris().also { settings.saveCachedUris(it) } } ?: known
        val uris = all.filter { it.contains(":playlist:") }.window(offset, size)
        val stored = playlistHelper.observePlaylists(uris).first().associateBy { it.uri.substringAfterLast(':') }
        val limit = Semaphore(8)
        uris.map { uri ->
            async {
                limit.withPermit {
                    val playlist = stored[uri.substringAfterLast(':')]
                        ?: runCatching { playlistHelper.getPlaylistMetadata(uri) }.getOrNull()
                    folder(
                        uri,
                        playlist?.attributes?.name?.takeIf { it.isNotBlank() } ?: uri.substringAfterLast(':'),
                        art = playlist?.let { runCatching { it.getCover(metadata) }.getOrNull() },
                    )
                }
            }
        }.awaitAll()
    }

    /** onSearch only reports a count; the browser then pages through the same result. */
    @Volatile
    private var lastSearch: Pair<String, List<MediaItem>>? = null

    private suspend fun cachedSearch(query: String): List<MediaItem> =
        lastSearch?.takeIf { it.first == query }?.second
            ?: online { search(query) }?.also { lastSearch = query to it }.orEmpty()

    /** Tracks and context are resolved in one batch; [ctx] lets a tapped track continue its list. */
    private suspend fun tracksOf(uris: List<String>, ctx: String?): List<MediaItem> =
        trackHelper.getTrackMetadata(uris.filter { it.startsWith("spotify:track:") })
            .map { it.toMediaItem(ctx?.let { c -> "$c#${it.uri}" } ?: it.uri) }

    private suspend fun search(query: String): List<MediaItem> {
        val uris = spClient.search(query, "track,artist,album,playlist").distinct()
        val tracks = tracksOf(uris.filter { it.startsWith("spotify:track:") }.take(15), null)
        val albums = coroutineScope {
            uris.filter { it.startsWith("spotify:album:") }.take(8).map { uri ->
                async {
                    albumHelper.getAlbumMetadata(uri)?.let {
                        folder(uri, it.name, it.artists.joinToString { a -> a.name },
                            it.getCover(CoverSize.LARGE)?.let { c -> ALBUM_COVER_URL + c.uri })
                    }
                }
            }.awaitAll().filterNotNull()
        }
        val playlists = coroutineScope {
            uris.filter { it.contains(":playlist:") }.take(8).map { uri ->
                async {
                    playlistHelper.getPlaylistMetadata(uri)?.let { folder(uri, it.attributes.name) }
                }
            }.awaitAll().filterNotNull()
        }
        val artists = coroutineScope {
            uris.filter { it.startsWith("spotify:artist:") }.take(5).map { uri ->
                async {
                    runCatching { metadata.getArtistMetadata(uri) }.getOrNull()?.let {
                        folder(uri, it.name, art = it.getCover(CoverSize.LARGE)?.let { c -> ALBUM_COVER_URL + c.uri })
                    }
                }
            }.awaitAll().filterNotNull()
        }
        return artists + tracks + albums + playlists
    }

    companion object {
        const val HOME = "home"
        const val SUGGESTED = "suggested"
        private const val MAX_PAGE = 200
        private const val ONLINE_WAIT_MS = 10_000L

        private fun <T> List<T>.window(offset: Int, size: Int): List<T> =
            if (offset >= this.size) emptyList() else subList(offset, minOf(this.size, offset + size))
    }
}

private fun Track.toMediaItem(mediaId: String) =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(name)
                .setSubtitle(artists.joinToString { it.name })
                .setArtist(artists.joinToString { it.name })
                .setAlbumTitle(album?.name)
                .setArtworkUri(album?.getCover(CoverSize.LARGE)?.let { ALBUM_COVER_URL + it.uri }
                    ?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MEDIA_TYPE_MUSIC)
                .build()
        )
        .build()
