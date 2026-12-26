package cc.tomko.outify

import android.Manifest
import android.annotation.SuppressLint
import android.app.assist.AssistContent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import android.util.Log
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreProvider
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import cc.tomko.outify.MainActivity.MainActivity.LocalSharedTransitionScope
import cc.tomko.outify.core.AuthManager
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.Episode
import cc.tomko.outify.core.model.SPOTIFY_LINK_HOSTS
import cc.tomko.outify.core.model.SPOTIFY_SHORT_LINK_HOSTS
import cc.tomko.outify.core.model.spotifyLinkTarget
import cc.tomko.outify.core.spirc.VolumeController
import cc.tomko.outify.data.repository.InterfaceSettings
import cc.tomko.outify.data.repository.PendingBackupImport
import cc.tomko.outify.data.setting.LocalEpisodeSwipeActionHandler
import cc.tomko.outify.data.setting.LocalSwipeActionHandler
import cc.tomko.outify.data.setting.LocalSwipeGestureSettings
import cc.tomko.outify.data.setting.LocalUiSettings
import cc.tomko.outify.ui.GlobalPopupController
import cc.tomko.outify.ui.Haptics
import cc.tomko.outify.ui.OutifyTheme
import cc.tomko.outify.ui.PopupSpec
import cc.tomko.outify.ui.ThemeMode
import cc.tomko.outify.ui.components.GlobalPopupHost
import cc.tomko.outify.ui.components.navigation.FloatingOutifyBottomNav
import cc.tomko.outify.ui.components.navigation.NavDestination
import cc.tomko.outify.ui.components.navigation.NavigationRoot
import cc.tomko.outify.ui.components.navigation.OutifyBottomNav
import cc.tomko.outify.ui.components.navigation.Route
import cc.tomko.outify.ui.components.navigation.currentOr
import cc.tomko.outify.ui.components.player.MiniPlayer
import cc.tomko.outify.ui.components.player.PlayerSheet
import cc.tomko.outify.ui.components.player.PlayerSheetValue
import cc.tomko.outify.ui.components.player.QueueBottomSheet
import cc.tomko.outify.ui.components.player.rememberPlayerSheetState
import cc.tomko.outify.ui.components.player.rememberQueueBottomSheetState
import cc.tomko.outify.ui.notifications.InAppNotificationController
import cc.tomko.outify.ui.notifications.InAppNotificationHost
import cc.tomko.outify.ui.screens.OnboardingScreen
import cc.tomko.outify.ui.screens.player.PlayerContent
import cc.tomko.outify.ui.viewmodel.MainViewModel
import cc.tomko.outify.ui.viewmodel.OnboardingViewModel
import cc.tomko.outify.ui.viewmodel.bottomsheet.AddToPlaylistViewModel
import cc.tomko.outify.ui.viewmodel.bottomsheet.AddToWidgetViewModel
import cc.tomko.outify.ui.viewmodel.bottomsheet.CreatePlaylistViewModel
import cc.tomko.outify.ui.viewmodel.bottomsheet.PlaybackDevicesViewModel
import cc.tomko.outify.ui.viewmodel.player.MiniPlayerViewModel
import cc.tomko.outify.ui.viewmodel.player.MultiQueueViewModel
import cc.tomko.outify.ui.viewmodel.player.PlayerViewModel
import cc.tomko.outify.ui.viewmodel.player.QueueViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var authManager: AuthManager

    @Inject
    lateinit var volumeController: VolumeController

    @Inject
    lateinit var updater: cc.tomko.outify.update.Updater

    /** Keeps the link that started the app until the UI is there to follow it. */
    private val deepLinks = Channel<Uri>(Channel.BUFFERED)

    @Volatile
    private var assistContentRoute: Route? = null

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (volumeController.onVolumeKey(keyCode == KeyEvent.KEYCODE_VOLUME_UP)) return true
            val handled = super.onKeyDown(keyCode, event)
            volumeController.onAndroidVolumeChanged()
            handled
        } else {
            super.onKeyDown(keyCode, event)
        }
    }

    data object MainActivity {
        val LocalSharedTransitionScope =
            compositionLocalOf<SharedTransitionScope> { error("No scope provided") }
        val LocalAnimatedVisibilityScope =
            compositionLocalOf<AnimatedVisibilityScope> { error("No scope provided") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            GlobalPopupController.show(PopupSpec.NotificationPermission)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        ) {
            GlobalPopupController.show(PopupSpec.BatteryOptimization)
        }

        volumeController.start()
        // A force stop drops the alarm.
        cc.tomko.outify.alarm.AlarmScheduler.restore(this)
        lifecycleScope.launch { updater.checkAndInstall() }

        WindowCompat.setDecorFitsSystemWindows(window, false)

        // A recreated activity has followed its link already.
        if (savedInstanceState == null) intent?.data?.let {
            deepLinks.trySend(it)
        }

        setContent {
            val mainViewModel: MainViewModel = hiltViewModel()

            App(mainViewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        intent.data?.let {
            deepLinks.trySend(it)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    @Composable
    fun App(
        viewModel: MainViewModel,
    ) {
        val startRoute = Route.HomeScreen

        val backStack = rememberNavBackStack(startRoute)
        // Owns the per-entry ViewModelStores of detail screens; lives above both NavigationRoot
        // call sites so the stores survive orientation layout switches.
        val entryViewModelStoreProvider = rememberViewModelStoreProvider()

        LaunchedEffect(Unit) {
            for (uri in deepLinks) {
                val path = uri.lastPathSegment?.lowercase() ?: ""
                if (path.endsWith(".outify")) {
                    PendingBackupImport.offer(uri)
                    backStack.add(Route.MiscSettings)
                } else {
                    if (uri.scheme != "outify") viewModel.awaitConnection()
                    parseDeepLinkUriToNavKey(uri)?.let { navKey ->
                        backStack.add(navKey)
                    }
                }
            }
        }

        val routes = listOf(
            NavDestination("home", "Home", Route.HomeScreen) {
                Icon(
                    Icons.Default.Home,
                    contentDescription = null
                )
            },
            NavDestination("search", "Search", Route.SearchScreen) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null
                )
            },
            NavDestination("liked", "Liked", Route.LikedScreen()) {
                Icon(
                    Icons.Default.Favorite,
                    contentDescription = null
                )
            },
            NavDestination(
                "library",
                "Library",
                Route.LibraryScreen
            ) { Icon(Icons.Default.LibraryMusic, contentDescription = null) },
        )

        val currentRoute = backStack.currentOr(startRoute)
        if (BuildConfig.DEBUG) LaunchedEffect(currentRoute) { Log.d("Navigation", "$currentRoute (depth ${backStack.size})") }
        val onNavItemSelected: (NavDestination) -> Unit = { item ->
            if (backStack.last() != item.route) backStack.add(item.route)
            else cc.tomko.outify.ui.components.navigation.TabReselect.events.tryEmit(item.route)
        }

        SideEffect {
            assistContentRoute = currentRoute as? Route
        }

        val selectedId = when (currentRoute) {
            Route.HomeScreen -> "home"
            Route.SearchScreen -> "search"
            is Route.LikedScreen -> "liked"
            Route.LibraryScreen -> "library"
            is Route.ArtistScreen -> "detail_artist"
            is Route.AlbumScreen, is Route.TrackScreen -> "detail_album"
            is Route.PlaylistScreen -> "detail_playlist"
            is Route.ProfileScreen -> "detail_profile"
            is Route.ShowScreen -> "detail_show"
            else -> null
        }

        val sheetState = rememberQueueBottomSheetState()

        val queueViewModel: QueueViewModel = hiltViewModel()
        val multiQueueViewModel: MultiQueueViewModel = hiltViewModel()
        val miniPlayerViewModel: MiniPlayerViewModel = hiltViewModel()
        val playerViewModel: PlayerViewModel = hiltViewModel()
        val addToPlaylistViewModel: AddToPlaylistViewModel = hiltViewModel()
        val createPlaylistViewModel: CreatePlaylistViewModel = hiltViewModel()
        val playbackDevicesViewModel: PlaybackDevicesViewModel = hiltViewModel()
        val addToWidgetViewModel: AddToWidgetViewModel = hiltViewModel()

        val playerSheetState = rememberPlayerSheetState()
        val playerListState = rememberLazyListState()
        val scope = rememberCoroutineScope()

        // A page opened from a menu, the queue or a link must not stay hidden behind them.
        LaunchedEffect(Unit) {
            snapshotFlow { backStack.toList() }.drop(1).collect {
                sheetState.hide()
                if (playerSheetState.isExpanded) scope.launch { playerSheetState.collapse() }
            }
        }

        val interfaceSettings by viewModel
            .interfaceSettings
            .collectAsState(initial = InterfaceSettings())

        val trackSwipeSettings by viewModel.swipeSettings.collectAsState(initial = interfaceSettings.gestureSettings)
        val currentAudio by viewModel.currentAudio.collectAsState(initial = null)

        val density = LocalDensity.current
        val fixedDensity = Density(density.density, fontScale = density.fontScale * interfaceSettings.fontScale)

        val themeMode =
            if (interfaceSettings.dynamicTheme) ThemeMode.DYNAMIC_ALBUM else if (interfaceSettings.dynamicSystem) ThemeMode.DYNAMIC_SYSTEM else ThemeMode.STATIC

        var lastDetailRoute by remember { mutableStateOf<Route?>(null) }
        LaunchedEffect(currentRoute) {
            when (currentRoute) {
                is Route.ArtistScreen,
                is Route.AlbumScreen,
                is Route.PlaylistScreen,
                is Route.TrackScreen,
                is Route.ProfileScreen,
                is Route.ShowScreen -> lastDetailRoute = currentRoute

                else -> {}
            }
        }

        val detailDestination = remember(lastDetailRoute) {
            lastDetailRoute?.let { route ->
                val (id, label, icon) = when (route) {
                    is Route.ArtistScreen -> Triple("detail_artist", "Artist", Icons.Default.Person)
                    is Route.AlbumScreen -> Triple("detail_album", "Album", Icons.Default.Album)
                    is Route.TrackScreen -> Triple("detail_album", "Track", Icons.Default.Album)

                    is Route.PlaylistScreen -> Triple(
                        "detail_playlist",
                        "Playlist",
                        Icons.AutoMirrored.Filled.QueueMusic
                    )

                    is Route.ProfileScreen -> Triple(
                        "detail_profile",
                        "Profile",
                        Icons.Default.AccountCircle
                    )

                    is Route.ShowScreen -> Triple("detail_show", "Show", Icons.Default.Podcasts)
                    else -> return@let null
                }
                NavDestination(id, label, route) { Icon(icon, contentDescription = null) }
            }
        }

        val allRoutes = remember(
            detailDestination,
            interfaceSettings.showNavbarHistory,
            interfaceSettings.navbarHistoryOnEnd
        ) {
            if (detailDestination != null && interfaceSettings.showNavbarHistory) {
                if (interfaceSettings.navbarHistoryOnEnd) routes + detailDestination
                else listOf(detailDestination) + routes
            } else routes
        }

        val onboardingViewModel: OnboardingViewModel = hiltViewModel()
        val onboardingComplete by onboardingViewModel.isComplete.collectAsStateWithLifecycle()

        OutifyTheme(
            audio = currentAudio,
            themeMode = themeMode,
            staticAccentColor = interfaceSettings.accentColor,
            pureBlack = interfaceSettings.pureBlack,
            highContrastCompat = interfaceSettings.highContrastCompat,
            content = {
                if (!onboardingComplete) {
                    OnboardingScreen(viewModel = onboardingViewModel)
                } else {
                    CompositionLocalProvider(
                        LocalDensity provides fixedDensity
                    ) {
                        SharedTransitionLayout {
                            CompositionLocalProvider(
                                LocalSharedTransitionScope provides this,
                                LocalSwipeGestureSettings provides trackSwipeSettings,
                                LocalEpisodeSwipeActionHandler provides viewModel.episodeSwipeActionHandler,
                                LocalSwipeActionHandler provides viewModel.swipeActionHandler,
                                LocalUiSettings provides interfaceSettings,
                            ) {
                                cc.tomko.outify.ui.components.ProvideOfflineState {
                                Scaffold { innerPadding ->
                                    val context = LocalContext.current
                                    val view = LocalView.current

                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(bottom = if (interfaceSettings.showSystemNavigationPadding) innerPadding.calculateBottomPadding() else 0.dp)
                                            .consumeWindowInsets(WindowInsets(bottom = innerPadding.calculateBottomPadding()))
                                    ) {
                                        val notificationPaddingBottom by animateDpAsState(
                                            targetValue = if (currentAudio != null) 168.dp
                                            else if (interfaceSettings.experimentalFloatingNav) 80.dp
                                            else 68.dp,
                                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                            label = "notificationPaddingBottom"
                                        )

                                        val isLandscape =
                                            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

                                        // Landscape has its own, next to the player.
                                        if (!isLandscape) {
                                            NavigationRoot(
                                                backStack,
                                                entryViewModelStoreProvider = entryViewModelStoreProvider,
                                                modifier = Modifier.matchParentSize(),
                                            )
                                        }

                                        PredictiveBackHandler(enabled = playerSheetState.isExpanded) { progress ->
                                            val collapsedOffset =
                                                playerSheetState.draggableState.anchors.positionOf(
                                                    PlayerSheetValue.Collapsed
                                                )
                                            var previousOffset = 0f

                                            try {
                                                progress.collect { backEvent ->
                                                    val targetOffset =
                                                        backEvent.progress * collapsedOffset
                                                    val delta = targetOffset - previousOffset
                                                    playerSheetState.draggableState.dispatchRawDelta(
                                                        delta
                                                    )
                                                    previousOffset = targetOffset
                                                }

                                                scope.launch {
                                                    playerSheetState.draggableState.animateTo(
                                                        PlayerSheetValue.Collapsed
                                                    )
                                                }
                                            } catch (e: CancellationException) {
                                                scope.launch {
                                                    playerSheetState.draggableState.animateTo(
                                                        PlayerSheetValue.Expanded
                                                    )
                                                }
                                            }
                                        }

                                        InAppNotificationHost(
                                            modifier = Modifier.matchParentSize(),
                                            maxWidthFraction = 0.92f,
                                            hostPaddingBottom = notificationPaddingBottom
                                        )

                                        GlobalPopupHost(
                                            backStack = backStack,
                                            addToQueue = { viewModel.addToQueue(it.toUriString()) },
                                            playNext = { viewModel.playNext(it.toUriString()) },
                                            startRadio = { viewModel.startRadio(it) },
                                            openRadio = {
                                                scope.launch {
                                                    val uri = viewModel.getRadioUri(it)
                                                    if (uri != null) backStack.add(Route.PlaylistScreen(uri))
                                                    else InAppNotificationController.show(context.getString(R.string.home_feed_error))
                                                }
                                            },
                                            addToPlaylist = { viewModel.addToPlaylist(it) },
                                            toggleLike = { viewModel.favorite(it.toUriString()) },
                                            isPlaylistLiked = viewModel::observeIsPlaylistLiked,

                                            addToPlaylistViewModel = addToPlaylistViewModel,
                                            createPlaylistViewModel = createPlaylistViewModel,
                                            playbackDevicesViewModel = playbackDevicesViewModel,
                                            addToWidgetViewModel = addToWidgetViewModel,
                                        )

                                        // The box above already applied the bottom inset when the setting is on.
                                        val layoutDirection = LocalLayoutDirection.current
                                        val playerPadding = PaddingValues(
                                            start = innerPadding.calculateStartPadding(layoutDirection),
                                            top = innerPadding.calculateTopPadding(),
                                            end = innerPadding.calculateEndPadding(layoutDirection),
                                            bottom = if (interfaceSettings.showSystemNavigationPadding) 0.dp
                                            else innerPadding.calculateBottomPadding(),
                                        )
                                        val onShowClick: (Episode?) -> Unit = onShowClick@{
                                            if (it == null) return@onShowClick
                                            val showUri = it.showUri
                                            if (showUri.isNotBlank()) {
                                                backStack.add(Route.ShowScreen(showUri))
                                            } else {
                                                scope.launch {
                                                    val details = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            viewModel.getEpisodeDetails(it.id)
                                                        }.getOrNull()
                                                    }
                                                    if (details != null && details.showUri.isNotBlank()) {
                                                        backStack.add(Route.ShowScreen(details.showUri))
                                                    }
                                                }
                                            }

                                            scope.launch {
                                                playerSheetState.collapse()
                                            }
                                        }

                                        if (isLandscape) {
                                            Row(modifier = Modifier.fillMaxSize()) {
                                                Box(
                                                    modifier = Modifier
                                                        .weight(3f)
                                                        .fillMaxHeight()
                                                ) {
                                                    PlayerContent(
                                                        viewModel = playerViewModel,
                                                        expansionFractionProvider = { 1f },
                                                        listState = playerListState,
                                                        paddingValues = playerPadding,
                                                        onShowQueue = { sheetState.show() },
                                                        onArtistClick = {
                                                            backStack.add(Route.ArtistScreen(it.uri))
                                                            scope.launch {
                                                                playerSheetState.collapse()
                                                            }
                                                        },
                                                        onShowClick = onShowClick,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }

                                                Box(
                                                    modifier = Modifier
                                                        .weight(7f)
                                                        .fillMaxHeight()
                                                ) {
                                                    NavigationRoot(
                                                        backStack = backStack,
                                                        entryViewModelStoreProvider = entryViewModelStoreProvider,
                                                        modifier = Modifier.fillMaxSize(),
                                                        bottomPadding = if (interfaceSettings.experimentalFloatingNav) 60.dp else 56.dp
                                                    )

                                                    InAppNotificationHost(
                                                        modifier = Modifier.fillMaxSize(),
                                                        maxWidthFraction = 0.92f,
                                                        hostPaddingBottom = notificationPaddingBottom
                                                    )

                                                    if (interfaceSettings.experimentalFloatingNav) {
                                                        FloatingOutifyBottomNav(
                                                            items = allRoutes,
                                                            selectedId = selectedId,
                                                            onItemSelected = onNavItemSelected,
                                                            showSelectedLabel = interfaceSettings.navbarShowLabel,
                                                            modifier = Modifier.align(Alignment.BottomCenter)
                                                        )
                                                    } else {
                                                        OutifyBottomNav(
                                                            items = allRoutes,
                                                            selectedId = selectedId,
                                                            onItemSelected = onNavItemSelected,
                                                            modifier = Modifier.align(Alignment.BottomCenter)
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            // Portrait mode
                                            val showBottomNav =
                                                currentAudio == null || !playerSheetState.isExpanded

                                            AnimatedVisibility(
                                                visible = currentAudio != null,
                                                enter = slideInVertically(
                                                    initialOffsetY = { fullHeight -> fullHeight }
                                                ),
                                                exit = slideOutVertically(
                                                    targetOffsetY = { fullHeight -> fullHeight }
                                                ),
                                                modifier = Modifier
                                                    .align(Alignment.BottomCenter)
                                            ) {
                                                PlayerSheet(
                                                    sheetState = playerSheetState,
                                                    listState = playerListState,
                                                    miniPlayerHeight = 88.dp,
                                                    collapsedBottomInset = 68.dp,
                                                    miniContent = { progress ->
                                                        MiniPlayer(
                                                            viewModel = miniPlayerViewModel,
                                                            onDismiss = {
                                                                miniPlayerViewModel.setAudio(null)
                                                            },
                                                            modifier = Modifier.padding(
                                                                horizontal = 12.dp,
                                                                vertical = 12.dp
                                                            ),
                                                            showQueue = { sheetState.show() },
                                                            onClick = {
                                                                scope.launch {
                                                                    Haptics.toggle(context, view)
                                                                    playerSheetState.expand()
                                                                }
                                                            }
                                                        )
                                                    },
                                                    fullContent = { progress ->
                                                        PlayerContent(
                                                            viewModel = playerViewModel,
                                                            expansionFractionProvider = { progress },
                                                            listState = playerListState,
                                                            paddingValues = playerPadding,
                                                            onShowQueue = {
                                                                sheetState.show()
                                                            },
                                                            onArtistClick = {
                                                                backStack.add(Route.ArtistScreen(it.uri))
                                                                scope.launch {
                                                                    playerSheetState.collapse()
                                                                }
                                                            },
                                                            onShowClick = onShowClick,
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                        )
                                                    }
                                                )
                                            }

                                            AnimatedVisibility(
                                                visible = showBottomNav,
                                                enter = slideInVertically(
                                                    initialOffsetY = { fullHeight -> fullHeight }
                                                ) + fadeIn(),
                                                exit = slideOutVertically(
                                                    targetOffsetY = { fullHeight -> fullHeight }
                                                ) + fadeOut(),
                                                modifier = Modifier.align(Alignment.BottomCenter),
                                            ) {
                                                if (interfaceSettings.experimentalFloatingNav) {
                                                    FloatingOutifyBottomNav(
                                                        items = allRoutes,
                                                        selectedId = selectedId,
                                                        onItemSelected = onNavItemSelected,
                                                        showSelectedLabel = interfaceSettings.navbarShowLabel,
                                                    )
                                                } else {
                                                    OutifyBottomNav(
                                                        items = allRoutes,
                                                        selectedId = selectedId,
                                                        onItemSelected = onNavItemSelected
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                if (sheetState.visible.value) {
                                    QueueBottomSheet(
                                        sheetState = sheetState.sheetState,
                                        viewModel = queueViewModel,
                                        multiQueueViewModel = multiQueueViewModel,
                                        onArtistClick = {
                                            backStack.add(Route.ArtistScreen(it.uri))
                                        },
                                        onArtworkClick = {
                                            val albumUri = it.album?.uri
                                            if (albumUri != null) {
                                                backStack.add(Route.AlbumScreen(albumUri))
                                            } else {
                                                backStack.add(Route.TrackScreen(it.uri))
                                            }
                                        },
                                        onDismissRequest = {
                                            sheetState.hide()
                                        }
                                    )
                                }
                                }
                            }
                        }
                    }
                }
            })
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        val uri = when (val route = assistContentRoute) {
            is Route.ArtistScreen -> route.artistUri.toAssistContentUri("artist")
            is Route.AlbumScreen -> route.albumUri.toAssistContentUri("album")
            is Route.PlaylistScreen -> route.playlistUri.toAssistContentUri("playlist")
            is Route.ShowScreen -> route.showUri.toAssistContentUri("show")
            is Route.TrackScreen -> route.trackUri.toAssistContentUri("track")
            is Route.LikedScreen -> "https://open.spotify.com/collection/tracks"
            else -> null
        }
        uri?.let { outContent.webUri = it.toUri() }
    }

    private fun String.toAssistContentUri(type: String): String {
        if (this.startsWith("https://open.spotify.com/")) return this
        val id = this.substringAfterLast(":")
        return "https://open.spotify.com/$type/$id"
    }

    suspend fun parseDeepLinkUriToNavKey(uri: Uri): NavKey? {
        // Launcher shortcut "Search".
        if (uri.scheme == "outify" && uri.host == "search") return Route.SearchScreen

        // spotify:x:y (opaque); older links read spotify:user:name:playlist:id
        if (uri.scheme == "spotify" && uri.host == null) {
            val parts = uri.schemeSpecificPart.orEmpty().substringBefore('?').split(":")
            return if (parts.size < 2) null else detailRoute(parts[parts.size - 2], parts.last())
        }

        // spotify://x/y
        if (uri.scheme == "spotify") return detailRoute(uri.host, uri.lastPathSegment)

        val address = if (uri.host in SPOTIFY_SHORT_LINK_HOSTS) {
            withContext(Dispatchers.IO) { SpClient().resolveShortLink(uri.toString()) }?.toUri()
        } else uri
        val (type, id) = address?.takeIf { it.host in SPOTIFY_LINK_HOSTS }
            ?.let { spotifyLinkTarget(it.pathSegments) }
            ?: return openInBrowser(address ?: uri)
        when (type) {
            "socialsession" -> return detailRoute(type, id)
            "blend" -> GlobalPopupController.show(PopupSpec.BlendJoin(id))
            else -> return detailRoute(type, id) ?: openInBrowser(address)
        }
        return null
    }

    /** A Spotify page the app does not have. Asks for the default browser: the link itself may belong to this app. */
    private fun openInBrowser(uri: Uri): NavKey? {
        if (uri.scheme != "https" && uri.scheme != "http") return null
        val view = Intent(Intent.ACTION_VIEW, uri).apply {
            selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("http", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        }
        runCatching { startActivity(view) }.onFailure { Log.w("MainActivity", "no browser for $uri", it) }
        return null
    }

    private suspend fun detailRoute(type: String?, id: String?): NavKey? {
        if (id.isNullOrBlank()) return null
        val uri = "spotify:$type:$id"
        return when (type) {
            "album" -> Route.AlbumScreen(uri)
            "artist" -> Route.ArtistScreen(uri)
            "track" -> Route.TrackScreen(uri)
            "playlist" -> Route.PlaylistScreen(uri)
            "user" -> Route.ProfileScreen(uri)
            "show" -> Route.ShowScreen(uri)
            "collection" -> if (id == "tracks") Route.LikedScreen() else null
            "search" -> Route.SearchScreen
            // A Jam invitation is a popup, not a page.
            "socialsession" -> {
                GlobalPopupController.show(PopupSpec.JamJoin(id))
                null
            }
            // An episode has no page of its own: its podcast has it in the list.
            "episode" -> withContext(Dispatchers.IO) {
                runCatching { cc.tomko.outify.core.EpisodeDetails.fromJson(SpClient().getEpisodeDetails(id)).showUri }.getOrNull()
            }?.takeIf { it.isNotBlank() }?.let { Route.ShowScreen(it) }

            else -> null
        }
    }
}
