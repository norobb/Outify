package cc.tomko.outify.data.repository

import cc.tomko.outify.data.database.history.PlayRow
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** Six-hour blocks of the day, in the order of their start hour. */
enum class Daypart { NIGHT, MORNING, AFTERNOON, EVENING }

data class ListeningHabits(
    val songs: Int,
    val artists: Int,
    val activeDays: Int,
    /** Longest run of consecutive days with at least one play. */
    val longestStreak: Int,
    val daypart: Daypart,
    val weekday: DayOfWeek,
)

/** Habits behind [rows] in the device's [zone]; null without plays. Ties go to the earlier block or weekday. */
fun listeningHabits(rows: List<PlayRow>, zone: ZoneId): ListeningHabits? {
    if (rows.isEmpty()) return null
    val times = rows.map { Instant.ofEpochMilli(it.playedAt).atZone(zone) }
    val days = times.map { it.toLocalDate().toEpochDay() }.distinct().sorted()
    var streak = 1
    var longest = 1
    days.zipWithNext { a, b ->
        streak = if (b == a + 1) streak + 1 else 1
        longest = maxOf(longest, streak)
    }
    return ListeningHabits(
        songs = rows.distinctBy { it.uri }.size,
        artists = rows.map { it.artistId }.filter { it.isNotEmpty() }.distinct().size,
        activeDays = days.size,
        longestStreak = longest,
        daypart = times.groupingBy { Daypart.entries[it.hour / 6] }.eachCount().mostFrequent(),
        weekday = times.groupingBy { it.dayOfWeek }.eachCount().mostFrequent(),
    )
}

private fun <K : Enum<K>> Map<K, Int>.mostFrequent(): K =
    entries.sortedBy { it.key }.maxBy { it.value }.key
