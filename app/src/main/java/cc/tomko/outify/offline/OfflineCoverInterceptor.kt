package cc.tomko.outify.offline

import cc.tomko.outify.ALBUM_COVER_URL
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import java.io.File

/**
 * Serves Spotify cover URLs from the covers saved with downloads, and any
 * pinned image ([cc.tomko.outify.utils.PinnedImages], e.g. the profile picture)
 * from its file, so they show offline and cost no data.
 */
class OfflineCoverInterceptor(private val dir: File, private val pinned: File) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = when (val data = chain.request.data) {
            is String -> data
            is coil3.Uri -> data.toString()
            is android.net.Uri -> data.toString()
            else -> null
        }
        if (url != null) {
            val file = cc.tomko.outify.utils.PinnedImages.file(pinned, url)
            if (file.exists()) return chain.withRequest(chain.request.newBuilder().data(file).build()).proceed()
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
