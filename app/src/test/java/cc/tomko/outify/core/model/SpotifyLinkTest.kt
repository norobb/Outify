package cc.tomko.outify.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyLinkTest {
    private fun target(path: String) = spotifyLinkTarget(path.split("/"))

    @Test
    fun findsTheTargetInEveryFormOfAddress() {
        assertEquals("track" to "abc", target("track/abc"))
        assertEquals("album" to "abc", target("intl-de/album/abc"))
        assertEquals("track" to "abc", target("embed/track/abc/"))
        assertEquals("playlist" to "abc", target("user/someone/playlist/abc"))
        assertEquals("user" to "someone", target("user/someone"))
        assertEquals("blend" to "t0ken", target("blend/taste-match/t0ken"))
        assertEquals("collection" to "tracks", target("collection/tracks"))
        assertNull(target("download"))
        assertNull(target(""))
    }
}
