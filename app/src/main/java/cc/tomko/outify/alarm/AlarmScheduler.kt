package cc.tomko.outify.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import cc.tomko.outify.MainActivity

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
        } else if (canSchedule(context)) {
            val show = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
            )
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(alarm.triggerAt, show), fire)
        }
        return alarm
    }

    /** After a reboot, update, clock change, new permission or app start. */
    fun restore(context: Context) {
        val alarm = AlarmStore(context).load()
        if (alarm.enabled) apply(context, alarm.rescheduled(System.currentTimeMillis()))
    }
}
