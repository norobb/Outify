package cc.tomko.outify.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class GhAsset(val name: String, @SerialName("browser_download_url") val url: String)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val assets: List<GhAsset> = emptyList(),
    val draft: Boolean = false,
    val prerelease: Boolean = false,
)

/** The decisions of the updater, free of Android so they can be tested. */
internal object UpdateLogic {
    private val version = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:\.(\d+))?""")

    private fun parse(text: String) =
        version.find(text)?.destructured?.toList()?.map { it.toIntOrNull() ?: 0 }

    /** Tags look like "2.4.7.1-norobb"; a missing build number (the 4th part) counts as 0. */
    fun isNewer(tag: String, current: String): Boolean {
        val a = parse(tag) ?: return false
        val b = parse(current) ?: return false
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    /** The APK for the first ABI the phone prefers, else the universal one. */
    fun pickApk(assets: List<GhAsset>, abis: List<String>): GhAsset? =
        abis.firstNotNullOfOrNull { abi -> assets.find { it.name.endsWith("-$abi.apk") } }
            ?: assets.find { it.name.endsWith("-universal.apk") }

    /** Reads `<hash>  <file>` lines (sha256sum format). */
    fun sha256For(sums: String, file: String): String? =
        sums.lineSequence()
            .map { it.trim().split(Regex("\\s+"), 2) }
            .firstOrNull { it.size == 2 && it[1].trimStart('*') == file }
            ?.get(0)?.lowercase()
}
