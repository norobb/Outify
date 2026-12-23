package cc.tomko.outify.debug

import android.app.Application
import android.content.Context

/** The debug build's tools; the release has none. */
object DebugTools {
    const val AVAILABLE = false
    fun install(app: Application) = Unit
    fun shareLogs(context: Context) = Unit
}
