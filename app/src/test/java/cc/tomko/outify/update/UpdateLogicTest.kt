package cc.tomko.outify.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    @Test
    fun comparesTheVersionIncludingTheBuildNumber() {
        assertTrue(UpdateLogic.isNewer("2.4.0-norobb", "2.3.3"))
        assertTrue(UpdateLogic.isNewer("v2.3.10", "2.3.9"))
        assertFalse(UpdateLogic.isNewer("2.3.3-norobb", "2.3.3"))
        assertFalse(UpdateLogic.isNewer("2.3.2-norobb", "2.3.3"))
        assertFalse(UpdateLogic.isNewer("nightly", "2.3.3"))
        assertTrue(UpdateLogic.isNewer("2.4.7.1-norobb", "2.4.7"))
        assertTrue(UpdateLogic.isNewer("2.4.7.10-norobb", "2.4.7.9"))
        assertTrue(UpdateLogic.isNewer("2.4.8-norobb", "2.4.7.1"))
        assertFalse(UpdateLogic.isNewer("2.4.7-norobb", "2.4.7.1"))
        assertFalse(UpdateLogic.isNewer("2.4.7.1-norobb", "2.4.7.1"))
    }

    @Test
    fun picksTheApkForThePreferredAbiThenUniversal() {
        val assets = listOf("A-arm64-v8a.apk", "A-armeabi-v7a.apk", "A-universal.apk", "SHA256SUMS.txt")
            .map { GhAsset(it, "https://x/$it") }
        assertEquals("A-armeabi-v7a.apk", UpdateLogic.pickApk(assets, listOf("armeabi-v7a"))?.name)
        assertEquals("A-arm64-v8a.apk", UpdateLogic.pickApk(assets, listOf("arm64-v8a", "armeabi-v7a"))?.name)
        assertEquals("A-universal.apk", UpdateLogic.pickApk(assets, listOf("x86_64"))?.name)
    }

    @Test
    fun readsTheHashOfAFile() {
        val sums = "ABC123  A-arm64-v8a.apk\ndef456 *A-universal.apk\n"
        assertEquals("abc123", UpdateLogic.sha256For(sums, "A-arm64-v8a.apk"))
        assertEquals("def456", UpdateLogic.sha256For(sums, "A-universal.apk"))
        assertNull(UpdateLogic.sha256For(sums, "other.apk"))
    }
}
