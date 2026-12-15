package cc.tomko.outify.playback

import kotlin.random.Random

/**
 * Shuffle that feels random to people: songs by the same artist are spread evenly over the
 * whole order (Spotify's 2014 approach after Martin Fiedler), and recently heard tracks
 * drift towards the end ("fewer repeats", Spotify 2025). Used for offline playback, where the
 * app owns the play order.
 */
object SmartShuffle {
    data class Item(val uri: String, val artist: String)

    private const val RECENT_PENALTY = 0.35

    /**
     * Each artist's tracks get evenly spaced positions in [0, 1) with a random start and
     * a little jitter; tracks in [recent] are pushed back by a fixed offset.
     */
    fun order(items: List<Item>, recent: Set<String>, random: Random): List<String> =
        items.groupBy { it.artist }.values.flatMap { group ->
            val shuffled = group.shuffled(random)
            val gap = 1.0 / shuffled.size
            val start = random.nextDouble() * gap
            shuffled.mapIndexed { i, item ->
                val jitter = (random.nextDouble() - 0.5) * gap * 0.2
                val pos = start + i * gap + jitter + if (item.uri in recent) RECENT_PENALTY else 0.0
                item.uri to pos
            }
        }.sortedBy { it.second }.map { it.first }
}
