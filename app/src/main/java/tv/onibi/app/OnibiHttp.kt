package tv.onibi.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal open class ServiceError(message: String) : IOException(message)

internal class RequestGroup {
    private val active = java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
    @Volatile private var cancelled = false
    fun attach(connection: HttpURLConnection) {
        active.add(connection)
        if (cancelled || Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
    }
    fun detach(connection: HttpURLConnection) { active.remove(connection) }
    fun cancel() {
        cancelled = true
        active.forEach { runCatching { it.disconnect() } }
        active.clear()
    }
}

internal object OnibiHttp {
    data class Response(
        val code: Int,
        val body: String,
        val contentType: String? = null,
        val cloudflareChallenge: Boolean = false,
        val retryAfterSeconds: Long? = null,
        val metadata: ByteArray? = null,
        val pageNumber: Int? = null,
        val pageCount: Int? = null,
        val pageLimit: Int? = null,
        val itemCount: Int? = null
    )

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        followRedirects: Boolean = true,
        group: RequestGroup? = null,
        indexSearch: Boolean = false,
        metadataOnly: Boolean = false
    ): Response {
        val maxSize = if (indexSearch) 2 * 1024 * 1024 else MAX_RESPONSE_SIZE
        var location = parseUrl(url)
        repeat(4) {
            if (SourceSafety.blockedHost(location.host)) throw ServiceError("This source is blocked.")
            val connection = location.toURL().openConnection() as HttpURLConnection
            try {
                group?.attach(connection)
                if (Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
                connection.instanceFollowRedirects = false
                connection.connectTimeout = if (indexSearch) 3_000 else 8_000
                connection.readTimeout = if (indexSearch) 4_000 else 12_000
                connection.requestMethod = method
                connection.setRequestProperty("Accept", "application/json")
                headers.forEach(connection::setRequestProperty)
                if (body != null) {
                    connection.doOutput = true
                    if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                if (code==429) return Response(code,"",retryAfterSeconds=retryAfterSeconds(connection.getHeaderField("Retry-After")))
                if (followRedirects && code in listOf(301, 302, 303, 307, 308) && method == "GET") {
                    val destination = connection.getHeaderField("Location")
                        ?.let { runCatching { parseUrl(location.resolve(it).toString()) }.getOrNull() }
                    if (destination != null && mayFollowRedirect(location, destination)) {
                        location = destination
                        return@repeat
                    }
                }
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val bytes = ByteArrayOutputStream()
                stream?.use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (bytes.size() + count > maxSize) {
                            throw ServiceError("The service returned too much data.")
                        }
                        bytes.write(buffer, 0, count)
                    }
                }
                val type = connection.getHeaderField("Content-Type")
                val encoding = if (indexSearch && type?.contains("windows-1251",true)==true)
                    "windows-1251" else Charsets.UTF_8.name()
                return Response(
                    code,
                    if (metadataOnly) "" else bytes.toString(encoding),
                    type,
                    connection.getHeaderField("cf-mitigated")?.trim().equals("challenge", ignoreCase = true),
                    retryAfterSeconds(connection.getHeaderField("Retry-After")),
                    if (metadataOnly) bytes.toByteArray() else null,
                    connection.getHeaderField("X-Pagination-Page")?.toIntOrNull(),
                    connection.getHeaderField("X-Pagination-Page-Count")?.toIntOrNull(),
                    connection.getHeaderField("X-Pagination-Limit")?.toIntOrNull(),
                    connection.getHeaderField("X-Pagination-Item-Count")?.toIntOrNull()
                )
            } catch (error: ServiceError) {
                throw error
            } catch (_: IOException) {
                throw ServiceError("Couldn’t reach the service. Check your connection and try again.")
            } finally {
                group?.detach(connection)
                connection.disconnect()
            }
        }
        throw ServiceError("The service redirected too many times.")
    }

    fun parseUrl(value: String): URI {
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri == null || uri.scheme !in listOf("https", "http") || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null || uri.port > 65_535
        ) throw ServiceError("Enter a valid HTTP or HTTPS URL.")
        return uri
    }

    private fun mayFollowRedirect(from: URI, to: URI): Boolean {
        if (!from.host.equals(to.host, ignoreCase = true)) return false
        val fromPort = from.port.takeIf { it >= 0 } ?: if (from.scheme == "https") 443 else 80
        val toPort = to.port.takeIf { it >= 0 } ?: if (to.scheme == "https") 443 else 80
        return (from.scheme == to.scheme && fromPort == toPort) ||
            (from.scheme == "http" && fromPort == 80 && to.scheme == "https" && toPort == 443)
    }

    fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    internal fun retryAfterSeconds(header: String?): Long? {
        val value = header?.trim() ?: return null
        value.toLongOrNull()?.let { return it.takeIf { seconds -> seconds >= 0 } }
        return runCatching {
            val expires = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            (expires.epochSecond - Instant.now().epochSecond).coerceAtLeast(0)
        }.getOrNull()
    }

    private const val MAX_RESPONSE_SIZE = 16 * 1024 * 1024
}
