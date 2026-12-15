package cc.tomko.outify

import androidx.activity.ComponentActivity
import android.app.SearchManager
import android.os.Bundle
import cc.tomko.outify.core.SpClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.services.VoiceSearch
import dagger.hilt.android.AndroidEntryPoint
import jakarta.inject.Inject
import kotlin.concurrent.thread

/**
 * Target of "play X on Outify" from Gemini / Google Assistant
 * (android.media.action.MEDIA_PLAY_FROM_SEARCH). Empty query ("play music") shuffles liked songs.
 */
@AndroidEntryPoint
class VoicePlayActivity : ComponentActivity() {
    @Inject lateinit var spirc: SpircWrapper
    @Inject lateinit var spClient: SpClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val query = intent.getStringExtra(SearchManager.QUERY)
        val extras = intent.extras
        thread {
            val hit = runCatching { VoiceSearch.resolve(spClient, query, extras) }.getOrNull()
            if (hit != null) spirc.load(OutifyUri.fromUriString(hit), null)
            else spirc.shuffleLoad(OutifyUri.Liked.toUriString())
        }
        finish()
    }
}
