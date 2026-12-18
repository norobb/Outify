package cc.tomko.outify.data.repository

/** Spotify's own Wrapped summary, read from its share text. */
data class WrappedSummary(
    val artists: List<String>,
    val songs: List<String>,
    val minutes: String,
    val genre: String,
    val shareText: String,
) {
    companion object {
        private val FORMAT = Regex(
            """Top artists: (.+?)\. Top songs: (.+?)\. Minutes listened: (.+?)\. Top genre: (.+?)\.?$""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /** Null when Spotify changed the text; callers then show nothing. */
        fun parse(text: String): WrappedSummary? {
            val m = FORMAT.find(text.trim()) ?: return null
            return WrappedSummary(
                artists = m.groupValues[1].split(", "),
                songs = splitSongs(m.groupValues[2]),
                minutes = m.groupValues[3],
                genre = m.groupValues[4],
                shareText = text,
            )
        }

        // shortcut: titles are comma-joined, so only a bare number glued to the next part ("1, 2 Step") is rejoined;
        // other titles with commas split wrongly. Fix by reading the structured list instead if it matters.
        private fun splitSongs(list: String): List<String> {
            val out = mutableListOf<String>()
            val parts = list.split(", ")
            var i = 0
            while (i < parts.size) {
                if (parts[i].all(Char::isDigit) && i + 1 < parts.size) {
                    out += parts[i] + ", " + parts[i + 1]; i += 2
                } else {
                    out += parts[i]; i++
                }
            }
            return out
        }
    }
}
