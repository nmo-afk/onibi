package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

/** Only the Playback distribution has a public update feed. */
internal object PlaybackUpdates {
    const val PACKAGE="tv.onibi.app.playback"
    private const val FEED="https://api.github.com/repos/nmo-afk/onibi/releases/latest"
    private const val BASE="https://github.com/nmo-afk/onibi/releases/download/"
    private const val LIMIT=80L*1024*1024
    private val executor=Executors.newSingleThreadExecutor()
    private var lastCheck=0L
    private var running=false
    private var offered=0
    private var ready:Candidate?=null
    private var manualHost:java.lang.ref.WeakReference<Activity>?=null
    data class Candidate(val code:Int,val url:String,val size:Long,val sha:String)

    fun parse(release:JSONObject,installed:Int):Candidate? {
        require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
        val tag=release.getString("tag_name")
        val code=requireNotNull(Regex("""playback-(\d+)-[0-9a-f]{12}-\d+-\d+""").matchEntire(tag)).groupValues[1].toInt()
        if (code<=installed) return null
        val assets=release.getJSONArray("assets")
        val apk=(0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name")=="onibi.apk" }
        val size=apk.getLong("size")
        val url=apk.getString("browser_download_url")
        val digest=apk.getString("digest")
        require(url=="$BASE$tag/onibi.apk" && size in 1..LIMIT && Regex("sha256:[0-9a-f]{64}").matches(digest))
        return Candidate(code,url,size,digest.substringAfter(':'))
    }

    private fun <T> read(url:String,block:(java.io.InputStream)->T):T {
        var remote=URL(url)
        repeat(5) {
            require(remote.protocol=="https" && remote.userInfo==null && remote.port in listOf(-1,443) &&
                remote.host in setOf("api.github.com","github.com","release-assets.githubusercontent.com","objects.githubusercontent.com"))
            val conn=remote.openConnection() as HttpsURLConnection
            try {
                conn.instanceFollowRedirects=false
                conn.useCaches=false
                conn.connectTimeout=9000
                conn.readTimeout=18000
                conn.setRequestProperty("Cache-Control","no-cache")
                conn.setRequestProperty("User-Agent","Onibi/"+BuildConfig.VERSION_NAME)
                when (conn.responseCode) {
                    200 -> return conn.inputStream.use(block)
                    301,302,303,307,308 -> remote=URL(remote,requireNotNull(conn.getHeaderField("Location")))
                    else -> error("Update unavailable")
                }
            } finally { conn.disconnect() }
        }
        error("Too many redirects")
    }

    private fun file(app:Context)=File(app.cacheDir,"updates/onibi.apk")

    @Suppress("DEPRECATION")
    private fun verify(app:Context,f:File,c:Candidate):String {
        require(f.length()==c.size)
        val hash=MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { input ->
            val buffer=ByteArray(32768)
            while (true) {
                val n=input.read(buffer)
                if (n<0) break
                hash.update(buffer,0,n)
            }
        }
        require(hash.digest().joinToString("") { "%02x".format(it) }==c.sha)
        val pm=app.packageManager
        val flag=if (Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        fun PackageInfo.certs()=if (Build.VERSION.SDK_INT>=28) signingInfo?.apkContentsSigners else signatures
        val old=pm.getPackageInfo(PACKAGE,flag)
        val next=requireNotNull(pm.getPackageArchiveInfo(f.path,flag))
        require(next.packageName==PACKAGE && next.versionCode==c.code && c.code>old.versionCode)
        require(next.certs()?.singleOrNull()!=null && next.certs()?.singleOrNull()==old.certs()?.singleOrNull())
        return requireNotNull(next.versionName).also { require(Regex("""\d+\.\d+\.\d+""").matches(it)) }
    }

    private fun download(app:Context,c:Candidate):String {
        val target=file(app)
        if (target.isFile) runCatching { return verify(app,target,c) }
        val tmp=File(app.cacheDir,"onibi-update.part.apk")
        try {
            read(c.url) { input -> tmp.outputStream().buffered().use { out ->
                val buffer=ByteArray(32768)
                var total=0L
                while (true) {
                    val n=input.read(buffer)
                    if (n<0) break
                    total+=n
                    require(total<=c.size)
                    out.write(buffer,0,n)
                }
            } }
            val label=verify(app,tmp,c)
            target.parentFile?.mkdirs()
            check(tmp.renameTo(target))
            return label
        } finally { tmp.delete() }
    }

    private var label=""
    private fun message(host:Activity,value:String)=Toast.makeText(host,value,Toast.LENGTH_LONG).show()

    fun check(host:Activity,manual:Boolean=false) {
        if (host.packageName!=PACKAGE || host.isFinishing || host.isDestroyed) return
        if (!manual && host.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork==null) return
        if (manual) {
            manualHost=java.lang.ref.WeakReference(host)
            message(host,"Checking for updates…")
        }
        if (running) return
        val now=android.os.SystemClock.elapsedRealtime()
        if (!manual && lastCheck!=0L && now-lastCheck<3_600_000L) {
            offer(host,false)
            return
        }
        running=true
        val app=host.applicationContext
        executor.execute {
            val result=runCatching {
                val update=read(FEED) { stream ->
                    val buf=java.io.ByteArrayOutputStream()
                    val bytes=ByteArray(8192)
                    while (true) {
                        val n=stream.read(bytes)
                        if(n<0) break
                        require(buf.size()+n<=512*1024)
                        buf.write(bytes,0,n)
                    }
                    parse(JSONObject(buf.toString("UTF-8")),BuildConfig.VERSION_CODE)
                }
                if (update==null) { file(app).delete(); null }
                else update to download(app,update)
            }
            host.runOnUiThread {
                running=false
                val screen=manualHost?.get()
                manualHost=null
                if (result.isSuccess) {
                    lastCheck=now
                    ready=result.getOrNull()?.first
                    label=result.getOrNull()?.second.orEmpty()
                } else lastCheck=now-3_300_000L
                val target=screen ?: host
                if (!target.isDestroyed && !target.isFinishing && target.hasWindowFocus()) when {
                    result.isFailure -> if (screen!=null) message(target,"Couldn’t verify the update. Try again later.")
                    ready==null -> if (screen!=null) message(target,"Onibi "+BuildConfig.VERSION_NAME+" is up to date.")
                    else -> offer(target,screen!=null)
                }
            }
        }
    }

    fun offer(host:Activity,manual:Boolean=false) {
        val update=ready ?: return
        if (running || !host.hasWindowFocus() || host.isFinishing || host.isDestroyed ||
            (!manual && (offered==update.code || NowPlaying.summary!=null))) return
        if (!file(host).exists()) { lastCheck=0; ready=null; return }
        offered=update.code
        AlertDialog.Builder(host).setTitle("Onibi $label is ready")
            .setMessage("Update Onibi "+BuildConfig.VERSION_NAME+" and keep your settings and accounts?")
            .setNegativeButton("Later",null).setPositiveButton("Install") { _,_ -> install(host,update) }
            .setOnKeyListener(RemoteGuard()).show()
    }

    private fun install(host:Activity,c:Candidate) {
        val app=host.applicationContext
        if (!runCatching { host.packageManager.canRequestPackageInstalls() }.getOrDefault(false)) {
            message(host,"Allow installs from Onibi, then return here to install the update.")
            runCatching {
                host.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:$PACKAGE")))
                offered=0
            }
                .onFailure { message(host,"Enable Onibi under Install unknown apps in Fire TV Developer Options.") }
            return
        }
        executor.execute {
            val valid=runCatching { verify(app,file(app),c) }.isSuccess
            host.runOnUiThread {
                if (host.isFinishing || host.isDestroyed || !host.hasWindowFocus()) return@runOnUiThread
                if (!valid || ready!=c) {
                    lastCheck=0
                    ready=null
                    message(host,"Update verification failed. Check for updates again.")
                } else runCatching {
                    val uri=FileProvider.getUriForFile(host,"$PACKAGE.updates",file(app))
                    host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure { message(host,"Fire TV couldn’t open the installer. Use Downloader code 3067054.") }
            }
        }
    }
}
