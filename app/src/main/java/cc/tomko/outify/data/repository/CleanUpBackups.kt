package cc.tomko.outify.data.repository

import java.io.File
import java.io.IOException

/** Entries saved before a playlist clean up, one file per removal; the newest is undone first. */
class CleanUpBackups(private val directory: File) {
    fun save(playlistId: String, json: String, now: Long = System.currentTimeMillis()) {
        directory.mkdirs()
        // Strictly newer than what exists, so nothing is overwritten and the order survives.
        val time = maxOf(now, (latest(playlistId)?.let { time(it) } ?: 0) + 1)
        // Written aside first: a half written file must never count as a backup.
        val partial = File(directory, "$playlistId.tmp")
        partial.writeText(json)
        if (!partial.renameTo(File(directory, "$playlistId-$time.json"))) {
            throw IOException("could not save the clean up backup")
        }
    }

    fun latest(playlistId: String): File? = directory
        .listFiles { file -> file.name.startsWith("$playlistId-") && file.name.endsWith(".json") }
        ?.maxByOrNull { time(it) }

    private fun time(file: File): Long =
        file.name.substringAfterLast('-').removeSuffix(".json").toLongOrNull() ?: 0
}
