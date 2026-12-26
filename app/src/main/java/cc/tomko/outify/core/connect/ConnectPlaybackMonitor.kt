package cc.tomko.outify.core.connect

import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.toPlayableAudio
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.data.repository.CollectionSessionState
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.soloist.SoloistAudio
import cc.tomko.outify.soloist.SoloistManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Samples native Dealer cache only. Metadata never stalls ownership/transport updates. */
@Singleton
class ConnectPlaybackMonitor @Inject constructor(
    private val client: SpClient,
    private val json: Json,
    private val metadata: Metadata,
    private val sessions: CollectionSessionState,
    private val holder: PlaybackStateHolder,
) {
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val _snapshot = MutableStateFlow<ConnectPlayback?>(null)
    val snapshot: StateFlow<ConnectPlayback?> = _snapshot.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private var started = false
    private val epoch = java.util.concurrent.atomic.AtomicLong()
    private val commandMutex = Mutex()
    /** The sample is kept from before Connect was lost; Soloist's socket keeps it current. */
    private var held = false
    private var soloistPosition: SoloistPosition? = null

    fun start(ready: StateFlow<Boolean>) {
        if (started) return
        started = true
        SoloistManager.onPlayback = { playing, positionMs, uri ->
            scope.launch {
                val current = snapshot.value
                if (positionMs != null) soloistPosition = SoloistPosition(positionMs, System.currentTimeMillis())
                else if (playing != null || uri != null && uri != current?.uri) soloistPosition = null
                if (held && current != null) {
                    publish(current.withSoloist(playing, positionMs, uri, System.currentTimeMillis()))
                }
            }
        }
        // Soloist stopped or handed playback on while the sample was held: nothing to keep.
        scope.launch {
            SoloistManager.state.collect { if (held && !(it.running && it.active)) clear() }
        }
        scope.launch {
            combine(ready, sessions.current) { usable, lease -> usable to lease }
                .collectLatest { (usable, lease) ->
                    // A rebuild drops the lease too; Soloist has its own sign-in and plays on.
                    lose()
                    if (!usable || lease == null) return@collectLatest
                    while (isActive) {
                        try {
                            val readEpoch = epoch.get()
                            val next = withContext(Dispatchers.IO) {
                                json.decodeFromString<ConnectPlayback>(requireNotNull(client.getConnectPlayback()))
                            }
                            currentCoroutineContext().ensureActive()
                            if (!ready.value || readEpoch != epoch.get() || sessions.current.value != lease
                                || next.target.session != lease.session
                                // No device has playback: a sample too, or nothing could be started here.
                                || next.target.deviceId.isBlank() && soloistPlaysOn()
                            ) {
                                lose()
                            } else {
                                held = false
                                publish(next)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            lose()
                        }
                        delay(500)
                    }
                }
        }
        scope.launch {
            hydrateConnectMetadata(
                snapshot,
                holder,
                resolve = { uri ->
                    withContext(Dispatchers.IO) {
                        if (uri.startsWith("spotify:track:")) {
                            metadata.getTrackMetadata(listOf(uri)).firstOrNull()?.toPlayableAudio()
                        } else {
                            metadata.getEpisodeMetadata(uri)?.toPlayableAudio()
                        }
                    }
                },
                onFailure = { error ->
                    android.util.Log.w(
                        "ConnectPlayback",
                        "Now-playing metadata lookup failed; will retry",
                        error
                    )
                })
        }
    }

    /** Plays Soloist's audio at [speed]. false: another device has playback. */
    fun setSoloistSpeed(speed: Float): Boolean {
        if (!SoloistManager.drivesLocally(snapshot.value?.target?.deviceId)) return false
        soloistPosition = null
        SoloistAudio.speed = speed
        SoloistManager.command("get_state") // answers with the position to count from
        return true
    }

    private fun publish(sample: ConnectPlayback) {
        val speed = SoloistAudio.speed
        val next = if (speed == 1f || !SoloistManager.isSoloistDevice(sample.target.deviceId)) sample
        else sample.atSoloistSpeed(speed, soloistPosition, System.currentTimeMillis())
        holder.applyConnectPlayback(next)
        _snapshot.value = next
    }

    /**
     * Connect has nothing to say (poll failed, librespot rebuilding, no active device).
     * Soloist is its own process and plays on: keep the player while it has playback.
     */
    private fun lose() {
        if (soloistPlaysOn()) {
            if (!held) SoloistManager.command("get_state")
            held = true
        } else clear()
    }

    private fun soloistPlaysOn(): Boolean {
        val soloist = SoloistManager.state.value
        return SoloistManager.drivesLocally(snapshot.value?.target?.deviceId) && soloist.running && soloist.active
    }

    fun clear() {
        held = false
        epoch.incrementAndGet()
        _snapshot.value = null
        _error.value = null
        holder.connectUnavailable()
    }

    fun capture(action: String, value: Long? = null, queueUri: String? = null): ConnectCommand? =
        remoteCommand(snapshot.value, action, value, queueUri)

    /**
     * Appends [uris] to the playing device's queue, one by one in order. Stops at the first
     * failure and never repeats a request that may have arrived (that would add a song twice).
     * false: the device takes no queue additions.
     */
    fun addToQueue(uris: List<String>): Boolean {
        val first = uris.firstOrNull()?.let { capture("add_to_queue", queueUri = it) } ?: return false
        if (sessions.current.value?.session != first.target.session) return false
        val requestEpoch = epoch.get()
        scope.launch {
            var target = first.target
            try {
                _error.value = null
                commandMutex.withLock {
                    withContext(Dispatchers.IO) {
                        for (uri in uris) {
                            target = send(first.copy(target = target, queueUri = uri), requestEpoch)
                                ?: break
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _error.value = error.message
            }
        }
        return true
    }

    /** Sends one command. Returns the target it reached; null: it no longer applies. */
    private fun send(command: ConnectCommand, requestEpoch: Long): ConnectTarget? {
        check(requestEpoch == epoch.get() && sessions.current.value?.session == command.target.session) {
            "Playback session changed before remote command"
        }
        try {
            check(client.sendConnectCommand(json.encodeToString(command))) { "Remote command rejected" }
            return command.target
        } catch (error: IllegalStateException) {
            if (!refusedBeforeSending(error)) throw error
            // The target moved on between the 500 ms sample and the gesture
            // (a reconnect, Soloist restarting, a transfer). Nothing was sent:
            // aim once more at the device that has playback now.
            val again = retarget(command) ?: return null
            check(client.sendConnectCommand(json.encodeToString(again))) { "Remote command rejected" }
            return again.target
        }
    }

    /**
     * Replaces the queue behind [playing] and waits for the answer. Right after a load the player
     * still builds its own queue and refuses an edit of the previous one; replacing the whole
     * queue is safe to repeat with the next sample.
     */
    suspend fun replaceQueue(playing: String, uris: List<String>): Boolean {
        repeat(5) { attempt ->
            if (attempt > 0) delay(700)
            val command = capture("set_queue")?.takeIf { snapshot.value?.uri == playing } ?: return@repeat
            val sent = commandMutex.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        client.sendConnectCommand(json.encodeToString(command.copy(queue = uris)))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        android.util.Log.i("ConnectPlayback", "queue refused, attempt ${attempt + 1}: ${error.message}")
                        false
                    }
                }
            }
            if (sent) return true
        }
        return false
    }

    /** true means queued, not confirmed. Dealer state remains authoritative. No retries. */
    fun submit(command: ConnectCommand): Boolean {
        val current = snapshot.value ?: return false
        soloistLocal(command, current)?.let { return it }
        val validCommand = if (command.action == "play") {
            command.play != null && playbackLoadRoute(current, command.play) is PlaybackRoute.Remote
        } else remoteCommand(current, command.action, command.value, command.queueUri) != null
        if (current.target != command.target || !current.isRemote
            || sessions.current.value?.session != command.target.session
            || !validCommand
        ) return false
        val requestEpoch = epoch.get()
        scope.launch {
            try {
                _error.value = null
                commandMutex.withLock {
                    withContext(Dispatchers.IO) { send(command, requestEpoch) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // A failure can follow delivery. Never retry Next or fall back to local Play.
                // A stale target after the one retry is no error worth a toast: the new
                // state shows up with the next sample.
                if (snapshot.value?.target == command.target && !refusedBeforeSending(error)) {
                    _error.value = error.message
                }
            }
        }
        return true
    }

    /**
     * The in-app Soloist player has playback: the command goes to it over its local
     * WebSocket, not through Spotify's servers (no stale-target refusals either, since the
     * phone is the device). null: not for Soloist, or no local counterpart; take Spotify's route.
     */
    private fun soloistLocal(command: ConnectCommand, current: ConnectPlayback): Boolean? {
        val device = command.target.deviceId
        if (current.target.deviceId != device || !SoloistManager.drivesLocally(device)) return null
        if (!held && sessions.current.value?.session != command.target.session) return false
        val play = command.play
        val sent = when {
            // Soloist's play takes only a URI: a start track still goes through Spotify.
            // Shuffle is a player option there, set before the context starts.
            command.action == "play" -> {
                if (play == null || play.trackUri != null || play.contextUri.isBlank()) return null
                play.shuffle?.let { if (!SoloistManager.setShuffle(it)) return null }
                SoloistManager.playUri(play.contextUri)
            }
            command.action == "volume" -> return SoloistManager.control("volume", command.value)
            else -> SoloistManager.control(command.action, command.value)
        }
        if (!sent) return null
        _error.value = null
        holder.applySoloistCommand(device, command.action, command.value)
        return true
    }

    /** The native guard refused it before any request: the sample was stale (remote_playback.rs). */
    private fun refusedBeforeSending(error: Throwable): Boolean {
        val message = error.message ?: return false
        return "Playback device changed" in message || "Track changed before" in message
    }

    /** [command] for a fresh sample, or null when it no longer applies (playback went local or away). */
    private fun retarget(command: ConnectCommand): ConnectCommand? {
        if (command.action == "seek_to") return null // a position in a song that may be gone
        val fresh = runCatching {
            json.decodeFromString<ConnectPlayback>(requireNotNull(client.getConnectPlayback()))
        }.getOrNull() ?: return null
        if (fresh.target.session != command.target.session) return null
        if (command.action == "set_queue") return command.copy(target = fresh.target).takeIf {
            // Only while the same song plays; its key is playback|uid|uri.
            it.target != command.target && remoteCommand(fresh, command.action) != null
                && fresh.uri == command.target.trackKey.substringAfterLast('|')
        }
        val again = if (command.action == "play") {
            val play = command.play ?: return null
            (playbackLoadRoute(fresh, play) as? PlaybackRoute.Remote)?.command
        } else remoteCommand(fresh, command.action, command.value, command.queueUri)
        return again?.takeIf { it.target != command.target }
    }
}
