package cc.tomko.outify.offline

import cc.tomko.outify.ALBUM_COVER_URL
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import java.io.File

/**
 * Serves Spotify cover URLs from the covers saved with downloads, so artwork
 * shows offline (and costs no data) for everything that is downloaded.
 */
class OfflineCoverInterceptor(private val dir: File) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = when (val data = chain.request.data) {
            is String -> data
            is coil3.Uri -> data.toString()
            is android.net.Uri -> data.toString()
            else -> null
        }
        if (url != null && url.startsWith(ALBUM_COVER_URL)) {
            val id = url.removePrefix(ALBUM_COVER_URL)
            if (id.isNotBlank() && '/' !in id) {
                val file = File(dir, id)
                if (file.exists()) {
                    return chain.withRequest(chain.request.newBuilder().data(file).build()).proceed()
                }
            }
        }
        return chain.proceed()
    }
}
