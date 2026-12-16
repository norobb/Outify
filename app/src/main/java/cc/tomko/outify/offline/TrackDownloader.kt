package cc.tomko.outify.offline

import java.io.File

/** Fetches one track into app storage. Blocking; one call at a time per instance. */
interface TrackDownloader {
    /** Stored with the track, for the downloads screen and debugging. */
    val source: String

    /**
     * Downloads [uri] to [output] plus the format's extension
     * and returns the finished file.
     *
     * @throws DownloadException with a message for the user
     * @throws DownloadCancelled after [cancel]
     */
    fun download(
        uri: String,
        durationMs: Long,
        quality: DownloadQuality,
        output: File,
        progress: (Float) -> Unit,
    ): File

    /** Stops a running [download] from another thread. */
    fun cancel()
}

open class DownloadException(message: String) : Exception(message)

class DownloadCancelled : DownloadException("cancelled")

/** Stopped from outside (another stream, the network): try again later, it is not the track's fault. */
class DownloadInterrupted(message: String) : DownloadException(message)
