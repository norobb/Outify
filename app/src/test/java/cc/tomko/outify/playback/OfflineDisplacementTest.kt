package cc.tomko.outify.playback

import cc.tomko.outify.core.connect.ConnectPlayback
import cc.tomko.outify.core.connect.ConnectTarget
import cc.tomko.outify.data.repository.CollectionSession
import cc.tomko.outify.playback.model.RepeatMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineDisplacementTest {
    private fun sample(device: String, playing: Boolean) = ConnectPlayback(
        target = ConnectTarget(CollectionSession("account", "login"), 7, 4, 2, device, "pending"),
        localDeviceId = "outify", deviceName = device, uri = "spotify:track:abc",
        durationMs = 180000, positionMs = 1_000, sampledAtMs = System.currentTimeMillis(),
        speed = 1.0, playing = playing, buffering = false, shuffle = false,
        repeatContext = false, repeatTrack = false, allowed = emptyList(),
    )

    private fun PlaybackStateHolder.playDownload() {
        applyOffline(null, true, false, 0, 180_000, false, RepeatMode.NONE, 1f)
        offlineSince = 0 // past the grace period after offline playback starts
    }

    @Test
    fun deviceAlreadyPlayingWhenTheNetworkReturnsLeavesTheDownloadPlaying() {
        val holder = PlaybackStateHolder()
        holder.applyConnectPlayback(sample("pc", playing = false))
        holder.playDownload()
        holder.connectUnavailable()
        holder.applyConnectPlayback(sample("pc", playing = true))
        assertTrue(holder.offlineActive)
    }

    @Test
    fun deviceAlreadyPlayingAfterAnOfflineStartLeavesTheDownloadPlaying() {
        val holder = PlaybackStateHolder()
        holder.playDownload()
        holder.applyConnectPlayback(sample("pc", playing = true))
        assertTrue(holder.offlineActive)
    }

    @Test
    fun deviceSeenStartingTakesThePlayer() {
        val holder = PlaybackStateHolder()
        holder.playDownload()
        holder.applyConnectPlayback(sample("pc", playing = false))
        holder.applyConnectPlayback(sample("pc", playing = true))
        assertFalse(holder.offlineActive)
    }

    @Test
    fun thisPhonePlayingInTheFirstSampleTakesThePlayer() {
        val holder = PlaybackStateHolder()
        holder.playDownload()
        holder.applyConnectPlayback(sample("outify", playing = true))
        assertFalse(holder.offlineActive)
    }
}
