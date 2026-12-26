package cc.tomko.outify.playback

import cc.tomko.outify.core.connect.ConnectPlayback
import cc.tomko.outify.core.connect.ConnectTarget
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.data.repository.CollectionSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class NextSongPositionTest {
    @Test
    fun aLongerSongAfterATransferIsNotCutToTheFirstOnesLength() = runBlocking {
        val holder = PlaybackStateHolder()
        holder.applyConnectPlayback(
            ConnectPlayback(
                target = ConnectTarget(CollectionSession("account", "login"), 7, 4, 2, "outify", "pending"),
                localDeviceId = "outify", deviceName = "outify", uri = "spotify:track:short",
                durationMs = 150_000, positionMs = 1_000, sampledAtMs = System.currentTimeMillis(),
                speed = 1.0, playing = true, buffering = false, shuffle = false,
                repeatContext = false, repeatTrack = false, allowed = emptyList(),
            )
        )
        holder.setAudio(
            PlayableAudio(id = "long", uri = "spotify:track:long", name = "Long", covers = emptyList(), duration = 300_000)
        )
        holder.seekTo(200.seconds)
        holder.play()
        assertEquals(200, holder.estimatePosition().inWholeSeconds)
    }
}
