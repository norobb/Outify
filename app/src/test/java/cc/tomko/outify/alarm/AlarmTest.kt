package cc.tomko.outify.alarm

import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AlarmTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun at(month: Int, day: Int, hour: Int, minute: Int) =
        ZonedDateTime.of(2027, month, day, hour, minute, 0, 0, zone)

    private fun millis(time: ZonedDateTime) = time.toInstant().toEpochMilli()

    @Test
    fun triggersTodayOrTomorrow() {
        assertEquals(millis(at(1, 10, 7, 0)), nextTrigger(at(1, 10, 6, 59), 7, 0))
        assertEquals(millis(at(1, 11, 7, 0)), nextTrigger(at(1, 10, 7, 0), 7, 0))
    }

    @Test
    fun ringsOnTheNextChosenWeekday() {
        // 2027-01-10 is a Sunday.
        val weekdays = DayOfWeek.entries.toSet() - DayOfWeek.SATURDAY - DayOfWeek.SUNDAY
        assertEquals(millis(at(1, 11, 7, 0)), nextTrigger(at(1, 8, 7, 0), 7, 0, weekdays))
        assertEquals(millis(at(1, 17, 7, 0)), nextTrigger(at(1, 10, 7, 0), 7, 0, setOf(DayOfWeek.SUNDAY)))
        assertEquals(millis(at(1, 10, 7, 0)), nextTrigger(at(1, 10, 6, 0), 7, 0, setOf(DayOfWeek.SUNDAY)))
    }

    @Test
    fun followsTheWallClockAcrossDaylightSaving() {
        // Clocks jump 2:00 -> 3:00 on 2027-03-28.
        assertEquals(millis(at(3, 28, 7, 0)), nextTrigger(at(3, 27, 8, 0), 7, 0))
        assertEquals(millis(at(3, 28, 3, 30)), nextTrigger(at(3, 28, 0, 0), 2, 30))
    }

    @Test
    fun missedOneShotIsSwitchedOffAndDailyMovesOn() {
        val now = millis(at(1, 10, 9, 0))
        val missed = Alarm(enabled = true, triggerAt = millis(at(1, 10, 7, 0)))
        assertFalse(missed.rescheduled(now, zone).enabled)
        assertEquals(millis(at(1, 11, 7, 0)), missed.copy(days = DayOfWeek.entries.toSet()).rescheduled(now, zone).triggerAt)
        assertEquals(millis(at(1, 11, 7, 0)), missed.copy(triggerAt = 0).rescheduled(now, zone).triggerAt)
    }

    @Test
    fun alarmThatIsJustDueKeepsItsTimeSoItStillRings() {
        val due = millis(at(1, 10, 7, 0))
        val alarm = Alarm(enabled = true, triggerAt = due)
        listOf(alarm, alarm.copy(days = DayOfWeek.entries.toSet())).forEach {
            assertEquals(it, it.rescheduled(due, zone))
            assertEquals(it, it.rescheduled(due + 60_000, zone))
        }
        assertFalse(alarm.rescheduled(due + 60_001, zone).enabled)
    }

    @Test
    fun rampRisesFromOneToTarget() {
        assertEquals(1, rampStep(0, 60_000, 9))
        assertEquals(5, rampStep(30_000, 60_000, 9))
        assertEquals(9, rampStep(60_000, 60_000, 9))
        assertEquals(1, rampStep(30_000, 60_000, 1))
    }
}
