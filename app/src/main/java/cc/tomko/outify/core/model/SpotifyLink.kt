package cc.tomko.outify.core.model

val SPOTIFY_SHORT_LINK_HOSTS = setOf("spotify.link", "spotify.app.link")
val SPOTIFY_LINK_HOSTS = setOf("open.spotify.com", "play.spotify.com")

/**
 * What the path of an open.spotify.com address points at, as type and id. Skips the language
 * (/intl-de/) and /embed/; older playlist addresses read /user/name/playlist/id.
 */
fun spotifyLinkTarget(pathSegments: List<String>): Pair<String, String>? {
    val path = pathSegments.filter { it.isNotBlank() }.dropWhile { it.startsWith("intl-") || it == "embed" }
    return when {
        path.size < 2 -> null
        // blend/taste-match/<token> or blend/<token>
        path[0] == "blend" -> "blend" to path.last()
        path[0] == "user" && path.size >= 4 -> path[2] to path[3]
        else -> path[0] to path[1]
    }
}
