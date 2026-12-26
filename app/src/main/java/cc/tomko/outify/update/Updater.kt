package cc.tomko.outify.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import cc.tomko.outify.BuildConfig
import cc.tomko.outify.R
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "Updater"
private const val LATEST = "https://api.github.com/repos/norobb/Outify/releases/latest"

/**
 * Looks for a newer GitHub release once per start, downloads its APK for this phone,
 * checks it against the release's SHA256SUMS.txt and hands it to the system installer.
 * Android still asks the user to confirm the install.
 */
@Singleton
class Updater @Inject constructor(@ApplicationContext private val context: Context) {
    private var started = false
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkAndInstall() {
        // A release would not replace the debug app but land next to it
        if (started || BuildConfig.DEBUG) return
        started = true
        // Offline or rate limited is normal: stay silent and try again at the next start.
        runCatching { withContext(Dispatchers.IO) { run() } }
            .onFailure { Log.w(TAG, "update check failed", it) }
    }

    private suspend fun run() {
        val dir = File(context.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val release = json.decodeFromString<GhRelease>(get(LATEST).decodeToString())
        if (release.draft || release.prerelease) return
        if (!UpdateLogic.isNewer(release.tag, BuildConfig.VERSION_NAME)) return
        val apk = UpdateLogic.pickApk(release.assets, Build.SUPPORTED_ABIS.toList()) ?: return
        // No checksum, no install.
        val sums = release.assets.find { it.name == "SHA256SUMS.txt" } ?: return
        val expected = UpdateLogic.sha256For(get(sums.url).decodeToString(), apk.name) ?: return

        withContext(Dispatchers.Main) {
            Toast.makeText(context, context.getString(R.string.update_downloading, release.tag), Toast.LENGTH_LONG).show()
        }
        val file = File(dir, apk.name)
        val actual = download(apk.url, file)
        if (actual != expected) {
            file.delete()
            error("checksum mismatch for ${apk.name}")
        }
        install(file)
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "Outify-Updater")
    }

    private fun get(url: String): ByteArray = open(url).run {
        try { inputStream.use { it.readBytes() } } finally { disconnect() }
    }

    /** Writes [url] to [file] and returns its SHA-256 as hex. */
    private fun download(url: String, file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = open(url)
        try {
            connection.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("update.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val callback = PendingIntent.getBroadcast(
                context, id,
                Intent(context, UpdateReceiver::class.java).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(callback.intentSender)
        }
    }
}

/** Receives the installer's status; opens the system's confirmation when it asks for one. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> Log.w(TAG, "install status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
