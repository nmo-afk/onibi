package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.net.URI
import javax.net.ssl.HttpsURLConnection

/** Optional guide artwork. Only accept static, same-server image paths. No stream URL, headers or redirects. */
internal object StationLogos {
    private val path = Regex("""(?i)/[a-z0-9._/-]{1,240}\.(?:png|jpe?g|webp)""")
    private val restricted = Regex("""(?i)/(?:movie|series|live|timeshift|token|auth|stream|play|download)/""")
    fun address(origin: String,raw: String?,vararg secrets: String): String? {
        if (raw.isNullOrBlank() || raw.length>384) return null
        val base = runCatching { OnibiHttp.parseUrl(origin) }.getOrNull() ?: return null
        val url = runCatching { OnibiHttp.parseUrl(base.resolve(raw).toString()) }.getOrNull() ?: return null
        if (url.scheme!="https" || !base.host.equals(url.host,true) || url.port !in setOf(-1,443) ||
            url.rawQuery!=null || url!=url.normalize() || !path.matches(url.rawPath) ||
            restricted.containsMatchIn(url.rawPath) || secrets.any { it.isNotEmpty() && it in url.rawPath.split('/') }) return null
        return url.toString()
    }

    private val images = object : LruCache<String,Bitmap>(1024*1024) {
        override fun sizeOf(key: String,value: Bitmap) = value.allocationByteCount
    }
    private val attempted = LruCache<String,Long>(128)
    fun cached(c: XtreamChannel) = c.logo?.let { images.get(it) }

    fun load(c: XtreamChannel,origin: String): Boolean {
        val url = address(origin,c.logo) ?: return false
        if (images.get(url)!=null) return true
        val time = android.os.SystemClock.elapsedRealtime()
        if (time-(attempted.get(url) ?: -600000L)<600000L) return false
        attempted.put(url,time)
        val connection = URI(url).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3500
            connection.readTimeout = 3500
            val status = connection.responseCode
            if (status==429) throw ProviderPause()
            if (status!=200 || !connection.contentType.orEmpty().startsWith("image/") ||
                connection.contentLengthLong>262144L) return false
            val bytes = connection.inputStream.use { stream ->
                val result = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count = stream.read(buffer)
                    if (count<0) break
                    if (count+result.size()>262144) return false
                    result.write(buffer,0,count)
                }
                result.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds=true }
            BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
            if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048) return false
            bounds.inJustDecodeBounds = false
            bounds.inSampleSize = 1
            while (maxOf(bounds.outWidth,bounds.outHeight)/bounds.inSampleSize>160) bounds.inSampleSize *= 2
            val image = BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds) ?: return false
            images.put(url,image)
            return true
        } finally { connection.disconnect() }
    }
}
