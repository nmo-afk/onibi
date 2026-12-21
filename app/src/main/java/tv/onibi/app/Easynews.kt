package tv.onibi.app

import android.content.Context
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

/** An account reference and one validated member URL. No username, secret or Basic header. */
internal class EasynewsItem(val scope: String,val address: String) {
    val identity get() = "easy/$scope/$address"
    fun selected(app: Context): String? = address.takeIf {
        Easynews.validDownload(it) && Easynews.current(app,scope)
    }
}

internal object Easynews {
    const val KEY = "builtin/easynews"
    private const val SECRET = "easynews_members"
    private const val ROOT = "https://members.easynews.com"
    private const val DOWNLOAD = "$ROOT/dl"
    private val extensions = setOf("avi","m4v","mkv","mov","mp4","ts","webm")
    private val farm = Regex("[A-Za-z0-9_-]{1,40}")
    private val postId = Regex("[a-fA-F0-9]{16,80}")
    private val safeName = Regex("""[^/\\?\p{Cc}#%]{1,405}""")

    fun connected(app: Context) = app.getSharedPreferences("onibi_accounts",Context.MODE_PRIVATE).contains(SECRET)

    fun save(app: Context, name: String,password: String) {
        val user = name.trim()
        if (user.isBlank() || user.length>256 || ':' in user || user.any { it.isISOControl() } ||
            password.isBlank() || password.length>512 || password.any { it.isISOControl() })
            throw ServiceError("Enter an Easynews username and password.")
        val auth = Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
        OnibiSecrets(app).write(SECRET,JSONObject().put("scope",UUID.randomUUID().toString())
            .put("auth",auth).toString())
    }
    fun forget(app: Context) = OnibiSecrets(app).write(SECRET,null)
    private fun account(app: Context) = OnibiSecrets(app).read(SECRET)?.let { JSONObject(it) } ?: throw ProviderAccess()
    fun current(app: Context,scope: String) = runCatching { account(app).getString("scope")==scope }.getOrDefault(false)
    fun authorization(app: Context,scope: String,url: String): String {
        if (!validDownload(url)) throw ProviderAccess()
        StreamSources.checkPause(url)
        val account = account(app)
        if (account.getString("scope")!=scope) throw ProviderAccess()
        return "Basic "+account.getString("auth")
    }

    internal fun searchUrl(t: PlaybackTitle): String {
        val title = Edition.name(t).trim().take(170)
        if (title.isBlank()) throw ServiceError("A title is required for Easynews search.")
        val code = if (t.series && t.anime==null) {
            " S"+(t.lookupSeason ?: t.season).toString().padStart(2,'0')+
                "E"+(t.lookupEpisode ?: t.episode).toString().padStart(2,'0')
        } else ""
        return "$ROOT/2.0/search/solr-search/advanced?st=adv&sb=1&fty%5B%5D=VIDEO&spamf=1&u=1&gx=1"+
            "&safeO=1&pno=1&sS=3&s1=relevance&s1d=-&pby=100&fex=${OnibiHttp.encode(extensions.joinToString(", "))}"+
            "&gps=${OnibiHttp.encode(title+code)}"
    }

    fun lookup(app: Context,t: PlaybackTitle,requests: RequestGroup): SourceResult {
        val account = account(app)
        val scope = account.getString("scope")
        val response = StreamSources.fetch(searchUrl(t),requests,
            headers=mapOf("Authorization" to "Basic "+account.getString("auth")),followRedirects=false,indexSearch=true)
        if (response.body.trimStart().startsWith("<")) throw ProviderAccess()
        val offers = if (response.code==204) emptyList() else parse(scope,t,response.body)
        if (!current(app,scope)) throw ProviderAccess()
        return SourceResult(DiscoveryState.EMPTY,offers)
    }

    internal fun validDownload(url: String): Boolean {
        if (!url.startsWith("$DOWNLOAD/") || url.length>4096) return false
        val uri = runCatching { OnibiHttp.parseUrl(url) }.getOrNull() ?: return false
        if (uri.rawQuery!=null || uri.normalize()!=uri || uri.host!="members.easynews.com") return false
        val parts = uri.path.split('/')
        if (parts.size!=6 || !farm.matches(parts[2]) || (parts[3].toIntOrNull() ?: 0) !in 1..65535) return false
        val suffix = parts[4].substringAfterLast('.',"")
        return suffix.lowercase() in extensions && postId.matches(parts[4].substringBeforeLast('.')) &&
            safeName.matches(parts[5]) && parts[5].endsWith(".$suffix",true)
    }

    /** Only a provider-owned HTTPS download host can receive the redirected media request.
     * It never receives the account Authorization header. */
    internal fun mediaRedirect(location: String): String? {
        val uri = runCatching { OnibiHttp.parseUrl(location) }.getOrNull() ?: return null
        return location.takeIf { uri.scheme=="https" && uri.port in listOf(-1,443) &&
            uri.host.lowercase().endsWith(".easynews.com") && uri.rawPath.isNotBlank() && uri.normalize()==uri }
    }

    internal fun parse(scope: String,t: PlaybackTitle,body: String): List<StreamChoice> {
        val root = JSONObject(body)
        val data = root.optJSONArray("data") ?: throw ProviderAccess()
        if (data.length()==0) return emptyList()
        val node = root.optString("dlFarm")
        val port = root.optInt("dlPort",0)
        if (root.optString("downURL").trimEnd('/')!=DOWNLOAD || root.isNull("dlFarm") ||
            !farm.matches(node) || port !in 1..65535) throw UnsupportedStreams()
        val expected = AnimeSources.titles(t)
        if (expected.isEmpty()) return emptyList()
        val hits = linkedMapOf<String,StreamChoice>()
        for (i in 0 until minOf(data.length(),100)) {
            val row = data.optJSONObject(i) ?: continue
            if (!row.optString("type","VIDEO").equals("VIDEO",true) ||
                (!row.isNull("virus") && row.optString("virus").lowercase() !in listOf("","0","false"))) continue
            val hash = row.optString("0")
            val ext = row.optString("11").removePrefix(".")
            val title = (row.opt("10") as? String)?.trim() ?: continue
            if (!postId.matches(hash) || ext.lowercase() !in extensions ||
                !safeName.matches(title) || title.cleanLabel(400)!=title || !AnimeSources.related(expected,title)) continue
            val name = if (title.endsWith(".$ext",true)) title else "$title.$ext"
            val size = row.optLong("rawSize",0)
            if (FileEvidence.multiple(name)) continue
            val match = FileEvidence.match(t,"",TorBoxFile(0,name,size)) ?: continue
            val url = "$DOWNLOAD/$node/$port/$hash.$ext/${OnibiHttp.encode(name)}"
            if (!validDownload(url)) continue
            val height = row.optInt("height").takeIf { it in 144..8640 }
            val resolution = listOfNotNull(height,StreamSources.pixels(name)).maxOrNull()
            val language = row.optJSONArray("alangs")?.optString(0)?.takeIf { it.matches(Regex("[A-Za-z-]{2,12}")) }
            hits.putIfAbsent(hash.lowercase(),StreamChoice("Easynews",name,resolution,null,null,providerId=KEY,
                fileName=name,match=match,bytes=size.takeIf { it>0 },language=language,easynews=EasynewsItem(scope,url),
                audioLanguages=AnimeAudio.declared(JSONObject().put("audioLanguages",row.optJSONArray("alangs")))))
            if (hits.size>=60) break
        }
        return hits.values.toList()
    }
}
