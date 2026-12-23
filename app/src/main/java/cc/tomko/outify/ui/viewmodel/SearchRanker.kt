package cc.tomko.outify.ui.viewmodel

import java.text.Normalizer

/**
 * Orders search results the way the user probably means them:
 * text relevance first, then taste (artist affinity from plays and likes), then Spotify's own order.
 * Pure: no Android, no network, so it is unit-tested directly.
 */
object SearchRanker {
    data class Candidate<T>(
        val item: T,
        val title: String,
        val artistIds: List<String>,
        val artistNames: List<String> = emptyList(),
    )

    /** 0 = no match, 1 = all words contained, 2 = prefix, 3 = exact. */
    fun textMatch(title: String, query: String): Int {
        val t = normalize(title)
        val q = normalize(query)
        if (q.isEmpty()) return 0
        return when {
            t == q -> 3
            t.startsWith(q) -> 2
            q.split(' ').all { it in t } -> 1
            else -> 0
        }
    }

    /**
     * Also understands "adele hello" and "hello adele". Words that only name the artist do not
     * count: every song of an artist would match a search for the artist.
     */
    fun match(c: Candidate<*>, query: String): Int {
        val title = textMatch(c.title, query)
        val words = normalize(query).split(' ')
        val artist = normalize(c.artistNames.joinToString(" "))
        if (artist.isEmpty() || words.all { it in artist }) return title
        return maxOf(title, textMatch("$artist ${c.title}", query), textMatch("${c.title} $artist", query))
    }

    fun score(c: Candidate<*>, index: Int, query: String, affinity: Map<String, Double>): Double {
        val taste = c.artistIds.maxOfOrNull { affinity[it] ?: 0.0 } ?: 0.0
        // Spotify's rank still matters: a far-down item needs a clear taste signal to jump up.
        return match(c, query) * 1.5 + taste - index * 0.35
    }

    fun <T> rank(items: List<Candidate<T>>, query: String, affinity: Map<String, Double>): List<T> =
        items.withIndex()
            .sortedByDescending { (i, c) -> score(c, i, query, affinity) }
            .map { it.value.item }

    private val nonWord = Regex("[^\\p{L}\\p{N} ]")
    private val marks = Regex("\\p{M}+")
    // German spellings typed without the keys (weisse, fuenf) and the symbols "Die drei ???" is named with.
    private val spellings = listOf(
        "ä" to "ae", "ö" to "oe", "ü" to "ue", "ß" to "ss", "???" to " fragezeichen ", "!!!" to " ausrufezeichen ",
    )

    fun normalize(s: String): String =
        Normalizer.normalize(spellings.fold(s.lowercase()) { t, (a, b) -> t.replace(a, b) }, Normalizer.Form.NFD)
            .replace(marks, "")
            .replace(nonWord, " ").replace(Regex("\\s+"), " ").trim()
}
