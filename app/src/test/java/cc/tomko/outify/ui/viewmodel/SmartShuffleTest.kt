package cc.tomko.outify.ui.viewmodel

import cc.tomko.outify.playback.SmartShuffle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SmartShuffleTest {
    @Test
    fun spreadsArtistsAndKeepsEveryTrack() {
        // 6 tracks by A, 3 by B, 3 by C: plain shuffles often put several A's in a row.
        val items = (1..6).map { SmartShuffle.Item("a$it", "A") } +
            (1..3).map { SmartShuffle.Item("b$it", "B") } + (1..3).map { SmartShuffle.Item("c$it", "C") }
        fun tripleA(order: List<String>) = order.windowed(3).any { w -> w.all { it.startsWith("a") } }
        var smart = 0
        var plain = 0
        repeat(500) { seed ->
            val order = SmartShuffle.order(items, emptySet(), Random(seed))
            assertEquals(items.map { it.uri }.toSet(), order.toSet())
            assertEquals(items.size, order.size)
            if (tripleA(order)) smart++
            if (tripleA(items.map { it.uri }.shuffled(Random(seed)))) plain++
        }
        // Plain Fisher-Yates puts three A's together in roughly half of all orders.
        assertTrue("smart $smart vs plain $plain", smart * 4 < plain)
    }

    @Test
    fun recentlyHeardTracksMoveBack() {
        val items = (1..20).map { SmartShuffle.Item("t$it", "artist$it") }
        val avg = (0 until 100).map { seed ->
            SmartShuffle.order(items, setOf("t1"), Random(seed)).indexOf("t1")
        }.average()
        assertTrue("average position $avg", avg > 12)
    }
}
