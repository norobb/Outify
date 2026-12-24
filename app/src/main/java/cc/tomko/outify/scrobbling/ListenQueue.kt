package cc.tomko.outify.scrobbling

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

private const val MAX_QUEUED = 5_000
private const val PAUSE_BETWEEN_SENDS_MS = 1_000L

/** Listens not yet accepted by ListenBrainz, oldest first, kept in [file]. */
class ListenQueue(private val file: File, private val max: Int = MAX_QUEUED) {
    private val json = Json { ignoreUnknownKeys = true }
    private val sending = Mutex()
    private val listens: MutableList<Listen> = load()

    val size: Int
        @Synchronized get() = listens.size

    @Synchronized
    fun add(listen: Listen) {
        listens += listen
        while (listens.size > max) listens.removeAt(0)
        save()
    }

    @Synchronized
    fun clear() {
        listens.clear()
        file.delete()
    }

    /**
     * Sends one listen after the other until the queue is empty or [submit] asks to stop.
     * Returns the result that stopped it, null if nothing did.
     */
    suspend fun flush(submit: (Listen) -> SubmitResult): SubmitResult? = sending.withLock {
        while (true) {
            val next = synchronized(this) { listens.firstOrNull() } ?: break
            val result = submit(next)
            if (result == SubmitResult.RETRY || result == SubmitResult.BAD_TOKEN) return@withLock result
            synchronized(this) { if (listens.remove(next)) save() }
            delay(PAUSE_BETWEEN_SENDS_MS)
        }
        null
    }

    private fun load(): MutableList<Listen> = try {
        if (file.exists()) json.decodeFromString<List<Listen>>(file.readText()).toMutableList()
        else mutableListOf()
    } catch (e: IOException) {
        mutableListOf()
    } catch (e: IllegalArgumentException) {
        mutableListOf()
    }

    // Written aside and renamed, so a killed process cannot leave half a queue behind.
    private fun save() {
        try {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString<List<Listen>>(listens))
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (e: IOException) {
            // Disk full: the listens stay in memory for this run.
        }
    }
}
