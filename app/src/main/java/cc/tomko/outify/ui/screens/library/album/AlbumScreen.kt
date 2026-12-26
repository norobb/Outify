package cc.tomko.outify.ui.screens.library.album

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeExtendedFloatingActionButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.R
import cc.tomko.outify.data.repository.AudioDramaDetector
import cc.tomko.outify.ScreenBottomPadding
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.core.model.sharedTransitionKey
import cc.tomko.outify.core.model.toSpotifyUri
import cc.tomko.outify.fabBottomPadding
import cc.tomko.outify.ui.components.AlbumDetailSkeleton
import cc.tomko.outify.ui.components.ArtworkBackground
import cc.tomko.outify.ui.components.CollapsingHeader
import cc.tomko.outify.ui.components.CollapsingHeaderTitle
import cc.tomko.outify.ui.components.ErrorScreen
import cc.tomko.outify.ui.components.rememberCollapsingHeaderState
import cc.tomko.outify.ui.components.rows.SwipeableTrackRowConfigured
import cc.tomko.outify.ui.viewmodel.detail.AlbumDetailViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SharedTransitionScope.AlbumDetailScreen(
    viewModel: AlbumDetailViewModel,
    onBack: () -> Unit,
    artistClick: (uri: String) -> Unit,
    artworkClick: (uri: String) -> Unit,
    highlightTrackUri: String? = null,
) {
    val uiState by viewModel.uiState.collectAsState()

    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current

    when {
        uiState.isLoading -> {
            AlbumDetailSkeleton()
        }

        uiState.error != null -> {
            ErrorScreen(
                message = uiState.error!!,
                onRetry = { viewModel.retry() },
            )
        }

        uiState.album != null -> {
            val album = uiState.album!!
            val tracks = uiState.tracks
            val artworkUrl = ALBUM_COVER_URL + album.getCover(CoverSize.LARGE)?.uri
            val currentTrack by viewModel.currentAudio.collectAsState(initial = null)
            val isPlaybackPlaying by viewModel.isPlaying.collectAsState(initial = false)
            val spirc = viewModel.spirc

            val likedTracksId by viewModel.likedTrackIds.collectAsState()
            val isSaved by viewModel.isSaved.collectAsState()
            val isAudioDrama by viewModel.isAudioDrama.collectAsState()
            val dramaProgress by viewModel.audioDramaProgress.collectAsState()
            val heardBefore = dramaProgress?.takeIf { isAudioDrama }?.trackIndex ?: -1

            val lazyList = rememberLazyListState()

            val collapsingState = rememberCollapsingHeaderState()
            val atTop by remember {
                derivedStateOf {
                    lazyList.firstVisibleItemIndex == 0 &&
                            lazyList.firstVisibleItemScrollOffset == 0
                }
            }
            SideEffect { collapsingState.canExpand = atTop }
            val scope = rememberCoroutineScope()

            var highlightedUri by remember { mutableStateOf(highlightTrackUri) }

            LaunchedEffect(highlightedUri) {
                if (highlightedUri != null) {
                    delay(2500)
                    highlightedUri = null
                }
            }

            LaunchedEffect(highlightTrackUri, tracks) {
                if (highlightTrackUri != null && tracks.isNotEmpty()) {
                    val index = tracks.indexOfFirst { it.uri == highlightTrackUri }
                    if (index >= 0) {
                        lazyList.scrollToItem(index + 1)
                    }
                }
            }

            val isScrolled by remember {
                derivedStateOf {
                    lazyList.firstVisibleItemIndex > 2 ||
                            lazyList.firstVisibleItemScrollOffset > 100
                }
            }
            val showScrollToTop = isScrolled

            LaunchedEffect(lazyList.isScrollInProgress) {
                if (!lazyList.isScrollInProgress) {
                    val canExpand =
                        lazyList.firstVisibleItemIndex == 0 &&
                                lazyList.firstVisibleItemScrollOffset == 0

                    collapsingState.snapIfNeeded(canExpand)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(color = MaterialTheme.colorScheme.surface)
                    .nestedScroll(collapsingState.nestedScrollConnection)
            ) {
                val currentTopBarHeightDp =
                    with(density) { collapsingState.height.value.toDp() }

                LazyColumn(
                    state = lazyList,
                    contentPadding = PaddingValues(
                        top = currentTopBarHeightDp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                ) {
                    dramaProgress?.takeIf { isAudioDrama && !it.finished }?.let { saved ->
                        item(key = "audio_drama_resume") {
                            cc.tomko.outify.ui.components.AudioDramaResumeCard(
                                progress = saved,
                                onResume = { viewModel.resumeAudioDrama() },
                                showAlbum = false,
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                    }

                    item {
                        Text(
                            text = stringResource(if (isAudioDrama) R.string.audio_drama_chapters else R.string.search_section_tracks),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)
                        )
                    }

                    itemsIndexed(tracks, key = { _, track -> "album_song_${track.uri}" }) { index, track ->
                        val isHighlighted = track.uri == highlightedUri
                        SwipeableTrackRowConfigured(
                            // Chapter names repeat the episode title; on a drama show only what differs.
                            track = if (isAudioDrama) remember(track, album.name) {
                                track.copy(name = AudioDramaDetector.shortTitle(track.name, album.name))
                            } else track,
                            modifier = when {
                                isHighlighted -> Modifier.background(MaterialTheme.colorScheme.primaryContainer)
                                // Chapters before the saved one are heard, dimmed like played episodes.
                                index < heardBefore -> Modifier.alpha(0.55f)
                                else -> Modifier
                            },
                            currentAudio = currentTrack,
                            isPlaybackPlaying = isPlaybackPlaying,
                            onRowClick = remember(track.uri) {
                                {
                                    spirc.load(album.toSpotifyUri(), track.toSpotifyUri())
                                    highlightedUri = null
                                    viewModel.setTrack(track)
                                }
                            },
                            isLiked = track.id in likedTracksId,
                            onArtistClick = { artistClick(it.uri) },
                            onArtworkClick = { artworkClick(track.uri) }
                        )
                    }

                    item {
                        Spacer(Modifier.height(ScreenBottomPadding))
                    }
                }

                CollapsingHeader(
                    collapseFraction = collapsingState.collapseFraction,
                    headerHeight = currentTopBarHeightDp,
                    onBackPressed = onBack,
                    backgroundContent = {
                        ArtworkBackground(
                            artworkUrl = artworkUrl,
                            modifier = Modifier
                                .sharedBounds(
                                    rememberSharedContentState(album.sharedTransitionKey()),
                                    LocalNavAnimatedContentScope.current
                                )
                        )
                    },
                    titleContent = {
                        CollapsingHeaderTitle(album.name, collapsingState.collapseFraction)

                        Text(
                            text = pluralStringResource(
                                R.plurals.album_song_count,
                                tracks.size,
                                album.artists.joinToString { it.name },
                                tracks.size
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    fabContent = {
                        if (isAudioDrama) LargeExtendedFloatingActionButton(
                            onClick = { viewModel.resumeAudioDrama() },
                            shape = MaterialShapes.Cookie9Sided.toShape()
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                stringResource(R.string.audio_drama_resume),
                                Modifier.size(FloatingActionButtonDefaults.LargeIconSize)
                            )
                        } else LargeExtendedFloatingActionButton(
                            onClick = {
                                spirc.shuffleLoad(album.uri)
                            },
                            shape = MaterialShapes.Cookie9Sided.toShape()
                        ) {
                            Icon(Icons.Rounded.Shuffle, stringResource(R.string.common_shuffle), Modifier.size(FloatingActionButtonDefaults.LargeIconSize))
                        }
                    },
                    actionButtonContent = {
                        androidx.compose.foundation.layout.Row(
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                        ) {
                            FilledIconToggleButton(
                                checked = isAudioDrama,
                                onCheckedChange = { viewModel.setAudioDrama(it) },
                            ) {
                                Icon(
                                    Icons.Rounded.Headphones,
                                    contentDescription = stringResource(
                                        if (isAudioDrama) R.string.audio_drama_unmark else R.string.audio_drama_mark
                                    )
                                )
                            }
                            cc.tomko.outify.ui.components.DownloadCollectionButton(
                                uri = album.uri,
                                name = album.name,
                                coverUrl = artworkUrl,
                            )
                            FilledIconButton(onClick = { viewModel.toggleSave() }) {
                                Icon(
                                    imageVector = if (isSaved) Icons.Rounded.Favorite else Icons.Filled.FavoriteBorder,
                                    contentDescription = if (isSaved) stringResource(R.string.cd_unfavorite) else stringResource(
                                        R.string.cd_favorite
                                    )
                                )
                            }
                        }
                    }
                )

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.BottomEnd
                ) {
                    AnimatedVisibility(
                        visible = showScrollToTop,
                        enter = fadeIn() + slideInVertically(initialOffsetY = { it }),
                        exit = fadeOut() + slideOutVertically(targetOffsetY = { it })
                    ) {
                        SmallFloatingActionButton(
                            onClick = {
                                scope.launch {
                                    lazyList.scrollToItem(0)
                                }
                            },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .padding(
                                    end = 16.dp,
                                    bottom = fabBottomPadding(currentTrack != null)
                                )
                        ) {
                            Icon(
                                Icons.Default.KeyboardArrowUp,
                                contentDescription = stringResource(R.string.common_scroll_to_top)
                            )
                        }
                    }
                }
            }
        }
    }
}