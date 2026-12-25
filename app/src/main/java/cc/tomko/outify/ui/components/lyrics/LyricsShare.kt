package cc.tomko.outify.ui.components.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cc.tomko.outify.core.model.LyricLine

const val MAX_SHARE_LINES = 5

/** White text on a colour of at most this luminance keeps a contrast of at least 4.5:1. */
private const val MAX_CARD_LUMINANCE = 0.18f

/** The lines that can be put on a card; instrumental gaps are left out. */
fun shareableLines(lines: List<LyricLine>): List<LyricLine> = lines.filter { it.text.isNotBlank() }

/**
 * Index into [shareableLines] of the line sung at [positionMs], or null before it, in a gap, or
 * when the lyrics are unsynced (every line carries the same timestamp).
 */
fun currentShareLine(lines: List<LyricLine>, positionMs: Long): Int? {
    if (lines.size > 1 && lines.all { it.timestampMs == lines[0].timestampMs }) return null
    val current = lines.lastOrNull { it.timestampMs <= positionMs } ?: return null
    return shareableLines(lines).indexOf(current).takeIf { it >= 0 }
}

fun toggleShareLine(selected: Set<Int>, index: Int): Set<Int> = when {
    index in selected -> selected - index
    selected.size < MAX_SHARE_LINES -> selected + index
    else -> selected
}

fun Color.darkenedForWhiteText(): Color {
    var color = this
    while (color.luminance() > MAX_CARD_LUMINANCE) {
        color = color.copy(
            red = color.red * 0.95f,
            green = color.green * 0.95f,
            blue = color.blue * 0.95f,
        )
    }
    return color
}
