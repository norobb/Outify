package cc.tomko.outify.core.connect

import cc.tomko.outify.data.repository.CollectionSession
import cc.tomko.outify.playback.model.RepeatMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteControlTest {
    private val speaker = ConnectPlayback(
        target = ConnectTarget(CollectionSession("account", "login"), 1, 1, 1, "speaker", "key"),
        localDeviceId = "phone", deviceName = "Speaker", uri = "spotify:track:a",
        durationMs = 1000, positionMs = 0, sampledAtMs = 0, speed = 1.0, playing = true,
        buffering = false, shuffle = false, repeatContext = false, repeatTrack = false,
        volume = 30000, allowed = listOf("shuffle", "add_to_queue", "volume"),
    )
    private val soloist: (String) -> Boolean = { it == "soloist" }
    private val onSoloist = speaker.copy(target = speaker.target.copy(deviceId = "soloist"))
    private val onPhone = speaker.copy(target = speaker.target.copy(deviceId = "phone"))

    @Test
    fun switchesAndQueueAddsNeedAValueAndPermission() {
        assertEquals(1L, remoteCommand(speaker, "shuffle", 1)?.value)
        assertNull(remoteCommand(speaker, "shuffle", 2))
        assertNull(remoteCommand(speaker, "shuffle"))
        assertNull(remoteCommand(speaker, "repeat_track", 1))
        assertEquals("spotify:track:b", remoteCommand(speaker, "add_to_queue", queueUri = "spotify:track:b")?.queueUri)
        assertNull(remoteCommand(speaker, "add_to_queue"))
    }

    @Test
    fun queueAddsGoToAnotherDeviceButNotToSoloistOrThePhone() {
        assertTrue(queuesOnRemoteDevice(speaker, soloist))
        assertFalse(queuesOnRemoteDevice(onSoloist, soloist))
        assertFalse(queuesOnRemoteDevice(onPhone, soloist))
        assertFalse(queuesOnRemoteDevice(null, soloist))
    }

    @Test
    fun repeatSendsWhatDiffersAndTurnsOffFirst() {
        assertEquals(listOf("repeat_context" to 1L), repeatCommands(RepeatMode.NONE, RepeatMode.ALL))
        assertEquals(listOf("repeat_track" to 1L), repeatCommands(RepeatMode.ALL, RepeatMode.ONE))
        assertEquals(
            listOf("repeat_track" to 0L, "repeat_context" to 0L),
            repeatCommands(RepeatMode.ONE, RepeatMode.NONE),
        )
        assertEquals(
            listOf("repeat_track" to 0L, "repeat_context" to 1L),
            repeatCommands(RepeatMode.ONE, RepeatMode.ALL),
        )
        assertEquals(emptyList<Pair<String, Long>>(), repeatCommands(RepeatMode.ALL, RepeatMode.ALL))
    }

    @Test
    fun volumeKeysStepByFivePercentWithinRange() {
        assertEquals(33276, stepVolume(30000, up = true))
        assertEquals(0, stepVolume(1000, up = false))
        assertEquals(65535, stepVolume(65000, up = true))
        for (level in 0..REMOTE_VOLUME_STEPS) assertEquals(level, volumeLevel(levelVolume(level)))
    }

    @Test
    fun volumeKeysAreRemoteOnlyForAnotherDeviceWithVolumeControl() {
        assertEquals(30000, remoteKeyVolume(speaker, soloist))
        assertNull(remoteKeyVolume(onSoloist, soloist))
        assertNull(remoteKeyVolume(onPhone, soloist))
        assertNull(remoteKeyVolume(speaker.copy(volume = null), soloist))
        assertNull(remoteKeyVolume(speaker.copy(allowed = emptyList()), soloist))
    }

    @Test
    fun aSongStartsHereWhenNoDeviceHasPlaybackButNotBeforeSpotifySaidSo() {
        val play = ConnectPlay("spotify:album:a")
        val nobody = speaker.copy(target = speaker.target.copy(deviceId = ""), uri = "", playing = false)
        assertEquals(PlaybackRoute.Local, playbackLoadRoute(nobody, play))
        assertEquals(PlaybackRoute.Unavailable, playbackLoadRoute(null, play))
    }
}
