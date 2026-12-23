package cc.tomko.outify.scrobbling

private const val MAX_THRESHOLD_MS = 4 * 60_000L
private const val MIN_TRACK_MS = 30_000L

/**
 * Decides when a playback counts as a listen: half the track or 4 minutes of actual
 * playing time, never for tracks of 30 seconds or less.
 */
class ListenTracker {
    private var uri: String? = null
    private var playedMs = 0L
    private var lastTickMs = 0L
    private var wasPlaying = false
    private var startedAt = 0L
    private var counted = false

    /**
     * Call on every change of track or play state and about once a second while playing.
     * [elapsedMs] is a monotonic clock, [wallSeconds] the Unix time.
     * Returns the start time of the playback the moment it becomes a listen.
     */
    fun tick(uri: String?, playing: Boolean, durationMs: Long, elapsedMs: Long, wallSeconds: Long): Long? {
        if (uri != this.uri) {
            this.uri = uri
            playedMs = 0
            wasPlaying = false
            startedAt = 0
            counted = false
        }
        if (wasPlaying) playedMs += elapsedMs - lastTickMs
        lastTickMs = elapsedMs
        wasPlaying = playing && uri != null
        if (wasPlaying && startedAt == 0L) startedAt = wallSeconds

        // Played through once more (repeat one): that is the next listen.
        if (counted && durationMs > 0 && playedMs >= durationMs) {
            playedMs -= durationMs
            startedAt = wallSeconds - playedMs / 1000
            counted = false
        }

        val threshold = when {
            durationMs <= 0 -> MAX_THRESHOLD_MS
            durationMs <= MIN_TRACK_MS -> return null
            else -> minOf(durationMs / 2, MAX_THRESHOLD_MS)
        }
        if (counted || startedAt == 0L || playedMs < threshold) return null
        counted = true
        return startedAt
    }
}
