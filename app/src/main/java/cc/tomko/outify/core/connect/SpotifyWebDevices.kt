package cc.tomko.outify.core.connect

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import cc.tomko.outify.BuildConfig
import cc.tomko.outify.SecureStorage
import cc.tomko.outify.core.AuthCallbackServerManager
import cc.tomko.outify.core.model.Device
import cc.tomko.outify.services.OAuthService
import cc.tomko.outify.ui.GlobalPopupController
import cc.tomko.outify.ui.PopupSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/** Devices that are missing from the Connect cluster (Alexa, Fire TV) but listed by the Web API. */
interface WebDevicesClient {
    val linked: StateFlow<Boolean>
    suspend fun devices(): List<Device>
    suspend fun transfer(deviceId: String)
}

private const val REDIRECT = "http://127.0.0.1:5588/login" // AuthCallbackServer's address
private const val SCOPES = "user-read-playback-state user-modify-playback-state"
private const val API = "https://api.spotify.com/v1/me/player"

/**
 * A second, optional login with the user's own developer app (PKCE, no secret): Spotify throttles
 * the Web API for the client id the rest of Outify uses.
 */
@Singleton
class SpotifyWebDevices @Inject constructor(
    @ApplicationContext private val context: Context,
    private val server: AuthCallbackServerManager,
) : WebDevicesClient {
    private val storage: SecureStorage? by lazy { runCatching { SecureStorage(context) }.getOrNull() }
    private val tokenLock = Mutex()
    private var accessToken: String? = null
    private var expiresAt = 0L

    private val _linked by lazy {
        MutableStateFlow(storage?.contains(SecureStorage.Keys.WEB_REFRESH_TOKEN) == true)
    }
    override val linked: StateFlow<Boolean> get() = _linked

    val configured = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank()

    fun startLogin() {
        val verifier = random(64)
        val state = random(16)
        val challenge = base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        OAuthService.start(context)
        server.start { code, returned ->
            OAuthService.stop(context)
            // NanoHTTPD's callback runs on an IO dispatcher.
            val error = runCatching {
                check(returned == state) { "OAuth state mismatch" }
                store(
                    requestToken(
                        "grant_type" to "authorization_code", "code" to code,
                        "redirect_uri" to REDIRECT, "code_verifier" to verifier,
                    )
                )
            }.exceptionOrNull()
            GlobalPopupController.show(PopupSpec.AuthResult(error == null, errorDetails = error?.message))
        }
        val url = "https://accounts.spotify.com/authorize?" + form(
            "client_id" to BuildConfig.SPOTIFY_CLIENT_ID, "response_type" to "code",
            "redirect_uri" to REDIRECT, "scope" to SCOPES, "state" to state,
            "code_challenge_method" to "S256", "code_challenge" to challenge,
        )
        context.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun unlink() {
        storage?.remove(SecureStorage.Keys.WEB_REFRESH_TOKEN)
        accessToken = null
        _linked.value = false
    }

    override suspend fun devices(): List<Device> = withContext(Dispatchers.IO) {
        val token = token() ?: return@withContext emptyList()
        val list = JSONObject(http("GET", "$API/devices", token)).getJSONArray("devices")
        (0 until list.length()).map { list.getJSONObject(it) }.map {
            Device(
                id = if (it.isNull("id")) null else it.getString("id"),
                isActive = it.optBoolean("is_active"),
                isPrivateSession = it.optBoolean("is_private_session"),
                isRestricted = it.optBoolean("is_restricted"),
                name = it.optString("name"),
                type = it.optString("type"),
                volumePercentage = if (it.isNull("volume_percent")) null else it.optInt("volume_percent"),
                supportsVolume = it.optBoolean("supports_volume"),
            )
        }
    }

    override suspend fun transfer(deviceId: String) {
        withContext(Dispatchers.IO) {
            val token = checkNotNull(token()) { "Spotify login expired" }
            val body = JSONObject().put("device_ids", JSONArray().put(deviceId)).toString()
            http("PUT", API, token, body, "application/json")
        }
    }

    private suspend fun token(): String? = tokenLock.withLock {
        accessToken?.takeIf { System.currentTimeMillis() < expiresAt }?.let { return it }
        val refresh = storage?.getString(SecureStorage.Keys.WEB_REFRESH_TOKEN) ?: return null
        try {
            store(requestToken("grant_type" to "refresh_token", "refresh_token" to refresh))
        } catch (error: IllegalStateException) {
            // Revoked or expired: offer the login again.
            if ("invalid_grant" !in error.message.orEmpty()) throw error
            unlink()
            return null
        }
        accessToken
    }

    private fun requestToken(vararg fields: Pair<String, String>) = JSONObject(
        http(
            "POST", "https://accounts.spotify.com/api/token", null,
            form("client_id" to BuildConfig.SPOTIFY_CLIENT_ID, *fields),
            "application/x-www-form-urlencoded",
        )
    )

    private fun store(response: JSONObject) {
        accessToken = response.getString("access_token")
        expiresAt = System.currentTimeMillis() + (response.getLong("expires_in") - 60) * 1000
        // A refresh may or may not hand out a new refresh token.
        response.optString("refresh_token").takeIf { it.isNotEmpty() }?.let {
            checkNotNull(storage) { "Secure storage unavailable" }
                .putString(SecureStorage.Keys.WEB_REFRESH_TOKEN, it)
        }
        _linked.value = true
    }

    private fun http(
        method: String, url: String, token: String?, body: String? = null, type: String? = null,
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = connection.responseCode
            check(status in 200..299) {
                "HTTP $status ${connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(300)}"
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun random(bytes: Int) = base64(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
    private fun base64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun form(vararg fields: Pair<String, String>) =
        fields.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }
}
