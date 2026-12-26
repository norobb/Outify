package cc.tomko.outify.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    @Test
    fun endsWithTheSongButNotWhenItIsSkipped() {
        assertFalse(songIsOver(null, Long.MAX_VALUE, "a", 60_000))
        assertFalse(songIsOver("a", 60_250, "a", 60_000))
        assertTrue(songIsOver("a", 700, "a", 450))
        // Moved on by itself, a crossfade early.
        assertTrue(songIsOver("a", 12_000, "b", 200_000))
        assertFalse(songIsOver("a", 90_000, "b", 200_000))
    }
}
