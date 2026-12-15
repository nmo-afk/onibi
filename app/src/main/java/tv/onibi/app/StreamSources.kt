package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class PlaybackTitle(
    val title: String,
    val subtitle: String,
    val imdbId: String,
    val season: Int? = null,
    val episode: Int? = null,
    val progressPercent: Double? = null,
    val releaseYear: Int? = null,
    val tmdbId: Int? = null,
    val released: Boolean? = null,
    val updatedAt: Long? = null,
    val lookupSeason: Int? = null,
    val lookupEpisode: Int? = null,
    val anime: Int? = null,
    val mapping: String? = null
) {
    val series: Boolean get() = season != null && episode != null
    val lookupId: String get() = if (series) "$imdbId:${lookupSeason ?: season}:${lookupEpisode ?: episode}" else imdbId
    val providerType: String get() = if (series) "series" else "movie"
    val providerId: String get() = if (series) "$imdbId:$season:$episode" else imdbId
}

internal class SourceProvider(
    val id: String,
    val name: String,
    val manifest: String,
    val enabled: Boolean
)

internal data class StreamChoice(
    val provider: String,
    val label: String,
    val resolution: Int?,
    val url: String?,
    val magnet: String?,
    val providerId: String = provider,
    val hls: Boolean = false,
    val libraryFile: Pair<Long, Long>? = null,
    val fileName: String = "",
    val match: Match = Match.PROVIDER,
    val fileIndex: Int? = null,
    val bytes: Long? = null,
    val pending: Boolean = false,
    val language: String? = null,
    val video: ProviderVideo? = null
)

internal class SourceProviders(context: Context) {
    private val secrets = OnibiSecrets(context)

    fun read(): List<SourceProvider> = runCatching {
        val payload = JSONArray(secrets.read(KEY) ?: "[]")
        (0 until payload.length()).map { i ->
            val item = payload.getJSONObject(i)
            SourceProvider(item.getString("id"), item.getString("name"), item.getString("manifest"), item.getBoolean("enabled"))
        }
    }.getOrDefault(emptyList())

    fun add(address: String): SourceProvider {
        val url = OnibiHttp.parseUrl(address.trim())
        if (url.scheme != "https" || !url.rawPath.endsWith("/manifest.json")) {
            throw ServiceError("Enter an HTTPS provider URL ending in /manifest.json.")
        }
        val existing = read()
        if (existing.any { it.manifest == url.toString() }) throw ServiceError("This provider is already saved.")
        if (existing.size >= MAX_PROVIDERS) throw ServiceError("Onibi can save up to $MAX_PROVIDERS providers.")
        val response = OnibiHttp.request(url.toString())
        val manifest = runCatching { JSONObject(response.body) }.getOrNull()
        if (response.code !in 200..299 || manifest == null) {
            throw ServiceError("Onibi couldn’t read the provider’s manifest.")
        }
        val resources = manifest.optJSONArray("resources")
        if (resources == null || (0 until resources.length()).none { index ->
                val resource = resources.opt(index)
                resource == "stream" || (resource is JSONObject && resource.optString("name") == "stream")
            }
        ) throw ServiceError("This provider doesn’t advertise a stream interface.")
        val name = manifest.optString("name").cleanLabel().ifBlank { "Stream provider ${existing.size + 1}" }
        val new = SourceProvider(UUID.randomUUID().toString(), name, url.toString(), true)
        save(existing + new)
        return new
    }

    fun save(providers: List<SourceProvider>) {
        val result = JSONArray()
        providers.forEach {
            result.put(JSONObject().put("id", it.id).put("name", it.name)
                .put("manifest", it.manifest).put("enabled", it.enabled))
        }
        secrets.write(KEY, result.toString())
    }

    companion object {
        private const val KEY = "stream_provider_manifests"
        private const val MAX_PROVIDERS = 8
    }
}

internal class StreamSources(
    private val providers: List<SourceProvider>,
    private val lookup: ((SourceProvider, PlaybackTitle) -> List<StreamChoice>)? = null
) {
    fun search(title: PlaybackTitle, maxResolution: Int, partial: (List<StreamChoice>) -> Unit = {}): List<StreamChoice> {
        if (!title.imdbId.matches(Regex("tt[0-9]{6,12}"))) {
            throw ServiceError("This title doesn’t have a matching IMDb ID.")
        }
        val enabled = providers.filter(SourceProvider::enabled)
        if (enabled.isEmpty()) throw ServiceError("Enable at least one stream provider in Onibi Settings.")
        val requests = RequestGroup()
        val pool = Executors.newFixedThreadPool(minOf(3, enabled.size))
        try {
            val queue = ExecutorCompletionService<List<StreamChoice>>(pool)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            for (provider in enabled) queue.submit {
                lookup?.invoke(provider, title) ?: find(provider,title,requests)
            }
            val seen = mutableSetOf<String>()
            val result = mutableListOf<StreamChoice>()
            var responded = false
            for (i in enabled.indices) {
                val future = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: break
                val batch = try { future.get() } catch (_: java.util.concurrent.ExecutionException) { continue }
                responded = true
                val added = batch.filter { maxResolution == 0 || (it.resolution ?: 0) <= maxResolution }
                    .sortedByDescending { it.resolution ?: 0 }.filter { seen.add(it.identity) }
                if (added.isNotEmpty()) {
                    result.addAll(added)
                    partial(added)
                }
            }
            if (!responded) throw ServiceError("None of the enabled providers responded. Check their settings.")
            return result
        } finally {
            pool.shutdownNow()
            requests.cancel()
        }
    }

    private fun find(provider: SourceProvider, title: PlaybackTitle, requests: RequestGroup): List<StreamChoice> {
        val parts = OnibiHttp.parseUrl(provider.manifest)
        val endpoint = "${parts.scheme}://${parts.rawAuthority}${parts.rawPath.removeSuffix("/manifest.json")}" +
            "/stream/${title.providerType}/${OnibiHttp.encode(title.lookupId)}.json" +
            parts.rawQuery?.let { "?$it" }.orEmpty()
        val origin = parts.rawAuthority.lowercase()
        if ((cooldowns[origin] ?: 0L)>epochNow()) throw ServiceError("Provider requested a pause.")
        val response = OnibiHttp.request(endpoint,group=requests)
        if (response.code==429) cooldowns[origin]=epochNow()+(response.retryAfterSeconds ?: 60L).coerceIn(60L,31536000L)
        if (response.code !in 200..299) throw ServiceError("This stream provider returned an error.")
        return parse(provider.name, response.body).map { it.copy(providerId = provider.id) }
    }

    companion object {
        private val cooldowns = java.util.concurrent.ConcurrentHashMap<String,Long>()
        private val hash = Regex("(?i)([0-9a-f]{40}|[a-z2-7]{32})")
        private val magnetPrefix = Regex("(?i)^magnet:\\?xt=urn:btih:([0-9a-f]{40}|[a-z2-7]{32})(?:&.*)?$")
        private val quality = Regex("(?i)\\b(2160p?|4k|1080p?|720p?|480p?)\\b")

        internal fun parse(provider: String, body: String): List<StreamChoice> {
            val streams = JSONObject(body).optJSONArray("streams") ?: JSONArray()
            return (0 until minOf(streams.length(), 60)).mapNotNull { index ->
                val item = streams.optJSONObject(index) ?: return@mapNotNull null
                val raw = item.optString("url").takeIf { !it.equals("null", true) }.orEmpty()
                val uri = runCatching { OnibiHttp.parseUrl(raw) }.getOrNull()
                val direct = uri?.takeIf { it.scheme == "https" }?.toString()
                val magnet = raw.takeIf { it.matches(magnetPrefix) } ?: item.optString("infoHash")
                    .takeIf { it.matches(hash) }?.let { "magnet:?xt=urn:btih:${it.lowercase()}" }
                if (direct == null && magnet == null) return@mapNotNull null
                val label = (item.optString("description").ifBlank {
                    item.optString("title").ifBlank { item.optString("name") }
                }).cleanLabel().ifBlank { "Stream ${index + 1}" }
                val qualityLabel = quality.find("${item.optString("name")} $label")?.value?.lowercase()
                val resolution = if (qualityLabel == "4k") 2160 else qualityLabel?.removeSuffix("p")?.toIntOrNull()
                val fileName = item.optJSONObject("behaviorHints")?.optString("filename").orEmpty()
                    .ifBlank { item.optString("filename") }.substringAfterLast('/').substringBefore('?').cleanLabel(512).takeIf { it != "null" }.orEmpty()
                val hints = item.optJSONObject("behaviorHints")
                val size = item.optLong("size",hints?.optLong("videoSize",-1L) ?: -1L).takeIf { it>0L }
                val pending = item.optBoolean("pending") || item.optString("status").lowercase() in
                    setOf("waiting","queued","downloading","pending","uncached") ||
                    Regex("""(?i)\b(uncached|pending download|downloading|not cached)\b""").containsMatchIn(label)
                StreamChoice(provider, label, resolution, direct, magnet, fileName = fileName,
                    fileIndex = item.optInt("fileIdx",-1).takeIf { it>=0 }, bytes = size, pending = pending,
                    language = item.optString("language").takeIf { it.matches(Regex("[A-Za-z-]{2,12}")) },
                    hls = direct != null && isHls(direct, item.optString("mimeType").ifBlank { item.optString("format") }))
            }
        }
    }
}

private fun String.cleanLabel(limit: Int = 230): String = take(720)
    .replace(Regex("(?:https?|magnet)://\\S+", RegexOption.IGNORE_CASE), "")
    .replace(Regex("[\\p{Cc}\\s]+"), " ").trim().take(limit)
