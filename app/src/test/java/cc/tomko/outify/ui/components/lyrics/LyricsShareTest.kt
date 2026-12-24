package cc.tomko.outify.ui.components.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import cc.tomko.outify.core.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsShareTest {
    private val lines = listOf(
        LyricLine(1000, "one"),
        LyricLine(2000, " "),
        LyricLine(3000, "two"),
    )

    @Test
    fun `current line indexes the shareable lines`() {
        assertNull(currentShareLine(lines, 500))
        assertEquals(0, currentShareLine(lines, 1500))
        assertNull(currentShareLine(lines, 2500))
        assertEquals(1, currentShareLine(lines, 9000))
    }

    @Test
    fun `unsynced lyrics have no current line`() {
        val unsynced = listOf(LyricLine(0, "one"), LyricLine(0, "two"))
        assertNull(currentShareLine(unsynced, 9000))
        assertEquals(0, currentShareLine(listOf(LyricLine(0, "one")), 9000))
    }

    @Test
    fun `selection stops at the limit and can be undone`() {
        val full = (0..6).fold(emptySet<Int>()) { selected, i -> toggleShareLine(selected, i) }
        assertEquals(setOf(0, 1, 2, 3, 4), full)
        assertEquals(setOf(0, 1, 3, 4), toggleShareLine(full, 2))
    }

    @Test
    fun `card colours are readable behind white text`() {
        listOf(Color.White, Color.Yellow, Color.Cyan, Color(0xFF777777), Color.Black).forEach {
            val contrast = 1.05f / (it.darkenedForWhiteText().luminance() + 0.05f)
            assertTrue("$it: $contrast", contrast >= 4.5f)
        }
        assertEquals(Color.Black, Color.Black.darkenedForWhiteText())
    }
}
