package cc.tomko.outify.scrobbling

import org.junit.Assert.assertEquals
import org.junit.Test

class ListenTrackerTest {
    private val tracker = ListenTracker()

    /** Ticks once a second from [from] to [to] and returns the listens reported. */
    private fun play(from: Long, to: Long, uri: String = "a", duration: Long = 100_000, playing: Boolean = true) =
        (from..to).mapNotNull { tracker.tick(uri, playing, duration, it * 1000, 1000 + it) }

    @Test
    fun countsOnceAtHalfTheTrack() {
        assertEquals(emptyList<Long>(), play(0, 49))
        assertEquals(listOf(1000L), play(50, 99))
    }

    @Test
    fun longAndUnknownTracksCountAfterFourMinutes() {
        assertEquals(emptyList<Long>(), play(0, 239, duration = 3_600_000))
        assertEquals(listOf(1000L), play(240, 240, duration = 3_600_000))
        assertEquals(emptyList<Long>(), play(300, 539, uri = "b", duration = 0))
        assertEquals(listOf(1300L), play(540, 540, uri = "b", duration = 0))
    }

    @Test
    fun shortTracksNeverCount() {
        assertEquals(emptyList<Long>(), play(0, 120, duration = 30_000))
    }

    @Test
    fun pausedTimeDoesNotCount() {
        play(0, 30)
        play(31, 500, playing = false)
        assertEquals(emptyList<Long>(), play(501, 519))
        assertEquals(listOf(1000L), play(520, 522))
    }

    @Test
    fun skippingEarlyCountsNothingAndRestartsTheNextTrack() {
        assertEquals(emptyList<Long>(), play(0, 40))
        assertEquals(emptyList<Long>(), play(41, 90, uri = "b"))
        assertEquals(listOf(1041L), play(91, 91, uri = "b"))
    }

    @Test
    fun repeatOneCountsEveryRound() {
        assertEquals(listOf(1000L, 1100L, 1200L), play(0, 299))
    }
}
