package cc.tomko.outify.core.spirc

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import cc.tomko.outify.core.RadioResult
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.connect.ConnectCommand
import cc.tomko.outify.core.connect.queuesOnRemoteDevice
import cc.tomko.outify.core.connect.repeatCommands
import cc.tomko.outify.core.connect.stepVolume
import cc.tomko.outify.playback.model.PlaybackOwner
import cc.tomko.outify.core.jam.JamClient
import cc.tomko.outify.core.connect.ConnectPlay
import cc.tomko.outify.core.connect.ConnectPlaybackMonitor
import cc.tomko.outify.core.connect.PlaybackRoute
import cc.tomko.outify.core.connect.dispatchPlaybackLoad
import cc.tomko.outify.core.connect.playbackRoute
import cc.tomko.outify.core.model.DevicesResponse
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.data.repository.SavedQueueRepository
import cc.tomko.outify.data.repository.SettingsRepository
import cc.tomko.outify.offline.OfflinePlayback
import cc.tomko.outify.playback.model.RepeatMode
import cc.tomko.outify.playback.PlaybackStateHolder
import cc.tomko.outify.services.PlaybackService
import cc.tomko.outify.soloist.SoloistManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.DurationUnit
import kotlin.time.toDuration

private const val TAG = "SpircWrapper"

@Serializable
data class QueueTrackDto(
    val uri: String,
    @SerialName("is_queue") val isQueue: Boolean
)

@Singleton
class SpircWrapper @Inject constructor(
    @ApplicationContext val context: Context,
    private val playbackStateHolder: PlaybackStateHolder,
    private val spClient: SpClient,
    private val settingsRepository: SettingsRepository,
    private val savedQueueRepository: SavedQueueRepository,
    private val json: Json,
    val connectPlayback: ConnectPlaybackMonitor,
    private val jam: JamClient,
    private val offlinePlaybackProvider: dagger.Lazy<OfflinePlayback>,
) : ISpircWrapper {
    /** Downloaded tracks, played without Spotify; see [OfflinePlayback]. */
    val offline: OfflinePlayback get() = offlinePlaybackProvider.get()

    /** Offline playback owns the player: controls go there. */
    private val offlineActive: Boolean get() = playbackStateHolder.offlineActive

    /**
     * Serves a play request from downloads when offline (or downloads preferred).
     * null: take the normal route (offline playback, if any, is stopped first).
     */
    private fun loadOffline(contextUri: String?, trackUri: String?, shuffle: Boolean): Boolean? {
        // The others in a Jam hear only what Spotify plays.
        val shared = jam.state.value != null && !offline.isOfflineNetwork
        if (shared || !offline.shouldHandle(contextUri, trackUri, isUsable)) {
            if (offlineActive) offline.stop()
            return null
        }
        if (!offlineActive && playbackStateHolder.state.value.isPlaying && !offline.isOfflineNetwork) {
            runCatching { playerPause() }
        }
        scope.launch {
            if (!offline.play(contextUri, trackUri, shuffle)) {
                android.widget.Toast.makeText(
                    context, cc.tomko.outify.R.string.offline_not_downloaded, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        return true
    }

    val scope = CoroutineScope(
        Dispatchers.Main.immediate + SupervisorJob()
    )

    private val _isUsable = MutableStateFlow(false)

    /**
     * Whether playback commands may be forwarded to the native runtime.
     */
    val isUsable: Boolean
        get() = _isUsable.value

    val isUsableFlow: StateFlow<Boolean> = _isUsable.asStateFlow()

    /** Mirrors the autoplay setting so native calls don't have to suspend on DataStore. */
    @Volatile
    private var autoplayEnabled = true

    init {
        connectPlayback.start(isUsableFlow)
        // Spotify's ProductInfo packet replaces all session attributes (librespot core/session.rs),
        // so the autoplay attribute is re-applied on every setting change and track change;
        // librespot reads it on load and when fewer than two tracks are left.
        scope.launch {
            kotlinx.coroutines.flow.combine(
                settingsRepository.autoplay,
                playbackStateHolder.state.map { it.currentAudio?.uri }.distinctUntilChanged(),
            ) { enabled, _ -> enabled }.collect { enabled ->
                autoplayEnabled = enabled
                if (_isUsable.value) applyAutoplay(enabled)
            }
        }
        scope.launch {
            playbackStateHolder.state.map { it.owner to (it.currentAudio != null) }
                .distinctUntilChanged()
                .collect { (_, hasAudio) ->
                    if (hasAudio) try {
                        startPlaybackService()
                    } catch (error: IllegalStateException) {
                        Log.d(TAG, "Cannot start media session from background", error)
                    }
                }
        }
        scope.launch {
            connectPlayback.error.collect { error ->
                if (error != null) android.widget.Toast.makeText(
                    context,
                    // Native errors read "Permission denied { ... }": the device or Spotify refuses.
                    if (error.startsWith("Permission denied")) context.getString(cc.tomko.outify.R.string.connect_not_allowed)
                    else error,
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    /** null selects the local branch; false rejects unknown/restricted ownership. */
    private fun routeRemote(action: String, value: Long? = null): Boolean? {
        return when (val route = playbackRoute(
            playbackStateHolder.localPlaybackAllowed,
            connectPlayback.snapshot.value, action, value
        )) {
            PlaybackRoute.Local -> null
            PlaybackRoute.Unavailable -> false
            is PlaybackRoute.Remote -> {
                if (route.command.target != playbackStateHolder.state.value.remoteTarget) false
                else connectPlayback.submit(route.command)
            }
        }
    }

    /**
     * In a Jam the queue is the host's player queue and tracks go in through the Jam.
     * null: not in a Jam. Guests may add; removing or reordering is not supported.
     */
    private fun queueInJam(uris: List<String>): Boolean? {
        if (jam.state.value == null) return null
        if (uris.isEmpty()) return false
        scope.launch(Dispatchers.IO) {
            try {
                uris.forEach { jam.addToQueue(it) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "add to the Jam queue failed: ${error.message}")
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(cc.tomko.outify.R.string.jam_queue_failed, error.message ?: "?"),
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        return true
    }

    /**
     * Appends [uris] to the in-app Soloist player's queue. null: Soloist is off, take the normal
     * route. false: it is on but cannot take the tracks; hidden librespot must not be edited or
     * activated instead. While Soloist has playback the tracks go over its local socket; otherwise
     * (socket not up yet) they go through Spotify Connect to the Soloist device, in the background.
     */
    private fun queueOnSoloist(uris: List<String>): Boolean? {
        if (!SoloistManager.isEnabled()) return null
        if (uris.isEmpty()) return false
        if (soloistDevice() != null) return uris.all { SoloistManager.addToQueue(it) }
        val deviceId = SoloistManager.state.value.takeIf { it.ready }?.deviceId ?: return false
        scope.launch(Dispatchers.IO) {
            if (!addAllToQueue(deviceId, uris, spClient::addToQueueOnDevice)) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(cc.tomko.outify.R.string.soloist_play_failed, "could not add to the queue"),
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        return true
    }

    /** null: no other device plays, take the Soloist or local route. */
    private fun queueOnOtherDevice(uris: List<String>): Boolean? =
        if (queuesOnRemoteDevice(connectPlayback.snapshot.value, SoloistManager::isSoloistDevice)) {
            connectPlayback.addToQueue(uris)
        } else null

    /** Sends [commands] to the playing device and shows [shown] at once; all or none are allowed. */
    private fun switchOnRemote(
        commands: List<Pair<String, Long>>,
        shown: String,
        value: Long? = null,
        repeat: RepeatMode? = null,
    ): Boolean {
        val captured = commands.map { (action, v) -> connectPlayback.capture(action, v) ?: return false }
        if (!captured.all(connectPlayback::submit)) return false
        captured.firstOrNull()?.let {
            playbackStateHolder.applySoloistCommand(it.target.deviceId, shown, value, repeat)
        }
        return true
    }

    /** One volume key press on another device. false: the keys belong to the phone. */
    fun stepRemoteVolume(up: Boolean): Boolean {
        val state = playbackStateHolder.state.value
        val current = state.remoteVolume?.takeIf { state.owner == PlaybackOwner.REMOTE } ?: return false
        setRemoteVolume(stepVolume(current, up))
        return true
    }

    fun setRemoteVolume(volume: Int) {
        switchOnRemote(listOf("volume" to volume.toLong()), "volume", volume.toLong())
    }

    /**
     * Replaces what plays after [playingTrackUri] on the device that has playback (Soloist or
     * another one). null: this phone's librespot has it, or nobody.
     */
    private fun replaceRemoteQueue(uris: List<String>, playingTrackUri: String?): Boolean? {
        val current = connectPlayback.snapshot.value?.takeIf { it.isRemote } ?: return null
        if (playingTrackUri != current.uri) return false // edited for a song that is over
        val command = connectPlayback.capture("set_queue") ?: return false
        return connectPlayback.submit(command.copy(queue = uris))
    }

    /** Playback speed on this phone, whichever of its players has playback. */
    fun setSpeed(speed: Float) {
        if (offlineActive) offline.setSpeed(speed)
        else if (!connectPlayback.setSoloistSpeed(speed)) playbackStateHolder.setSpeed(speed)
    }

    /** The in-app Soloist player's device id while it has playback and its local socket is up. */
    private fun soloistDevice(): String? =
        connectPlayback.snapshot.value?.target?.deviceId?.takeIf { SoloistManager.drivesLocally(it) }

    fun submitRemote(command: ConnectCommand): Boolean = connectPlayback.submit(command)

    /**
     * Starts [play] on the in-app Soloist player when it is ready and no other
     * device is playing. null: not applicable, take the normal route.
     */
    private fun loadOnSoloist(play: ConnectPlay): Boolean? {
        if (!SoloistManager.isEnabled()) return null
        // A remote device is active (another one, or Soloist itself): the remote route drives it.
        if (connectPlayback.snapshot.value?.isRemote == true) return null
        SoloistManager.ensureService()
        val body = json.encodeToString(play)
        scope.launch(Dispatchers.IO) {
            val result = playOnSoloist(
                state = SoloistManager.state,
                remoteDeviceId = { connectPlayback.snapshot.value?.takeIf { it.isRemote }?.target?.deviceId },
                playOnDevice = { spClient.playOnDevice(it, body) },
            )
            val failure = when (result) {
                SoloistPlayResult.NotReady -> context.getString(cc.tomko.outify.R.string.soloist_not_ready)
                is SoloistPlayResult.Failed -> result.error ?: "?"
                else -> return@launch
            }
            Log.w(TAG, "play on Soloist: $result")
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(
                    context,
                    context.getString(cc.tomko.outify.R.string.soloist_play_failed, failure),
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
        return true
    }

    /** Tells the user when Spotify refused librespot the audio key (librespot #1649). */
    private fun watchAudioKey() {
        scope.launch(Dispatchers.IO) {
            delay(8_000)
            if (runCatching { spClient.audioKeyRefused() }.getOrDefault(false)) {
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        cc.tomko.outify.R.string.toast_audio_key_refused,
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    /** Reflects a lifecycle state published by [SpircController]. */
    fun onStateChanged(state: SpircState) {
        _isUsable.value = state.isUsable
        // Spotify's attribute push at login would otherwise decide continuous playback.
        if (state == SpircState.Ready) applyAutoplay(autoplayEnabled)
    }

    /** Without a network Spotify never gets ready, but downloads and stored data are there. */
    suspend fun awaitUsable(timeoutMs: Long = 30_000): Boolean =
        offline.isOfflineNetwork || withTimeoutOrNull(timeoutMs) { isUsableFlow.first { it } } != null

    /** Whether a load can be routed: Spotify has also said which device, if any, has playback. */
    val isPlayable: Boolean get() = isUsable && connectPlayback.snapshot.value != null

    /** Like [awaitUsable], until [isPlayable]: right after a start a load would still be refused. */
    suspend fun awaitPlayable(timeoutMs: Long = 30_000): Boolean =
        offline.isOfflineNetwork || withTimeoutOrNull(timeoutMs) {
            isUsableFlow.combine(connectPlayback.snapshot) { usable, sample -> usable && sample != null }.first { it }
        } != null

    /**
     * For entry points that may cold-start the process (voice, launcher shortcut): waits until
     * Spirc is ready instead of dropping the command, and never lets it crash the process.
     * If Spotify stays away, [block] runs all the same: downloads play without it, the rest fails.
     */
    fun runWhenUsable(tag: String, block: suspend () -> Unit) {
        scope.launch(Dispatchers.IO) {
            if (!awaitPlayable()) Log.w(TAG, "$tag: Spirc not ready in time")
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$tag failed", e)
            }
        }
    }

    /** An older native library (built before setAutoplay existed) must not crash the app. */
    fun applyAutoplay(enabled: Boolean): Boolean = try {
        Spirc.setAutoplay(enabled)
    } catch (e: UnsatisfiedLinkError) {
        Log.w(TAG, "native library lacks setAutoplay; rebuild librespot-ffi", e)
        false
    }

    @Synchronized
    private fun playByUser() {
        playbackStateHolder.playbackIntent.playByUser()
        playbackStateHolder.restorePlayer()
        Spirc.setPlaybackPaused(false)
    }

    /** Focus changes must not be mistaken for an explicit Play/Pause action. */
    @Synchronized
    fun pauseForAudioFocus() {
        if (!playbackStateHolder.localPlaybackAllowed) return
        playbackStateHolder.playbackIntent.pauseForAudioFocus()
        Spirc.setPlaybackPaused(true)
        scope.launch { playbackStateHolder.setPlaying(false) }
        if (isUsable) Spirc.playerPause()
    }

    @Synchronized
    fun resumeAfterAudioFocus(): Boolean {
        if (!playbackStateHolder.localPlaybackAllowed) return false
        if (!playbackStateHolder.playbackIntent.resumeAfterAudioFocus()) return false
        Spirc.setPlaybackPaused(false)
        return isUsable && Spirc.playerPlay()
    }

    @Synchronized
    fun enforcePause() {
        if (!playbackStateHolder.localPlaybackAllowed) return
        if (playbackStateHolder.playbackIntent.canPlay) return
        Spirc.setPlaybackPaused(true)
        if (isUsable) Spirc.playerPause()
    }

    override fun shutdown() {
        // Native teardown publishes no callback, so drop the gate here or the
        // wrapper would keep reporting itself as usable.
        _isUsable.value = false
        connectPlayback.clear()
        Spirc.shutdown()
    }

    override suspend fun startRadio(trackUri: OutifyUri, shuffle: Boolean): Boolean {
        val generation = playbackStateHolder.playbackIntent.state.value.generation
        val target = connectPlayback.snapshot.value?.target ?: return false
        return withContext(Dispatchers.IO) {
            val jsonResult =
                spClient.getRadioForTrack(trackUri.toUriString()) ?: return@withContext false
            val result: RadioResult = json.decodeFromString(jsonResult)

            if (result.total == 0 || result.mediaItems.isEmpty()) {
                return@withContext false
            }

            val playlistUri = result.mediaItems.first().uri
            val uri = OutifyUri.fromUriString(playlistUri)

            synchronized(this@SpircWrapper) {
                // Fetching a radio can outlive a subsequent user pause or selection.
                if (playbackStateHolder.playbackIntent.state.value.generation != generation
                    || connectPlayback.snapshot.value?.target != target
                ) {
                    return@synchronized false
                }
                if (shuffle) shuffleLoad(playlistUri) else load(uri, trackUri)
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun startPlaybackService() {
        val intent = Intent(context, PlaybackService::class.java)
        context.startService(intent)
    }

    @OptIn(UnstableApi::class)
    private fun startForegroundPlaybackService() {
        val intent = Intent(context, PlaybackService::class.java)
        try {
            context.startService(intent)
        } catch (e: IllegalStateException) {
            Log.d(TAG, "background service start not allowed, starting in foreground", e)
            intent.putExtra(PlaybackService.EXTRA_REQUIRE_FOREGROUND, true)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: IllegalStateException) {
                // Refused in the background, e.g. long after the tap in the car, which keeps the
                // service bound anyway: the load itself must not fail over it.
                Log.w(TAG, "foreground service start not allowed", e)
            }
        }
    }

    private fun makeThisDeviceActive() {
        if (playbackStateHolder.state.value.isActiveDevice) return
        Log.i(TAG, "not the active device, activating before playback")
        if (Spirc.activate()) {
            playbackStateHolder.setActiveDevice(true)
        } else {
            Log.w(TAG, "failed to activate this device")
        }
    }

    /** Plays a downloaded collection from the phone, whatever the connection. */
    fun playDownloaded(contextUri: String, shuffle: Boolean = false) {
        // Spotify (here or on another device) stops first: one player at a time.
        if (!offlineActive && playbackStateHolder.state.value.isPlaying) runCatching { playerPause() }
        scope.launch {
            if (!offline.play(contextUri, null, shuffle)) {
                android.widget.Toast.makeText(
                    context, cc.tomko.outify.R.string.offline_not_downloaded, android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    /**
     * For the alarm: loads [uri] on this phone, even while another Connect device plays.
     * false: nothing could be started.
     */
    suspend fun loadHere(uri: String, shuffle: Boolean): Boolean {
        if (offline.shouldHandle(uri, null, isUsable)) return offline.play(uri, null, shuffle)
        if (offlineActive) offline.stop()
        if (!awaitUsable() || !isUsable) return false
        if (SoloistManager.isEnabled()) {
            SoloistManager.ensureService()
            val body = json.encodeToString(ConnectPlay(uri, shuffle = shuffle))
            return withContext(Dispatchers.IO) {
                playOnSoloist(
                    state = SoloistManager.state,
                    remoteDeviceId = { null },
                    playOnDevice = { spClient.playOnDevice(it, body) },
                )
            } == SoloistPlayResult.Played
        }
        return synchronized(this) {
            playByUser()
            scope.launch { savedQueueRepository.setActiveQueueId(null) }
            makeThisDeviceActive()
            startForegroundPlaybackService()
            applyAutoplay(autoplayEnabled)
            val loaded = if (shuffle) Spirc.shuffleLoad(uri) else Spirc.load(uri, null)
            loaded.also { watchAudioKey() }
        }
    }

    /** Logs and rejects a command that arrived while the runtime is unavailable. */
    private fun requireReady(command: String): Boolean {
        if (isUsable) return true

        Log.d(TAG, "dropping $command, spirc is not ready")
        return false
    }

    /**
     * Loads a SpotifyURI
     * @param context valid form of URI, that will get loaded. Leave empty for liked tracks
     * @param playingTrackUri from which to start playing in this context. Leave empty for first/random
     * @return `true` if loaded successfully
     */
    @Synchronized
    override fun load(context: OutifyUri?, playingTrackUri: OutifyUri?): Boolean {
        loadOffline(
            context?.toUriString() ?: OutifyUri.Liked.toUriString(),
            playingTrackUri?.toUriString(),
            shuffle = false
        )?.let { return it }
        return loadOnline(context, playingTrackUri)
    }

    @Synchronized
    private fun loadOnline(context: OutifyUri?, playingTrackUri: OutifyUri?): Boolean {
        if (!requireReady("load")) return false
        val play = ConnectPlay(
            context?.toUriString() ?: OutifyUri.Liked.toUriString(),
            playingTrackUri?.toUriString()
        )
        loadOnSoloist(play)?.let { return it }
        return dispatchPlaybackLoad(
            connectPlayback.snapshot.value,
            play,
            connectPlayback::submit
        ) {
            playByUser()

            scope.launch {
                savedQueueRepository.setActiveQueueId(null)

                val currentPosition = playbackStateHolder.estimatePosition().inWholeMilliseconds
                settingsRepository.saveLastPlayback(
                    trackUri = playingTrackUri?.toUriString(),
                    contextUri = context?.toUriString(),
                    positionMs = if (currentPosition > 0) currentPosition else null
                )
            }

            makeThisDeviceActive()
            startForegroundPlaybackService()
            applyAutoplay(autoplayEnabled)
            Spirc.load(context?.toUriString(), playingTrackUri?.toUriString())
                .also { watchAudioKey() }
        }
    }

    /** Replaces what plays after [playingTrackUri]. false: refused, the queue is as it was. */
    override fun setQueue(uris: Array<String>, playingTrackUri: String?): Boolean {
        if (offlineActive) return offline.setUpcoming(uris.toList())
        // The Jam's queue is shared: tracks can be added, not removed or reordered.
        if (jam.state.value != null) return false
        if (!requireReady("setQueue")) return false
        replaceRemoteQueue(uris.toList(), playingTrackUri)?.let { return it }
        // Hidden librespot must not be edited or activated while Soloist is the player.
        if (SoloistManager.isEnabled()) return false
        if (connectPlayback.snapshot.value?.let { it.isLocal || it.target.deviceId.isBlank() } != true) return false

        makeThisDeviceActive()
        startForegroundPlaybackService()
        return Spirc.setQueue(uris, playingTrackUri)
    }

    @Synchronized
    override fun localLoad(uri: String): Boolean {
        loadOffline(null, uri, shuffle = false)?.let { return it }
        // Soloist cannot play a local file, and activating hidden librespot would steal playback.
        if (SoloistManager.isEnabled()) return false
        if (!requireReady("localLoad")) return false
        if (connectPlayback.snapshot.value?.let { it.isLocal || it.target.deviceId.isBlank() } != true) return false
        playByUser()

        scope.launch {
            savedQueueRepository.setActiveQueueId(null)
        }

        makeThisDeviceActive()
        startForegroundPlaybackService()
        return Spirc.localLoad(uri)
    }

    /**
     * Shuffles the playback
     * @return <code>true</code> if success
     */
    override fun shuffle(enabled: Boolean): Boolean {
        if (offlineActive) return offline.setShuffle(enabled)
        soloistDevice()?.let { device ->
            scope.launch { settingsRepository.setShuffle(enabled) }
            return SoloistManager.setShuffle(enabled).also {
                if (it) playbackStateHolder.applySoloistCommand(device, "shuffle", if (enabled) 1L else 0L)
            }
        }
        if (playbackStateHolder.otherDevicePlays) {
            val value = if (enabled) 1L else 0L
            return switchOnRemote(listOf("shuffle" to value), "shuffle", value)
        }
        if (!playbackStateHolder.localPlaybackAllowed) return false
        scope.launch {
            savedQueueRepository.setActiveQueueId(null)
            settingsRepository.setShuffle(enabled)
        }

        if (!requireReady("shuffle")) return false
        // shortcut: smart shuffle only for offline playback; streaming order lives in librespot's
        // connect state (submodule) and setQueue cannot replace it without breaking context indices.
        return Spirc.shuffle(enabled)
    }

    /**
     * Repeats the playback
     * @param repeat whether to even repeat
     * @param repeatTrack whether to repeat current track
     * @return <code>true</code> if success
     */
    override fun repeat(repeat: Boolean, repeatTrack: Boolean): Boolean {
        if (offlineActive) return offline.setRepeat(RepeatMode.fromSettings(repeat, repeatTrack))
        soloistDevice()?.let { device ->
            scope.launch { settingsRepository.setRepeatMode(repeat, repeatTrack) }
            return SoloistManager.setRepeat(repeat, repeatTrack).also {
                if (it) playbackStateHolder.applySoloistCommand(
                    device, "repeat", repeat = RepeatMode.fromSettings(repeat, repeatTrack)
                )
            }
        }
        if (playbackStateHolder.otherDevicePlays) {
            val target = RepeatMode.fromSettings(repeat, repeatTrack)
            return switchOnRemote(
                repeatCommands(playbackStateHolder.state.value.repeatMode, target), "repeat", repeat = target,
            )
        }
        if (!playbackStateHolder.localPlaybackAllowed) return false
        scope.launch {
            settingsRepository.setRepeatMode(repeat, repeatTrack)
        }

        if (!requireReady("repeat")) return false
        return Spirc.repeat(repeat, repeatTrack)
    }

    /**
     * Loads the context URI and starts playing randomly within it
     */
    @Synchronized
    override fun shuffleLoad(uri: String?): Boolean {
        loadOffline(uri ?: OutifyUri.Liked.toUriString(), null, shuffle = true)?.let { return it }
        if (!requireReady("shuffleLoad")) return false
        val play = ConnectPlay(uri ?: OutifyUri.Liked.toUriString(), shuffle = true)
        loadOnSoloist(play)?.let { return it }
        return dispatchPlaybackLoad(
            connectPlayback.snapshot.value,
            play,
            connectPlayback::submit
        ) {
            playByUser()

            scope.launch {
                savedQueueRepository.setActiveQueueId(null)
                settingsRepository.saveLastPlayback(
                    trackUri = null,
                    contextUri = uri,
                    positionMs = null
                )
            }

            makeThisDeviceActive()
            startForegroundPlaybackService()
            applyAutoplay(autoplayEnabled)
            Spirc.shuffleLoad(uri).also { watchAudioKey() }
        }
    }

    /** Starts a list at [index], [positionMs] into that track; the tracks after it play next. */
    suspend fun playList(uris: List<String>, index: Int, positionMs: Long = 0): Boolean {
        val first = uris.getOrNull(index) ?: return false
        val rest = uris.drop(index + 1)
        // The phone's own player knows only downloads, so it takes a mixed list just without Spotify.
        val online = isUsable && !offline.isOfflineNetwork
        if (offline.shouldHandle(null, first, isUsable) &&
            (!online || jam.state.value == null && rest.all(offline::isDownloaded))
        ) {
            if (!offlineActive && playbackStateHolder.state.value.isPlaying && online) runCatching { playerPause() }
            return offline.playTracks(listOf(first) + rest)
        }
        if (offlineActive) offline.stop()
        val now = playbackStateHolder.state.value
        val started = when {
            now.currentAudio?.uri != first -> loadOnline(OutifyUri.fromUriString(first), null)
            now.isPlaying -> true // Spotify refuses to resume what already plays
            else -> playerPlay()
        }
        if (!started) return false
        if (rest.isEmpty() && positionMs == 0L) return true
        // The list can only follow a song that is already playing.
        withTimeoutOrNull(15_000) {
            // Soloist's own events are ahead of the Connect sample that setQueue checks.
            kotlinx.coroutines.flow.combine(playbackStateHolder.state, connectPlayback.snapshot) { state, sample ->
                state.currentAudio?.uri == first && state.isPlaying && (sample?.isRemote != true || sample.uri == first)
            }.first { it }
        } ?: return false
        if (positionMs > 0) seekTo(positionMs)
        if (rest.isEmpty()) return true
        return if (connectPlayback.snapshot.value?.isRemote == true && jam.state.value == null) {
            connectPlayback.replaceQueue(first, rest)
        } else setQueue(rest.toTypedArray(), first)
    }

    /**
     * Adds a SpotifyURI to queue
     * @param spotifyUri valid form of URI, that will get loaded
     * @return `true` if loaded successfully
     */
    override fun addToQueue(spotifyUri: String?): Boolean = addToQueue(listOfNotNull(spotifyUri))

    /** [uris] are tracks or episodes; a player takes no whole playlist into its queue. */
    fun addToQueue(uris: List<String>): Boolean {
        if (uris.isEmpty()) return false
        if (offlineActive) {
            if (!isUsable && uris.none(offline::isDownloaded)) return false
            scope.launch { queueBesideOffline(uris) }
            return true
        }
        queueInJam(uris)?.let { return it }
        queueOnOtherDevice(uris)?.let { return it }
        queueOnSoloist(uris)?.let { return it }
        if (!playbackStateHolder.localPlaybackAllowed) return false
        if (!requireReady("addToQueue")) return false

        // TODO: cache in kotlin, so we can have faster UX
        return uris.all { Spirc.addToQueue(it) }
    }

    /**
     * Puts [uris] next while a download plays. When one of them has to be streamed, Spotify takes
     * over at the same position with the whole queue; without a connection the others are queued.
     */
    private suspend fun queueBesideOffline(uris: List<String>): Boolean {
        val now = playbackStateHolder.state.value
        val current = now.currentAudio?.uri
        if (current == null || !isUsable || offline.isOfflineNetwork || uris.all(offline::isDownloaded)) {
            return uris.asReversed().map { offline.playNext(it) }.any { it }
        }
        val position = playbackStateHolder.estimatePosition().inWholeMilliseconds
        val queue = listOf(current) + uris + offline.upcoming().map { it.uri }
        if (!playList(queue, 0, position)) return false
        // shortcut: Spotify cannot load a song paused, so a paused one is heard for a moment.
        if (!now.isPlaying) playerPause()
        return true
    }

    /**
     * Activates current Spirc session
     * @return `true` if success
     */
    override fun activate(): Boolean {
        if (!requireReady("activate")) return false
        return Spirc.activate()
    }

    /**
     * Transfers current Spirc session
     * @return `true` if success
     */
    override fun transfer(): Boolean {
        if (!requireReady("transfer")) return false
        return Spirc.transfer()
    }

    /**
     * Transfers only if native Connect state says it is safe, including paused
     * remote sessions and Jams. Like other blocking JNI calls, call off the main thread.
     */
    override fun smartTransfer(): Boolean {
        if (!requireReady("smartTransfer")) return false

        return Spirc.automaticTransfer(forceSmart = true)
    }

    /**
     * Sets the volume for the current Spotify Connect session.
     */
    override fun setVolume(volume: Int): Boolean {
        if (!requireReady("setVolume")) return false
        routeRemote("volume", volume.toLong())?.let { return it }
        return Spirc.setVolume(volume)
    }

    /**
     * Checks if Spotify already has an active playback device (including paused
     * sessions). Retries startup failures, then throws rather than treating an
     * unknown device state as safe to take over.
     */
    override suspend fun hasActiveDevice(): Boolean = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val raw = spClient.getDevices() ?: error("Device lookup returned no response")
                val devices = json.decodeFromString<DevicesResponse>(raw)
                // A hidden/restricted device can own playback without being selectable.
                return@withContext devices.activeDeviceId?.isNotBlank()
                    ?: devices.devices.any { it.isActive }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
            }
            if (attempt < 2) delay(500)
        }
        throw IllegalStateException("Could not check active playback devices", lastError)
    }

    /**
     * Seeks the current track to given position
     * @return `true` if success
     */
    override suspend fun seekTo(positionMs: Long): Boolean {
        if (positionMs < 0) {
            return false
        }
        if (offlineActive) return offline.seekTo(positionMs)

        // Checked before the optimistic UI update below, so a seek that cannot be
        // delivered does not leave the progress bar lying about the position.
        if (!requireReady("seekTo")) return false
        routeRemote("seek_to", positionMs)?.let { return it }

        // Assuming it went successfully - pre-updating the position
        playbackStateHolder.seekTo(positionMs.toDuration(DurationUnit.MILLISECONDS))
        playbackStateHolder.updatePosition(positionMs)

        settingsRepository.saveLastPlayback(
            trackUri = null,
            contextUri = null,
            positionMs = positionMs
        )

        return Spirc.seekTo(positionMs)
    }

    /**
     * Tells the player to start playing
     */
    @Synchronized
    override fun playerPlay(): Boolean {
        if (offlineActive) return offline.resume()
        if (!requireReady("playerPlay")) return false
        routeRemote("resume")?.let { return it }

        playByUser()
        startForegroundPlaybackService()
        val accepted = Spirc.playerPlay()
        if (accepted) scope.launch { playbackStateHolder.setPlaying(true) }
        return accepted
    }

    /**
     * Tells the player to pause playing
     */
    @Synchronized
    override fun playerPause(): Boolean {
        if (offlineActive) return offline.pause()
        routeRemote("pause")?.let { return it }
        // Record intent even during a rebuild, before a delayed Playing event can arrive.
        playbackStateHolder.playbackIntent.pauseByUser()
        Spirc.setPlaybackPaused(true)
        scope.launch { playbackStateHolder.setPlaying(false) }
        return !isUsable || Spirc.playerPause()
    }

    /**
     * Tells the player to toggle play status
     */
    @Synchronized
    override fun playerPlayPause(): Boolean {
        if (offlineActive) return offline.toggle()
        return if (playbackStateHolder.state.value.isPlaying) playerPause() else playerPlay()
    }

    /**
     * Tells the player to skip to the next track
     */
    override fun playerNext(): Boolean {
        if (offlineActive) return offline.next()
        if (!requireReady("playerNext")) return false
        playbackStateHolder.restorePlayer()
        routeRemote("skip_next")?.let { return it }
        return Spirc.playerNext()
    }

    /**
     * Tells the player to play the previous track, or return to the start of current track
     */
    override fun playerPrevious(): Boolean {
        if (offlineActive) return offline.previous()
        if (!requireReady("playerPrevious")) return false
        playbackStateHolder.restorePlayer()
        routeRemote("skip_prev")?.let { return it }
        return Spirc.playerPrevious()
    }

    /**
     * Gets the previous tracks from queue
     */
    override suspend fun previousTracks(): List<QueueTrackDto> = withContext(Dispatchers.IO) {
        if (offlineActive) return@withContext emptyList()
        connectPlayback.snapshot.value?.takeIf { it.isRemote }?.let { return@withContext it.previous }
        val previousTracksJson = Spirc.previousTracks()
        if (previousTracksJson.isNullOrEmpty() || previousTracksJson == "[]") return@withContext emptyList()

        try {
            json.decodeFromString<List<QueueTrackDto>>(previousTracksJson)
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    /**
     * Gets the next tracks from queue
     */
    override suspend fun nextTracks(): List<QueueTrackDto> = withContext(Dispatchers.IO) {
        if (offlineActive) return@withContext offline.upcoming()
        // Playing on another device (a Jam host): its queue comes with the Connect state.
        connectPlayback.snapshot.value?.takeIf { it.isRemote }?.let { return@withContext it.queue }
        val nextTracksJson = Spirc.nextTracks()
        if (nextTracksJson.isNullOrEmpty() || nextTracksJson == "[]") return@withContext emptyList()

        try {
            json.decodeFromString<List<QueueTrackDto>>(nextTracksJson)
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    /**
     * Adds a track to play next (inserts at the beginning of the queue)
     * @param trackUri the track URI to play next
     * @return `true` if successful
     */
    override suspend fun playNext(trackUri: String): Boolean = playNext(listOf(trackUri))

    suspend fun playNext(uris: List<String>): Boolean {
        if (uris.isEmpty()) return false
        if (offlineActive) return queueBesideOffline(uris)
        // Connect cannot insert at the front of a Jam's queue, so it goes after what is queued already.
        queueInJam(uris)?.let { return it }
        connectPlayback.snapshot.value?.takeIf { it.isRemote }?.let { current ->
            if (replaceRemoteQueue(uris + current.queue.map { it.uri }, current.uri) == true) return true
        }
        // Soloist without playback or a locked queue: after what is queued already.
        queueOnOtherDevice(uris)?.let { return it }
        queueOnSoloist(uris)?.let { return it }
        return try {
            withContext(Dispatchers.IO) {
                val nextTracks: List<QueueTrackDto> = nextTracks()

                val nextUris = nextTracks.map { it.uri }
                val newQueue = (uris + nextUris).toTypedArray()

                // Pass the track that is playing now, not the inserted one: play next only
                // changes what comes after it, so the current track must keep playing.
                setQueue(newQueue, playbackStateHolder.state.value.currentAudio?.uri)
            }
        } catch (_: Exception) {
            false
        }
    }
}
