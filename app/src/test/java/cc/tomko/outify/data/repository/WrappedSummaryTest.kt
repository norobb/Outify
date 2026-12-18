package cc.tomko.outify.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WrappedSummaryTest {
    @Test
    fun parsesTheShareText() {
        val s = WrappedSummary.parse(
            "My year in music. Top artists: Artist One, Artist Two. Top songs: Song One, 1, 2 Step, Song Three. " +
                "Minutes listened: 1,234. Top genre: Pop."
        )!!
        assertEquals(listOf("Artist One", "Artist Two"), s.artists)
        assertEquals(listOf("Song One", "1, 2 Step", "Song Three"), s.songs)
        assertEquals("1,234", s.minutes)
        assertEquals("Pop", s.genre)
    }

    @Test
    fun unknownFormatIsNull() = assertNull(WrappedSummary.parse("Something else"))
}
