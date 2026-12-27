package tv.onibi.app

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Base64

internal class XtreamAccount private constructor(
    val base: String,
    val username: String,
    val password: String,
    val format: String,
    val zone: String = "UTC"
) {
    val cleartext: Boolean get() = base.startsWith("http://")

    fun withFormats(formats: List<String>, timezone: String = zone): XtreamAccount {
        val extension = if (formats.any { it.equals("m3u8", ignoreCase = true) }) "m3u8" else "ts"
        return XtreamAccount(base, username, password, extension, runCatching { java.time.ZoneId.of(timezone).id }.getOrDefault("UTC"))
    }

    fun apiUrl(action: String? = null, vararg extra: Pair<String, String>): String {
        val fields = listOf("username" to username, "password" to password) +
            listOfNotNull(action?.let { "action" to it }) + extra
        return "$base/player_api.php?" + fields.joinToString("&") { (key, value) ->
            "$key=${encode(value)}"
        }
    }

    fun playbackUrl(streamId: String): String {
        require(streamId.all(Char::isDigit) && streamId.isNotEmpty())
        val user = encode(username).replace("+", "%20")
        val pass = encode(password).replace("+", "%20")
        return "$base/live/$user/$pass/$streamId.$format"
    }

    val scope by lazy { opaque("$base|$username") }

    fun replayUrl(item: XtreamChannel, p: XtreamProgramme, now: Long): String {
        require(item.canReplay(p, now) && item.id.matches(Regex("[0-9]+")))
        val stamp = java.time.Instant.ofEpochSecond(p.start).atZone(java.time.ZoneId.of(zone))
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm", java.util.Locale.ROOT))
        val minutes = (p.end - p.start + 59) / 60
        return "$base/timeshift/${path(username)}/${path(password)}/$minutes/$stamp/${item.id}.ts"
    }

    fun xmlUrl() = apiUrl().replace("/player_api.php?", "/xmltv.php?")
    private fun path(value: String) = encode(value).replace("+", "%20")

    fun asPreference(): String = JSONObject()
        .put("base", base)
        .put("username", username)
        .put("password", password)
        .put("format", format).put("zone", zone)
        .toString()

    override fun toString(): String = "XtreamAccount"

    companion object {
        fun create(server: String, username: String, password: String): XtreamAccount {
            val parsed = runCatching { URI(server.trim()) }.getOrNull()
            val scheme = parsed?.scheme?.lowercase()
            val port = parsed?.port ?: -1
            if (parsed == null || scheme !in setOf("http", "https") || parsed.host.isNullOrBlank() ||
                parsed.rawUserInfo != null || parsed.rawQuery != null || parsed.rawFragment != null ||
                (port != -1 && port !in 1..65535) || username.isBlank() || password.isBlank()
            ) {
                throw XtreamError("Enter a full HTTP or HTTPS server URL and your Xtream login.")
            }
            val basePath = parsed.rawPath.orEmpty().trimEnd('/').removeSuffix("/player_api.php").trimEnd('/')
            return XtreamAccount("$scheme://${parsed.rawAuthority}$basePath", username.trim(), password, "ts")
        }

        fun fromPreference(saved: String): XtreamAccount {
            val data = JSONObject(saved)
            return create(data.getString("base"), data.getString("username"), data.getString("password"))
                .withFormats(listOf(data.optString("format")), data.optString("zone", "UTC"))
        }

        private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
    }
}

internal data class XtreamGroup(val id: String?, val name: String)
internal data class XtreamChannel(
    val id: String, val name: String, val number: String?,
    val guideId: String = "", val archiveDays: Int = 0, val groupId: String = "", val logo: String? = null, val guideLogo: String? = null,
    val groupName: String = ""
) {
    fun canReplay(show: XtreamProgramme, now: Long) =
        archiveDays > 0 && show.start >= now - archiveDays * 86400L &&
            show.end <= now && show.end - show.start in 1L..86400L
}
internal data class XtreamProgramme(val title: String, val start: Long, val end: Long) {
    fun shift(seconds: Long) = if (seconds==0L) this else copy(start=start+seconds,end=end+seconds)
}
internal class XtreamError(message: String,val rateLimited: Boolean=false) : Exception(message)

internal class XtreamClient {
    fun connect(account: XtreamAccount): XtreamAccount {
        val info = requestObject(account.apiUrl())
        val user = info.optJSONObject("user_info")
            ?: throw XtreamError("The provider did not return Xtream account information.")
        val auth = user.optString("auth")
        val status = user.optString("status")
        if (auth !in listOf("1", "true") || (status.isNotEmpty() && !status.equals("active", true))) {
            throw XtreamError("The provider did not accept this account. Check the login and subscription.")
        }
        val formats = user.optJSONArray("allowed_output_formats") ?: JSONArray()
        return account.withFormats((0 until formats.length()).map { formats.optString(it) },
            info.optJSONObject("server_info")?.optString("timezone") ?: "UTC")
    }

    fun groups(account: XtreamAccount): List<XtreamGroup> {
        val categories = requestList(account.apiUrl("get_live_categories"))
        return buildList {
            add(XtreamGroup(null, "All channels"))
            for (index in 0 until categories.length()) {
                val item = categories.optJSONObject(index) ?: continue
                val id = item.nonEmpty("category_id") ?: continue
                val name = item.nonEmpty("category_name") ?: continue
                add(XtreamGroup(id, name))
            }
        }.distinctBy(XtreamGroup::id)
    }

    fun channels(account: XtreamAccount, group: XtreamGroup, labels: Map<String,String>, selection: LiveSelection, consume: (XtreamChannel)->Unit) {
        val filter = group.id?.let { arrayOf("category_id" to it) } ?: emptyArray()
        ProviderData.read(account.apiUrl("get_live_streams", *filter),xml=false,live=true) {
            readChannels(it,account,group,labels,selection,consume)
        }
    }

    fun readChannels(input: java.io.InputStream, account: XtreamAccount, group: XtreamGroup,
                     labels: Map<String,String>,selection: LiveSelection,consume: (XtreamChannel)->Unit) {
        val validId=Regex("[0-9]{1,20}")
        ProviderData.rows(input) { item ->
            if (item["stream_type"]?.lowercase() in setOf("movie","series","vod","episode")) return@rows
            val id = item["stream_id"]?.takeIf { it.matches(validId) } ?: return@rows
            val name = item["name"]?.take(180)?.takeIf { it.isNotBlank() } ?: return@rows
            if (group.id != null && item["category_id"]?.let { it != group.id } == true) return@rows
            val days = if (item["tv_archive"] in setOf("1","true"))
                item["tv_archive_duration"]?.toIntOrNull()?.coerceIn(0, 31) ?: 0 else 0
            val guide = listOf("epg_channel_id","tvg_id","tvg-id","epg_id").firstNotNullOfOrNull { field ->
                item[field]?.trim()?.take(200)?.takeUnless { it.lowercase() in setOf("","0","null","none","n/a","-") }
            }.orEmpty()
            val category=group.id ?: item["category_id"].orEmpty()
            val label=labels[category] ?: item["category_name"] ?: group.name
            if (!selection.accepts(label,name,item["country_code"] ?: item["country"].orEmpty(),
                    item["language"] ?: item["tvg_language"].orEmpty(),guide,category)) return@rows
            consume(XtreamChannel(id, name, item["num"], guide, days, category,
                listOf("stream_icon","tvg_logo","tvg-logo","channel_icon","logo","icon","logo_url","icon_url").firstNotNullOfOrNull {
                    StationLogos.candidate(account.base,item[it],account.username,account.password)
                }))
        }
    }

    fun guide(account: XtreamAccount, channel: XtreamChannel): List<XtreamProgramme> {
        val response = requestObject(
            account.apiUrl("get_short_epg", "stream_id" to channel.id, "limit" to "12")
        )
        return parseGuide(response,account.zone)
    }

    internal fun parseGuide(response: JSONObject,zone: String): List<XtreamProgramme> {
        val listings=response.optJSONArray("epg_listings") ?: response.optJSONArray("listings") ?: return emptyList()
        val timezone=java.time.ZoneId.of(zone)
        fun time(item: JSONObject,vararg names: String): Long {
            for (field in names) {
                val value=item.nonEmpty(field) ?: continue
                val number=value.toLongOrNull()
                if (number!=null && number in 1..9999999999L) return number
                if (number!=null && number in 100000000000L..9999999999999L) return number/1000L
                val seconds=GuideStore.xmlTime(value,timezone)
                if (seconds>0) return seconds
            }
            return -1
        }
        return buildList {
            for (index in 0 until listings.length()) {
                val item = listings.optJSONObject(index) ?: continue
                val title = item.nonEmpty("title") ?: continue
                val start = time(item,"start_timestamp","start")
                val end = time(item,"stop_timestamp","end_timestamp","end","stop")
                if (start > 0 && end > start) add(XtreamProgramme(decodeEpgTitle(title), start, end))
            }
        }.sortedBy(XtreamProgramme::start)
    }

    private fun request(url: String): String {
        val response = try {
            ProviderData.request(url)
        } catch (_: IOException) {
            throw XtreamError("Couldn’t reach the Xtream server. Check the address and your network.")
        }
        if (response.code == 401 || response.code == 403) {
            throw XtreamError("The provider denied this request. Check your login and subscription.")
        }
        if (response.code !in 200..299) {
            throw XtreamError("The Xtream server returned an error. Try again in a moment.")
        }
        return response.body
    }

    private fun requestObject(url: String): JSONObject = parse { JSONObject(request(url)) }

    private fun requestList(url: String): JSONArray = parse { JSONArray(request(url)) }

    private inline fun <T> parse(read: () -> T): T = try {
        read()
    } catch (_: JSONException) {
        throw XtreamError("The provider returned data Onibi couldn’t read.")
    }

    private fun JSONObject.nonEmpty(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeIf(String::isNotEmpty)

    companion object {
        internal fun decodeEpgTitle(title: String): String {
            if (title.any { !it.isLetterOrDigit() && it !in "+/=" }) return title
            return try {
                val bytes = Base64.getDecoder().decode(title)
                val decoded = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
                decoded.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: title
            } catch (_: IllegalArgumentException) {
                title
            } catch (_: CharacterCodingException) {
                title
            }
        }
    }
}
