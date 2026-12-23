package cc.tomko.outify.data.repository

import cc.tomko.outify.data.database.history.PlayRow
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningHabitsTest {
    private fun play(time: String, track: String, artist: String = "a", zone: ZoneId = ZoneOffset.UTC) =
        PlayRow(LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli(), "spotify:track:$track", artist)

    @Test
    fun countsDistinctItemsDaysAndTheLongestStreak() {
        val habits = listeningHabits(
            listOf(
                play("2026-03-09T08:00", "1"), // Monday
                play("2026-03-02T20:00", "1"), // Monday, unordered input
                play("2026-03-03T07:00", "2", "b"),
                play("2026-03-04T09:00", "2", ""),
            ),
            ZoneOffset.UTC,
        )
        assertEquals(ListeningHabits(2, 2, 4, 3, Daypart.MORNING, DayOfWeek.MONDAY), habits)
    }

    @Test
    fun usesTheDeviceZoneAndBreaksTiesTowardsTheEarlierBlock() {
        val rows = listOf(play("2026-03-02T23:30", "1"), play("2026-03-03T00:30", "1"))
        assertEquals(2, listeningHabits(rows, ZoneOffset.UTC)!!.activeDays)
        assertEquals(Daypart.NIGHT, listeningHabits(rows, ZoneOffset.UTC)!!.daypart)
        val shifted = listeningHabits(rows, ZoneOffset.ofHours(1))!!
        assertEquals(1, shifted.activeDays)
        assertEquals(DayOfWeek.TUESDAY, shifted.weekday)
    }

    @Test
    fun noPlaysNoHabits() {
        assertNull(listeningHabits(emptyList(), ZoneOffset.UTC))
    }
}
