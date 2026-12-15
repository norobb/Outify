package cc.tomko.outify.ui.viewmodel

import cc.tomko.outify.services.SearchIntent
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchRankerTest {
    @Test
    fun tasteReordersIdenticalTitles() {
        val a = SearchRanker.Candidate("A", "Song", listOf("x"))
        val b = SearchRanker.Candidate("B", "Song", listOf("y"))
        assertEquals(listOf("B", "A"), SearchRanker.rank(listOf(a, b), "song", mapOf("y" to 2.0)))
        assertEquals(listOf("A", "B"), SearchRanker.rank(listOf(a, b), "song", emptyMap()))
    }

    @Test
    fun exactTitleBeatsLooseMatch() {
        val loose = SearchRanker.Candidate("loose", "Song Remix Live", listOf("x"))
        val exact = SearchRanker.Candidate("exact", "Song", listOf("y"))
        assertEquals("exact", SearchRanker.rank(listOf(loose, exact), "Song", emptyMap()).first())
    }

    @Test
    fun normalizeIgnoresCaseAccentsAndPunctuation() {
        assertEquals(3, SearchRanker.textMatch("Beyoncé – Halo!", "beyonce halo"))
    }

    @Test
    fun podcastIntentSearchesShowsWithCleanedQuery() {
        assertEquals("show,episode" to "Hotel Matze", SearchIntent.detect("Hotel Matze Podcast"))
        assertEquals("track,artist,album,playlist" to "Halo", SearchIntent.detect("Halo"))
    }
}
