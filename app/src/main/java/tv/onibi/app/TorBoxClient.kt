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
internal data class TorBoxItem(val id: Long, val name: String, val files: List<TorBoxFile>)

internal class TorBoxClient(context: Context) {
    private val credentials = OnibiSecrets(context)
    private val requests = TorBoxRequests(context.applicationContext)
    val connected: Boolean get() = credentials.read(KEY) != null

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
    }

    fun disconnect() = credentials.write(KEY, null)

    fun library(): List<TorBoxItem> {
        val records = api("torrents/mylist", allowEmptyLibrary = true) as? JSONArray
            ?: throw ServiceError("TorBox didn’t return your library.")
        return (0 until records.length()).mapNotNull { index ->
            val entry = records.optJSONObject(index) ?: return@mapNotNull null
            val item = item(entry) ?: return@mapNotNull null
            item.takeIf { it.files.isNotEmpty() && fileIsAvailable(entry) }
        }
    }

    fun fileUrl(torrentId: Long, fileId: Long): String {
        val token = token()
        val data = api(
            "torrents/requestdl?token=${OnibiHttp.encode(token)}&torrent_id=$torrentId&file_id=$fileId",
            token = token
        )
        val url = when (data) {
            is String -> data
            is JSONObject -> data.optString("url").ifBlank { data.optString("download_url") }
            else -> ""
        }
        return OnibiHttp.parseUrl(url).takeIf { it.scheme == "https" }?.toString()
            ?: throw ServiceError("TorBox didn’t return a playable HTTPS link.")
    }

    fun resolve(magnet: String, title: PlaybackTitle, requireMatch: Boolean, saved: Boolean, hint: StreamChoice? = null): String? {
        if (!magnet.matches(Regex("magnet:\\?xt=urn:btih:[A-Za-z0-9]{32,40}(&[^\\r\\n]*)?"))) return null
        val boundary = "onibi" + UUID.randomUUID().toString().replace("-", "")
        val form = "--$boundary\r\nContent-Disposition: form-data; name=\"magnet\"\r\n\r\n$magnet\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"add_only_if_cached\"\r\n\r\ntrue\r\n" +
            "--$boundary--\r\n"
        val created = api(
            "torrents/createtorrent", method = "POST", body = form,
            type = "multipart/form-data; boundary=$boundary"
        ) as? JSONObject ?: return null
        val id = created.optLong("torrent_id", -1)
        if (id < 0) return null
        if (Thread.currentThread().isInterrupted) return null
        val data = api("torrents/mylist?id=$id", allowEmptyLibrary = true)
        val response = when (data) {
            is JSONArray -> (0 until data.length()).firstNotNullOfOrNull { index ->
                data.optJSONObject(index)?.takeIf { it.optLong("id",-1)==id }
            }
            is JSONObject -> data
            else -> null
        } ?: return null
        if (!fileIsAvailable(response)) return null
        val pack = item(response)?.takeIf { it.id == id } ?: return null
        return resolveFile(pack,title,requireMatch,saved,hint)
    }

    private fun resolveFile(pack: TorBoxItem, title: PlaybackTitle, requireMatch: Boolean, saved: Boolean, hint: StreamChoice?): String? {
            // A TorBox file ID is not the provider's zero-based file index.
            val season = title.lookupSeason ?: title.season
            val episode = title.lookupEpisode ?: title.episode
            val possible = pack.files.filter { chooseFile(listOf(it),season,episode) != null }
            val named = hint?.fileName.orEmpty().substringAfterLast('/').substringAfterLast('\\')
            val filtered = possible.filter { file ->
                (named.isEmpty() || file.name.substringAfterLast('/').equals(named,ignoreCase = true)) &&
                    (hint?.bytes == null || file.bytes == hint.bytes) &&
                    (hint?.fileIndex == null || file.sourceIndex == null || file.sourceIndex == hint.fileIndex)
            }
            val selected = filtered.singleOrNull() ?: return null
            if (hint?.fileIndex != null && selected.sourceIndex == null && named.isEmpty() &&
                hint.bytes == null && episode == null && pack.files.size>1) return null
            val match = Edition.evaluate(title, "${pack.name} ${selected.name}", requireMatch, saved)
            if (match.blocked || (requireMatch && !match.auto)) return null
            return fileUrl(pack.id, selected.id)
    }

    private fun api(
        path: String, token: String? = token(), method: String = "GET",
        body: String? = null, type: String? = null, allowEmptyLibrary: Boolean = false
    ): Any? {
        val headers = buildMap {
            if (token != null) put("Authorization", "Bearer $token")
            if (type != null) put("Content-Type", type)
        }
        val response = requests.execute { OnibiHttp.request(BASE + path, method, headers, body, followRedirects=false) }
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

    private fun fileIsAvailable(entry: JSONObject) =
        entry.optBoolean("download_finished") && entry.optBoolean("download_present")

    private fun item(entry: JSONObject): TorBoxItem? {
        val id = entry.optLong("id", -1)
        if (id < 0) return null
        val data = entry.optJSONArray("files") ?: JSONArray()
        val files = (0 until data.length()).mapNotNull { index ->
            val record = data.optJSONObject(index) ?: return@mapNotNull null
            val fileId = record.optLong("id", -1)
            val name = record.optString("short_name").ifBlank {
                record.optString("name").substringAfterLast('/')
            }
            if (fileId < 0 || name.substringAfterLast('.').lowercase() !in VIDEO_TYPES) return@mapNotNull null
            TorBoxFile(fileId, name, record.optLong("size"), record.optInt("file_index",-1).takeIf { it >= 0 })
        }
        return TorBoxItem(id, entry.optString("name").ifBlank { "TorBox item" }, files)
    }

    companion object {
        private const val BASE = "https://api.torbox.app/v1/api/"
        private const val KEY = "torbox_token"
        private val VIDEO_TYPES = setOf("mp4", "mkv", "webm", "ts", "mov", "avi", "m4v")
        private val extras = Regex("(?i)(^|[. _-])(sample|trailer|featurette|extras?)($|[. _-])")

        internal fun deviceToken(data: Any?): String? = when (data) {
            is String -> data.takeIf(String::isNotBlank)
            is JSONObject -> listOf("auth_token", "token", "api_token", "api_key", "access_token")
                .firstNotNullOfOrNull { key ->
                    data.optString(key).takeIf { it.isNotBlank() && !it.equals("null", true) }
                }
            else -> null
        }

        internal fun chooseFile(files: List<TorBoxFile>, season: Int?, episode: Int?): TorBoxFile? {
            val videos = files.filterNot { extras.containsMatchIn(it.name) }
            if (season == null || episode == null) return videos.maxByOrNull(TorBoxFile::bytes)
            val pattern = Regex("(?i)(?:^|[^0-9])(?:s0*$season[. _-]*e0*$episode|0*${season}x0*$episode)(?:[^0-9]|$)")
            return videos.filter { pattern.containsMatchIn(it.name) }.maxByOrNull(TorBoxFile::bytes)
        }
    }
}
