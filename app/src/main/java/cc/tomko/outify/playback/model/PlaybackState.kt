package cc.tomko.outify.playback.model

import cc.tomko.outify.core.connect.ConnectTarget
import cc.tomko.outify.core.model.PlayableAudio

/** OFFLINE: downloaded tracks played by the app's own player ([cc.tomko.outify.offline.OfflinePlayback]). */
enum class PlaybackOwner { UNKNOWN, LOCAL, REMOTE, OFFLINE }

/**
 * Holds current playback state
 */
data class PlaybackState(
    val owner: PlaybackOwner = PlaybackOwner.UNKNOWN,
    val localGeneration: Long = 0,
    val remoteTarget: ConnectTarget? = null,
    val deviceName: String? = null,
    val state: PlayState = PlayState.IDLE,
    val currentAudio: PlayableAudio? = null,
    val queue: List<PlayableAudio> = emptyList(),
    val queueIndex: Int = 0,
    val position: PositionInfo = PositionInfo.EMPTY,
    val playbackSpeed: Float = 1.0f,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val shuffleEnabled: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val isActiveDevice: Boolean = false,
    val volume: Int = 65_535,
    /** What the playing device allows; meaningful only while [owner] is REMOTE. */
    val remoteShuffle: Boolean = false,
    val remoteRepeat: Boolean = false,
    /** Set while the volume keys belong to another device. */
    val remoteVolume: Int? = null,
)
