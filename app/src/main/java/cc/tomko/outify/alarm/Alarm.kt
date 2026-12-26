package cc.tomko.outify.alarm

import android.content.Context
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The one alarm. [triggerAt] is when it is next due (epoch ms), 0 while off. */
data class Alarm(
    val enabled: Boolean = false,
    val hour: Int = 7,
    val minute: Int = 0,
    /** Weekdays it repeats on; empty: rings once. */
    val days: Set<DayOfWeek> = emptySet(),
    val uri: String = "outify:liked",
    /** Playlist name, empty for Liked songs. */
    val name: String = "",
    val shuffle: Boolean = true,
    val volumePercent: Int = 60,
    val rampMinutes: Int = 5,
    val triggerAt: Long = 0,
)

/** The next time the clock shows [hour]:[minute] after [now] on one of [days] (empty: any), in the zone of [now]. */
fun nextTrigger(now: ZonedDateTime, hour: Int, minute: Int, days: Set<DayOfWeek> = emptySet()): Long {
    val time = LocalTime.of(hour, minute)
    // Up to a week ahead: today's weekday may be the only one and its time already over.
    return (0L..7L).map { ZonedDateTime.of(now.toLocalDate().plusDays(it), time, now.zone) }
        .first { it.isAfter(now) && (days.isEmpty() || it.dayOfWeek in days) }
        .toInstant().toEpochMilli()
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
    days.isEmpty() && triggerAt in 1..nowMs -> copy(enabled = false, triggerAt = 0)
    else -> copy(triggerAt = nextTrigger(Instant.ofEpochMilli(nowMs).atZone(zone), hour, minute, days))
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
            days = prefs.getStringSet("days", null)?.map(DayOfWeek::valueOf)?.toSet()
                // Before weekdays could be chosen: the old switch.
                ?: if (prefs.getBoolean("daily", false)) DayOfWeek.entries.toSet() else d.days,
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
            .putStringSet("days", alarm.days.map { it.name }.toSet())
            .putString("uri", alarm.uri)
            .putString("name", alarm.name)
            .putBoolean("shuffle", alarm.shuffle)
            .putInt("volume", alarm.volumePercent)
            .putInt("ramp", alarm.rampMinutes)
            .putLong("trigger_at", alarm.triggerAt)
            .apply()
    }
}
