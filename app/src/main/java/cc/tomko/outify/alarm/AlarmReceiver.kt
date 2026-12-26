package cc.tomko.outify.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/** Rings the alarm, and sets it again when the system has dropped or shifted it. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CANCEL_SNOOZE) {
            AlarmScheduler.cancelSnooze(context)
            return
        }
        if (intent.action == ACTION_SNOOZE_OVER) {
            AlarmScheduler.cancelSnooze(context)
            ring(context)
            return
        }
        if (intent.action != ACTION_FIRE) {
            // Only schedules: a boot receiver must not start audio.
            AlarmScheduler.restore(context)
            return
        }
        val alarm = AlarmStore(context).load()
        if (!alarm.enabled) return
        // triggerAt = 0 so that a repeating alarm moves on and a one-shot switches off.
        AlarmScheduler.apply(
            context,
            if (alarm.days.isNotEmpty()) alarm.copy(triggerAt = 0).rescheduled(System.currentTimeMillis())
            else alarm.copy(enabled = false, triggerAt = 0)
        )
        ring(context)
    }

    private fun ring(context: Context) {
        try {
            ContextCompat.startForegroundService(context, Intent(context, AlarmService::class.java))
        } catch (e: IllegalStateException) {
            Log.e("AlarmReceiver", "cannot start the alarm service", e)
        }
    }

    companion object {
        const val ACTION_FIRE = "cc.tomko.outify.alarm.FIRE"
        const val ACTION_SNOOZE_OVER = "cc.tomko.outify.alarm.SNOOZE_OVER"
        const val ACTION_CANCEL_SNOOZE = "cc.tomko.outify.alarm.CANCEL_SNOOZE"
    }
}
