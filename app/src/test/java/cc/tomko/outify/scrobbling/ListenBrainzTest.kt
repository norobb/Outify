package cc.tomko.outify.scrobbling

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ListenBrainzTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val requests = mutableListOf<Request>()
    private var code = 200
    private var body = "{}"

    // Answers instead of the server: nothing leaves the machine.
    private val client = ListenBrainzClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            if (code == 0) throw IOException("offline")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("").body(body.toResponseBody()).build()
        }.build(),
        "1.2.3",
    )

    private fun listen(n: Int) = Listen(n.toLong(), "A, B", "Song $n", "Album", 200_000, "spotify:track:abc")

    @Test
    fun submitSendsTheDocumentedFields() {
        assertEquals(SubmitResult.SENT, client.submit("tok", listen(7)))
        val request = requests.single()
        assertEquals("https://api.listenbrainz.org/1/submit-listens", request.url.toString())
        assertEquals("Token tok", request.header("Authorization"))
        assertEquals("Outify/1.2.3 ( https://github.com/norobb/Outify )", request.header("User-Agent"))
        val sent = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        for (part in listOf(
            "\"listen_type\":\"import\"", "\"listened_at\":7", "\"artist_name\":\"A, B\"",
            "\"track_name\":\"Song 7\"", "\"release_name\":\"Album\"", "\"duration_ms\":200000",
            "\"spotify_id\":\"https://open.spotify.com/track/abc\"",
        )) assertTrue(part, part in sent)
    }

    @Test
    fun statusCodesDecideWhatHappensToAListen() {
        val expected = mapOf(
            200 to SubmitResult.SENT, 400 to SubmitResult.BAD_LISTEN, 401 to SubmitResult.BAD_TOKEN,
            429 to SubmitResult.RETRY, 503 to SubmitResult.RETRY, 0 to SubmitResult.RETRY,
        )
        expected.forEach { (status, result) ->
            code = status
            assertEquals("HTTP $status", result, client.submit("tok", listen(1)))
        }
    }

    @Test
    fun validateTellsUserInvalidAndUnreachableApart() {
        body = """{"code":200,"valid":true,"user_name":"rob"}"""
        assertEquals("rob", client.validate("tok"))
        body = """{"code":200,"valid":false}"""
        assertNull(client.validate("tok"))
        assertNull(client.validate("two\nlines"))
        body = "<html>"
        assertThrows(IOException::class.java) { client.validate("tok") }
        code = 500
        assertThrows(IOException::class.java) { client.validate("tok") }
    }

    @Test
    fun queueSurvivesARestartAndKeepsWhatWasNotSent() = runTest {
        val file = File(folder.root, "queue.json")
        ListenQueue(file).apply { repeat(3) { add(listen(it)) } }

        val queue = ListenQueue(file)
        assertEquals(3, queue.size)
        // First sent, second refused for good, third has to wait.
        val results = ArrayDeque(listOf(SubmitResult.SENT, SubmitResult.BAD_LISTEN, SubmitResult.RETRY))
        assertEquals(SubmitResult.RETRY, queue.flush { results.removeFirst() })
        assertEquals(1, ListenQueue(file).size)

        assertEquals(SubmitResult.BAD_TOKEN, queue.flush { SubmitResult.BAD_TOKEN })
        assertEquals(1, queue.size)
        assertNull(queue.flush { SubmitResult.SENT })
        assertEquals(0, ListenQueue(file).size)
    }

    @Test
    fun queueDropsTheOldestWhenFullAndIgnoresABrokenFile() = runTest {
        val file = File(folder.root, "queue.json")
        file.writeText("not json")
        val queue = ListenQueue(file, max = 2)
        assertEquals(0, queue.size)
        repeat(3) { queue.add(listen(it)) }
        val sent = mutableListOf<Long>()
        queue.flush { sent += it.listenedAt; SubmitResult.SENT }
        assertEquals(listOf(1L, 2L), sent)
    }
}
