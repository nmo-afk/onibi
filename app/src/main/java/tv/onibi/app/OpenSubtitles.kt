package tv.onibi.app

import android.content.Context
import java.net.URI
import org.json.JSONObject

internal data class SubLine(val start: Long,val end: Long,val text: String)

/** Only public edition IDs are searched. No playback URL, provider or media bytes
 * leave the player. The short-lived download link is fetched without login headers. */
internal class OpenSubtitles(private val app: Context) {
    private val secrets=OnibiSecrets(app)
    fun connected()=secrets.read(KEY)!=null
    fun disconnect()=secrets.write(KEY,null)
    fun connect(key: String,user: String,password: String) {
        if (key.isBlank() || key.any { it.isWhitespace() || it.isISOControl() } || user.isBlank() || password.isEmpty())
            throw ServiceError("Enter your OpenSubtitles.com API key and login.")
        val config=JSONObject().put("key",key).put("user",user).put("password",password)
        login(config)
        secrets.write(KEY,config.toString())
    }

    private fun request(config: JSONObject,path: String,body: JSONObject?=null,auth: Boolean=false): JSONObject {
        val headers=mutableMapOf("Api-Key" to config.getString("key"),"User-Agent" to "Onibi v1.0.7")
        if (auth) headers["Authorization"]="Bearer "+config.getString("token")
        val host=if (auth && config.optString("base")=="vip-api.opensubtitles.com") "vip-api.opensubtitles.com" else "api.opensubtitles.com"
        val response=OnibiHttp.request("https://$host/api/v1/$path",if (body==null) "GET" else "POST",
            headers,body?.toString(),followRedirects=false,indexSearch=true)
        if (response.code==429 || response.code==406) paused=epochNow()+maxOf(600,response.retryAfterSeconds ?: 0L)
        if (response.code !in 200..299) throw ServiceError("OpenSubtitles could not confirm the request (HTTP ${response.code}).")
        return JSONObject(response.body)
    }
    private fun login(c: JSONObject) {
        val data=request(c,"login",JSONObject().put("username",c.getString("user")).put("password",c.getString("password")))
        val token=data.optString("token")
        if (token.isBlank() || token.any { it.isISOControl() }) throw ServiceError("OpenSubtitles login failed.")
        c.put("token",token).put("base",data.optString("base_url")).put("expires",epochNow()+20*3600)
    }

    fun fetch(t: PlaybackTitle,languages: List<String>): List<SubLine> = synchronized(lock) {
        val query=search(t,languages) ?: return@synchronized emptyList()
        if (epochNow()<paused) return@synchronized emptyList()
        var raw=secrets.read(KEY) ?: return@synchronized emptyList()
        val config=JSONObject(raw)
        val cacheKey=opaque(config.getString("user")+"/"+query)
        cached.get(cacheKey)?.let { return@synchronized it }
        val result=request(config,"subtitles?$query")
        val id=choose(result,t,languages) ?: return@synchronized emptyList()
        if (Thread.currentThread().isInterrupted || secrets.read(KEY)!=raw) return@synchronized emptyList()
        if (config.optLong("expires")<=epochNow()) {
            login(config)
            if (secrets.read(KEY)!=raw) return@synchronized emptyList()
            raw=config.toString()
            secrets.write(KEY,raw)
        }
        val item=request(config,"download",JSONObject().put("file_id",id).put("sub_format","srt"),true)
        val link=item.getString("link")
        if (!safe(link) || secrets.read(KEY)!=raw) return@synchronized emptyList()
        val response=OnibiHttp.request(link,headers=mapOf("Accept" to "text/plain, application/octet-stream"),
            followRedirects=false,indexSearch=true)
        if (response.code!=200) return@synchronized emptyList()
        parse(response.body).also { if (it.isNotEmpty() && secrets.read(KEY)==raw) cached.put(cacheKey,it) }
    }

    companion object {
        private const val KEY="opensubtitles_account"
        private val lock=Any()
        private val cached by lazy { android.util.LruCache<String,List<SubLine>>(3) }
        @Volatile private var paused=0L
        fun safe(link: String)=runCatching {
            val u=URI(link)
            u.scheme=="https" && u.port in listOf(-1,443) && u.rawUserInfo==null &&
                u.host in setOf("dl.opensubtitles.com","www.opensubtitles.com","api.opensubtitles.com",
                    "vip-api.opensubtitles.com","download.opensubtitles.com","dl.opensubtitles.org")
        }.getOrDefault(false)
        private fun codes(languages: List<String>)=languages.map { it.substringBefore('-') }
            .filter { it.matches(Regex("[a-z]{2,3}")) }.distinct().take(5)
        fun search(t: PlaybackTitle,languages: List<String>): String? {
            if (!t.forTrakt || !t.imdbId.matches(Regex("tt[0-9]{6,12}")) || codes(languages).isEmpty()) return null
            val id=t.imdbId.drop(2).toLongOrNull()?.takeIf { it>0 } ?: return null
            val type=if (t.series) "type=episode&parent_imdb_id=$id&season_number=${t.season}&episode_number=${t.episode}"
                else "type=movie&imdb_id=$id"
            return "$type&languages="+codes(languages).joinToString(",")+"&machine_translated=exclude&ai_translated=exclude"
        }
        fun choose(json: JSONObject,t: PlaybackTitle,languages: List<String>): Int? {
            if (search(t,languages)==null) return null
            val data=json.optJSONArray("data") ?: return null
            val order=codes(languages)
            val id=t.imdbId.drop(2).toLong()
            return (0 until minOf(data.length(),100)).mapNotNull { i ->
                val a=data.optJSONObject(i)?.optJSONObject("attributes") ?: return@mapNotNull null
                val f=a.optJSONObject("feature_details") ?: return@mapNotNull null
                val rank=order.indexOf(a.optString("language").substringBefore('-'))
                if (rank<0 || a.optBoolean("foreign_parts_only") || a.optBoolean("machine_translated") ||
                    a.optBoolean("ai_translated")) return@mapNotNull null
                if (t.series) {
                    if (f.optLong("parent_imdb_id")!=id || f.optInt("season_number",-1)!=t.season ||
                        f.optInt("episode_number",-1)!=t.episode) return@mapNotNull null
                } else if (f.optLong("imdb_id")!=id || f.optString("feature_type")!="Movie") return@mapNotNull null
                val files=a.optJSONArray("files") ?: return@mapNotNull null
                if (files.length()!=1) return@mapNotNull null
                val file=files.optJSONObject(0)?.optInt("file_id")?.takeIf { it>0 } ?: return@mapNotNull null
                Triple(rank,a.optInt("download_count"),file)
            }.minWithOrNull(compareBy<Triple<Int,Int,Int>> { it.first }.thenByDescending { it.second })?.third
        }
        private val clock=Regex("""(\d{1,2}):([0-5]\d):([0-5]\d)[,.](\d{3})""")
        fun parse(raw: String): List<SubLine> {
            fun time(s: String): Long? {
                val a=clock.matchEntire(s.trim())?.groupValues ?: return null
                return a[1].toLong()*3600000+a[2].toLong()*60000+a[3].toLong()*1000+a[4].toLong()
            }
            val tags=Regex("<[^>]{1,100}>")
            return raw.take(1_500_000).replace("\r","").splitToSequence("\n\n").take(10000).mapNotNull { block ->
                val lines=block.trim().lines()
                val at=lines.indexOfFirst { " --> " in it }
                if (at !in 0..1) return@mapNotNull null
                val start=time(lines[at].substringBefore(" --> ")) ?: return@mapNotNull null
                val end=time(lines[at].substringAfter(" --> ")) ?: return@mapNotNull null
                val text=lines.drop(at+1).take(4).joinToString("\n").take(500).replace(tags,"").trim()
                if (end-start !in 1..60000L || text.isEmpty()) null else SubLine(start,end,text)
            }.sortedBy { it.start }.toList()
        }
    }
}
