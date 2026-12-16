package cc.tomko.outify.utils

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Images kept in the app's files (not the image cache, which evicts), for
 * things that must show offline too, such as the account's profile picture.
 * Coil serves a pinned URL from here ([cc.tomko.outify.offline.OfflineCoverInterceptor]).
 */
object PinnedImages {
    private const val TAG = "PinnedImages"
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    fun dir(context: Context) = File(context.filesDir, "pinned_images")

    fun file(dir: File, url: String): File {
        val hash = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, hash)
    }

    /** Downloads [url] once; later calls for the same URL do nothing. */
    suspend fun pin(context: Context, url: String) = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext
        val target = file(dir(context), url)
        if (target.exists()) return@withContext
        target.parentFile?.mkdirs()
        runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return@use
                val tmp = File(target.path + ".part")
                response.body?.byteStream()?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(target)
            }
        }.onFailure { Log.w(TAG, "could not keep $url: $it") }
    }
}
