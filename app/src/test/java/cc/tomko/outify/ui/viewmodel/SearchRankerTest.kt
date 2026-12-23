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
    fun germanSpellingsAndSymbolsMatch() {
        assertEquals(1, SearchRanker.textMatch("Die drei ???: und das weiße Auge", "drei fragezeichen weisse auge"))
        assertEquals(2, SearchRanker.textMatch("Fünf Freunde", "fuenf"))
        assertEquals(2, SearchRanker.textMatch("Fünf Freunde", "fünf"))
    }

    @Test
    fun artistAndTitleTogetherMatchInAnyOrder() {
        val hello = SearchRanker.Candidate("hello", "Hello", listOf("x"), listOf("Adele"))
        assertEquals(3, SearchRanker.match(hello, "adele hello"))
        assertEquals(3, SearchRanker.match(hello, "hello adele"))
        assertEquals(1, SearchRanker.match(
            SearchRanker.Candidate("b", "Bohemian Rhapsody", listOf("q"), listOf("Queen")), "bohemian queen"
        ))
        // The artist's name alone says nothing about a song.
        assertEquals(0, SearchRanker.match(hello, "adele"))
        assertEquals(0, SearchRanker.match(hello, "adele skyfall"))
    }

    @Test
    fun podcastIntentSearchesShowsWithCleanedQuery() {
        assertEquals("show,episode" to "Hotel Matze", SearchIntent.detect("Hotel Matze Podcast"))
        assertEquals("track,artist,album,playlist" to "Halo", SearchIntent.detect("Halo"))
        assertEquals("show,episode" to "Hotel Matze", SearchIntent.detect("Hotel Matze Folge"))
        assertEquals("album" to "drei fragezeichen folge 241", SearchIntent.detect("drei fragezeichen folge 241"))
    }
}
