package cc.tomko.outify.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CleanUpBackupsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `newest comes first and deleting it exposes the one before`() {
        val backups = CleanUpBackups(File(folder.root, "cleanup"))
        assertNull(backups.latest("a"))

        backups.save("a", "first", now = 10)
        backups.save("a", "second", now = 10) // same millisecond must not overwrite
        backups.save("b", "other", now = 99)

        assertEquals("second", backups.latest("a")?.readText())
        backups.latest("a")?.delete()
        assertEquals("first", backups.latest("a")?.readText())
        backups.latest("a")?.delete()
        assertNull(backups.latest("a"))
    }
}
