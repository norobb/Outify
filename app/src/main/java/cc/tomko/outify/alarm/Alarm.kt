package cc.tomko.outify.alarm

import android.content.Context
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The one alarm. [triggerAt] is when it is next due (epoch ms), 0 while off. */
data class Alarm(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    val daily: Boolean = false,
    val uri: String = "outify:liked",
    /** Playlist name, empty for Liked songs. */
    val name: String = "",
    val shuffle: Boolean = true,
    val volumePercent: Int = 60,
    val rampMinutes: Int = 5,
    val triggerAt: Long = 0,
)

/** The next time the clock shows [hour]:[minute] after [now], in the zone of [now]. */
fun nextTrigger(now: ZonedDateTime, hour: Int, minute: Int): Long {
    val time = LocalTime.of(hour, minute)
    val today = ZonedDateTime.of(now.toLocalDate(), time, now.zone)
    val next = if (today.isAfter(now)) today
    else ZonedDateTime.of(now.toLocalDate().plusDays(1), time, now.zone)
    return next.toInstant().toEpochMilli()
}

/** How long after its time an alarm may still be on its way to the receiver. */
private const val DELIVERY_GRACE_MS = 60_000L

/**
 * The alarm as it has to be scheduled at [nowMs]: a one-shot whose time passed while nothing
 * could ring (phone off) is switched off instead of ringing late or a day later. An alarm that
 * is only just due keeps its time, so that restoring cannot cancel it before it has rung.
 */
fun Alarm.rescheduled(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Alarm = when {
    !enabled -> copy(triggerAt = 0)
    triggerAt in nowMs - DELIVERY_GRACE_MS..nowMs -> this
    !daily && triggerAt in 1..nowMs -> copy(enabled = false, triggerAt = 0)
    else -> copy(triggerAt = nextTrigger(Instant.ofEpochMilli(nowMs).atZone(zone), hour, minute))
}

/** Volume step [elapsedMs] into a linear ramp from 1 to [target]. */
fun rampStep(elapsedMs: Long, rampMs: Long, target: Int): Int =
    if (elapsedMs >= rampMs) target
    else 1 + ((target - 1) * elapsedMs.coerceAtLeast(0) / rampMs).toInt()

/** Own preferences file: readable at once in a receiver, and not part of Outify's backup. */
class AlarmStore(context: Context) {
    private val prefs = context.getSharedPreferences("alarm", Context.MODE_PRIVATE)

    fun load(): Alarm {
        val d = Alarm()
        return Alarm(
            enabled = prefs.getBoolean("enabled", d.enabled),
            hour = prefs.getInt("hour", d.hour),
            minute = prefs.getInt("minute", d.minute),
            daily = prefs.getBoolean("daily", d.daily),
            uri = prefs.getString("uri", d.uri) ?: d.uri,
            name = prefs.getString("name", d.name) ?: d.name,
            shuffle = prefs.getBoolean("shuffle", d.shuffle),
            volumePercent = prefs.getInt("volume", d.volumePercent),
            rampMinutes = prefs.getInt("ramp", d.rampMinutes),
            triggerAt = prefs.getLong("trigger_at", d.triggerAt),
        )
    }

    fun save(alarm: Alarm) {
        prefs.edit()
            .putBoolean("enabled", alarm.enabled)
            .putInt("hour", alarm.hour)
            .putInt("minute", alarm.minute)
            .putBoolean("daily", alarm.daily)
            .putString("uri", alarm.uri)
            .putString("name", alarm.name)
            .putBoolean("shuffle", alarm.shuffle)
            .putInt("volume", alarm.volumePercent)
            .putInt("ramp", alarm.rampMinutes)
            .putLong("trigger_at", alarm.triggerAt)
            .apply()
    }
}
