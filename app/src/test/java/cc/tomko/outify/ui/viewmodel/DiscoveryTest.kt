package cc.tomko.outify.ui.viewmodel

import cc.tomko.outify.core.model.Artist
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.data.repository.DiscoveryRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryTest {
    private fun t(id: String, artist: String) =
        Track(id = id, uri = "spotify:track:$id", name = id, artists = listOf(Artist(artist, "", artist, 0)), files = emptyList())

    @Test
    fun interleaveTakesOneFromEachSourceInTurn() {
        assertEquals(listOf(1, 10, 2, 20, 3), DiscoveryRepository.interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
    }

    @Test
    fun spreadArtistsCapsTracksPerArtist() {
        val out = DiscoveryRepository.spreadArtists(listOf(t("a", "x"), t("b", "x"), t("c", "x"), t("d", "y")), 2)
        assertEquals(listOf("a", "b", "d"), out.map { it.id })
    }
}
