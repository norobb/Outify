package cc.tomko.outify.scrobbling

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ScrobblerTest {
    @Test
    fun `tracking does not wait for the backlog`() = runTest {
        var trackedAt = -1L
        sendAndTrack(send = { delay(100_000) }, track = { trackedAt = currentTime })
        assertEquals(0L, trackedAt)
    }
}
