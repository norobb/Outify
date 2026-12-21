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

class AudioDramaTitleTest {
    @Test
    fun shortensChapterNames() {
        assertEquals("Teil 03", AudioDramaDetector.shortTitle("001 - und der Super-Papagei - Teil 03", "001/und der Super-Papagei"))
        assertEquals("Kapitel 08", AudioDramaDetector.shortTitle("Kapitel 08: und das weiße Auge - Folge 242", "Folge 242: und das weiße Auge"))
        assertEquals("Teil 4", AudioDramaDetector.shortTitle("Folge 62: Die gestohlenen Anzüge (Teil 4)", "Folge 62: Die gestohlenen Anzüge"))
        assertEquals("Teil 01", AudioDramaDetector.shortTitle("Superpapagei 2004 - Teil 01", "Super-Papagei 2004"))
        assertEquals("Kapitel 1 · Ein Papagei ruft", AudioDramaDetector.shortTitle("Kapitel 1: Ein Papagei ruft", "Folge 1: Super-Papagei"))
        // Nothing left to keep: the full name stays.
        assertEquals("Folge 1", AudioDramaDetector.shortTitle("Folge 1", "Folge 1: Super-Papagei"))
    }

    @Test
    fun readsEpisodeNumbers() {
        assertEquals(242, AudioDramaDetector.episodeNumber("Folge 242: und das weiße Auge"))
        assertEquals(1, AudioDramaDetector.episodeNumber("001/und der Super-Papagei"))
        assertEquals(null, AudioDramaDetector.episodeNumber("Super-Papagei 2004"))
    }
}

class AudioDramaDisplayNameTest {
    @Test
    fun musicKeepsItsName() {
        assertEquals("Song - Remastered", AudioDramaDetector.displayName("Song - Remastered", "Song (Remastered)"))
        assertEquals("Intro", AudioDramaDetector.displayName("Intro", null))
        assertEquals("Teil 03", AudioDramaDetector.displayName("001 - und der Super-Papagei - Teil 03", "001/und der Super-Papagei"))
    }
}
