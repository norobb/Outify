package cc.tomko.outify.debug

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import cc.tomko.outify.BuildConfig
import cc.tomko.outify.data.repository.SettingsRepository
import cc.tomko.outify.playback.PlaybackStateHolder
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

private const val TAG = "OutifyDebug"
private const val KEEP_RUNS = 10
private const val MAX_FILE_BYTES = 16L * 1024 * 1024

/**
 * Debug build only. Every start writes the app's whole log (Kotlin, Rust, Soloist, crashes) to
 * Android/data/<package>/files/logs, and what happens in the app is logged along with it.
 */
object DebugTools {
    const val AVAILABLE = true

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Parts {
        fun playback(): PlaybackStateHolder
        fun settings(): SettingsRepository
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun logDir(context: Context) =
        (context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")).apply { mkdirs() }

    fun install(app: Application) {
        val run = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = logDir(app)
        keepNewest(dir)
        writeLogTo(File(dir, "outify-$run.log"))
        writeCrashesTo(File(dir, "crash-$run.txt"))
        Log.i(
            TAG, "Outify ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on ${Build.MANUFACTURER} " +
                "${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.first()}"
        )
        logLastExits(app)
        watchMainThread()
        logActivities(app)
        logNetwork(app)
        strictMode()

        val parts = EntryPointAccessors.fromApplication(app, Parts::class.java)
        logPlayback(parts.playback())
        logSettings(parts.settings())
        logMemory()
    }

    fun shareLogs(context: Context) {
        val uris = ArrayList(
            logDir(context).listFiles().orEmpty().sortedByDescending { it.lastModified() }
                .map { FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.logs", it) }
        )
        if (uris.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/plain")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("logs", uris.first())
            .apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun keepNewest(dir: File) {
        listOf("outify-", "crash-").forEach { prefix ->
            dir.listFiles { file -> file.name.startsWith(prefix) }.orEmpty()
                .groupBy { it.name.substringBefore('.') }.toSortedMap(reverseOrder())
                .values.drop(KEEP_RUNS - 1).flatten().forEach { it.delete() }
        }
    }

    /**
     * logcat already has every line of this process, whatever wrote it. Copied here instead of with
     * its own -f, which writes only every 8 KB and so loses the end. A full file becomes .old, once.
     */
    private fun writeLogTo(file: File) = thread(isDaemon = true, name = "log-file") {
        runCatching {
            val logcat = ProcessBuilder("logcat", "-b", "main,system,crash", "-v", "threadtime", "--pid=${Process.myPid()}")
                .redirectErrorStream(true).start()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                file.outputStream().use { out ->
                    while (file.length() < MAX_FILE_BYTES) {
                        val read = logcat.inputStream.read(buffer)
                        if (read < 0) return@runCatching
                        out.write(buffer, 0, read)
                    }
                }
                file.renameTo(File("${file.path}.old"))
            }
        }.onFailure { Log.e(TAG, "no log file", it) }
    }

    /** The process dies before the log file has its last lines, so the crash gets a file of its own. */
    private fun writeCrashesTo(file: File) {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.appendText("${Date()} on ${thread.name}\n${Log.getStackTraceString(error)}\n") }
            next?.uncaughtException(thread, error)
        }
    }

    /** Why the app ended before: crash, ANR, out of memory, killed by the system or the user. */
    private fun logLastExits(app: Application) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        app.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(app.packageName, 0, 5)
            .forEach { Log.i(TAG, "earlier exit: $it") }
    }

    private fun watchMainThread() = thread(isDaemon = true, name = "main-watch") {
        val main = Handler(Looper.getMainLooper())
        while (true) {
            val answered = AtomicBoolean()
            val asked = SystemClock.uptimeMillis()
            main.post { answered.set(true) }
            Thread.sleep(700)
            if (!answered.get()) {
                val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n    at ", "    at ")
                while (!answered.get()) Thread.sleep(50)
                Log.w(TAG, "main thread blocked for ${SystemClock.uptimeMillis() - asked} ms, was in\n$stack")
            }
        }
    }

    private fun logActivities(app: Application) =
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private fun log(activity: Activity, what: String) = Log.d(TAG, "${activity.javaClass.simpleName} $what").let { }
            override fun onActivityCreated(activity: Activity, state: Bundle?) =
                log(activity, "created, restored=${state != null}, intent=${activity.intent?.action}")
            override fun onActivityStarted(activity: Activity) = log(activity, "started")
            override fun onActivityResumed(activity: Activity) = log(activity, "resumed")
            override fun onActivityPaused(activity: Activity) = log(activity, "paused")
            override fun onActivityStopped(activity: Activity) = log(activity, "stopped")
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = log(activity, "destroyed")
        })

    private fun logNetwork(app: Application) =
        app.getSystemService(ConnectivityManager::class.java)
            .registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                private var last = ""
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val now = "wifi=${caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
                        "mobile=${caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
                        "vpn=${caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)} " +
                        "validated=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
                        "unmetered=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)}"
                    if (now != last) Log.i(TAG, "network: $now")
                    last = now
                }

                override fun onLost(network: Network) {
                    last = ""
                    Log.i(TAG, "network: lost")
                }
            })

    private fun strictMode() {
        StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectNetwork().detectCustomSlowCalls().penaltyLog().build())
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder().detectActivityLeaks().detectLeakedClosableObjects()
                .detectLeakedRegistrationObjects().detectFileUriExposure().penaltyLog().build()
        )
    }

    private fun logPlayback(holder: PlaybackStateHolder) = scope.launch {
        holder.state.map {
            "owner=${it.owner} device=${it.deviceName} state=${it.state} playing=${it.isPlaying} buffering=${it.isBuffering} " +
                "audio=${it.currentAudio?.uri} \"${it.currentAudio?.name}\" queue=${it.queueIndex}/${it.queue.size} " +
                "repeat=${it.repeatMode} shuffle=${it.shuffleEnabled} speed=${it.playbackSpeed} volume=${it.volume}"
        }.distinctUntilChanged().collect { Log.d("Playback", "$it position=${holder.position.value}") }
    }

    /** Only keys and lengths for what is personal; plain values for switches and numbers. */
    private fun logSettings(settings: SettingsRepository) = scope.launch {
        var before: Map<String, Any?>? = null
        settings.rawPreferences.collect { now ->
            fun show(value: Any?) = if (value is String && value.length > 24) "text(${value.length})" else value
            val personal = setOf(
                SettingsRepository.Keys.USER_ID.name, SettingsRepository.Keys.USERNAME.name,
                SettingsRepository.Keys.USER_IMAGE_URL.name,
            )
            (now.keys + before.orEmpty().keys).filter { it !in personal && now[it] != before?.get(it) }
                .forEach { Log.d("Settings", "$it: ${if (before == null) "" else "${show(before?.get(it))} -> "}${show(now[it])}") }
            before = now
        }
    }

    private fun logMemory() = scope.launch {
        while (true) {
            val runtime = Runtime.getRuntime()
            Log.d(
                TAG, "memory: java ${(runtime.totalMemory() - runtime.freeMemory()) shr 20}/${runtime.maxMemory() shr 20} MB, " +
                    "native ${Debug.getNativeHeapAllocatedSize() shr 20} MB, threads ${Thread.activeCount()}"
            )
            delay(60_000)
        }
    }
}
