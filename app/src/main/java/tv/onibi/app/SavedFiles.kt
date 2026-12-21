package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Account libraries only. No magnet submission, transfer creation, polling or speculative unlocks. */
internal enum class SavedService(val label: String,val listUrl: String,val help: String) {
    REAL("Real-Debrid downloads","https://api.real-debrid.com/rest/1.0/downloads?limit=200",
        "Search up to 200 existing download entries. Direct links may expire. This does not search the entire torrent library."),
    PREMIUM("Premiumize files","https://www.premiumize.me/api/item/listall",
        "Search existing files by name and folder. File details are requested only for the selected result."),
    OFFCLOUD("Offcloud downloads","https://offcloud.com/api/cloud/history",
        "Search completed individual videos with an Offcloud access token. Folders, pending transfers and archives are skipped."),
    ALL("AllDebrid saved links","https://api.alldebrid.com/v4/user/links",
        "Search saved video links. Confirm a file to request its direct link. Delayed or multi-step unlocks are skipped.");

    val key get() = "saved/${name.lowercase()}"
    val host get() = OnibiHttp.parseUrl(listUrl).host
    private val storageKey get() = "library_token_$name"
    fun connected(app: Context) = app.getSharedPreferences("onibi_accounts",Context.MODE_PRIVATE).contains(storageKey)
    fun connect(app: Context, input: String) {
        val secret = input.trim()
        if (secret.length !in 8..1024 || secret.any { it.code !in 33..126 } ||
            secret.contains("://") || secret.startsWith("Bearer ",true))
            throw ServiceError("Enter the account’s API token only.")
        OnibiSecrets(app).write(storageKey,JSONObject().put("session",UUID.randomUUID().toString())
            .put("credential",secret).toString())
    }
    fun forget(app: Context) { OnibiSecrets(app).write(storageKey,null) }
    private fun account(app: Context): JSONObject {
        val text = OnibiSecrets(app).read(storageKey) ?: throw ProviderAccess()
        return JSONObject(text)
    }
    private fun headers(account: JSONObject) = mapOf("Authorization" to "Bearer ${account.getString("credential")}")
    fun current(app: Context, session: String) = runCatching {
        account(app).getString("session")==session
    }.getOrDefault(false)

    fun search(app: Context,t: PlaybackTitle,requests: RequestGroup): SourceResult {
        val account = account(app)
        val session = account.getString("session")
        val response = StreamSources.fetch(listUrl,requests,headers(account),followRedirects=false)
        val offers = if (response.code==204) emptyList() else matches(t,session,response.body)
        if (!current(app,session)) throw ProviderAccess()
        return SourceResult(DiscoveryState.EMPTY,offers)
    }

    private fun success(body: String): JSONObject {
        val root = JSONObject(body)
        if (root.optString("status")!="success") throw ProviderAccess()
        return root
    }

    internal fun matches(t: PlaybackTitle,session: String,body: String): List<StreamChoice> {
        if (body.length>4_000_000) throw ServiceError("Saved library is too large for this search.")
        val files = when (this) {
            REAL, OFFCLOUD -> JSONArray(body)
            PREMIUM -> success(body).getJSONArray("files")
            ALL -> success(body).getJSONObject("data").getJSONArray("links")
        }
        val titles = AnimeSources.titles(t)
        if (titles.isEmpty()) return emptyList()
        val choices = mutableListOf<StreamChoice>()
        for (i in 0 until minOf(files.length(),10000)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val row = files.optJSONObject(i) ?: continue
            if (this==OFFCLOUD && (!row.optString("status").equals("downloaded",true) || row.optBoolean("isDirectory"))) continue
            val field = when (this) {
                PREMIUM -> "name"
                OFFCLOUD -> "fileName"
                else -> "filename"
            }
            val name = row.optString(field).substringAfterLast('/')
                .substringAfterLast('\\')
            if (name.length>450 || name.substringAfterLast('.').lowercase() !in extensions ||
                name!=name.cleanLabel(450)) continue
            val folder = if (this==PREMIUM) row.optString("path").substringBeforeLast('/',"").takeLast(350) else ""
            if (!AnimeSources.related(titles,name) && !AnimeSources.related(titles,folder)) continue
            val bytes = row.optLong(when (this) {
                REAL -> "filesize"
                OFFCLOUD -> "fileSize"
                else -> "size"
            },0L)
            val evidence = FileEvidence.match(t,folder,TorBoxFile(0,name,bytes)) ?: continue
            val reference = when (this) {
                PREMIUM -> row.optString("id").takeIf { !row.isNull("id") && it.matches(Regex("[A-Za-z0-9_.-]{1,150}")) }
                REAL -> safeLink(row.optString("download"))
                OFFCLOUD -> {
                    val node = row.optString("server")
                    val request = row.optString("requestId")
                    if (row.isNull("server") || row.isNull("requestId") || !node.matches(Regex("[a-zA-Z0-9-]{1,63}")) ||
                        !request.matches(Regex("[A-Za-z0-9_-]{1,140}")) || name!=row.optString("fileName")) continue
                    "https://$node.offcloud.com/cloud/download/$request/${OnibiHttp.encode(name)}"
                }
                ALL -> safeLink(row.optString("link"))
            } ?: continue
            val saved = SavedFile(this,session,reference,name,bytes)
            // Saved links can consume an unlock. Never auto-select them or a parent-only match.
            val match = if (this!=ALL && evidence==Match.CHECKED &&
                (if (t.animeOnly) AnimeEvidence.match(t,name,"",false)
                 else FileEvidence.evidence(t,name,name,true))==Match.CHECKED) Match.CHECKED else Match.UNKNOWN
            choices.add(StreamChoice(label,name,StreamSources.pixels(name),null,null,
                providerId=key,fileName=name,bytes=bytes.takeIf { it>0 },match=match,saved=saved))
            if (choices.size>=60) break
        }
        return choices
    }

    internal fun resolve(app: Context, saved: SavedFile): String? {
        if (saved.service!=this) return null
        val account = account(app)
        if (saved.session!=account.getString("session")) throw ProviderAccess()
        val result = when (this) {
            REAL, OFFCLOUD -> saved.reference
            PREMIUM -> {
                val url = "https://www.premiumize.me/api/item/details?id=${OnibiHttp.encode(saved.reference)}"
                val data = success(StreamSources.fetch(url,null,headers(account),followRedirects=false).body)
                if (data.optString("id")!=saved.reference || data.optString("name")!=saved.name ||
                    (saved.bytes>0 && data.optLong("size")!=saved.bytes)) return null
                data.optString("link")
            }
            ALL -> {
                val reference = safeLink(saved.reference) ?: return null
                val boundary = "onibi-${UUID.randomUUID()}"
                val form = "--$boundary\r\nContent-Disposition: form-data; name=\"link\"\r\n\r\n$reference\r\n--$boundary--\r\n"
                val response = StreamSources.fetch("https://api.alldebrid.com/v4/link/unlock",null,
                    headers(account)+("Content-Type" to "multipart/form-data; boundary=$boundary"),
                    followRedirects=false,postBody=form)
                val data = success(response.body).getJSONObject("data")
                if (data.optLong("delayed",0)>0 || data.optString("filename")!=saved.name ||
                    (saved.bytes>0 && data.optLong("filesize")!=saved.bytes)) return null
                data.optString("link")
            }
        }
        return safeLink(result)?.takeIf { current(app,saved.session) }
    }

    companion object {
        private val extensions = setOf("mkv","mp4","m4v","mov","webm","avi","ts")
        private fun safeLink(raw: String): String? {
            if (raw.length !in 10..8192) return null
            val uri = runCatching { OnibiHttp.parseUrl(raw) }.getOrNull() ?: return null
            val host = uri.host.lowercase().trimEnd('.')
            return raw.takeIf { uri.scheme=="https" && host!="torbox.app" && !host.endsWith(".torbox.app") }
        }
    }
}

// Opaque and activity-local. In particular, never put an unlock request or account key into a player intent.
internal class SavedFile(val service: SavedService,val session: String,val reference: String,
    val name: String,val bytes: Long) {
    val identity get() = "${service.key}/$session/$reference"
}
