package tv.onibi.app

import android.os.SystemClock
import android.util.JsonReader
import android.util.JsonToken
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.zip.GZIPInputStream

internal fun opaque(value: String): String {
    val hex = "0123456789abcdef"
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    return buildString(bytes.size*2) {
        for (byte in bytes) {
            val unsigned = byte.toInt() and 255
            append(hex[unsigned ushr 4])
            append(hex[unsigned and 15])
        }
    }
}

internal fun epochNow() = System.currentTimeMillis() / 1000L

/** Metadata only. Media3 streams and TorBox never enter this queue. */
internal object ProviderData {
    private class Gate {
        val slots = Semaphore(2, true)
        var next = 0L
        var until = 0L
    }
    private val origins = ConcurrentHashMap<String, Gate>()

    private fun <T> runAt(url: String, block: (Gate) -> T): T {
        val uri = OnibiHttp.parseUrl(url)
        val gate = origins.getOrPut(uri.rawAuthority.lowercase()) { Gate() }
        gate.slots.acquire()
        try {
            synchronized(gate) {
                val wait = gate.next - SystemClock.elapsedRealtime()
                if (wait > 0) Thread.sleep(wait)
                if (SystemClock.elapsedRealtime() < gate.until)
                    throw XtreamError("Guide or catalogue requests are limited. Try later.",rateLimited=true)
                gate.next = SystemClock.elapsedRealtime() + 300
            }
            return block(gate)
        } finally {
            gate.slots.release()
        }
    }

    private fun limit(gate: Gate, seconds: Long?): Nothing {
        synchronized(gate) {
            gate.until = maxOf(gate.until, SystemClock.elapsedRealtime() +
                (seconds ?: 120L).coerceIn(120L, 31536000L) * 1000L)
        }
        throw XtreamError("The provider is limiting requests. Try again later.",rateLimited=true)
    }

    fun request(url: String) = runAt(url) { gate ->
        val response = OnibiHttp.request(url, followRedirects = false)
        if (response.code == 429) limit(gate, response.retryAfterSeconds)
        response
    }

    // Reuse the existing request slot and never forward credentials across servers.
    internal fun guideRedirect(origin: String,location: String): String? = runCatching {
        val from=OnibiHttp.parseUrl(origin)
        val to=OnibiHttp.parseUrl(from.resolve(location).toString())
        if (to==from || !from.host.equals(to.host,true)) return null
        val same=from.scheme==to.scheme && from.port==to.port
        val upgrade=from.scheme=="http" && from.port in setOf(-1,80) && to.scheme=="https" && to.port in setOf(-1,443)
        to.toString().takeIf { same || upgrade }
    }.getOrNull()

    fun <T> read(url: String, xml: Boolean, live: Boolean = false, consume: (InputStream) -> T): T = runAt(url) { gate ->
        readDocument(url,xml,live,gate,0,consume)
    }

    private fun <T> readDocument(url: String,xml: Boolean,live: Boolean,gate: Gate,hops: Int,
                                 consume: (InputStream)->T): T {
        val c = OnibiHttp.parseUrl(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = if (xml) 30000 else 15000
            c.instanceFollowRedirects = false
            c.setRequestProperty("Accept-Encoding", "gzip")
            if (xml && hops<3 && c.responseCode in setOf(301,302,303,307,308)) {
                val next=c.getHeaderField("Location")?.let { guideRedirect(url,it) }
                    ?: throw XtreamError("The guide moved to another server. Check the XMLTV address.")
                c.disconnect()
                return readDocument(next,true,live,gate,hops+1,consume)
            }
            when (c.responseCode) {
                429 -> limit(gate, OnibiHttp.retryAfterSeconds(c.getHeaderField("Retry-After")))
                401, 403 -> throw XtreamError("This subscription does not allow that request.")
                206 -> throw XtreamError("Partial download. Previous data was kept.")
                !in 200..299 -> throw XtreamError("Provider data is unavailable. Previous data was kept.")
            }
            val length = c.contentLengthLong
            val counted = object : FilterInputStream(c.inputStream) {
                var total = 0L
                override fun read() = super.read().also { if (it>=0) total++ }
                override fun read(b: ByteArray, off: Int, len: Int) =
                    super.read(b,off,len).also { if (it>0) total+=it }
            }
            val raw = counted.buffered(32768)
            raw.mark(2)
            val gzip = raw.read() == 31 && raw.read() == 139
            raw.reset()
            val input = if (gzip) GZIPInputStream(raw) else raw
            // Limit decompressed bytes, independently of how many channels or programmes fit.
            val max = when {
                xml -> 2048L
                live -> 512L
                else -> 64L
            } * 1024 * 1024
            return object : FilterInputStream(input) {
                var count = 0L
                fun account(n: Int): Int {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    if (n > 0) count += n
                    if (count > max) throw XtreamError("Download exceeded ${max / 1048576} MiB. Previous data was kept.")
                    return n
                }
                override fun read(): Int = super.read().also { if (it >= 0) account(1) }
                override fun read(b: ByteArray, off: Int, len: Int) = account(super.read(b, off, len))
            }.use { stream ->
                val result=consume(stream)
                // Require the end of the document and the gzip trailer before publication.
                if (stream.read()!=-1 || (length>=0 && counted.total!=length))
                    throw XtreamError("Incomplete download. Previous data was kept.")
                result
            }
        } finally {
            c.disconnect()
        }
    }

    fun rows(url: String, consume: (Map<String,String>) -> Unit) = read(url, false) { rows(it,consume) }

    fun rows(input: InputStream, consume: (Map<String,String>) -> Unit) {
        // The network owner closes the stream after checking the byte count.
        JsonReader(input.reader()).let { reader ->
            reader.beginArray()
            while (reader.hasNext()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                reader.beginObject()
                val values = mutableMapOf<String,String>()
                while (reader.hasNext()) {
                    val key = reader.nextName()
                    when (reader.peek()) {
                        JsonToken.NUMBER, JsonToken.STRING -> values[key] = reader.nextString().trim().take(512)
                        JsonToken.BOOLEAN -> values[key] = reader.nextBoolean().toString()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                consume(values)
            }
            reader.endArray()
            if (reader.peek() != JsonToken.END_DOCUMENT) throw XtreamError("Incomplete list.")
        }
    }
}

