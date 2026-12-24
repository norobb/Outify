package cc.tomko.outify.playback

import androidx.annotation.StringRes
import cc.tomko.outify.R
import kotlin.math.ln
import kotlin.math.roundToInt

/** A point of an equalizer curve; curves are sorted by [hz]. */
data class EqPoint(val hz: Int, val db: Float)

private fun curve(vararg points: Pair<Int, Int>) = points.map { EqPoint(it.first, it.second.toFloat()) }

/**
 * Curves instead of per-band levels, because phones differ in their number of bands.
 * Boosts stay at or below 5 dB to limit clipping. [CUSTOM] takes its curve from the settings.
 */
enum class EqualizerPreset(@param:StringRes val label: Int, val curve: List<EqPoint>) {
    FLAT(R.string.equalizer_preset_flat, emptyList()),
    BASS_BOOST(R.string.equalizer_preset_bass_boost, curve(60 to 5, 230 to 3, 910 to 0)),
    BASS_CUT(R.string.equalizer_preset_bass_cut, curve(60 to -6, 230 to -3, 910 to 0)),
    TREBLE_BOOST(R.string.equalizer_preset_treble_boost, curve(910 to 0, 3_600 to 3, 14_000 to 5)),
    VOCAL(R.string.equalizer_preset_vocal, curve(60 to -2, 230 to 0, 910 to 3, 3_600 to 3, 14_000 to 0)),
    ROCK(R.string.equalizer_preset_rock, curve(60 to 4, 230 to 2, 910 to -1, 3_600 to 2, 14_000 to 4)),
    POP(R.string.equalizer_preset_pop, curve(60 to -1, 230 to 2, 910 to 4, 3_600 to 2, 14_000 to -1)),
    ELECTRONIC(R.string.equalizer_preset_electronic, curve(60 to 5, 230 to 2, 910 to -1, 3_600 to 2, 14_000 to 4)),
    CUSTOM(R.string.equalizer_preset_custom, emptyList()),
}

/** Gain at [hz], linear over log frequency and flat beyond the outer points. */
fun List<EqPoint>.gainAt(hz: Int): Float {
    if (isEmpty()) return 0f
    val above = indexOfFirst { it.hz >= hz }
    if (above == 0) return first().db
    if (above < 0) return last().db
    val low = this[above - 1]
    val high = this[above]
    val t = ln(hz.toDouble() / low.hz) / ln(high.hz.toDouble() / low.hz)
    return (low.db + (high.db - low.db) * t).toFloat()
}

/** The level in millibels for a band centered at [centerMilliHz], within the device's range. */
fun List<EqPoint>.bandLevel(centerMilliHz: Int, minLevel: Int, maxLevel: Int): Int =
    (gainAt(centerMilliHz / 1_000) * 100).roundToInt().coerceIn(minLevel, maxLevel)

fun List<EqPoint>.encode(): String = joinToString(";") { "${it.hz}:${it.db}" }

/** Skips anything malformed: the string may come from a backup file. */
fun decodeCurve(text: String): List<EqPoint> = text.split(';').mapNotNull { point ->
    val hz = point.substringBefore(':').toIntOrNull()
    val db = point.substringAfter(':', "").toFloatOrNull()
    if (hz != null && hz > 0 && db != null && db.isFinite()) EqPoint(hz, db) else null
}.distinctBy { it.hz }.sortedBy { it.hz }
