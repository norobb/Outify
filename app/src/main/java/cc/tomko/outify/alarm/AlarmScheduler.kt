package cc.tomko.outify.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import cc.tomko.outify.MainActivity
import cc.tomko.outify.R
import java.util.Date

object AlarmScheduler {
    fun canSchedule(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /**
     * Stores [alarm] and sets or cancels the system alarm to match. Without the permission it
     * stays stored and is set once the permission is there. Returns what was stored.
     */
    fun apply(context: Context, alarm: Alarm): Alarm {
        AlarmStore(context).save(alarm)
        val manager = context.getSystemService(AlarmManager::class.java)
        val fire = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_FIRE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (!alarm.enabled) {
            manager.cancel(fire)
            cancelSnooze(context)
        } else if (canSchedule(context)) {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.triggerAt, openApp(context)), fire)
        }
        return alarm
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun snoozeIntent(context: Context, action: String) = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlarmReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE
    )

    /**
     * Rings again in [SNOOZE_MINUTES], beside the alarm's own next time. Returns whether it is set.
     * shortcut: a reboot meanwhile drops it; store the time if anyone misses that.
     */
    fun snooze(context: Context): Boolean {
        if (!canSchedule(context)) return false
        val at = System.currentTimeMillis() + SNOOZE_MINUTES * 60_000L
        context.getSystemService(AlarmManager::class.java).setAlarmClock(
            AlarmManager.AlarmClockInfo(at, openApp(context)),
            snoozeIntent(context, AlarmReceiver.ACTION_SNOOZE_OVER)
        )
        val notification = NotificationCompat.Builder(context, AlarmService.CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.alarm_title))
            .setContentText(
                context.getString(R.string.alarm_snoozed_until, DateFormat.getTimeFormat(context).format(Date(at)))
            )
            .setSilent(true)
            .setOngoing(true)
            .setContentIntent(openApp(context))
            .addAction(
                0, context.getString(R.string.common_cancel),
                snoozeIntent(context, AlarmReceiver.ACTION_CANCEL_SNOOZE)
            )
            .build()
        context.getSystemService(NotificationManager::class.java).notify(SNOOZE_NOTIFICATION_ID, notification)
        return true
    }

    fun cancelSnooze(context: Context) {
        context.getSystemService(AlarmManager::class.java)
            .cancel(snoozeIntent(context, AlarmReceiver.ACTION_SNOOZE_OVER))
        context.getSystemService(NotificationManager::class.java).cancel(SNOOZE_NOTIFICATION_ID)
    }

    const val SNOOZE_MINUTES = 10
    private const val SNOOZE_NOTIFICATION_ID = 4713

    /** After a reboot, update, clock change, new permission or app start. */
    fun restore(context: Context) {
        val alarm = AlarmStore(context).load()
        if (alarm.enabled) apply(context, alarm.rescheduled(System.currentTimeMillis()))
    }
}
