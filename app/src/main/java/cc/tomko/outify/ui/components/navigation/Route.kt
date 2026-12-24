package cc.tomko.outify.ui.components.navigation

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.Serializable

/** A tap on the bottom bar tab that is already shown (e.g. Search clears its query). */
object TabReselect {
    val events = MutableSharedFlow<NavKey>(extraBufferCapacity = 1)
}

/** Another tap on the tab that is shown takes its list back to the top. */
@Composable
fun ScrollToTopOnReselect(route: NavKey, listState: LazyListState) {
    LaunchedEffect(route, listState) {
        TabReselect.events.collect { if (it == route) listState.animateScrollToItem(0) }
    }
}

@Serializable
sealed interface Route : NavKey {
    @Serializable
    data object HomeScreen : Route, NavKey

    @Serializable
    data object SearchScreen : Route, NavKey

    @Serializable
    data object RecommendationsScreen : Route, NavKey

    @Serializable
    data class LikedScreen(val scrollToIndex: Int = -1) : Route, NavKey

    @Serializable
    data object LibraryScreen : Route, NavKey

    @Serializable
    data class PlaylistScreen(val playlistUri: String) : Route, NavKey

    /**
     * When we know only the Track uri and want to open the Album Screen
     */
    @Serializable
    data class AlbumScreen(val albumUri: String) : Route, NavKey

    @Serializable
    data class TrackScreen(val trackUri: String) : Route, NavKey

    @Serializable
    data class ArtistScreen(val artistUri: String) : Route, NavKey

    @Serializable
    data class ProfileScreen(val profileUri: String) : Route, NavKey

    /**
     * Screen for Podcast shows
     */
    @Serializable
    data class ShowScreen(val showUri: String) : Route, NavKey

    // Settings
    @Serializable
    data object SettingsScreen : Route, NavKey

    @Serializable
    data object InterfaceSettings : Route, NavKey

    @Serializable
    data object PlaybackSettings : Route, NavKey

    @Serializable
    data object AppearanceSettings : Route, NavKey

    @Serializable
    data object GestureSettings : Route, NavKey

    @Serializable
    data object AboutScreen : Route, NavKey

    @Serializable
    data object MiscSettings : Route, NavKey

    /** Offline listening: downloaded playlists, queue and settings. */
    @Serializable
    data object DownloadsScreen : Route, NavKey

    @Serializable
    data object AlarmScreen : Route, NavKey

    @Serializable
    data object DebugScreen : Route, NavKey

    /** Outify's yearly / monthly listening recap ("Wrapped"). */
    @Serializable
    data object RecapScreen : Route, NavKey

    /** What followed users listened to. */
    @Serializable
    data object FriendActivityScreen : Route, NavKey
}