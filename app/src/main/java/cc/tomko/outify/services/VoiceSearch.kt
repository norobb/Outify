package cc.tomko.outify.services

import android.os.Bundle
import android.provider.MediaStore
import cc.tomko.outify.core.SpClient

/**
 * Turns a Gemini / Assistant "play …" request into one Spotify URI.
 * Structured extras (artist, album, title, playlist, genre) win over the free-text query,
 * as described in developer.android.com/media/implement/assistant.
 * Returns null for an empty request ("play music"), which callers answer with liked songs.
 */
object VoiceSearch {
    fun resolve(spClient: SpClient, query: String?, extras: Bundle?): String? {
        val (type, text) = plan(query, extras) ?: return null
        return spClient.search(text, type, limit = 5).firstOrNull { it.startsWith("spotify:") }
    }

    /** Pure part, testable without JNI: which search type and text to use. */
    fun plan(query: String?, extras: Bundle?): Pair<String, String>? {
        fun extra(key: String) = extras?.getString(key)?.trim()?.takeIf { it.isNotEmpty() }
        val artist = extra(MediaStore.EXTRA_MEDIA_ARTIST)
        val album = extra(MediaStore.EXTRA_MEDIA_ALBUM)
        val title = extra(MediaStore.EXTRA_MEDIA_TITLE)
        val playlist = extra(MediaStore.EXTRA_MEDIA_PLAYLIST)
        val genre = extra(MediaStore.EXTRA_MEDIA_GENRE)
        val q = query?.trim().orEmpty()
        return when {
            playlist != null -> "playlist" to playlist
            title != null -> "track" to listOfNotNull(title, artist).joinToString(" ")
            album != null -> "album" to listOfNotNull(album, artist).joinToString(" ")
            artist != null -> "artist" to artist
            genre != null -> "playlist" to genre
            q.isEmpty() -> null
            else -> SearchIntent.detect(q)
        }
    }
}

/** Guesses what kind of thing a free-text query is after ("… podcast" → shows). */
object SearchIntent {
    private val podcastWords = Regex("""\b(podcast|podcasts|folge|episode|episoden|show)\b""", RegexOption.IGNORE_CASE)
    private val playlistWords = Regex("""\b(playlist|mix|radio)\b""", RegexOption.IGNORE_CASE)
    private val albumWords = Regex("""\b(album)\b""", RegexOption.IGNORE_CASE)
    /** "Folge 241" is an audio drama album, not a podcast episode. */
    private val numberedEpisode = Regex("""\b(folge|episode)\s*\d+""", RegexOption.IGNORE_CASE)

    /** Returns (search types, cleaned query). Default searches everything musical. */
    fun detect(query: String): Pair<String, String> {
        fun strip(r: Regex) = query.replace(r, " ").replace(Regex("\\s+"), " ").trim().ifEmpty { query }
        return when {
            numberedEpisode.containsMatchIn(query) -> "album" to query
            podcastWords.containsMatchIn(query) -> "show,episode" to strip(podcastWords)
            albumWords.containsMatchIn(query) -> "album" to strip(albumWords)
            playlistWords.containsMatchIn(query) -> "playlist" to strip(playlistWords)
            else -> "track,artist,album,playlist" to query
        }
    }
}
