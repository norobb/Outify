package cc.tomko.outify.offline

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import cc.tomko.outify.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Runs the offline download queue in the foreground (Android stops background
 * work after a while, and a playlist takes as long as its music with Soloist).
 */
@AndroidEntryPoint
class OfflineDownloadService : Service() {
    @Inject
    lateinit var offline: OfflineManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var run: Job? = null
    @Volatile
    private var total = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.offline_channel), NotificationManager.IMPORTANCE_LOW)
        )
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            )
        } catch (e: Exception) {
            // Refused (from the background, or the daily data sync time is used up): next time.
            android.util.Log.w("Offline", "download service not allowed now: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        if (run?.isActive != true) {
            run = scope.launch {
                // At most once a second (a StateFlow drops what a slow collector misses) and off
                // the main thread: progress changes many
                // times a second with several songs recording, and the UI must stay smooth.
                val updates = launch(kotlinx.coroutines.Dispatchers.Default) {
                    offline.status.collect { status ->
                        total = maxOf(total, status.pending)
                        manager.notify(NOTIFICATION_ID, notification(status))
                        delay(1_000)
                    }
                }
                try {
                    offline.runQueue()
                } finally {
                    updates.cancel()
                    stop()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(status: OfflineManager.Status?) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(getString(R.string.offline_notification_title))
        .setOngoing(true)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
        )
        .addAction(
            0, getString(R.string.offline_notification_stop),
            PendingIntent.getService(
                this, 1, Intent(this, OfflineDownloadService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
        )
        .apply {
            if (status == null) {
                setProgress(0, 0, true)
                return@apply
            }
            val remaining = status.pending
            val done = (total - remaining).coerceAtLeast(0)
            val current = status.active.maxByOrNull { it.progress }
            setContentText(
                current?.let { getString(R.string.offline_notification_text, it.name, remaining) }
                    ?: getString(R.string.offline_notification_preparing)
            )
            if (total > 0) setSubText(getString(R.string.offline_notification_overall, done, total))
            // The bar follows the song being recorded: over a whole long queue it would
            // sit near 0 % for hours (one song of 275 is 0.4 %).
            if (current != null) setProgress(1000, (current.progress * 1000).toInt().coerceIn(0, 1000), false)
            else setProgress(0, 0, true)
        }
        .build()

    private fun stop() {
        run?.cancel()
        run = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15 limits data sync services to 6 h a day: stop cleanly, the rest waits. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "offline_downloads"
        private const val NOTIFICATION_ID = 4712
        const val ACTION_STOP = "cc.tomko.outify.offline.STOP"
    }
}
