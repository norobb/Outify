package cc.tomko.outify.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerPresetsTest {
    private val curve = listOf(EqPoint(100, 4f), EqPoint(10_000, -2f))

    @Test fun interpolatesOverLogFrequency() = assertEquals(1f, curve.gainAt(1_000), 0.001f)

    @Test fun flatBeyondTheOuterPoints() {
        assertEquals(4f, curve.gainAt(20), 0f)
        assertEquals(4f, curve.gainAt(100), 0f)
        assertEquals(-2f, curve.gainAt(20_000), 0f)
    }

    @Test fun flatPresetIsZeroEverywhere() =
        assertEquals(0f, EqualizerPreset.FLAT.curve.gainAt(1_000), 0f)

    @Test fun bandLevelIsMillibelsClampedToTheDeviceRange() {
        assertEquals(100, curve.bandLevel(1_000_000, -1500, 1500))
        assertEquals(300, curve.bandLevel(60_000, -300, 300))
        assertEquals(-100, curve.bandLevel(14_000_000, -100, 100))
    }

    @Test fun presetsAreSortedAndBoostAtMostFiveDecibels() = EqualizerPreset.entries.forEach { preset ->
        assertEquals(preset.curve.sortedBy { it.hz }, preset.curve)
        assertTrue(preset.name, preset.curve.all { it.db <= 5f })
    }

    @Test fun curveSurvivesEncoding() = assertEquals(curve, decodeCurve(curve.encode()))

    @Test fun malformedPointsAreSkipped() = assertEquals(
        listOf(EqPoint(60, 1.5f), EqPoint(200, 2f)),
        decodeCurve("200:2;x;:3;60:1.5;0:1;70:NaN;80;200:9"),
    )

    @Test fun emptyTextIsAnEmptyCurve() = assertTrue(decodeCurve("").isEmpty())
}
