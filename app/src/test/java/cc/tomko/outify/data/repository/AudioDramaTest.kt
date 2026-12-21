package cc.tomko.outify.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDramaTest {
    @Test
    fun recognisesAudioDramaNames() {
        assertTrue(AudioDramaDetector.looksLike("Folge 225: Die Schattenmänner", emptyList()))
        assertTrue(AudioDramaDetector.looksLike("001/und der Super-Papagei", emptyList()))
        assertTrue(AudioDramaDetector.looksLike("Unbekannt", listOf("Kapitel 1", "Kapitel 2: Spuren", "Outro")))
        assertTrue(AudioDramaDetector.looksLike("Das Hörspiel zum Film", emptyList()))
    }

    @Test
    fun leavesMusicAlone() {
        assertFalse(AudioDramaDetector.looksLike("Abbey Road", listOf("Come Together", "Something")))
        // One "Part 2" song does not make a music album a drama.
        assertFalse(AudioDramaDetector.looksLike("Album", listOf("Intro", "Song, Part 2", "Outro", "Bonus")))
    }

    @Test
    fun finishedOnlyAtEndOfLastChapter() {
        val p = AudioDramaProgress("a", "A", trackUri = "t", trackName = "T", trackIndex = 9, trackCount = 10, durationMs = 300_000)
        assertFalse(p.copy(positionMs = 100_000).finished)
        assertTrue(p.copy(positionMs = 290_000).finished)
        assertFalse(p.copy(trackIndex = 4, positionMs = 299_000).finished)
        assertEquals(0.45f, p.copy(trackIndex = 4, positionMs = 150_000).overallProgress, 0.001f)
    }
}
