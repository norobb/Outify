package cc.tomko.outify.offline

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.toPlayableAudio
import cc.tomko.outify.core.model.PlayableAudio
import cc.tomko.outify.data.dao.LikedDao
import cc.tomko.outify.data.metadata.Metadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline listening: which playlists, albums and liked songs are kept on the
 * phone, the download queue, and the files.
 *
 * Collections are resolved to their tracks when added and again on each
 * download run (a playlist that grew gets its new tracks, removed ones are
 * dropped). A track stays as long as any downloaded collection holds it.
 * Files live in the app's private storage (`files/offline`), never shared.
 */
@Singleton
class OfflineManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val metadata: Metadata,
    private val likedDao: LikedDao,
    private val json: Json,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = OfflineDatabase.create(context)
    val dao: OfflineDao = db.dao()

    private val prefs = context.getSharedPreferences("offline", Context.MODE_PRIVATE)

    val root = File(context.filesDir, "offline")
    private val trackDir = File(root, "tracks")
    val coverDir = File(root, "covers")

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    // Settings

    data class Settings(
        val wifiOnly: Boolean = true,
        /** Soloist plays every song in real time: hours of CPU and network, so only on the charger. */
        val chargingOnly: Boolean = true,
        /** Starting an audio drama episode also downloads the next ones of the series. */
        val autoDownloadDramas: Boolean = true,
        val parallel: Int = 2,
        val quality: DownloadQuality = DownloadQuality.HIGH,
        val preferOffline: Boolean = false,
    )

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private fun readSettings() = Settings(
        wifiOnly = prefs.getBoolean("wifi_only", true),
        chargingOnly = prefs.getBoolean("charging_only", true),
        autoDownloadDramas = prefs.getBoolean("auto_download_dramas", true),
        parallel = prefs.getInt("parallel", 2).coerceIn(1, MAX_PARALLEL),
        quality = prefs.getString("quality", null)?.let { DownloadQuality.fromName(it) }
            // Before there were three: the old switch.
            ?: if (prefs.getBoolean("high_quality", true)) DownloadQuality.HIGH else DownloadQuality.NORMAL,
        preferOffline = prefs.getBoolean("prefer_offline", false),
    )

    fun updateSettings(transform: (Settings) -> Settings) {
        val new = transform(_settings.value).let { it.copy(parallel = it.parallel.coerceIn(1, MAX_PARALLEL)) }
        prefs.edit()
            .putBoolean("wifi_only", new.wifiOnly)
            .putBoolean("charging_only", new.chargingOnly)
            .putBoolean("auto_download_dramas", new.autoDownloadDramas)
            .putInt("parallel", new.parallel)
            .putString("quality", new.quality.name)
            .putBoolean("prefer_offline", new.preferOffline)
            .apply()
        _settings.value = new
        kick(byUser = true)
    }

    // Network

    data class NetworkState(val online: Boolean, val unmetered: Boolean)

    private val _network = MutableStateFlow(readNetwork())
    val network: StateFlow<NetworkState> = _network.asStateFlow()

    private fun readNetwork(): NetworkState {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        // Not VALIDATED: networks that never validate (strict private DNS, some VPNs) still work.
        val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val unmetered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        return NetworkState(online, unmetered)
    }

    // Power

    private val _charging = MutableStateFlow(readCharging())

    private fun readCharging(): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    /** Runtime only (implicit broadcasts reach no manifest receiver): a dead process starts again with the app. */
    private fun watchPower() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                _charging.value = intent.action == Intent.ACTION_POWER_CONNECTED
                if (_charging.value) kick()
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** No working internet connection: play what is downloaded. */
    val isOffline: Boolean get() = !_network.value.online

    // State for the UI

    /** Every track that is downloaded and playable. */
    val downloadedUris: StateFlow<Set<String>> = dao.observeDoneUris()
        .map { it.toHashSet() as Set<String> }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    val collections: Flow<List<OfflineCollectionProgress>> = dao.observeCollections(MAX_ATTEMPTS)

    /** Collections with at least one downloaded track. */
    val playableCollections: StateFlow<Set<String>> = collections
        .map { list -> list.filter { it.done > 0 }.map { it.uri }.toHashSet() as Set<String> }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    fun collectionProgress(uri: String): Flow<OfflineCollectionProgress?> {
        val key = canonical(uri)
        return collections.map { list -> list.firstOrNull { it.uri == key } }.distinctUntilChanged()
    }

    data class ActiveDownload(val uri: String, val name: String, val progress: Float)

    data class Status(
        val running: Boolean = false,
        val active: List<ActiveDownload> = emptyList(),
        val pending: Int = 0,
        val failed: Int = 0,
        val bytes: Long = 0,
        /** Why the queue does not move, for the user; null when it can. */
        val blocked: String? = null,
    )

    private val _active = MutableStateFlow<Map<String, ActiveDownload>>(emptyMap())
    private val _running = MutableStateFlow(false)
    private val _blocked = MutableStateFlow<String?>(null)

    private data class RunState(
        val active: Map<String, ActiveDownload>,
        val running: Boolean,
        val blocked: String?,
        val wifiOnly: Boolean,
        val needsCharger: Boolean,
    )

    val status: StateFlow<Status> = combine(
        combine(_active, _running, _blocked, _settings, _charging) { a, r, b, s, c ->
            RunState(a, r, b, s.wifiOnly, s.chargingOnly && !c)
        },
        dao.observePendingCount(MAX_ATTEMPTS),
        dao.observeFailedCount(MAX_ATTEMPTS),
        dao.observeBytes(),
        _network,
    ) { (active, running, blocked, wifiOnly, needsCharger), pending, failed, bytes, net ->
        Status(
            running = running,
            active = active.values.sortedBy { it.name },
            pending = pending,
            failed = failed,
            bytes = bytes,
            blocked = blocked ?: when {
                pending == 0 -> null
                !net.online -> REASON_OFFLINE
                wifiOnly && !net.unmetered -> REASON_WIFI
                needsCharger -> REASON_CHARGING
                else -> null
            },
        )
    }.stateIn(scope, SharingStarted.Eagerly, Status())

    init {
        watchNetwork()
        watchPower()
        scope.launch {
            dao.requeueInterrupted()
            library.withLock { removeOrphans() }
            // After the app's own start (Spotify session, Soloist) has settled.
            delay(20_000)
            kick()
        }
    }

    private fun watchNetwork() {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                // Data saver and background limits cut the app off while the network itself is up.
                private var blocked = false
                private var seen = NetworkState(online = false, unmetered = false)

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    seen = NetworkState(
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                    )
                    update()
                }

                override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                    this.blocked = blocked
                    update()
                }

                private fun update() {
                    val new = seen.copy(online = seen.online && !blocked)
                    if (new != _network.value) {
                        _network.value = new
                        kick()
                    }
                }

                override fun onLost(network: Network) {
                    // The active network may still be the lost one here; a new one reports itself.
                    _network.value = NetworkState(online = false, unmetered = false)
                }
            })
        }.onFailure { Log.w(TAG, "network callback failed: $it") }
    }

    /** Whether the queue may run now. */
    fun canDownload(): Boolean {
        val net = _network.value
        return net.online && (!_settings.value.wifiOnly || net.unmetered) &&
            (!_settings.value.chargingOnly || _charging.value)
    }

    /**
     * Starts the download service when there is work and the network allows it.
     * [byUser]: also after a problem stopped the queue (not signed in and the like).
     */
    fun kick(byUser: Boolean = false) {
        scope.launch {
            if (byUser) _blocked.value = null
            if (_blocked.value != null || !canDownload() || _running.value) return@launch
            if (dao.pending(1, MAX_ATTEMPTS).isEmpty()) return@launch
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, OfflineDownloadService::class.java))
            }.onFailure { Log.w(TAG, "cannot start the download service now: $it") }
        }
    }

    // Collections

    fun isCollectionDownloaded(uri: String): Flow<Boolean> =
        collectionProgress(uri).map { it != null }.distinctUntilChanged()

    /**
     * Keeps [uri] (a playlist, an album or `outify:liked`) offline. Resolves its
     * tracks now; the files follow in the background.
     */
    suspend fun addCollection(collectionUri: String, name: String, coverUrl: String?) = withContext(Dispatchers.IO) {
        val uri = canonical(collectionUri)
        val kind = kindOf(uri)
        if (kind == KIND_LIKED && dao.collection(uri) == null) prefs.edit().remove("liked_owner").apply()
        dao.upsertCollection(OfflineCollectionEntity(uri = uri, kind = kind, name = name, coverUrl = coverUrl))
        try {
            sync(uri)
            if (dao.collectionTrackUris(uri).isEmpty()) throw DownloadException("no songs found")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing known about it: do not leave an empty entry behind.
            if (dao.playableTracks(uri).isEmpty()) removeCollection(uri)
            throw e
        }
        coverUrl?.let { saveCover(it) }
        kick(byUser = true)
    }

    suspend fun removeCollection(collectionUri: String) = withContext(Dispatchers.IO) {
        val uri = canonical(collectionUri)
        library.withLock {
            dao.deleteCollectionTracks(uri)
            dao.deleteCollection(uri)
            removeOrphans()
        }
    }

    suspend fun removeAll() = withContext(Dispatchers.IO) {
        library.withLock {
            dao.deleteAllCollectionTracks()
            dao.collections().forEach { dao.deleteCollection(it.uri) }
            removeOrphans()
            trackDir.deleteRecursively()
            coverDir.deleteRecursively()
        }
    }

    suspend fun retryFailed() {
        dao.retryFailed()
        kick(byUser = true)
    }

    /** Serializes changes to collections: a sync's orphan sweep must not see another's half-written tracks. */
    private val library = Mutex()

    /** Resolves [uri] to its tracks again and queues what is new. */
    private suspend fun sync(uri: String) {
        // Resolved outside the lock (network), written under it.
        val uris = resolve(uri).distinct()
        library.withLock { store(uri, uris) }
    }

    private suspend fun store(uri: String, uris: List<String>) {
        // Removed while it was being resolved.
        if (dao.collection(uri) == null) return
        val known = dao.tracks(uris).associateBy { it.uri }
        val missing = uris.filter { it !in known }
        val tracks = missing.chunked(50).flatMap { chunk ->
            runCatching { metadata.getTrackMetadata(chunk) }.getOrElse {
                if (it is CancellationException) throw it
                Log.w(TAG, "track metadata failed for ${chunk.size} tracks: $it")
                emptyList()
            }
        }
        dao.insertTracks(tracks.filter { it.uri.startsWith("spotify:track:") }.map { it.toEntity() })
        // Positions over every resolved track: ones without metadata are simply never playable.
        val stored = dao.tracks(uris).map { it.uri }.toHashSet()
        dao.replaceCollectionTracks(
            uri,
            uris.mapIndexedNotNull { index, track ->
                if (track in stored) OfflineCollectionTrackEntity(uri, track, index) else null
            }
        )
        dao.collection(uri)?.let { dao.upsertCollection(it.copy(syncedAt = System.currentTimeMillis())) }
        removeOrphans()
    }

    /** All collections again, once per download run (online only). */
    suspend fun syncAll() {
        dao.collections().forEach { collection ->
            try {
                sync(collection.uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "sync of ${collection.uri} failed: $e")
            }
        }
    }

    private suspend fun resolve(uri: String): List<String> = when (kindOf(uri)) {
        KIND_PLAYLIST -> {
            val playlist = runCatching { metadata.getPlaylistMetadata(uri, false) }.getOrNull()
                ?: metadata.getPlaylistMetadata(uri, true)
                ?: throw DownloadException("playlist not found")
            playlist.contents.map { it.uri }.filter { it.startsWith("spotify:track:") }
        }
        KIND_ALBUM -> {
            val album = metadata.getAlbumMetadata(uri) ?: throw DownloadException("album not found")
            // Its tracks could not be fetched; an empty list would delete the downloaded ones.
            if (album.tracks.isEmpty()) throw DownloadException("album without tracks")
            album.tracks.map { if (it.startsWith("spotify:")) it else "spotify:track:$it" }
        }
        KIND_LIKED -> {
            // After an account switch the likes are someone else's: keep what was downloaded.
            val account = likedDao.getCollectionOwner()?.accountId
            val owner = prefs.getString("liked_owner", null)
            if (owner != null && owner != account) throw DownloadException("liked songs of another account")
            if (owner == null && account != null) prefs.edit().putString("liked_owner", account).apply()
            val local = likedDao.getSnapshot().map { "spotify:track:${it.trackId.substringAfterLast(':')}" }
            local.ifEmpty { metadata.getLikedUris() }
        }
        else -> throw DownloadException("cannot download $uri")
    }

    private fun Track.toEntity() = OfflineTrackEntity(
        uri = uri,
        name = name,
        artists = artists.joinToString { it.name },
        trackJson = json.encodeToString(Track.serializer(), this),
        durationMs = duration,
    )

    private suspend fun removeOrphans() {
        val orphans = dao.orphans()
        if (orphans.isEmpty()) return
        orphans.forEach { track -> track.filePath?.let { File(it).delete() } }
        dao.deleteTracks(orphans.map { it.uri })
    }

    // Playback

    /** The collection's downloaded tracks in order, ready for the offline player. */
    suspend fun playable(collectionUri: String): List<OfflineItem> = withContext(Dispatchers.IO) {
        dao.playableTracks(canonical(collectionUri)).mapNotNull { it.toItem() }
    }

    suspend fun playableTrack(uri: String): OfflineItem? = withContext(Dispatchers.IO) {
        dao.track(uri)?.takeIf { it.state == OfflineState.DONE }?.toItem()
    }

    fun isDownloaded(trackUri: String): Boolean = trackUri in downloadedUris.value

    /** A downloaded collection as stored (name, cover) and its songs in order; null when not downloaded. */
    suspend fun storedCollection(uri: String): Pair<OfflineCollectionEntity, List<String>>? = withContext(Dispatchers.IO) {
        val key = canonical(uri)
        val collection = dao.collection(key) ?: return@withContext null
        collection to dao.collectionTrackUris(key)
    }

    /** A track's metadata as stored with its download (for screens that cannot reach Spotify). */
    suspend fun storedTrack(uri: String): Track? = withContext(Dispatchers.IO) {
        dao.track(uri)?.let { runCatching { json.decodeFromString(Track.serializer(), it.trackJson) }.getOrNull() }
    }

    private fun OfflineTrackEntity.toItem(): OfflineItem? {
        val file = filePath?.let(::File)?.takeIf { it.exists() } ?: return null
        val track = runCatching { json.decodeFromString(Track.serializer(), trackJson) }.getOrNull()
        val audio = track?.toPlayableAudio() ?: PlayableAudio(
            id = uri.substringAfterLast(':'), uri = uri, name = name, covers = emptyList(), duration = durationMs
        )
        return OfflineItem(uri = uri, file = file, audio = audio)
    }

    // Covers

    /** The local copy of a cover URL, if it was saved. */
    fun coverFile(url: String): File? {
        if (!url.startsWith(ALBUM_COVER_URL)) return null
        val id = url.removePrefix(ALBUM_COVER_URL).takeIf { it.isNotBlank() && '/' !in it } ?: return null
        return File(coverDir, id).takeIf { it.exists() }
    }

    private fun saveCover(url: String) {
        if (!url.startsWith(ALBUM_COVER_URL)) return
        val id = url.removePrefix(ALBUM_COVER_URL).takeIf { it.isNotBlank() && '/' !in it } ?: return
        val file = File(coverDir, id)
        if (file.exists()) return
        coverDir.mkdirs()
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return
                val tmp = File(coverDir, "$id.part")
                response.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(file)
            }
        }.onFailure { Log.w(TAG, "cover $id failed: $it") }
    }

    private fun saveCovers(trackJson: String) {
        val track = runCatching { json.decodeFromString(Track.serializer(), trackJson) }.getOrNull() ?: return
        track.album?.covers?.forEach { saveCover(ALBUM_COVER_URL + it.uri) }
    }

    // The queue

    private val claim = Mutex()

    /**
     * Downloads everything queued, [Settings.parallel] at a time with Soloist,
     * until the queue is empty, the network no longer allows it or a problem
     * stops every download (not signed in, no audio keys). Run by
     * [OfflineDownloadService].
     */
    suspend fun runQueue() = withContext(Dispatchers.IO) {
        if (_running.value) return@withContext
        _running.value = true
        _blocked.value = null
        try {
            dao.requeueInterrupted()
            // Halves of songs from a run that was killed.
            trackDir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
            if (!canDownload()) return@withContext
            syncAll()
            // Downloads go through Spotify Soloist only; without it the queue waits.
            if (!SoloistTrackDownloader.available(context)) {
                _blocked.value = REASON_NO_SOLOIST
                return@withContext
            }
            SoloistTrackDownloader.killStrays()
            val slots = _settings.value.parallel
            // Interrupted songs (Spotify paused the stream) wait for the next round, not the next app start.
            for (round in 0 until MAX_ROUNDS) {
                if (round > 0) {
                    if (_blocked.value != null || !canDownload() || dao.pending(1, MAX_ATTEMPTS).isEmpty()) break
                    delay(RETRY_DELAY_MS)
                }
                val failedThisRun = java.util.Collections.synchronizedSet(HashSet<String>())
                coroutineScope {
                    repeat(slots) { slot ->
                        launch {
                            // Staggered, so the Soloists do not all sign in at once.
                            delay(slot * 1_500L)
                            val downloader: TrackDownloader = SoloistTrackDownloader(context, slot)
                            worker(downloader, failedThisRun)
                        }
                    }
                }
            }
        } finally {
            _active.value = emptyMap()
            _running.value = false
            dao.requeueInterrupted()
            // The recording Soloists' stream caches (up to 100 MB each) are not needed between runs.
            File(context.filesDir, "soloist-dl").listFiles()?.forEach { File(it, "cache").deleteRecursively() }
        }
    }

    private suspend fun worker(downloader: TrackDownloader, failedThisRun: MutableSet<String>) {
        trackDir.mkdirs()
        while (true) {
            if (!canDownload() || _blocked.value != null) return
            val next = claim.withLock {
                val busy = _active.value.keys
                dao.pending(busy.size + failedThisRun.size + 1, MAX_ATTEMPTS)
                    .firstOrNull { it.uri !in busy && it.uri !in failedThisRun }
                    ?.also {
                        dao.markDownloading(it.uri)
                        _active.update { map -> map + (it.uri to ActiveDownload(it.uri, it.name, 0f)) }
                    }
            } ?: return
            var last = 0f
            try {
                val out = File(trackDir, next.uri.substringAfterLast(':'))
                val file = runInterruptible {
                    try {
                        downloader.download(next.uri, next.durationMs, _settings.value.quality, out) { p ->
                            if (p - last >= 0.01f || p >= 1f) {
                                last = p
                                _active.update { map ->
                                    map[next.uri]?.let { map + (next.uri to it.copy(progress = p)) } ?: map
                                }
                            }
                        }
                    } catch (e: InterruptedException) {
                        downloader.cancel()
                        throw e
                    }
                }
                // An older file in another format.
                trackDir.listFiles { f -> f.name.startsWith(out.name + ".") && f != file }?.forEach { it.delete() }
                saveCovers(next.trackJson)
                if (dao.track(next.uri) == null) {
                    // Removed while downloading.
                    file.delete()
                } else {
                    dao.markDone(next.uri, file.path, file.length(), downloader.source)
                }
            } catch (e: CancellationException) {
                downloader.cancel()
                withContext(kotlinx.coroutines.NonCancellable) { dao.requeue(next.uri) }
                throw e
            } catch (e: DownloadCancelled) {
                dao.requeue(next.uri)
            } catch (e: DownloadInterrupted) {
                // Not the song's fault: again in a later run, without using up an attempt.
                Log.w(TAG, "download of ${next.uri} interrupted: ${e.message}")
                failedThisRun += next.uri
                dao.requeue(next.uri)
            } catch (e: Exception) {
                val message = e.message ?: e.toString()
                Log.w(TAG, "download of ${next.uri} failed: $message")
                if (blocks(message)) {
                    _blocked.value = message
                    dao.requeue(next.uri)
                } else if (!canDownload()) {
                    // The network went away mid-track: not the track's fault.
                    dao.requeue(next.uri)
                } else {
                    failedThisRun += next.uri
                    dao.markFailed(next.uri, message)
                }
            } finally {
                _active.update { it - next.uri }
            }
        }
    }

    /** Errors no other track would get past either. */
    private fun blocks(message: String): Boolean {
        val m = message.lowercase()
        return "not signed in" in m || "api key" in m || "audio key refused" in m ||
            "not installed" in m || "not been set up" in m || "expired" in m ||
            "not supported" in m
    }

    companion object {
        private const val TAG = "Offline"
        const val MAX_ATTEMPTS = 3
        /** What the settings offer. Soloist gives about 1.2x per song; eight side by side still held 1.1x each on a phone. */
        val PARALLEL_CHOICES = listOf(1, 2, 3, 4, 6, 8)
        val MAX_PARALLEL = PARALLEL_CHOICES.last()
        private const val MAX_ROUNDS = 6
        private const val RETRY_DELAY_MS = 60_000L

        const val KIND_PLAYLIST = "playlist"
        const val KIND_ALBUM = "album"
        const val KIND_LIKED = "liked"

        const val REASON_OFFLINE = "offline"
        const val REASON_WIFI = "wifi"
        const val REASON_CHARGING = "charging"
        const val REASON_NO_SOLOIST = "no_soloist"

        /** One key per collection: playlist URIs come with and without the owner. */
        fun canonical(uri: String): String =
            if (":playlist:" in uri) "spotify:playlist:" + uri.substringAfterLast(':') else uri

        fun kindOf(uri: String): String = when {
            uri == "outify:liked" -> KIND_LIKED
            ":playlist:" in uri -> KIND_PLAYLIST
            uri.startsWith("spotify:album:") -> KIND_ALBUM
            else -> "unknown"
        }
    }
}

/** A downloaded track, ready to play. */
data class OfflineItem(
    val uri: String,
    val file: File,
    val audio: PlayableAudio,
)
