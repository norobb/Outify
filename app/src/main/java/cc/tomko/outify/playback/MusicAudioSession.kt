package cc.tomko.outify.playback

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.AudioEffect

/**
 * One audio session for every music output (librespot, Soloist, downloads), so the
 * device's equalizer applies to all of them.
 */
object MusicAudioSession {
    private var id = 0

    /** 0 ([AudioManager.AUDIO_SESSION_ID_GENERATE]) if the device gives no session. */
    @Synchronized
    fun id(context: Context): Int {
        if (id <= 0) {
            id = context.getSystemService(AudioManager::class.java).generateAudioSessionId().coerceAtLeast(0)
        }
        return id
    }

    /** Lets effect apps re-apply their saved settings to this process's session. */
    fun announce(context: Context) {
        context.sendBroadcast(describe(context, Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)))
    }

    /** The device's equalizer for this session; start it for a result so it learns who asks. */
    fun panel(context: Context): Intent =
        describe(context, Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL))

    private fun describe(context: Context, intent: Intent): Intent = intent
        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, id(context))
        .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
}
