package tv.onibi.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.InetAddress
import java.net.HttpURLConnection

/** Never send provider cookies, user credentials or private stream links to an artwork service. */
internal object StationLogos {
    private val path=Regex("""(?i)/(?:[\p{L}\p{N}._/()+~@&!,-]|%20|%2b|%26|%27|%40|%[89a-f][0-9a-f]){1,320}\.(?:png|jpe?g|webp|gif)""")
    private val sizeParameter=Regex("""(?i)(?:w|h|width|height|v|ver|version|size|quality|q|dpr)=[0-9.]{1,14}|(?:format|fm)=(?:png|jpg|jpeg|webp)|fit=(?:contain|cover|crop|scale|fill)|auto=(?:format|compress)""")
    private val restricted=Regex("""(?i)/(?:movie|series|live|timeshift|token|auth|stream|play|download)/""")
    private val publicHost=Regex("""(?i)[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}""")
    // Many channel lists still advertise a third-party artwork CDN over HTTP.
    // Only try the HTTPS equivalent and apply the same static-image restrictions.
    fun candidate(origin: String,raw: String?,vararg secrets: String): String? {
        val value=raw?.trim()?.replace("&amp;","&") ?: return null
        // A GitHub blob URL returns HTML even when it ends in .png. Accept only
        // ordinary public file paths, and run the normalized URL through the same checks.
        if (value.startsWith("https://github.com/",true)) {
            val hit=Regex("""https://github\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/(?:blob|raw)/(?:refs/heads/)?([^?#]+)(?:\?raw=(?:true|1))?""")
                .matchEntire(value) ?: return null
            return address(origin,"https://raw.githubusercontent.com/"+hit.groupValues[1]+"/"+hit.groupValues[2],*secrets)
        }
        address(origin,value,*secrets)?.let { return it }
        val secure=when {
            value.startsWith("http://",true) -> "https://"+value.drop(7)
            value.startsWith("//") -> "https:$value"
            else -> return null
        }
        return address(origin,secure,*secrets)
    }
    fun address(origin: String,raw: String?,vararg secrets: String): String? {
        if (raw.isNullOrBlank() || raw.length>384) return null
        val base=runCatching { OnibiHttp.parseUrl(origin) }.getOrNull() ?: return null
        val url=runCatching { OnibiHttp.parseUrl(base.resolve(raw.replace(" ","%20")).toString()) }.getOrNull() ?: return null
        val local=base.host.equals(url.host,true)
        val plain=url.scheme=="http" && base.scheme=="http" && local && base.port==url.port
        if ((!plain && url.scheme!="https") || url.rawUserInfo!=null || url.rawFragment!=null ||
            url.rawQuery?.split('&')?.any { !sizeParameter.matches(it) }==true ||
            url!=url.normalize() || !path.matches(url.rawPath) ||
            restricted.containsMatchIn(url.rawPath) || secrets.any { it.isNotEmpty() && it in url.path.split('/') }) return null
        if (url.port !in setOf(-1,443) && !(local && base.port==url.port)) return null
        if (!local && (!publicHost.matches(url.host) || url.host.endsWith(".local",true) ||
                url.host.endsWith(".localhost",true) || url.host.endsWith(".internal",true))) return null
        return url.toString()
    }

    private const val MAX=524288
    private const val DISK=24L*1024*1024
    private val images=object : LruCache<String,Bitmap>(2*1024*1024) {
        override fun sizeOf(key: String,value: Bitmap)=value.allocationByteCount
    }
    private val attempted=LruCache<String,Long>(256)
    private val paused=LruCache<String,Long>(32)
    private val active=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun directory(app: Context,scope: String)=File(app.noBackupFilesDir,"logos-"+opaque(scope))
    private val known=LruCache<XtreamChannel,String>(512)
    private fun fallback(c: XtreamChannel): String? {
        val value=known.get(c) ?: ChannelBrand.lookup(c).orEmpty().also { known.put(c,it) }
        return value.ifEmpty { null }
    }
    fun cached(c: XtreamChannel)=c.logo?.let { images.get(it) }
        ?: c.guideLogo?.let { images.get(it) } ?: fallback(c)?.let { images.get(it) }
    fun trimMemory() {
        images.evictAll()
        known.evictAll()
    }
    fun clear(app: Context,scope: String) {
        directory(app,scope).deleteRecursively()
        images.evictAll()
        known.evictAll()
        attempted.evictAll()
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048) return null
        bounds.inJustDecodeBounds=false
        bounds.inSampleSize=1
        while (maxOf(bounds.outWidth,bounds.outHeight)/bounds.inSampleSize>160) bounds.inSampleSize*=2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
    }

    private fun download(url: String,origin: String): ByteArray? = download(url,origin,0)
    private fun download(url: String,origin: String,hops: Int): ByteArray? {
        val uri=URI(url)
        if (!uri.host.equals(URI(origin).host,true)) {
            if (InetAddress.getAllByName(uri.host).any { it.isAnyLocalAddress || it.isLoopbackAddress ||
                    it.isLinkLocalAddress || it.isSiteLocalAddress || it.isMulticastAddress ||
                    (it.address.size==16 && (it.address[0].toInt() and 254)==252) }) return null
        }
        if ((paused.get(uri.host) ?: 0L)>epochNow()) throw ProviderPause()
        val connection=uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=3500
            connection.readTimeout=3500
            val status=connection.responseCode
            if (status in setOf(301,302,303,307,308) && hops<3) {
                val target=connection.getHeaderField("Location") ?: return null
                val next=address(origin,runCatching { uri.resolve(target).toString() }.getOrNull()) ?: return null
                if (next==url || !next.startsWith("https://")) return null
                connection.disconnect()
                return download(next,origin,hops+1)
            }
            if (status==429) {
                val delay=OnibiHttp.retryAfterSeconds(connection.getHeaderField("Retry-After")) ?: 600L
                paused.put(uri.host,epochNow()+delay.coerceIn(120L,86400L))
                throw ProviderPause()
            }
            val type=connection.contentType.orEmpty().lowercase().substringBefore(';')
            if (status!=200 || connection.contentLengthLong>MAX ||
                !(type.startsWith("image/") || type in setOf("","application/octet-stream"))) return null
            return connection.inputStream.use { stream ->
                val result=ByteArrayOutputStream()
                val buffer=ByteArray(8192)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count=stream.read(buffer)
                    if (count<0) break
                    if (count+result.size()>MAX) return null
                    result.write(buffer,0,count)
                }
                result.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    @Synchronized private fun save(folder: File,target: File,bytes: ByteArray) {
        if (!folder.isDirectory && !folder.mkdirs()) return
        val tmp=File.createTempFile("img",".part",folder)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(target)) return
        } finally { tmp.delete() }
        val files=folder.listFiles() ?: return
        var total=files.sumOf { it.length() }
        if (total>DISK || files.size>1600) {
            var left=files.size
            for (file in files.sortedBy { it.lastModified() }) {
                if (total<DISK*9/10 && left<1450) break
                val size=file.length()
                if (file!=target && file.delete()) { total-=size; left-- }
            }
        }
    }

    fun load(context: Context,scope: String,c: XtreamChannel,origin: String,
             read: (String,String)->ByteArray?=::download): Boolean {
        if (cached(c)!=null) return true
        for (raw in listOfNotNull(c.logo,c.guideLogo,fallback(c)).distinct()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val url=address(origin,raw) ?: continue
            try {
                if (loadOne(context,scope,url,origin,read)) return true
            } catch (_: ProviderPause) {
                // A cooldown only applies to this host. Other hosts and cached icons still work.
                continue
            } catch (_: java.io.IOException) {
                // The guide or the station index can still have a working icon.
            }
        }
        return false
    }

    private fun loadOne(context: Context,scope: String,url: String,origin: String,
                        read: (String,String)->ByteArray?): Boolean {
        if (images.get(url)!=null) return true
        val folder=directory(context,scope)
        val file=File(folder,opaque(url))
        if (file.length() in 1L..MAX.toLong()) {
            val bitmap=runCatching { decode(file.readBytes()) }.getOrNull()
            if (bitmap!=null) {
                images.put(url,bitmap)
                return true
            }
            file.delete()
        }
        if (!active.add(url)) return false
        try {
            if ((paused.get(URI(url).host) ?: 0L)>epochNow()) throw ProviderPause()
            val time=android.os.SystemClock.elapsedRealtime()
            if (time-(attempted.get(url) ?: -600000L)<600000L) return false
            attempted.put(url,time)
            val bytes=read(url,origin)?.takeIf { it.size in 1..MAX } ?: return false
            val image=decode(bytes) ?: return false
            images.put(url,image)
            runCatching { save(folder,file,bytes) }
            return true
        } catch (e: InterruptedException) {
            attempted.remove(url)
            throw e
        } finally { active.remove(url) }
    }
}
