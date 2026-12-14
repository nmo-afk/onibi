package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class TraktEntry(
    val title: PlaybackTitle,
    val isShow: Boolean,
    val summary: String,
    val tmdbId: Int? = null
)

internal class TraktClient(context: Context) {
    private val secrets = OnibiSecrets(context)
    private val userAgent = "Onibi/${BuildConfig.VERSION_NAME}"
    private data class Config(val id: String, val redirect: String)
    private class Session(val access: String, val refresh: String, val connection: String)

    val connected: Boolean get() = session() != null && config() != null

    fun connectionKey(): String? = session()?.connection

    fun start(id: String, redirect: String): DeviceGrant {
        val clientId = id.trim()
        val callback = redirect.trim()
        if (!clientId.matches(Regex("[A-Za-z0-9_-]{16,128}")) ||
            callback.isBlank() || callback.length > 400
        ) throw ServiceError("Enter your registered Trakt client ID and redirect URI.")
        val request = JSONObject().put("client_id", clientId)
        val response = oauth("device/code", request)
        checkTraktResponse(response, TraktOperation.REQUEST_CODE)
        val result = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ServiceError("Trakt returned an invalid authorisation response.")
        val code = result.opt("user_code") as? String
        val device = result.opt("device_code") as? String
        val uri = runCatching { OnibiHttp.parseUrl(result.optString("verification_url")) }.getOrNull()
        if (code.isNullOrBlank() || device.isNullOrBlank() || uri == null || uri.scheme != "https" ||
            uri.port !in listOf(-1, 443) ||
            uri.host.lowercase() !in listOf("trakt.tv", "www.trakt.tv", "auth.trakt.tv", "app.trakt.tv")
        ) throw ServiceError("Trakt returned an invalid authorisation response.")
        synchronized(refreshLock) {
            secrets.write(SESSION, null)
            secrets.write(CONFIG, JSONObject().put("id", clientId).put("redirect", callback).toString())
        }
        return DeviceGrant(
            code, uri.toString(), device, result.optInt("interval", 5).coerceAtLeast(1),
            expiresInSeconds = result.optInt("expires_in").takeIf { it > 0 }
        )
    }

    fun complete(grant: DeviceGrant): Boolean {
        val client = config() ?: throw ServiceError("Start a new Trakt authorisation.")
        val response = oauth("device/token", JSONObject().put("code", grant.deviceCode).put("client_id", client.id))
        if (!checkTraktResponse(response, TraktOperation.POLL_CODE)) return false
        synchronized(refreshLock) {
            if (config() != client) throw ServiceError("Start a new Trakt authorisation.")
            save(response.body)
        }
        return true
    }

    fun disconnect() = synchronized(refreshLock) {
        secrets.write(SESSION, null)
    }

    fun movies(list: String): List<TraktEntry> = titles(list, false)
    fun shows(list: String): List<TraktEntry> = titles(list, true)

    private fun titles(list: String, show: Boolean): List<TraktEntry> {
        val kind = if (show) "shows" else "movies"
        val path = when (list) {
            "trending" -> "$kind/trending?limit=20&extended=full"
            "box_office" -> "movies/boxoffice?extended=full"
            "watchlist" -> "sync/watchlist/$kind?limit=30&extended=full"
            "recommended" -> "recommendations/$kind?limit=24&extended=full"
            "progress" -> "sync/playback/${if (show) "episodes" else "movies"}?limit=30&extended=full"
            else -> throw ServiceError("Unknown Trakt list.")
        }
        val records = JSONArray(get(path))
        return (0 until minOf(records.length(), 35)).mapNotNull { index ->
            val entry = records.optJSONObject(index) ?: return@mapNotNull null
            val media = entry.optJSONObject(if (show) "show" else "movie") ?: entry
            val series = if (show) entry.optJSONObject("episode") else null
            val ids = media.optJSONObject("ids")
            val imdb = ids?.optString("imdb").orEmpty()
            if (!imdb.matches(Regex("tt[0-9]{6,12}"))) return@mapNotNull null
            val showTitle = media.optString("title").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val episode = series?.optInt("number", -1)?.takeIf { it > 0 }
            val season = series?.optInt("season", -1)?.takeIf { it >= 0 }
            val playableEpisode = season != null && episode != null
            val summary = (series ?: media).optString("overview")
            val year = media.optInt("year", -1).takeIf { it > 0 }?.toString().orEmpty()
            val progress = entry.optDouble("progress").takeIf { it.isFinite() && it > 0.0 && it < 100.0 }
            val title = if (playableEpisode) {
                PlaybackTitle(series?.optString("title").orEmpty().ifBlank { "Episode $episode" },
                    "$showTitle  ·  S$season E$episode", imdb, season, episode, progress, year.toIntOrNull())
            } else PlaybackTitle(showTitle, year, imdb, progressPercent = progress, releaseYear = year.toIntOrNull())
            val tmdb = ids?.optInt("tmdb", 0)?.takeIf { it > 0 }
            TraktEntry(title, show && !playableEpisode, summary, tmdb)
        }.distinctBy { it.title.providerId }
    }

    fun seasons(show: PlaybackTitle): List<Int> {
        val items = JSONArray(get("shows/${show.imdbId}/seasons"))
        return (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optInt("number", -1) }
            .filter { it >= 0 }.distinct().sorted()
    }

    fun episodes(show: PlaybackTitle, season: Int): List<PlaybackTitle> {
        val items = JSONArray(get("shows/${show.imdbId}/seasons/$season"))
        return (0 until items.length()).mapNotNull { index ->
            val info = items.optJSONObject(index) ?: return@mapNotNull null
            val episode = info.optInt("number", -1)
            if (episode <= 0) return@mapNotNull null
            PlaybackTitle(info.optString("title").ifBlank { "Episode $episode" },
                "${show.title}  ·  S$season E$episode", show.imdbId, season, episode, releaseYear = show.releaseYear)
        }
    }

    fun scrobble(action: String, title: PlaybackTitle, percent: Double) {
        if (!connected || action !in setOf("start", "stop") || !percent.isFinite()) return
        val ids = JSONObject().put("ids", JSONObject().put("imdb", title.imdbId))
        val payload = JSONObject().put("progress", percent.coerceIn(0.0, 100.0))
        if (title.series) {
            payload.put("show", ids).put("episode", JSONObject().put("season", title.season).put("number", title.episode))
        } else payload.put("movie", ids)
        get("scrobble/$action", payload.toString())
    }

    private fun get(path: String, body: String? = null): String {
        val client = config() ?: throw ServiceError("Configure a Trakt app in Settings.")
        val session = session() ?: throw ServiceError("Authorise Trakt in Settings first.")
        fun request(token: String) = OnibiHttp.request(
            "https://api.trakt.tv/$path", if (body == null) "GET" else "POST",
            mapOf("Authorization" to "Bearer $token", "trakt-api-key" to client.id,
                "trakt-api-version" to "2", "User-Agent" to userAgent),
            body
        )
        var result = request(session.access)
        if (result.code == 401 && !result.cloudflareChallenge && !result.isWebPage()) {
            result = request(refresh(client, session).access)
        }
        checkTraktResponse(result, TraktOperation.DATA)
        return result.body
    }

    private fun refresh(config: Config, prior: Session): Session = synchronized(refreshLock) {
        val current = session() ?: throw ServiceError("Reconnect your Trakt account.")
        if (current.connection != prior.connection) throw ServiceError("Your Trakt connection changed. Retry the request.")
        if (current.access != prior.access) return@synchronized current
        val payload = JSONObject().put("client_id", config.id).put("refresh_token", current.refresh)
            .put("redirect_uri", config.redirect).put("grant_type", "refresh_token")
        val result = oauth("token", payload)
        checkTraktResponse(result, TraktOperation.REFRESH)
        save(result.body, current.connection)
    }

    private fun save(body: String, connection: String = UUID.randomUUID().toString()): Session {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val access = (json?.opt("access_token") as? String)?.takeIf { it.isNotBlank() }
        val refresh = (json?.opt("refresh_token") as? String)?.takeIf { it.isNotBlank() }
        if (access == null || refresh == null) throw ServiceError("Trakt didn’t return account tokens.")
        secrets.write(SESSION, JSONObject().put("access", access).put("refresh", refresh)
            .put("connection", connection).toString())
        return Session(access, refresh, connection)
    }

    private fun config(): Config? = read(CONFIG)?.let { Config(it.getString("id"), it.getString("redirect")) }

    private fun session(): Session? = read(SESSION)?.let {
        Session(it.getString("access"), it.getString("refresh"), it.getString("connection"))
    }

    private fun read(key: String): JSONObject? =
        secrets.read(key)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun oauth(path: String, body: JSONObject) =
        OnibiHttp.request(
            "https://auth.trakt.tv/oauth/$path", "POST", mapOf("User-Agent" to userAgent), body.toString()
        )

    companion object {
        private const val CONFIG = "trakt_client"
        private const val SESSION = "trakt_session"
        private val refreshLock = Any()
    }
}

internal enum class TraktOperation { REQUEST_CODE, POLL_CODE, REFRESH, DATA }

/** A false response indicates an unapproved device code. Every other failure is explicit. */
internal fun checkTraktResponse(response: OnibiHttp.Response, operation: TraktOperation): Boolean {
    val code = response.code
    val webPage = response.isWebPage()
    val startOfBody = response.body.take(2_048)
    val intermediaryBlocked = webPage && code in listOf(403, 502, 503) &&
        listOf("cloudflare ray id", "attention required! | cloudflare",
            "cf-chl-", "/cdn-cgi/challenge-platform").any {
            startOfBody.contains(it, ignoreCase = true)
        }
    if (response.cloudflareChallenge || intermediaryBlocked) {
        throw ServiceError("Cloudflare blocked this Trakt connection (HTTP $code). Try again later.")
    }
    if (code == 429) {
        val wait = response.retryAfterSeconds?.takeIf { it in 1..3_600 }
        val retry = if (wait == null) "Try again shortly." else "Try again in $wait seconds."
        throw ServiceError("Trakt is limiting requests (HTTP 429). $retry")
    }
    if (code == 403) {
        val message = if (webPage) "Trakt’s network denied this connection (HTTP 403). Try again later."
            else "Trakt denied this app’s API access (HTTP 403). Check the client ID and app approval."
        throw ServiceError(message)
    }
    if (code in 500..599) throw ServiceError("Trakt is temporarily unavailable (HTTP $code). Try again later.")
    if (webPage) throw ServiceError("Trakt returned an unexpected web page (HTTP $code). Try again later.")
    if (code in 200..299) return true

    val message = when (operation) {
        TraktOperation.REQUEST_CODE -> if (code in listOf(400, 401, 422)) {
            "Trakt didn’t accept this app registration (HTTP $code). Check the Trakt client ID."
        } else {
            "Trakt could not issue a device code (HTTP $code)."
        }
        TraktOperation.POLL_CODE -> when (code) {
            400 -> return false
            404 -> "This Trakt device code is invalid. Get a new code."
            409 -> "This Trakt device code was already used. Get a new code."
            410 -> "This Trakt device code expired. Get a new code."
            418 -> "Trakt authorisation was declined. Get a new code."
            else -> "Trakt could not check the device code (HTTP $code)."
        }
        TraktOperation.REFRESH -> if (code in listOf(400, 401)) {
            "Trakt could not refresh your sign-in (HTTP $code). Reconnect your account."
        } else {
            "Trakt could not refresh your sign-in (HTTP $code). Try again later."
        }
        TraktOperation.DATA -> if (code == 401) {
            "Trakt could not verify your sign-in (HTTP 401). Reconnect your account."
        } else {
            "Trakt couldn’t complete the request (HTTP $code)."
        }
    }
    throw ServiceError(message)
}

private fun OnibiHttp.Response.isWebPage(): Boolean =
    contentType?.substringBefore(';')?.trim().equals("text/html", ignoreCase = true) ||
        body.trimStart().startsWith("<")
