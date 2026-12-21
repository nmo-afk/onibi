package tv.onibi.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.util.UUID

internal object DeviceVideos {
    val permission get() = if (android.os.Build.VERSION.SDK_INT>=33)
        android.Manifest.permission.READ_MEDIA_VIDEO else android.Manifest.permission.READ_EXTERNAL_STORAGE
    fun allowed(c: Context) = c.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun lookup(c: Context,t: PlaybackTitle): SourceResult {
        if (!allowed(c)) return SourceResult(DiscoveryState.SETUP)
        val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.MediaColumns._ID,OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE,
            MediaStore.MediaColumns.HEIGHT)
        val names = AnimeSources.titles(t)
        if (names.isEmpty()) return SourceResult(DiscoveryState.EMPTY)
        val result = mutableListOf<StreamChoice>()
        val cursor = c.contentResolver.query(base,projection,null,null,"date_added DESC")
            ?: return SourceResult(DiscoveryState.FAILED)
        cursor.use {
            while (it.moveToNext() && it.position<5000 && result.size<40) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val label = it.getString(1)?.take(400) ?: continue
                if (!AnimeSources.related(names,label)) continue
                val file = TorBoxFile(it.getLong(0),label,it.getLong(2))
                val match = FileEvidence.match(t,"",file) ?: continue
                val uri = ContentUris.withAppendedId(base,file.id).toString()
                result += StreamChoice("On device",label,it.getInt(3).takeIf { n -> n>0 },null,null,
                    SourceRegistry.DEVICE,fileName=label,match=match,bytes=file.bytes.takeIf { n -> n>0 },document=uri)
            }
        }
        return SourceResult(DiscoveryState.EMPTY,result)
    }

    fun resolve(context: Context,s: StreamChoice): String? {
        val uri = s.document?.let(Uri::parse) ?: return null
        if (uri.scheme!="content" || uri.authority!="media" || !allowed(context)) return null
        return context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use {
            if (it.moveToFirst() && it.getString(0)==s.fileName && (s.bytes==null || s.bytes==it.getLong(1))) s.document else null
        }
    }
}

internal class JellyItem(val scope: String,val id: String)
internal class JellySession private constructor(val base: String,val user: String,private val device: String,private val token: String) {
    val scope = opaque("$base|$user|$device")
    fun stream(id: String): String {
        require(valid(id))
        return "$base/Videos/$id/stream?static=true"
    }
    fun auth() = header(device)+", Token=\"$token\""
    fun get(path: String,group: RequestGroup): JSONObject {
        val result = OnibiHttp.request("$base/$path",headers=mapOf("Authorization" to auth()),followRedirects=false,group=group)
        if (result.code==429) throw ProviderPause()
        if (result.code !in 200..299) throw ServiceError("Check your Jellyfin connection or video permissions.")
        return JSONObject(result.body)
    }
    companion object {
        private const val KEY = "jellyfin_session"
        fun valid(id: String) = id.matches(Regex("(?i)[0-9a-f]{32}|[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
        private fun header(device: String) = "MediaBrowser Client=\"Onibi\", Device=\"Fire TV\", DeviceId=\"$device\", Version=\"${BuildConfig.VERSION_NAME}\""
        fun baseAddress(raw: String): String {
            val u = OnibiHttp.parseUrl(raw.trim().trimEnd('/'))
            if (u.scheme!="https" || u.rawQuery!=null || u.normalize()!=u)
                throw ServiceError("Enter your own HTTPS Jellyfin server base address without credentials or query parameters.")
            return u.toString()
        }
        fun login(c: Context,address: String,username: String,password: String) {
            val origin = baseAddress(address)
            if (username.isBlank() || password.isBlank()) throw ServiceError("Enter your Jellyfin username and password.")
            val device = UUID.randomUUID().toString()
            val response = OnibiHttp.request("$origin/Users/AuthenticateByName","POST",mapOf("Authorization" to header(device)),
                JSONObject().put("Username",username).put("Pw",password).toString(),followRedirects=false)
            if (response.code !in 200..299) throw ServiceError("Jellyfin declined sign-in. Check the server and account.")
            val data = JSONObject(response.body)
            val user = data.getJSONObject("User").getString("Id")
            val token = data.getString("AccessToken")
            if (!valid(user) || !token.matches(Regex("[A-Za-z0-9._~-]{12,2048}"))) throw ServiceError("Invalid Jellyfin session.")
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            OnibiSecrets(c).write(KEY,JSONObject().put("base",origin).put("user",user)
                .put("device",device).put("session",token).toString())
        }
        fun read(c: Context) = runCatching {
            val o = JSONObject(OnibiSecrets(c).read(KEY) ?: return@runCatching null)
            JellySession(baseAddress(o.getString("base")),o.getString("user"),o.getString("device"),o.getString("session"))
        }.getOrNull()
        fun forget(c: Context) = OnibiSecrets(c).write(KEY,null)
    }
}

internal class JellySearch(private val session: JellySession) {
    private fun fetch(path: String,group: RequestGroup): List<JSONObject> {
        val rows = session.get(path,group).getJSONArray("Items")
        return (0 until minOf(rows.length(),500)).mapNotNull { rows.optJSONObject(it) }
    }
    fun lookup(t: PlaybackTitle,group: RequestGroup): SourceResult {
        val kind = if (t.series) "Series" else "Movie"
        val fields = "userId=${session.user}&fields=ProviderIds,MediaSources&enableImages=false"
        val search = OnibiHttp.encode(Edition.name(t).take(120))
        val parents = fetch("Items?$fields&recursive=true&includeItemTypes=$kind&searchTerm=$search&limit=25",group)
        val matches = parents.filter { matches(t,it) && it.optString("Type")==kind }
        val selected = matches.singleOrNull() ?: return SourceResult(if (matches.size>1 || parents.isNotEmpty())
            DiscoveryState.CONFLICT else DiscoveryState.EMPTY)
        val parentId = selected.getString("Id")
        if (!JellySession.valid(parentId)) return SourceResult(DiscoveryState.FAILED)
        val item = if (t.series) {
            val children = fetch("Shows/$parentId/Episodes?$fields&season=${t.season}&limit=500",group)
            children.singleOrNull {
                it.optString("Type")=="Episode" && it.optString("SeriesId")==parentId &&
                    it.optInt("ParentIndexNumber",-1)==t.season && it.optInt("IndexNumber",-1)==t.episode &&
                    it.optInt("IndexNumberEnd",it.optInt("IndexNumber"))==t.episode
            } ?: return SourceResult(DiscoveryState.EMPTY)
        } else selected
        return offer(t,session.scope,selected,item)
    }
    companion object {
        internal fun matches(t: PlaybackTitle,r: JSONObject): Boolean {
            val ids = r.optJSONObject("ProviderIds") ?: return false
            val imdb = ids.optString("Imdb").ifBlank { ids.optString("IMDb") }.takeIf { it.isNotBlank() }
            val tmdb = ids.optString("Tmdb").toIntOrNull()
            val year = r.optInt("ProductionYear").takeIf { it>0 }
            if (imdb!=null && imdb!=t.imdbId || tmdb!=null && t.tmdbId!=null && tmdb!=t.tmdbId ||
                year!=null && t.releaseYear!=null && year!=t.releaseYear) return false
            return imdb==t.imdbId || tmdb!=null && tmdb==t.tmdbId
        }
        internal fun offer(t: PlaybackTitle,scope: String,parent: JSONObject,item: JSONObject): SourceResult {
            val id = item.optString("Id")
            val sources = item.optJSONArray("MediaSources")
            val media = sources?.takeIf { it.length()==1 }?.optJSONObject(0)
                ?: return SourceResult(if ((sources?.length() ?: 0)>1) DiscoveryState.CONFLICT else DiscoveryState.EMPTY)
            if (!JellySession.valid(id) || !matches(t,parent) || item.optBoolean("IsVirtualItem") ||
                media.optString("Protocol")!="File" || media.optBoolean("IsRemote") ||
                !media.optBoolean("SupportsDirectPlay",true) || item.optString("PlayAccess") in listOf("None","Blocked"))
                return SourceResult(DiscoveryState.EMPTY)
            val file = media.optString("Path").substringAfterLast('/').substringAfterLast('\\').substringBefore('?').take(255)
            val parentTitle = parent.optString("Name").take(120)
            val check = FileEvidence.evidence(t.copy(lookupSeason=null,lookupEpisode=null),"$parentTitle $file",file,strict=true)
            if (check.blocked || FileEvidence.multiple(file)) return SourceResult(DiscoveryState.CONFLICT)
            val streams = media.optJSONArray("MediaStreams")
            val height = (0 until (streams?.length() ?: 0)).mapNotNull { streams?.optJSONObject(it) }
                .firstOrNull { it.optString("Type")=="Video" }?.optInt("Height")?.takeIf { it>0 }
            val audio = (0 until minOf(128,streams?.length() ?: 0)).mapNotNull { i ->
                val track = streams?.optJSONObject(i) ?: return@mapNotNull null
                if (track.optString("Type")!="Audio" || track.optBoolean("IsExternal")) return@mapNotNull null
                AnimeAudio.track(track.opt("Language") as? String,track.opt("Title") as? String,track.optBoolean("IsCommentary"))
            }.toSet()
            val label = if (t.series) "$parentTitle   S${t.season} E${t.episode}" else parentTitle
            return SourceResult(DiscoveryState.FOUND,listOf(StreamChoice("Jellyfin",label,height,null,null,
                SourceRegistry.JELLY,fileName=file,match=Match.CHECKED,jelly=JellyItem(scope,id),audioLanguages=audio,
                bytes=media.optLong("Size").takeIf { it>0 })))
        }
    }
}

/** Restrict the user token to a single selected file. Reject redirects, subresources and ignored seek ranges. */
@OptIn(UnstableApi::class)
internal class JellyFileSource(session: JellySession,target: String) : MemberFileSource(target,{
    if (!target.startsWith(session.base+"/Videos/") || !target.endsWith("/stream?static=true"))
        throw IOException("Invalid video request")
    session.auth()
})

@OptIn(UnstableApi::class)
internal class EasynewsFileSource(app: Context,scope: String,target: String) : MemberFileSource(target,
    { Easynews.authorization(app,scope,target) },Easynews::mediaRedirect)

@OptIn(UnstableApi::class)
internal class AnimeFileSource(site: AnimeSite,target: String) : MemberFileSource(target,{ null },site=site)

internal class VideoResponseError(val status: Int) : IOException("The server could not play this file directly.")

@OptIn(UnstableApi::class)
internal open class MemberFileSource(private val target: String,private val authorization: ()->String?,
    private val mediaRedirect: ((String)->String?)?=null,private val site: AnimeSite?=null) : BaseDataSource(true) {
    private var connection: HttpURLConnection? = null
    private var body: InputStream? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var current: Uri? = null
    override fun getUri(): Uri? = if (body!=null) current else null
    override fun open(dataSpec: DataSpec): Long {
        val address = dataSpec.uri.toString()
        // Check every HLS playlist, key and segment. Member credentials remain single-file only.
        if (dataSpec.httpMethod!=DataSpec.HTTP_METHOD_GET ||
            (if (site==null) address!=target else site.address(address,ownQuery=true)!=address))
            throw IOException("Invalid video request")
        if (site!=null) StreamSources.checkPause(address)
        current = dataSpec.uri
        transferInitializing(dataSpec)
        val start = dataSpec.position
        fun connect(address: String,auth: String?): HttpURLConnection {
            val http = OnibiHttp.parseUrl(address).toURL().openConnection() as HttpURLConnection
            connection = http
            http.instanceFollowRedirects = false
            http.connectTimeout = 10000
            http.readTimeout = 15000
            if (auth!=null) http.setRequestProperty("Authorization",auth)
            http.setRequestProperty("Accept-Encoding","identity")
            if (start>0 || dataSpec.length>=0) {
                val last = if (dataSpec.length>0) (start+dataSpec.length-1).toString() else ""
                http.setRequestProperty("Range","bytes=$start-$last")
            }
            return http
        }
        try {
            var http = connect(address,authorization())
            if (mediaRedirect!=null && http.responseCode in listOf(301,302,303,307,308)) {
                val next = mediaRedirect(http.getHeaderField("Location").orEmpty())
                    ?: throw IOException("The download address is unavailable.")
                http.disconnect()
                http = connect(next,null)
            }
            val status = http.responseCode
            if (status==429) {
                if (mediaRedirect==null && site==null) throw ProviderPause()
                StreamSources.pause(address,OnibiHttp.retryAfterSeconds(http.getHeaderField("Retry-After")))
            }
            if (status !in listOf(200,206)) throw VideoResponseError(status)
            if (start>0 && status!=206 ||
                status==206 && !http.getHeaderField("Content-Range").orEmpty().startsWith("bytes $start-"))
                throw IOException("The server could not play this file directly.")
            remaining = if (dataSpec.length>=0) dataSpec.length else http.contentLengthLong
            body = http.inputStream
            transferStarted(dataSpec)
            return remaining
        } catch (e:Exception) {
            close()
            throw e
        }
    }
    override fun read(buffer: ByteArray,offset: Int,length: Int): Int {
        if (length==0) return 0
        if (remaining==0L) return C.RESULT_END_OF_INPUT
        val count = body?.read(buffer,offset,if (remaining<0) length else minOf(length.toLong(),remaining).toInt())
            ?: throw IOException("No video stream")
        if (count<0 && remaining>0) throw java.io.EOFException()
        if (count>0) {
            if (remaining>0) remaining -= count
            bytesTransferred(count)
        }
        return count
    }
    override fun close() {
        val active = body
        body = null
        try { active?.close() } finally {
            connection?.disconnect()
            connection = null
            if (active!=null) transferEnded()
        }
    }
}
