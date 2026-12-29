package cc.tomko.outify.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.tomko.outify.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FiltersBarUiTest {
    @get:Rule
    val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun holdingSelectsOnlyThatCategoryAndTappingStillToggles() {
        val shown = mutableStateListOf(true, true, true, true, true, true)
        compose.setContent {
            MaterialTheme {
                FiltersBar(
                    showTracks = shown[0], showArtists = shown[1], showAlbums = shown[2],
                    showPlaylists = shown[3], showShows = shown[4], showEpisodes = shown[5],
                    onToggleTracks = { shown[0] = it }, onToggleArtists = { shown[1] = it },
                    onToggleAlbums = { shown[2] = it }, onTogglePlaylists = { shown[3] = it },
                    onToggleShows = { shown[4] = it }, onToggleEpisodes = { shown[5] = it },
                )
            }
        }
        val artists = compose.onNodeWithText(context.getString(R.string.search_section_artists))
        val tracks = compose.onNodeWithText(context.getString(R.string.search_section_tracks))
        fun expect(vararg on: Int) =
            compose.runOnIdle { assertEquals(on.toList(), shown.indices.filter { shown[it] }) }

        artists.performTouchInput { longClick() }
        expect(1)
        // Held again: stays selected, letting go does not switch it off.
        artists.performTouchInput { longClick() }
        expect(1)
        tracks.performClick()
        expect(0, 1)
        artists.performClick()
        expect(0)
        // An unselected one, held.
        artists.performTouchInput { longClick() }
        expect(1)
    }
}
