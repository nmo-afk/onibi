package tv.onibi.app

import android.content.Context
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

internal data class TmdbTitle(
    val id: Int,
    val title: String,
    val overview: String,
    val year: String,
    val rating: Double?,
    val imdbId: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val genres: List<String> = emptyList()
)

internal class TmdbClient(
    private val readToken: () -> String?,
    private val writeToken: (String?) -> Unit,
    private val request: (url: String, headers: Map<String, String>) -> OnibiHttp.Response = { url, headers ->
        OnibiHttp.request(url, headers = headers, followRedirects = headers.containsKey("Authorization"))
    },
    backendUrl: String = ""
) {
    constructor(context: Context) : this(OnibiSecrets(context))

    private constructor(secrets: OnibiSecrets) : this(
        { secrets.read(TOKEN_KEY) },
        { token -> secrets.write(TOKEN_KEY, token) },
        backendUrl = BuildConfig.TMDB_BACKEND_URL
    )

    private val backend = backendEndpoint(backendUrl)
    private val backendKey = backend?.let { "backend:${keyFor(it)}" }

    private val savedToken: Boolean get() = currentToken() != null
    val usingBackend: Boolean get() = backend != null && !savedToken
    val connected: Boolean get() = backend != null || savedToken

    fun connectionKey(): String? = currentToken()?.let(::keyFor) ?: backendKey

    fun connect(token: String) {
        val candidate = token.trim()
        if (candidate.isEmpty() || candidate.length > 4096 || candidate.any { it !in '!'..'~' }) {
            throw ServiceError("Enter a valid TMDB API Read Access Token.")
        }
        val images = fetchImageConfiguration(candidate)
        val oldKey = connectionKey()
        val newKey = keyFor(candidate)
        if (Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
        writeToken(candidate)
        synchronized(cacheLock) {
            if (oldKey != null && oldKey != newKey) titles.keys.removeAll { it.connection == oldKey }
        }
        synchronized(imageLock) { imageConfiguration = newKey to images }
    }

    fun verify() {
        val token = currentToken()
        if (token == null) {
            if (backend == null) throw ServiceError("Connect TMDB first.")
            val movie = get(null, "/movie/550")
            if (movie == null || movie.optInt("id") != 550 || text(movie, "title") == null) {
                throw ServiceError("The TMDB metadata backend returned unexpected movie data.")
            }
            return
        }
        val images = fetchImageConfiguration(token)
        synchronized(imageLock) {
            if (currentToken() == token) imageConfiguration = keyFor(token) to images
        }
    }

    fun disconnect() {
        val key = currentToken()?.let(::keyFor) ?: return
        writeToken(null)
        synchronized(cacheLock) { titles.keys.removeAll { it.connection == key } }
        synchronized(imageLock) {
            if (imageConfiguration?.first == key) imageConfiguration = null
        }
    }

    fun title(tmdbId: Int?, imdbId: String?, isTv: Boolean): TmdbTitle? {
        val id = tmdbId?.takeIf { it > 0 }
        val imdb = imdbId?.takeIf(IMDB_ID::matches)
        if (id == null && imdb == null) return null
        val token = currentToken()
        val connection = token?.let(::keyFor) ?: backendKey ?: return null
        val lookup = Lookup(connection, id, imdb, isTv)
        synchronized(cacheLock) {
            val cached = titles[lookup]
            if (cached != null) {
                if (System.nanoTime() - cached.fetchedAt < CACHE_DURATION) return cached.value
                titles.remove(lookup)
            }
        }
        val type = if (isTv) "tv" else "movie"
        val direct = id?.let { details(token, type, it) }
        val directImdb = direct?.let(::imdbIdFor)
        val item = if (direct != null && (imdb == null || directImdb == null || directImdb == imdb)) {
            direct
        } else {
            if (token == null) return null
            val matchedId = imdb?.let { find(token, type, it) } ?: return null
            if (matchedId == id) return null
            details(token, type, matchedId) ?: return null
        }
        val result = parseTitle(item, images(token, connection), isTv) ?: return null
        if (imdb != null && result.imdbId != null && result.imdbId != imdb) return null
        if (currentToken() != token) return null
        synchronized(cacheLock) {
            val cached = CachedTitle(result, System.nanoTime())
            titles[lookup] = cached
            titles[Lookup(connection, result.id, result.imdbId ?: imdb, isTv)] = cached
            pruneTitles()
        }
        return result
    }

    fun search(query: String, isTv: Boolean): List<TmdbTitle> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        if (text.length > 200) throw ServiceError("Enter a shorter TMDB search.")
        val token = currentToken()
        val connection = token?.let(::keyFor) ?: backendKey ?: return emptyList()
        val type = if (isTv) "tv" else "movie"
        val queryParameter = "query=${OnibiHttp.encode(text)}"
        val response = if (token == null) {
            get(null, "/search/multi", queryParameter)
        } else {
            get(token, "/search/$type", "$queryParameter&include_adult=false")
        }
        val results = response?.optJSONArray("results") ?: return emptyList()
        if (results.length() == 0) return emptyList()
        val candidates = if (token == null) {
            objects(results).filter { it.optString("media_type") == type && !it.optBoolean("adult") }.take(20)
        } else {
            objects(results, 20)
        }
        val images = images(token, connection)
        return candidates.mapNotNull { parseTitle(it, images, isTv) }
            .takeIf { currentToken() == token }.orEmpty()
    }

    private fun details(token: String?, type: String, id: Int): JSONObject? =
        get(token, "/$type/$id", "append_to_response=external_ids", allowMissing = true)
            ?.takeIf { it.optInt("id") == id }

    private fun find(token: String, type: String, imdb: String): Int? {
        val results = get(token, "/find/$imdb", "external_source=imdb_id", allowMissing = true)
            ?.optJSONArray("${type}_results") ?: return null
        return objects(results).mapNotNull { it.optInt("id").takeIf { id -> id > 0 } }
            .distinct().singleOrNull()
    }

    private fun get(token: String?, path: String, query: String = "", allowMissing: Boolean = false): JSONObject? {
        val response = if (token == null) {
            val endpoint = backend ?: return null
            val parameters = query.takeIf { it.isNotEmpty() }?.let { "&$it" }.orEmpty()
            request("$endpoint?path=${OnibiHttp.encode(path)}$parameters", emptyMap())
        } else {
            val parameters = query.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            request("$API_BASE$path$parameters", mapOf("Authorization" to "Bearer $token"))
        }
        when (response.code) {
            in 200..299 -> Unit
            404 -> if (allowMissing) return null else throw ServiceError("TMDB could not find this resource.")
            429 -> throw ServiceError("TMDB is limiting requests. Try again shortly.")
            else -> when {
                token == null -> throw ServiceError("The TMDB metadata backend is unavailable (HTTP ${response.code}).")
                response.code in listOf(401, 403) ->
                    throw ServiceError("TMDB rejected the read token. Check it or connect again.")
                else -> throw ServiceError("TMDB could not complete the request.")
            }
        }
        return runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ServiceError("TMDB returned unexpected data.")
    }

    private fun fetchImageConfiguration(token: String): Images {
        val data = get(token, "/configuration")?.optJSONObject("images")
            ?: throw ServiceError("TMDB did not return its image configuration.")
        if (text(data, "secure_base_url") != IMAGE_BASE) {
            throw ServiceError("TMDB did not return its secure image host.")
        }
        return Images(
            chooseSize(data.optJSONArray("poster_sizes"), listOf("w342", "w500", "w185")),
            chooseSize(data.optJSONArray("backdrop_sizes"), listOf("w780", "w1280", "w300"))
        )
    }

    private fun images(token: String?, connection: String): Images {
        if (token == null) return BACKEND_IMAGES
        return synchronized(imageLock) {
            imageConfiguration?.takeIf { it.first == connection }?.second ?: fetchImageConfiguration(token).also {
                imageConfiguration = connection to it
            }
        }
    }

    private fun currentToken(): String? = readToken()?.takeIf { it.isNotBlank() }

    private data class Images(val posterSize: String?, val backdropSize: String?)
    private data class Lookup(val connection: String, val tmdbId: Int?, val imdbId: String?, val isTv: Boolean)
    private data class CachedTitle(val value: TmdbTitle, val fetchedAt: Long)

    private companion object {
        const val TOKEN_KEY = "tmdb_read_token"
        const val API_BASE = "https://api.themoviedb.org/3"
        const val IMAGE_BASE = "https://image.tmdb.org/t/p/"
        val BACKEND_IMAGES = Images("w342", "w780")
        const val CACHE_LIMIT = 64
        val CACHE_DURATION: Long = TimeUnit.MINUTES.toNanos(15)
        val IMDB_ID = Regex("tt[0-9]{6,12}")
        val IMAGE_FILE = Regex("/[A-Za-z0-9_-]{1,150}\\.(jpg|jpeg|png|webp)", RegexOption.IGNORE_CASE)
        val YEAR = Regex("[0-9]{4}")
        val cacheLock = Any()
        val imageLock = Any()
        val titles = LinkedHashMap<Lookup, CachedTitle>(32, 0.75f, true)
        var imageConfiguration: Pair<String, Images>? = null

        fun backendEndpoint(value: String): String? {
            val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.port !in listOf(-1, 443) ||
                uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                uri.rawPath !in listOf("", "/", "/api/tmdb")
            ) return null
            return "https://$host/api/tmdb"
        }

        fun keyFor(token: String): String = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        fun pruneTitles() {
            val iterator = titles.entries.iterator()
            while (titles.size > CACHE_LIMIT && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }

        fun parseTitle(item: JSONObject, images: Images, isTv: Boolean): TmdbTitle? {
            val id = item.optInt("id").takeIf { it > 0 } ?: return null
            val title = if (isTv) text(item, "name") ?: text(item, "original_name")
                else text(item, "title") ?: text(item, "original_title")
            val date = text(item, if (isTv) "first_air_date" else "release_date")
            return TmdbTitle(
                id,
                title ?: return null,
                text(item, "overview").orEmpty(),
                date?.take(4)?.takeIf(YEAR::matches).orEmpty(),
                item.optDouble("vote_average").takeIf { it in 0.0..10.0 && item.optInt("vote_count", -1) != 0 },
                imdbIdFor(item),
                imageUrl(images.posterSize, text(item, "poster_path")),
                imageUrl(images.backdropSize, text(item, "backdrop_path")),
                item.optJSONArray("genres")?.let { objects(it).mapNotNull { genre -> text(genre, "name") }.distinct() }
                    .orEmpty()
            )
        }

        fun imdbIdFor(item: JSONObject): String? {
            val external = item.optJSONObject("external_ids")?.let { text(it, "imdb_id") }
            return (external ?: text(item, "imdb_id"))?.takeIf(IMDB_ID::matches)
        }

        fun text(item: JSONObject, key: String): String? =
            (item.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

        fun imageUrl(size: String?, path: String?): String? =
            if (size != null && path != null && IMAGE_FILE.matches(path)) "$IMAGE_BASE$size$path" else null

        fun chooseSize(sizes: JSONArray?, preferred: List<String>): String? =
            preferred.firstOrNull { size -> sizes != null && (0 until sizes.length()).any { sizes.opt(it) == size } }

        fun objects(items: JSONArray, limit: Int = items.length()): List<JSONObject> =
            (0 until minOf(limit, items.length())).mapNotNull(items::optJSONObject)
    }
}
