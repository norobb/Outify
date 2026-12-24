package cc.tomko.outify.scrobbling

import android.content.Context
import android.os.SystemClock
import android.util.Log
import cc.tomko.outify.BuildConfig
import cc.tomko.outify.SecureStorage
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.playback.PlaybackStateHolder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "Scrobbler"
private const val TICK_MS = 1_000L

/** What the settings screen shows; [userName] is null while no account is connected. */
data class ScrobblingStatus(
    val userName: String? = null,
    val tokenRejected: Boolean = false,
    val pending: Int = 0,
)

enum class ConnectResult { CONNECTED, INVALID_TOKEN, UNREACHABLE, STORAGE_FAILED }

/** [send] runs beside [track]: a long backlog must not delay counting what plays now. */
internal suspend fun sendAndTrack(send: suspend () -> Unit, track: suspend () -> Unit) {
    coroutineScope {
        launch { send() }
        track()
    }
}

/**
 * Sends what is heard on this phone to the user's ListenBrainz account.
 * Does nothing until the user has entered a token.
 */
@Singleton
class Scrobbler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playback: PlaybackStateHolder,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = ListenBrainzClient(OkHttpClient(), BuildConfig.VERSION_NAME)
    private val queue by lazy { ListenQueue(File(context.noBackupFilesDir, "listenbrainz_queue.json")) }

    // Opening it can fail (broken keystore); that means "not connected", not a crash.
    private val storage: SecureStorage? by lazy {
        runCatching { SecureStorage(context) }
            .onFailure { Log.w(TAG, "Secure storage unavailable", it) }.getOrNull()
    }

    @Volatile
    private var token: String? = null

    private val _status = MutableStateFlow(ScrobblingStatus())
    val status: StateFlow<ScrobblingStatus> = _status.asStateFlow()

    fun start() {
        scope.launch {
            token = read(SecureStorage.Keys.LISTENBRAINZ_TOKEN)
            if (token != null) {
                _status.value = ScrobblingStatus(
                    userName = read(SecureStorage.Keys.LISTENBRAINZ_USER).orEmpty(),
                    pending = queue.size,
                )
            }
            sendAndTrack(send = { if (token != null) flush() }, track = ::track)
        }
    }

    /** Checks [newToken] with ListenBrainz and keeps it if it is valid. */
    suspend fun connect(newToken: String): ConnectResult = withContext(Dispatchers.IO) {
        val trimmed = newToken.trim()
        val userName = try {
            client.validate(trimmed) ?: return@withContext ConnectResult.INVALID_TOKEN
        } catch (e: IOException) {
            return@withContext ConnectResult.UNREACHABLE
        }
        val stored = runCatching {
            val storage = checkNotNull(storage)
            storage.putString(SecureStorage.Keys.LISTENBRAINZ_TOKEN, trimmed)
            storage.putString(SecureStorage.Keys.LISTENBRAINZ_USER, userName)
        }.onFailure { Log.w(TAG, "Could not store the token", it) }.isSuccess
        if (!stored) return@withContext ConnectResult.STORAGE_FAILED
        // Listens waiting for one account must not end up in another.
        val previous = _status.value.userName
        if (previous != null && previous != userName) queue.clear()
        token = trimmed
        _status.value = ScrobblingStatus(userName = userName, pending = queue.size)
        scope.launch { flush() }
        ConnectResult.CONNECTED
    }

    /** Forgets the token and drops what has not been sent yet. */
    fun disconnect() {
        token = null
        _status.value = ScrobblingStatus()
        scope.launch {
            storage?.remove(SecureStorage.Keys.LISTENBRAINZ_TOKEN)
            storage?.remove(SecureStorage.Keys.LISTENBRAINZ_USER)
            queue.clear()
        }
    }

    private fun read(key: SecureStorage.Keys): String? =
        runCatching { storage?.getString(key) }
            .onFailure { Log.w(TAG, "Could not read ${key.key()}", it) }.getOrNull()

    /** Ticks the tracker while something plays; idle otherwise. */
    private suspend fun track() {
        val tracker = ListenTracker()
        playback.state
            .map { state ->
                // Only tracks, and only what sounds on this phone.
                val uri = state.currentAudio?.takeIf { it.isTrack() }?.uri
                uri to (state.isActiveDevice && state.isPlaying && !state.isBuffering)
            }
            .distinctUntilChanged()
            .collectLatest { (uri, playing) ->
                while (true) {
                    // Re-read: remote playback first shows a placeholder that is filled in later.
                    val audio = playback.state.value.currentAudio?.takeIf { it.uri == uri }
                    tracker.tick(
                        uri, playing, audio?.duration ?: 0,
                        SystemClock.elapsedRealtime(), System.currentTimeMillis() / 1000,
                    )?.let { startedAt -> audio?.let { record(it, startedAt) } }
                    if (!playing) break
                    delay(TICK_MS)
                }
            }
    }

    private fun record(audio: PlayableAudio, startedAt: Long) {
        if (token == null) return
        val artist = audio.artists.orEmpty().joinToString(", ") { it.name }
        // A placeholder has the uri as its name and no artists.
        if (artist.isBlank() || audio.name.isBlank() || audio.name == audio.uri) return
        queue.add(
            Listen(
                listenedAt = startedAt,
                artist = artist,
                track = audio.name,
                release = audio.sourceTrack?.album?.name?.takeIf { it.isNotBlank() },
                durationMs = audio.duration,
                uri = audio.uri,
            )
        )
        _status.update { it.copy(pending = queue.size) }
        scope.launch { flush() }
    }

    private suspend fun flush() {
        val stopped = queue.flush { listen ->
            // Read per listen: disconnecting or replacing the token takes effect at once.
            val current = token ?: return@flush SubmitResult.RETRY
            client.submit(current, listen).also { result ->
                if (result == SubmitResult.BAD_LISTEN) Log.w(TAG, "ListenBrainz refused a listen")
                _status.update {
                    if (it.userName == null || current != token) it
                    else it.copy(tokenRejected = result == SubmitResult.BAD_TOKEN)
                }
            }
        }
        if (stopped != null) Log.i(TAG, "Listens stay queued: $stopped")
        _status.update { if (it.userName == null) it else it.copy(pending = queue.size) }
    }
}
