package cc.tomko.outify

import androidx.activity.ComponentActivity
import android.os.Bundle
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import dagger.hilt.android.AndroidEntryPoint
import jakarta.inject.Inject

/** Launcher shortcut target: shuffles the liked songs without opening the UI. */
@AndroidEntryPoint
class ShortcutPlayActivity : ComponentActivity() {
    @Inject
    lateinit var spirc: SpircWrapper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        spirc.runWhenUsable("shortcut") { spirc.shuffleLoad(OutifyUri.Liked.toUriString()) }
        finish()
    }
}
