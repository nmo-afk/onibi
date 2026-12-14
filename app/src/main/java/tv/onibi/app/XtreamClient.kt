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
    val format: String
) {
    val cleartext: Boolean get() = base.startsWith("http://")

    fun withFormats(formats: List<String>): XtreamAccount {
        val extension = if (formats.any { it.equals("m3u8", ignoreCase = true) }) "m3u8" else "ts"
        return XtreamAccount(base, username, password, extension)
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

    fun asPreference(): String = JSONObject()
        .put("base", base)
        .put("username", username)
        .put("password", password)
        .put("format", format)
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
                .withFormats(listOf(data.optString("format")))
        }

        private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
    }
}

internal data class XtreamGroup(val id: String?, val name: String)
internal data class XtreamChannel(val id: String, val name: String, val number: String?)
internal data class XtreamProgramme(val title: String, val start: Long, val end: Long) {
    val categories by lazy { Sports.categories(title) }
}
internal class XtreamError(message: String) : Exception(message)

internal class XtreamClient {
    fun connect(account: XtreamAccount): XtreamAccount {
        val user = requestObject(account.apiUrl()).optJSONObject("user_info")
            ?: throw XtreamError("The provider did not return Xtream account information.")
        val auth = user.optString("auth")
        val status = user.optString("status")
        if (auth !in listOf("1", "true") || (status.isNotEmpty() && !status.equals("active", true))) {
            throw XtreamError("The provider did not accept this account. Check the login and subscription.")
        }
        val formats = user.optJSONArray("allowed_output_formats") ?: JSONArray()
        return account.withFormats((0 until formats.length()).map { formats.optString(it) })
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

    fun channels(account: XtreamAccount, group: XtreamGroup): List<XtreamChannel> {
        val filter = group.id?.let { arrayOf("category_id" to it) } ?: emptyArray()
        val streams = requestList(account.apiUrl("get_live_streams", *filter))
        return buildList {
            for (index in 0 until streams.length()) {
                val item = streams.optJSONObject(index) ?: continue
                val id = item.nonEmpty("stream_id")?.takeIf { it.all(Char::isDigit) } ?: continue
                val name = item.nonEmpty("name") ?: continue
                if (group.id != null && item.nonEmpty("category_id")?.let { it != group.id } == true) continue
                add(XtreamChannel(id, name, item.nonEmpty("num")))
            }
        }.distinctBy(XtreamChannel::id)
    }

    fun guide(account: XtreamAccount, channel: XtreamChannel): List<XtreamProgramme> {
        val listings = requestObject(
            account.apiUrl("get_short_epg", "stream_id" to channel.id, "limit" to "12")
        ).optJSONArray("epg_listings") ?: return emptyList()
        return buildList {
            for (index in 0 until listings.length()) {
                val item = listings.optJSONObject(index) ?: continue
                val title = item.nonEmpty("title") ?: continue
                val start = item.optLong("start_timestamp", -1)
                val end = item.optLong("stop_timestamp", -1)
                if (start > 0 && end > start) add(XtreamProgramme(decodeEpgTitle(title), start, end))
            }
        }.sortedBy(XtreamProgramme::start)
    }

    private fun request(url: String): String {
        val response = try {
            OnibiHttp.request(url)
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
