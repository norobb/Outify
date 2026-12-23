package cc.tomko.outify.scrobbling

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

private const val API = "https://api.listenbrainz.org/1"

/** One finished listen, as queued on disk. */
@Serializable
data class Listen(
    val listenedAt: Long,
    val artist: String,
    val track: String,
    val release: String? = null,
    val durationMs: Long = 0,
    val uri: String,
)

enum class SubmitResult { SENT, BAD_LISTEN, BAD_TOKEN, RETRY }

@Serializable
private data class TokenCheck(val valid: Boolean = false, val user_name: String? = null)

/** The two ListenBrainz calls Outify needs. Blocking; call from an IO thread. */
class ListenBrainzClient(private val client: OkHttpClient, private val version: String) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The user name behind [token], null if it is not valid. Throws [IOException] if that cannot be told. */
    fun validate(token: String): String? {
        // Anything else cannot go into a header, and is no token.
        if (token.isEmpty() || token.any { it !in '!'..'~' }) return null
        client.newCall(request("validate-token", token).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("ListenBrainz returned HTTP ${response.code}")
            val check = try {
                json.decodeFromString<TokenCheck>(response.body?.string().orEmpty())
            } catch (e: IllegalArgumentException) {
                throw IOException("Unexpected answer from ListenBrainz", e)
            }
            return if (check.valid) check.user_name.orEmpty() else null
        }
    }

    fun submit(token: String, listen: Listen): SubmitResult = try {
        val body = payload(listen).toRequestBody("application/json".toMediaType())
        client.newCall(request("submit-listens", token).post(body).build()).execute().use {
            when {
                it.isSuccessful -> SubmitResult.SENT
                it.code == 400 -> SubmitResult.BAD_LISTEN
                it.code == 401 -> SubmitResult.BAD_TOKEN
                else -> SubmitResult.RETRY
            }
        }
    } catch (e: IOException) {
        SubmitResult.RETRY
    }

    private fun request(path: String, token: String) = Request.Builder()
        .url("$API/$path")
        .header("Authorization", "Token $token")
        .header("User-Agent", "Outify/$version ( https://github.com/norobb/Outify )")

    // "import" is the type for listens submitted after the fact, which a queued one is.
    private fun payload(listen: Listen): String = buildJsonObject {
        put("listen_type", "import")
        putJsonArray("payload") {
            addJsonObject {
                put("listened_at", listen.listenedAt)
                putJsonObject("track_metadata") {
                    put("artist_name", listen.artist)
                    put("track_name", listen.track)
                    listen.release?.let { put("release_name", it) }
                    putJsonObject("additional_info") {
                        if (listen.durationMs > 0) put("duration_ms", listen.durationMs)
                        put("media_player", "Outify")
                        put("submission_client", "Outify")
                        put("submission_client_version", version)
                        put("music_service", "spotify.com")
                        val link = "https://open.spotify.com/track/${listen.uri.substringAfterLast(':')}"
                        put("origin_url", link)
                        put("spotify_id", link)
                    }
                }
            }
        }
    }.toString()
}
