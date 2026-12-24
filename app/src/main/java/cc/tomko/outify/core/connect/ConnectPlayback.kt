package cc.tomko.outify.core.connect

import cc.tomko.outify.data.repository.CollectionSession
import cc.tomko.outify.playback.model.RepeatMode
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class ConnectTarget(
    val session: CollectionSession,
    val runtime: Long,
    val connection: Long,
    val ownership: Long,
    val deviceId: String,
    val trackKey: String,
)

/** Catalog metadata survives playback/queue UID changes, unlike a seek command. */
internal fun ConnectTarget.metadataScope(): ConnectTarget = copy(trackKey = "")

internal data class ConnectMetadataKey(val scope: ConnectTarget, val uri: String)

internal fun ConnectPlayback.metadataKey(): ConnectMetadataKey =
    ConnectMetadataKey(target.metadataScope(), uri)

@Serializable
data class ConnectPlayback(
    val target: ConnectTarget,
    val localDeviceId: String,
    val deviceName: String,
    val uri: String,
    val durationMs: Long,
    val positionMs: Long,
    val sampledAtMs: Long,
    val speed: Double,
    val playing: Boolean,
    val buffering: Boolean,
    val shuffle: Boolean,
    val repeatContext: Boolean,
    val repeatTrack: Boolean,
    val volume: Int? = null,
    val allowed: List<String> = emptyList(),
    /** What the active device plays next; a Jam's queue is the host's. */
    val queue: List<cc.tomko.outify.core.spirc.QueueTrackDto> = emptyList(),
    /** What the active device played before, oldest first. */
    val previous: List<cc.tomko.outify.core.spirc.QueueTrackDto> = emptyList(),
) {
    val isLocal: Boolean get() = target.deviceId.isNotBlank() && target.deviceId == localDeviceId
    val isRemote: Boolean get() = target.deviceId.isNotBlank() && !isLocal
}

@Serializable
data class ConnectPlay(
    val contextUri: String,
    val trackUri: String? = null,
    val shuffle: Boolean? = null
)

@Serializable
data class ConnectCommand(
    val target: ConnectTarget,
    val action: String,
    val value: Long? = null,
    val play: ConnectPlay? = null,
    /** Everything that plays next, in order, for "set_queue". */
    val queue: List<String>? = null,
    /** The track or episode for "add_to_queue". */
    val queueUri: String? = null,
)

sealed interface PlaybackRoute {
    data object Local : PlaybackRoute
    data object Unavailable : PlaybackRoute
    data class Remote(val command: ConnectCommand) : PlaybackRoute
}

fun playbackRoute(
    localAllowed: Boolean,
    snapshot: ConnectPlayback?,
    action: String,
    value: Long? = null
): PlaybackRoute {
    if (localAllowed && snapshot?.isLocal == true) return PlaybackRoute.Local
    if (localAllowed) return PlaybackRoute.Unavailable
    return remoteCommand(snapshot, action, value)?.let { PlaybackRoute.Remote(it) }
        ?: PlaybackRoute.Unavailable
}

/** A held sample brought up to date from Soloist's own events; null keeps the old value. */
fun ConnectPlayback.withSoloist(playing: Boolean?, positionMs: Long?, uri: String?, nowMs: Long): ConnectPlayback {
    val newSong = uri != null && uri != this.uri
    return copy(
        uri = uri ?: this.uri,
        playing = playing ?: this.playing,
        // shortcut: a new song keeps the old duration until Connect is back; parse it from the event if that shows.
        positionMs = positionMs ?: if (newSong) 0 else this.positionMs,
        sampledAtMs = if (positionMs != null || newSong) nowMs else sampledAtMs,
        buffering = false,
    )
}

/** Where Soloist said it was, and when. Null position: a new song, not reported yet. */
data class SoloistPosition(val positionMs: Long?, val atMs: Long)

/**
 * The sample while Soloist's audio plays at [speed]: Spotify does not know about it and counts on
 * at normal speed, so the position comes from Soloist's own last report.
 */
fun ConnectPlayback.atSoloistSpeed(speed: Float, last: SoloistPosition?, nowMs: Long): ConnectPlayback {
    val from = last?.positionMs ?: return copy(speed = speed.toDouble())
    val position = from + if (playing) ((nowMs - last.atMs) * speed).toLong() else 0
    return copy(
        speed = speed.toDouble(), sampledAtMs = nowMs,
        positionMs = if (durationMs > 0) position.coerceIn(0, durationMs) else position,
    )
}

/** Capture the target at the gesture, before any dispatcher/debounce delay. */
fun remoteCommand(
    snapshot: ConnectPlayback?,
    action: String,
    value: Long? = null,
    queueUri: String? = null,
): ConnectCommand? {
    if (snapshot?.isRemote != true || action !in snapshot.allowed) return null
    if (action == "play") return null // Requires a validated context, not a transport-only command.
    if (action == "volume" && (value == null || value !in 0L..65535L)) return null
    if (action == "seek_to" && (value == null || value !in 0L..snapshot.durationMs)) return null
    if (action in PLAYER_SWITCHES && (value == null || value !in 0L..1L)) return null
    if (action == "add_to_queue" && queueUri.isNullOrBlank()) return null
    return ConnectCommand(snapshot.target, action, value, queueUri = queueUri)
}

private val PLAYER_SWITCHES = setOf("shuffle", "repeat_context", "repeat_track")

/** Another device (not this phone's Soloist) plays, so a queue add belongs to it. */
fun queuesOnRemoteDevice(snapshot: ConnectPlayback?, isSoloist: (String) -> Boolean): Boolean =
    snapshot?.isRemote == true && !isSoloist(snapshot.target.deviceId)

/**
 * The switches that take a device from [current] to [target], the one being turned off first.
 * Repeat-one may or may not have the context switch on, so leaving it always sets that one.
 */
fun repeatCommands(current: RepeatMode, target: RepeatMode): List<Pair<String, Long>> {
    if (current == target) return emptyList()
    return buildList {
        if (current.repeatTrack != target.repeatTrack) add("repeat_track" to target.repeatTrack.toFlag())
        if (current.repeat != target.repeat || current == RepeatMode.ONE) {
            add("repeat_context" to target.repeat.toFlag())
        }
    }.sortedBy { it.second }
}

private fun Boolean.toFlag() = if (this) 1L else 0L

/** Volume keys move a remote device by one of this many steps. */
const val REMOTE_VOLUME_STEPS = 20
private const val MAX_VOLUME = 65535

fun volumeLevel(volume: Int): Int = (volume.toDouble() * REMOTE_VOLUME_STEPS / MAX_VOLUME).roundToInt()

fun levelVolume(level: Int): Int =
    (level.coerceIn(0, REMOTE_VOLUME_STEPS).toDouble() * MAX_VOLUME / REMOTE_VOLUME_STEPS).roundToInt()

fun stepVolume(current: Int, up: Boolean): Int =
    (current + if (up) MAX_VOLUME / REMOTE_VOLUME_STEPS else -MAX_VOLUME / REMOTE_VOLUME_STEPS)
        .coerceIn(0, MAX_VOLUME)

/** The volume the keys change on another device; null: they stay with the phone. */
fun remoteKeyVolume(snapshot: ConnectPlayback, isSoloist: (String) -> Boolean): Int? =
    snapshot.volume?.takeIf { queuesOnRemoteDevice(snapshot, isSoloist) && "volume" in snapshot.allowed }

/** Track/context selection follows known ownership; it is never an implicit transfer. */
fun playbackLoadRoute(snapshot: ConnectPlayback?, play: ConnectPlay): PlaybackRoute {
    if (snapshot == null) return PlaybackRoute.Unavailable
    if (snapshot.isLocal || snapshot.target.deviceId.isBlank()) return PlaybackRoute.Local
    if ("play" !in snapshot.allowed || play.contextUri.isBlank()) return PlaybackRoute.Unavailable
    return PlaybackRoute.Remote(ConnectCommand(snapshot.target, "play", play = play))
}

fun dispatchPlaybackLoad(
    snapshot: ConnectPlayback?,
    play: ConnectPlay,
    submitRemote: (ConnectCommand) -> Boolean,
    loadLocal: () -> Boolean,
): Boolean = when (val route = playbackLoadRoute(snapshot, play)) {
    PlaybackRoute.Local -> loadLocal()
    PlaybackRoute.Unavailable -> false
    is PlaybackRoute.Remote -> submitRemote(route.command) // Failure is final, never local fallback.
}
