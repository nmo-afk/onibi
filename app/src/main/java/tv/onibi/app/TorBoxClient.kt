package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class DeviceGrant(
    val code: String,
    val url: String,
    val deviceCode: String,
    val interval: Int,
    val expiresInSeconds: Int? = null
)

internal data class TorBoxFile(val id: Long, val name: String, val bytes: Long, val sourceIndex: Int? = null)
internal enum class CloudKind(val wire: String, val label: String, val path: String, val key: String) {
    TORRENT("torrent","Torrent","torrents","torrent_id"),
    USENET("usenet","Usenet","usenet","usenet_id"),
    WEB("webdl","Web","webdl","web_id")
}

internal data class TorBoxItem(val id: Long, val name: String, val files: List<TorBoxFile>,
    val kind: CloudKind = CloudKind.TORRENT) {
    val key get() = "${kind.wire}:$id"
}

internal class ResolvedTorrent(val url: String, val item: TorBoxItem)

internal class TorBoxClient(context: Context) {
    private val credentials = OnibiSecrets(context)
    private val requests = TorBoxRequests(context.applicationContext)
    val connected: Boolean get() = credentials.read(KEY) != null
    val owner: String? get() = credentials.read(KEY)?.let(::opaque)

    fun start(): DeviceGrant {
        val grant = api("user/auth/device/start?app=Onibi", token = null) as? JSONObject
            ?: throw ServiceError("TorBox couldn’t start device authorisation.")
        val code = grant.optString("code").ifBlank { grant.optString("user_code") }
        if (!code.matches(Regex("[A-Za-z0-9-]{3,20}"))) throw ServiceError("TorBox didn’t return a pairing code.")
        val deviceCode = grant.optString("device_code").takeIf { it.isNotBlank() }
            ?: throw ServiceError("TorBox didn’t return a pairing session.")
        val verificationUrl = listOf("friendly_verification_url", "verification_url",
            "verification_uri", "verification_uri_complete")
            .firstNotNullOfOrNull { name ->
                val candidate = runCatching { OnibiHttp.parseUrl(grant.optString(name)) }.getOrNull()
                candidate?.takeIf { it.scheme == "https" && it.host in setOf("torbox.app", "www.torbox.app") }
            }?.toString() ?: "https://torbox.app/oauth/device"
        return DeviceGrant(code, verificationUrl, deviceCode, grant.optInt("interval", 5).coerceIn(1, 60))
    }

    fun complete(grant: DeviceGrant): Boolean {
        val response = requests.execute {
            OnibiHttp.request(
                BASE + "user/auth/device/token", method = "POST",
                body = JSONObject().put("device_code", grant.deviceCode).toString()
            )
        }
        val result = parse(response)
        val token = deviceToken(result.opt("data"))
        if (!result.optBoolean("success") || token == null) {
            val error = result.optString("error")
            if (response.code == 404 || error.contains("EXPIRED") || error.contains("INVALID_DEVICE")) {
                throw ServiceError("The TorBox code expired. Start authorisation again.")
            }
            return false
        }
        connect(token)
        return true
    }

    fun connect(key: String) {
        val token = key.trim()
        if (token.isEmpty() || token.length > 4096 || token.any { it.isWhitespace() || it.isISOControl() }) {
            throw ServiceError("Enter your TorBox API key.")
        }
        api("user/me", token = token)
        credentials.write(KEY, token)
        CloudIndex.clear()
    }

    fun disconnect() {
        credentials.write(KEY,null)
        CloudIndex.clear()
    }

    fun library(): List<TorBoxItem> {
        val session = token()
        val records = api("torrents/mylist",token=session, allowEmptyLibrary = true) as? JSONArray
            ?: throw ServiceError("TorBox didn’t return your library.")
        return (0 until records.length()).mapNotNull { index ->
            val entry = records.optJSONObject(index) ?: return@mapNotNull null
            val item = item(entry) ?: return@mapNotNull null
            item.takeIf { it.files.isNotEmpty() && fileIsAvailable(entry) }
        }.also { entries ->
            if (session!=credentials.read(KEY)) throw ServiceError("TorBox account changed. Open the library again.")
            CloudIndex.store(opaque(session),entries)
        }
    }

    /** A deliberate account search. Never part of autoplay or an automatic refresh. */
    fun searchSaved(text: String, expectedOwner: String): List<TorBoxItem> {
        val session = checkedSession(expectedOwner)
        val query = savedQuery(text)
        if (query.isEmpty()) throw ServiceError("Enter a title or filename.")
        if (requests.blocked()) throw ServiceError("TorBox is paused. Try again later.")
        CloudIndex.results(expectedOwner,query)?.let { return it }
        val data = api("downloads/search?query=${OnibiHttp.encode(query)}&files=true&cached=true&limit=50",
            token=session,allowEmptyLibrary=true) as? JSONArray
            ?: throw ServiceError("TorBox didn’t return download details.")
        val rows = savedItems(data)
        checkedSession(expectedOwner)
        CloudIndex.keepResults(expectedOwner,query,rows)
        return rows
    }

    private fun checkedSession(expectedOwner: String): String {
        val session = token()
        if (Thread.currentThread().isInterrupted || opaque(session)!=expectedOwner)
            throw ServiceError("TorBox account changed or request cancelled. Reopen the library.")
        return session
    }

    fun fileUrl(torrentId: Long, fileId: Long, expectedOwner: String = opaque(token())) =
        selectedFile(CloudKind.TORRENT,torrentId,fileId,expectedOwner)

    fun selectedFile(kind: CloudKind, id: Long, fileId: Long, expectedOwner: String): String {
        if (id<0 || fileId<0) throw ServiceError("Choose a specific video file.")
        val session = checkedSession(expectedOwner)
        val data = api(
            "${kind.path}/requestdl?token=${OnibiHttp.encode(session)}&${kind.key}=$id&file_id=$fileId",
            token = session
        )
        checkedSession(expectedOwner)
        val url = when (data) {
            is String -> data
            is JSONObject -> data.optString("url").ifBlank { data.optString("download_url") }
            else -> ""
        }
        return OnibiHttp.parseUrl(url).takeIf { it.scheme == "https" }?.toString()
            ?: throw ServiceError("TorBox didn’t return a playable HTTPS link.")
    }

    fun resolve(magnet: String, title: PlaybackTitle, hint: StreamChoice, automatic: Boolean,
                strict: Boolean, expectedOwner: String?=owner, cap: Int=0, minimum: Int=0): ResolvedTorrent? {
        if (hint.pending || hint.match.blocked || (automatic && !hint.match.auto)) return null
        if (title.animeOnly || hint.animeFile) {
            val entry = AnimeSources.entry(title) ?: return null
            if (!hint.animeFile || hint.magnet!=magnet || entry.released!=true ||
                (automatic && (!hint.verified || !hint.animeIdBound || hint.fileName.isBlank() ||
                    AnimeEvidence.match(entry,hint.fileName,hint.label,true)!=Match.CHECKED))) return null
        }
        if (!magnet.matches(Regex("magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}(&[^\\r\\n]*)?"))) return null
        if (expectedOwner==null) return null
        val session = checkedSession(expectedOwner)
        val boundary = "onibi" + UUID.randomUUID().toString().replace("-", "")
        val form = "--$boundary\r\nContent-Disposition: form-data; name=\"magnet\"\r\n\r\n$magnet\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"add_only_if_cached\"\r\n\r\ntrue\r\n" +
            "--$boundary--\r\n"
        val created = api(
            "torrents/createtorrent", token = session, method = "POST", body = form,
            type = "multipart/form-data; boundary=$boundary"
        ) as? JSONObject ?: return null
        val id = created.optLong("torrent_id", -1)
        if (id < 0) return null
        if (Thread.currentThread().isInterrupted) return null
        val data = api("torrents/mylist?id=$id", token=checkedSession(expectedOwner), allowEmptyLibrary = true)
        val response = when (data) {
            is JSONArray -> (0 until data.length()).firstNotNullOfOrNull { index ->
                data.optJSONObject(index)?.takeIf { it.optLong("id",-1)==id }
            }
            is JSONObject -> data
            else -> null
        } ?: return null
        if (!fileIsAvailable(response)) return null
        val pack = item(response)?.takeIf { it.id == id } ?: return null
        val selected = selectCachedFile(pack, title, hint, automatic, strict) ?: return null
        val resolution = StreamSources.pixels(selected.name) ?: StreamSources.pixels(pack.name)
        if (cap>0 && resolution!=null && resolution>cap) return null
        if (minimum>0 && (resolution ?: hint.resolution ?: 0)<minimum) return null
        return ResolvedTorrent(fileUrl(pack.id, selected.id, expectedOwner),pack)
    }

    private fun api(
        path: String, token: String? = token(), method: String = "GET",
        body: String? = null, type: String? = null, allowEmptyLibrary: Boolean = false
    ): Any? {
        val headers = buildMap {
            if (token != null) put("Authorization", "Bearer $token")
            if (type != null) put("Content-Type", type)
        }
        val response = requests.execute {
            // A queued operation must not cross an account switch while waiting for the request lock.
            if (token!=null && path!="user/me" && token!=credentials.read(KEY))
                throw ServiceError("TorBox account changed. Reopen the library.")
            OnibiHttp.request(BASE + path, method, headers, body, followRedirects=false)
        }
        if (response.code == 401 || response.code == 403) {
            throw ServiceError("TorBox denied the request. Check your account or reconnect it.")
        }
        val result = parse(response)
        if (allowEmptyLibrary && result.optString("error").equals("ITEM_NOT_FOUND", true)) {
            return JSONArray()
        }
        if (response.code !in 200..299 || !result.optBoolean("success")) {
            throw ServiceError("TorBox couldn’t complete this request.")
        }
        return result.opt("data")
    }

    private fun token() = credentials.read(KEY) ?: throw ServiceError("Connect TorBox in Onibi Settings first.")

    private fun parse(response: OnibiHttp.Response) = runCatching { JSONObject(response.body) }
        .getOrElse { throw ServiceError("TorBox returned an unreadable response.") }

    companion object {
        private const val BASE = "https://api.torbox.app/v1/api/"
        private const val KEY = "torbox_token"
        private val VIDEO_TYPES = setOf("mp4", "mkv", "webm", "ts", "mov", "avi", "m4v")
        private val extras = Regex("(?i)(^|[. _-])(sample|trailer|featurette|extras?)($|[. _-])")

        private fun fileIsAvailable(entry: JSONObject) =
            entry.optBoolean("download_finished") && entry.optBoolean("download_present") && !entry.optBoolean("airlocked")

        private fun item(entry: JSONObject, kind: CloudKind=CloudKind.TORRENT): TorBoxItem? {
            val id = entry.optLong("id", -1)
            if (id < 0) return null
            val data = entry.optJSONArray("files") ?: JSONArray()
            val files = (0 until data.length()).mapNotNull { index ->
                val record = data.optJSONObject(index) ?: return@mapNotNull null
                if (record.optBoolean("infected") || record.optBoolean("zipped")) return@mapNotNull null
                val fileId = record.optLong("id", -1)
                val name = record.optString("short_name").takeUnless { it=="null" }.orEmpty().ifBlank {
                    record.optString("name").substringAfterLast('/')
                }
                if (fileId < 0 || name.substringAfterLast('.').lowercase() !in VIDEO_TYPES) return@mapNotNull null
                TorBoxFile(fileId, name, record.optLong("size"), record.optInt("file_index",-1).takeIf { it >= 0 })
            }
            return TorBoxItem(id, entry.optString("name").ifBlank { "TorBox item" }, files, kind)
        }

        internal fun savedQuery(raw: String) = raw.take(500).lowercase()
            .split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }.distinct().take(10)
            .joinToString(" ").take(200).trimEnd().dropLastWhile { it.isHighSurrogate() }

        internal fun savedItems(data: JSONArray, now: Long=System.currentTimeMillis()): List<TorBoxItem> =
            (0 until minOf(data.length(),50)).mapNotNull { i ->
                val row = data.optJSONObject(i) ?: return@mapNotNull null
                val kind = CloudKind.values().firstOrNull { it.wire==row.optString("download_type") }
                    ?: return@mapNotNull null
                if (!fileIsAvailable(row) || !row.optBoolean("cached",true)) return@mapNotNull null
                val expiry = row.optString("expires_at")
                val expires = runCatching { java.time.Instant.parse(expiry).toEpochMilli() }.getOrNull()
                if (expires!=null && expires<=now) return@mapNotNull null
                item(row,kind)?.takeIf { it.files.isNotEmpty() && it.files.distinctBy(TorBoxFile::id).size==it.files.size }
            }.distinctBy { it.key }

        internal fun deviceToken(data: Any?): String? = when (data) {
            is String -> data.takeIf(String::isNotBlank)
            is JSONObject -> listOf("auth_token", "token", "api_token", "api_key", "access_token")
                .firstNotNullOfOrNull { key ->
                    data.optString(key).takeIf { it.isNotBlank() && !it.equals("null", true) }
                }
            else -> null
        }

        /** The cached filename can reveal a conflict or episode range missing from the provider label. */
        internal fun selectCachedFile(
            pack: TorBoxItem, title: PlaybackTitle, hint: StreamChoice, automatic: Boolean, strict: Boolean
        ): TorBoxFile? {
            if (title.animeOnly || hint.animeFile) return AnimeSources.cached(pack,title,hint,automatic)
            val season = title.lookupSeason ?: title.season
            val episode = title.lookupEpisode ?: title.episode
            val named = hint.fileName.substringAfterLast('/').substringAfterLast('\\')
            // Compare provider indexes only when the cache explicitly supplies one.
            val selected = pack.files.singleOrNull { file ->
                (chooseFile(listOf(file), season, episode) != null ||
                        (FileEvidence.absoluteMatch(title,file.name) && chooseFile(listOf(file), null, null)!=null)) &&
                    (named.isEmpty() || file.name.substringAfterLast('/').substringAfterLast('\\').equals(named, true)) &&
                    (hint.bytes == null || file.bytes == hint.bytes) &&
                    (hint.fileIndex == null || file.sourceIndex == null || file.sourceIndex == hint.fileIndex)
            } ?: return null
            if (hint.fileIndex != null && selected.sourceIndex == null && named.isEmpty() &&
                hint.bytes == null && episode == null && pack.files.size > 1) return null
            // A previous episode's success never supplies missing evidence for this file.
            val requireEvidence = strict || Edition.ambiguous(title) || hint.verified
            val finalMatch = FileEvidence.evidence(
                title, "${pack.name} ${selected.name}", selected.name, strict = requireEvidence
            )
            if (finalMatch.blocked || (automatic && !finalMatch.auto)) return null
            return selected
        }

        internal fun chooseFile(files: List<TorBoxFile>, season: Int?, episode: Int?): TorBoxFile? {
            val videos = files.filterNot { extras.containsMatchIn(it.name) }
            if (season == null || episode == null) return videos.maxByOrNull(TorBoxFile::bytes)
            val pattern = Regex("(?i)(?:^|[^0-9])(?:s0*$season[. _-]*e0*$episode|0*${season}x0*$episode)(?:[^0-9]|$)")
            return videos.filter { pattern.containsMatchIn(it.name) }.maxByOrNull(TorBoxFile::bytes)
        }
    }
}
