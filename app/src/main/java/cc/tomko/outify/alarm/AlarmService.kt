package cc.tomko.outify.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import cc.tomko.outify.MainActivity
import cc.tomko.outify.R
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.playback.PlaybackStateHolder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Plays the alarm and raises the volume. Stays in the foreground as long as the alarm music
 * plays: Android only lets an app touch audio from the background while it does.
 */
@AndroidEntryPoint
class AlarmService : Service() {
    @Inject
    lateinit var spirc: SpircWrapper

    @Inject
    lateinit var playback: PlaybackStateHolder

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var run: Job? = null
    private var fallback: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val playingHere: Boolean
        get() = playback.state.value.let { it.isPlaying && it.isActiveDevice }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Without the permission to ring again it keeps ringing.
        if (intent?.action == ACTION_SNOOZE && !AlarmScheduler.snooze(this)) return START_NOT_STICKY
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_SNOOZE) {
            run?.cancel()
            // Not while another device has playback: that is not ours to pause.
            if (playback.state.value.isActiveDevice) spirc.playerPause()
            stopSelf()
            return START_NOT_STICKY
        }
        showNotification()
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "outify:alarm")
                .apply {
                    setReferenceCounted(false)
                    acquire(MAX_MS + FALLBACK_MS)
                }
        }
        run?.cancel()
        stopFallback()
        run = scope.launch {
            ring(AlarmStore(this@AlarmService).load())
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun ring(alarm: Alarm) {
        val audio = getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = (alarm.volumePercent * max / 100).coerceIn(1, max)
        // So that "playing" afterwards means the alarm load worked.
        if (playingHere) {
            spirc.playerPause()
            // Soloist reports the pause a moment later.
            withTimeoutOrNull(5_000) { playback.state.first { !(it.isPlaying && it.isActiveDevice) } }
        }
        setVolume(audio, 1)

        val ramp = scope.launch {
            val start = SystemClock.elapsedRealtime()
            val rampMs = alarm.rampMinutes * 60_000L
            do {
                val elapsed = SystemClock.elapsedRealtime() - start
                // Written every second: Soloist and volume keys change the stream too.
                setVolume(audio, rampStep(elapsed, rampMs, target))
                delay(1_000)
            } while (elapsed < rampMs)
        }
        val load = scope.launch {
            val loaded = try {
                spirc.loadHere(alarm.uri, alarm.shuffle)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "alarm load failed", e)
                false
            }
            if (!loaded) startFallback()
        }
        try {
            if (withTimeoutOrNull(START_TIMEOUT_MS) { awaitPlaying() } == null) {
                startFallback()
                if (withTimeoutOrNull(FALLBACK_MS) { awaitPlaying() } == null) return
            }
            stopFallback()
            if (withTimeoutOrNull(MAX_MS) { awaitPaused() } == null) spirc.playerPause()
        } finally {
            ramp.cancel()
            load.cancel()
        }
    }

    private suspend fun awaitPlaying() {
        playback.state.first { it.isPlaying && it.isActiveDevice }
    }

    /** Returns once playback stayed paused for a while: track changes may flicker. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitPaused() {
        playback.state.map { it.isPlaying && it.isActiveDevice }
            .distinctUntilChanged()
            .transformLatest { playing ->
                if (!playing) {
                    delay(10_000)
                    emit(Unit)
                }
            }
            .first()
    }

    private fun setVolume(audio: AudioManager, step: Int) {
        // Refused under Do Not Disturb on some devices.
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
            .onFailure { Log.w(TAG, "cannot set the volume", it) }
    }

    /** The system alarm sound on the alarm stream: the alarm must not stay silent. */
    private fun startFallback() {
        if (fallback != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val player = MediaPlayer()
        runCatching {
            val audio = getSystemService(AudioManager::class.java)
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
                audio.setStreamVolume(
                    AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) / 2, 0
                )
            }
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            )
            player.setDataSource(this, sound)
            player.isLooping = true
            player.prepare()
            player.start()
            fallback = player
        }.onFailure {
            Log.e(TAG, "cannot play the alarm sound", it)
            player.release()
        }
    }

    private fun stopFallback() {
        fallback?.release()
        fallback = null
    }

    private fun showNotification() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.alarm_title), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null) }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, AlarmService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val snooze = PendingIntent.getService(
            this, 0, Intent(this, AlarmService::class.java).setAction(ACTION_SNOOZE), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.alarm_title))
            .setContentText(getString(R.string.alarm_ringing))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.alarm_snooze, AlarmScheduler.SNOOZE_MINUTES), snooze)
            .addAction(0, getString(R.string.alarm_stop), stop)
            .build()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )
    }

    override fun onDestroy() {
        scope.cancel()
        stopFallback()
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "alarm"
        private const val TAG = "AlarmService"
        private const val ACTION_STOP = "cc.tomko.outify.alarm.STOP"
        private const val ACTION_SNOOZE = "cc.tomko.outify.alarm.SNOOZE"
        private const val NOTIFICATION_ID = 4712
        private const val START_TIMEOUT_MS = 60_000L
        private const val FALLBACK_MS = 10 * 60_000L
        private const val MAX_MS = 60 * 60_000L
    }
}
