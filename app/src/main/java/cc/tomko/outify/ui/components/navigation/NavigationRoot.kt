package cc.tomko.outify.ui.components.navigation

import android.content.Intent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.ViewModelStoreProvider
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import cc.tomko.outify.reccobeats.PendingRecommendation
import cc.tomko.outify.ui.GlobalPopupController
import cc.tomko.outify.ui.PopupSpec
import cc.tomko.outify.ui.screens.HomeScreen
import cc.tomko.outify.ui.screens.SearchScreen
import cc.tomko.outify.ui.screens.library.LibraryScreen
import cc.tomko.outify.ui.screens.library.LikedScreen
import cc.tomko.outify.ui.screens.library.PlaylistScreen
import cc.tomko.outify.ui.screens.library.ProfileDetailScreen
import cc.tomko.outify.ui.screens.library.album.AlbumDetailScreen
import cc.tomko.outify.ui.screens.library.artist.ArtistDetailScreen
import cc.tomko.outify.ui.screens.library.show.ShowDetailScreen
import cc.tomko.outify.ui.screens.library.track.TrackDetailScreen
import cc.tomko.outify.ui.screens.settings.AboutScreen
import cc.tomko.outify.ui.screens.settings.AppearanceSettingScreen
import cc.tomko.outify.ui.screens.settings.DebugScreen
import cc.tomko.outify.ui.screens.settings.GestureSettingsScreen
import cc.tomko.outify.ui.screens.settings.InterfaceSettingScreen
import cc.tomko.outify.ui.screens.settings.MiscSettingsScreen
import cc.tomko.outify.ui.screens.settings.PlaybackSettingScreen
import cc.tomko.outify.ui.screens.settings.SettingsScreen
import cc.tomko.outify.ui.viewmodel.HomeViewModel
import cc.tomko.outify.ui.viewmodel.SearchViewModel
import cc.tomko.outify.ui.viewmodel.detail.AlbumDetailViewModel
import cc.tomko.outify.ui.viewmodel.detail.ArtistDetailViewModel
import cc.tomko.outify.ui.viewmodel.detail.PlaylistDetailViewModel
import cc.tomko.outify.ui.viewmodel.detail.TrackDetailViewModel
import cc.tomko.outify.ui.viewmodel.library.LibraryViewModel
import cc.tomko.outify.ui.viewmodel.library.LikedViewModel
import cc.tomko.outify.ui.viewmodel.library.ProfileDetailViewModel
import cc.tomko.outify.ui.viewmodel.library.ShowDetailViewModel
import cc.tomko.outify.ui.viewmodel.settings.AppearanceViewModel
import cc.tomko.outify.ui.viewmodel.settings.DebugViewModel
import cc.tomko.outify.ui.viewmodel.settings.GestureSettingViewModel
import cc.tomko.outify.ui.viewmodel.settings.InterfaceViewModel
import cc.tomko.outify.ui.viewmodel.settings.MiscSettingsViewModel
import cc.tomko.outify.ui.viewmodel.settings.PlaybackSettingViewModel
import cc.tomko.outify.ui.viewmodel.settings.SettingsViewModel

private const val NAV_RANK_KEY = "outify.navRank"

/** Position in the navbar, left to right. */
fun navRank(rank: Int): Map<String, Any> = mapOf(NAV_RANK_KEY to rank)

private fun Scene<NavKey>.navRank(): Int? =
    entries.lastOrNull()?.metadata?.get(NAV_RANK_KEY) as? Int

@Composable
fun SharedTransitionScope.NavigationRoot(
    backStack: NavBackStack<NavKey>,
    entryViewModelStoreProvider: ViewModelStoreProvider,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp
) {
    val context = LocalContext.current

    Box(modifier = modifier.padding(bottom = bottomPadding)) {
    RootTabsHost(backStack)

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.popKeepingRoot() },
        modifier = Modifier.fillMaxSize(),
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberEntryScopedViewModelDecorator(entryViewModelStoreProvider),
        ),
        transitionSpec = { directionalSlide(defaultForward = true) },
        popTransitionSpec = { directionalSlide(defaultForward = false) },
        predictivePopTransitionSpec = {
            slideInHorizontally { -it } + fadeIn() togetherWith
                    slideOutHorizontally { it } + fadeOut()
        },
        entryProvider = entryProvider {
            // The four tabs live in RootTabsHost below, kept composed between switches;
            // their entries here only hold the place (and the back stack, transitions).
            entry<Route.HomeScreen>(metadata = navRank(0)) { RootPlaceholder() }
            entry<Route.LikedScreen>(metadata = navRank(2)) { RootPlaceholder() }
            entry<Route.LibraryScreen>(metadata = navRank(3)) { RootPlaceholder() }
            entry<Route.SearchScreen>(metadata = navRank(2)) { RootPlaceholder() }

            entry<Route.RecommendationsScreen>(metadata = EntryScopedViewModels) {
                val viewModel = hiltViewModel<SearchViewModel>()
                LaunchedEffect(Unit) {
                    val pending = PendingRecommendation
                    val seedIds = pending.seedIds
                    val config = pending.config
                    if (seedIds != null && config != null) {
                        viewModel.fetchRecommendations(seedIds, config)
                    }
                    pending.seedIds = null
                    pending.config = null
                }
                SearchScreen(backStack, viewModel, showSearchUi = false)
            }

            entry<Route.TrackScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: TrackDetailViewModel = hiltViewModel()

                LaunchedEffect(it.trackUri) {
                    viewModel.loadTrack(it.trackUri)
                }

                TrackDetailScreen(
                    viewModel = viewModel,
                    onBack = {
                        backStack.popKeepingRoot()
                    },
                    artistClick = { uri ->
                        backStack.add(Route.ArtistScreen(uri))
                    },
                    artworkClick = { album ->
                        album ?: return@TrackDetailScreen
                        backStack.add(Route.AlbumScreen(album.uri))
                    }
                )
            }

            entry<Route.AlbumScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: AlbumDetailViewModel = hiltViewModel()

                LaunchedEffect(it.albumUri) {
                    viewModel.loadAlbum(it.albumUri)
                }

                AlbumDetailScreen(
                    viewModel = viewModel,
                    onBack = {
                        backStack.popKeepingRoot()
                    },
                    artistClick = { uri ->
                        backStack.add(Route.ArtistScreen(uri))
                    },
                    artworkClick = { uri ->
                        backStack.add(Route.TrackScreen(uri))
                    }
                )
            }

            entry<Route.ArtistScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: ArtistDetailViewModel = hiltViewModel()
                LaunchedEffect(viewModel) {
                    viewModel.loadArtist(it.artistUri)
                }

                ArtistDetailScreen(
                    viewModel,
                    onArtworkClick = { track ->
                        val albumUri = track.album?.uri
                        if (albumUri != null) {
                            backStack.add(Route.AlbumScreen(albumUri))
                        } else {
                            backStack.add(Route.TrackScreen(track.uri))
                        }
                    },
                    onAlbumClick = { album ->
                        backStack.add(Route.AlbumScreen(album.uri))
                    },
                    onArtistClick = { backStack.add(Route.ArtistScreen(it.uri)) },
                    onBack = {
                        backStack.popKeepingRoot()
                    }
                )
            }

            entry<Route.PlaylistScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: PlaylistDetailViewModel = hiltViewModel()
                LaunchedEffect(it.playlistUri) {
                    viewModel.loadPlaylist(it.playlistUri, false)
                }
                PlaylistScreen(
                    viewModel = viewModel,
                    onBack = {
                        backStack.popKeepingRoot()
                    },
                    onArtworkClick = { track ->
                        val albumUri = track.album?.uri
                        if (albumUri != null) {
                            backStack.add(Route.AlbumScreen(albumUri))
                        } else {
                            backStack.add(Route.TrackScreen(track.uri))
                        }
                    },
                    onArtistClick = { backStack.add(Route.ArtistScreen(it.uri)) },
                    onAuthorClick = {
                        backStack.add(Route.ProfileScreen(it.uri))
                    }
                )
            }

            entry<Route.ProfileScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: ProfileDetailViewModel = hiltViewModel()
                LaunchedEffect(it.profileUri) {
                    viewModel.loadProfile(it.profileUri)
                }
                ProfileDetailScreen(
                    viewModel = viewModel,
                    onBack = {
                        backStack.popKeepingRoot()
                    },
                    onPlaylistClick = { uri ->
                        backStack.add(Route.PlaylistScreen(uri))
                    },
                    onFollowersClick = {
                        // TODO: Implement followers list
                    },
                    onFollowingClick = {
                        // TODO: Implement following list
                    }
                )
            }

            entry<Route.ShowScreen>(metadata = EntryScopedViewModels + navRank(4)) {
                val viewModel: ShowDetailViewModel = hiltViewModel()
                LaunchedEffect(it.showUri) {
                    viewModel.loadShow(it.showUri)
                }

                ShowDetailScreen(
                    viewModel = viewModel,
                    onBack = {
                        backStack.popKeepingRoot()
                    },
                    artworkClick = {},
                )
            }

            entry<Route.SettingsScreen> {
                val viewModel: SettingsViewModel = hiltViewModel()

                SettingsScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                    openInterfaceSettings = {
                        backStack.add(Route.InterfaceSettings)
                    },
                    openPlaybackSettings = {
                        backStack.add(Route.PlaybackSettings)
                    },
                    openMiscSettings = {
                        backStack.add(Route.MiscSettings)
                    },
                    openDownloads = {
                        backStack.add(Route.DownloadsScreen)
                    },
                    openAlarm = {
                        backStack.add(Route.AlarmScreen)
                    },
                    openAboutSettings = {
                        backStack.add(Route.AboutScreen)
                    },
                )
            }

            entry<Route.InterfaceSettings> {
                val viewModel: InterfaceViewModel = hiltViewModel()

                InterfaceSettingScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                    openGestureSettings = {
                        backStack.add(Route.GestureSettings)
                    },
                    openAppearanceSettings = {
                        backStack.add(Route.AppearanceSettings)
                    },
                )
            }

            entry<Route.AppearanceSettings> {
                val viewModel: AppearanceViewModel = hiltViewModel()

                AppearanceSettingScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                )
            }

            entry<Route.GestureSettings> {
                val viewModel: GestureSettingViewModel = hiltViewModel()

                GestureSettingsScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                )
            }

            entry<Route.PlaybackSettings> {
                val viewModel: PlaybackSettingViewModel = hiltViewModel()

                PlaybackSettingScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                )
            }

            entry<Route.AboutScreen> {
                AboutScreen(
                    onNavigateBack = { backStack.popKeepingRoot() },
                    onOpenUrl = {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, it.toUri())
                        )
                    }
                )
            }

            entry<Route.RecapScreen> {
                cc.tomko.outify.ui.screens.RecapScreen(
                    viewModel = hiltViewModel(),
                    onNavigateBack = { backStack.popKeepingRoot() },
                    onOpenArtist = { backStack.add(Route.ArtistScreen(it)) }
                )
            }

            entry<Route.FriendActivityScreen> {
                cc.tomko.outify.ui.screens.FriendActivityScreen(
                    viewModel = hiltViewModel(),
                    onNavigateBack = { backStack.popKeepingRoot() },
                    onOpenProfile = { backStack.add(Route.ProfileScreen(it)) }
                )
            }

            entry<Route.MiscSettings> {
                val viewModel: MiscSettingsViewModel = hiltViewModel()
                MiscSettingsScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                    openDebugScreen = { backStack.add(Route.DebugScreen) }
                )
            }

            entry<Route.DownloadsScreen> {
                val viewModel: cc.tomko.outify.ui.viewmodel.settings.DownloadsViewModel = hiltViewModel()
                cc.tomko.outify.ui.screens.settings.DownloadsScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                    openCollection = { uri ->
                        when (cc.tomko.outify.offline.OfflineManager.kindOf(uri)) {
                            cc.tomko.outify.offline.OfflineManager.KIND_LIKED -> backStack.add(Route.LikedScreen())
                            cc.tomko.outify.offline.OfflineManager.KIND_ALBUM -> backStack.add(Route.AlbumScreen(uri))
                            else -> backStack.add(Route.PlaylistScreen(uri))
                        }
                    },
                )
            }

            entry<Route.AlarmScreen> {
                cc.tomko.outify.ui.screens.settings.AlarmScreen(
                    viewModel = hiltViewModel(),
                    onNavigateBack = { backStack.popKeepingRoot() },
                )
            }

            entry<Route.DebugScreen> {
                val viewModel: DebugViewModel = hiltViewModel()
                DebugScreen(
                    viewModel = viewModel,
                    onNavigateBack = { backStack.popKeepingRoot() },
                )
            }
        }
    )
    }
}

private fun isRootTab(key: NavKey?) =
    key is Route.HomeScreen || key is Route.SearchScreen || key is Route.LikedScreen || key is Route.LibraryScreen

@Composable
private fun RootPlaceholder() = Box(Modifier.fillMaxSize())

/**
 * Home, Search, Liked and Library, kept composed once visited. Before, every tab
 * switch threw the old tab away and built the new one from scratch (40 to 80 ms
 * on the first frame, a visible hitch); now a switch only shows another one,
 * with its scroll position and loaded content as left.
 *
 * Shown while a tab is on top of the back stack; a pushed screen (playlist,
 * album, ...) slides in over it, and it is hidden once that has covered it.
 */
@Composable
private fun SharedTransitionScope.RootTabsHost(backStack: NavBackStack<NavKey>) {
    val top = backStack.lastOrNull()
    val current = top?.takeIf { isRootTab(it) }
    // The last key of each tab type (LikedScreen carries scrollToIndex).
    val visited = remember { mutableStateMapOf<kotlin.reflect.KClass<*>, NavKey>() }
    if (current != null && visited[current::class] != current) visited[current::class] = current
    val shownClass = current?.let { it::class }

    var covered by remember { mutableStateOf(false) }
    LaunchedEffect(current == null) {
        if (current == null) {
            // Let the pushed screen finish sliding in before the tab goes.
            kotlinx.coroutines.delay(600)
            covered = true
        } else covered = false
    }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // A tab that stays composed would keep its focus (and the keyboard) when left.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(shownClass) { focusManager.clearFocus() }

    Box(Modifier.fillMaxSize()) {
        visited.forEach { (type, key) ->
            val visible = !covered && (type == shownClass || (current == null && type == lastShown(backStack)))
            androidx.compose.runtime.key(type) {
                val alpha = remember { androidx.compose.animation.core.Animatable(1f) }
                LaunchedEffect(type == shownClass) {
                    if (type == shownClass) {
                        alpha.snapTo(0.4f)
                        alpha.animateTo(1f, androidx.compose.animation.core.tween(150))
                    }
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        // Hidden tabs stay composed but are neither placed nor drawn nor touchable.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                if (visible) placeable.place(0, 0)
                            }
                        }
                        .graphicsLayer { this.alpha = alpha.value }
                ) {
                    holder.SaveableStateProvider(type.qualifiedName ?: type.toString()) {
                        // Rows with shared elements read the navigation's animation scope.
                        androidx.compose.animation.AnimatedContent(targetState = Unit, label = "tab") {
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.navigation3.ui.LocalNavAnimatedContentScope provides this
                            ) {
                                RootTab(key, backStack)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The tab a pushed screen was opened from, kept visible under it while it slides in. */
private fun lastShown(backStack: NavBackStack<NavKey>): kotlin.reflect.KClass<*>? =
    backStack.lastOrNull { isRootTab(it) }?.let { it::class }

@Composable
private fun SharedTransitionScope.RootTab(key: NavKey, backStack: NavBackStack<NavKey>) {
    when (key) {
        is Route.HomeScreen -> {
            val viewModel: HomeViewModel = hiltViewModel()
            HomeScreen(
                backStack = backStack,
                viewModel = viewModel,
                onShowJam = { GlobalPopupController.show(PopupSpec.Jam()) }
            )
        }
        is Route.LikedScreen -> {
            val viewModel: LikedViewModel = hiltViewModel()
            val listState = rememberLazyListState()
            LikedScreen(
                viewModel = viewModel,
                listState = listState,
                scrollToIndex = key.scrollToIndex,
                onBack = { backStack.popKeepingRoot() },
                onArtworkClick = { backStack.add(Route.AlbumScreen(it.uri)) },
                onArtistClick = { backStack.add(Route.ArtistScreen(it.uri)) }
            )
        }
        is Route.LibraryScreen -> {
            val viewModel: LibraryViewModel = hiltViewModel()
            LibraryScreen(viewModel, backStack)
        }
        is Route.SearchScreen -> {
            val viewModel = hiltViewModel<SearchViewModel>()
            SearchScreen(backStack, viewModel)
        }
        else -> Unit
    }
}

private fun horizontalSlide(forward: Boolean): ContentTransform =
    if (forward) {
        slideInHorizontally { it } + fadeIn() togetherWith
                slideOutHorizontally { -it } + fadeOut()
    } else {
        slideInHorizontally { -it } + fadeIn() togetherWith
                slideOutHorizontally { it } + fadeOut()
    }

private fun AnimatedContentTransitionScope<Scene<NavKey>>.directionalSlide(
    defaultForward: Boolean
): ContentTransform {
    val from = initialState.navRank()
    val to = targetState.navRank()

    val forward = if (from != null && to != null && from != to) to > from else defaultForward
    return horizontalSlide(forward)
}