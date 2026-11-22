package tv.onibi.app

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OnibiHttpTest {
    @Test
    fun apiClientFollowsSameOriginAndDoesNotForwardCredentialsToAnotherPort() {
        val receivedAtOther = AtomicBoolean()
        FixtureServer { _, _ ->
            receivedAtOther.set(true)
            Reply(200, "{}")
        }.use { other ->
            FixtureServer { path, headers ->
                when (path) {
                    "/start" -> Reply(302, location = "/result")
                    "/result" -> Reply(200, headers["authorization"].orEmpty())
                    else -> Reply(302, location = other.baseUrl + "/")
                }
            }.use { server ->
                val headers = mapOf("Authorization" to "Bearer fixture-only")
                assertEquals("Bearer fixture-only", OnibiHttp.request("${server.baseUrl}/start", headers = headers).body)
                assertEquals(302, OnibiHttp.request("${server.baseUrl}/start", followRedirects = false).code)
                assertEquals(302, OnibiHttp.request("${server.baseUrl}/different-origin", headers = headers).code)
                assertFalse(receivedAtOther.get())
            }
        }
    }

    @Test
    fun apiClientRejectsUnsupportedSchemesAndUserInfo() {
        assertThrows(ServiceError::class.java) { OnibiHttp.parseUrl("file:///sdcard/movie.mp4") }
        assertThrows(ServiceError::class.java) { OnibiHttp.parseUrl("https://fake@media.example/movie.mp4") }
    }

    @Test
    fun apiClientPreservesResponseTypeChallengeAndThrottleHint() {
        FixtureServer { _, _ ->
            Reply(403, "<html>Fixture</html>", headers = mapOf(
                "Cf-Mitigated" to "challenge",
                "Content-Type" to "text/html; charset=utf-8",
                "Retry-After" to "25"
            ))
        }.use { server ->
            val response = OnibiHttp.request(server.baseUrl)
            assertEquals(403, response.code)
            assertTrue(response.cloudflareChallenge)
            assertEquals("text/html; charset=utf-8", response.contentType)
            assertEquals(25L, response.retryAfterSeconds)
        }
    }

    private data class Reply(
        val status: Int,
        val body: String = "",
        val location: String? = null,
        val headers: Map<String, String> = emptyMap()
    )

    private class FixtureServer(handler: (String, Map<String, String>) -> Reply) : AutoCloseable {
        private val server = ServerSocket(0, 3, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        private val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: java.net.SocketException) {
                    break
                }
                socket.use {
                    it.soTimeout = 3_000
                    val request = it.getInputStream().bufferedReader()
                    val path = request.readLine().orEmpty().split(' ').getOrElse(1) { "/" }
                    val fields = generateSequence { request.readLine() }.takeWhile { line -> line.isNotBlank() }
                        .associate { line -> line.substringBefore(':').lowercase() to line.substringAfter(':').trim() }
                    val reply = handler(path, fields)
                    val body = reply.body.toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 ${reply.status} ${if (reply.status == 200) "OK" else "Found"}\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n" +
                        reply.location?.let { location -> "Location: $location\r\n" }.orEmpty() +
                        reply.headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" } + "\r\n"
                    it.getOutputStream().apply {
                        write(head.toByteArray(Charsets.US_ASCII))
                        write(body)
                    }
                }
            }
        }

        override fun close() {
            server.close()
            worker.join(3_000)
        }
    }
}
