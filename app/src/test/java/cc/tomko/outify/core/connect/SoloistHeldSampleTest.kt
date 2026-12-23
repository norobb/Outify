package cc.tomko.outify.core.connect

import cc.tomko.outify.data.repository.CollectionSession
import org.junit.Assert.assertEquals
import org.junit.Test

class SoloistHeldSampleTest {
    private val sample = ConnectPlayback(
        target = ConnectTarget(CollectionSession("account", "login"), 7, 4, 2, "soloist", "pending"),
        localDeviceId = "outify", deviceName = "Soloist", uri = "spotify:track:a",
        durationMs = 180_000, positionMs = 90_000, sampledAtMs = 1, speed = 1.0, playing = true,
        buffering = false, shuffle = false, repeatContext = false, repeatTrack = false,
    )

    @Test
    fun eventsChangeOnlyWhatTheyCarry() {
        val paused = sample.withSoloist(false, null, null, 5)
        assertEquals(sample.copy(playing = false), paused)
        val next = sample.withSoloist(null, null, "spotify:track:b", 5)
        assertEquals(sample.copy(uri = "spotify:track:b", positionMs = 0, sampledAtMs = 5), next)
        val seek = sample.withSoloist(null, 1_000, null, 5)
        assertEquals(sample.copy(positionMs = 1_000, sampledAtMs = 5), seek)
    }

    @Test
    fun atAnotherSpeedThePositionCountsFromSoloistsOwnReport() {
        val last = SoloistPosition(10_000, atMs = 1_000)
        assertEquals(13_000, sample.atSoloistSpeed(1.5f, last, nowMs = 3_000).positionMs)
        assertEquals(10_000, sample.copy(playing = false).atSoloistSpeed(1.5f, last, 3_000).positionMs)
        assertEquals(180_000, sample.atSoloistSpeed(2f, last, 900_000).positionMs)
        assertEquals(sample.copy(speed = 1.5), sample.atSoloistSpeed(1.5f, null, 3_000))
    }
}
