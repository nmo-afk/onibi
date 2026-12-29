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
    val mapping: String? = null,
    val absolute: Int? = null,
    val tvdbSeason: Int? = null,
    val tvdbEpisode: Int? = null,
    // Display-only data from the existing season response. Do not store it with progress.
    val overview: String? = null,
    val still: String? = null,
    // Query hint only. This never replaces a mapping or becomes a playback or progress identifier.
    val animeAlias: String? = null,
    val animeName: String? = null,
    val malId: Int? = null,
    val kitsuId: Int? = null,
    // Transient discovery only. Never serialize this mode into progress or a canonical title.
    val animeOnly: Boolean = false,
    val animeYear: Int? = null,
    val animeFilm: Boolean? = null,
    // Display join only. Never substitute an episode ID for a show ID in playback or tracking.
    val episodeTmdbId: Int? = null,
    val airDate: java.time.LocalDate? = null
) {
    val animeEpisode: Boolean get() = series || (animeOnly && absolute!=null)
    val series: Boolean get() = season != null && episode != null
    val lookupId: String get() = if (series) "$imdbId:${lookupSeason ?: season}:${lookupEpisode ?: episode}" else imdbId
    val providerType: String get() = if (animeEpisode) "series" else "movie"
    val providerId: String get() = if (series) "$imdbId:$season:$episode" else imdbId
}

internal class SourceProvider(
    val id: String,
    val name: String,
    val manifest: String,
    val enabled: Boolean,
    val rules: ManifestRules? = null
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
    val jelly: JellyItem? = null,
    val document: String? = null,
    val owner: String? = null,
    val cloudKind: CloudKind = CloudKind.TORRENT,
    val cloudPack: String? = null,
    val saved: SavedFile? = null,
    val releasePage: ReleasePage? = null,
    val easynews: EasynewsItem? = null,
    val animePage: AnimePage? = null,
    val seasonFiles: Boolean = false,
    val audioLanguages: Set<String> = emptySet(),
    // Numbered with AniList, even when a canonical TV route is also available.
    val animeFile: Boolean = false,
    val animeIdBound: Boolean = false
)

internal class SourceProviders(context: Context) {
    private val secrets = OnibiSecrets(context)
    private val selection = context.getSharedPreferences("discovery_sources",Context.MODE_PRIVATE)

    fun read(): List<SourceProvider> = runCatching {
        val payload = JSONArray(secrets.read(KEY) ?: "[]")
        (0 until payload.length()).map { i ->
            val item = payload.getJSONObject(i)
            val id = item.getString("id")
            SourceProvider(id, item.getString("name"), item.getString("manifest"), selection.getBoolean("sources103/active/$id",true),
                item.optJSONArray("streams")?.let { ManifestRules.restore(it) })
        }
    }.getOrDefault(emptyList())

    private fun describe(address: String, id: String, enabled: Boolean, fallback: String): SourceProvider {
        val url = ManifestRules.address(address)
        val response = StreamSources.fetch(url,null)
        val manifest = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ServiceError("Onibi couldn’t read the provider’s manifest.")
        val rules = ManifestRules.read(manifest)
        val name = (manifest.opt("name") as? String).orEmpty().cleanLabel(80).ifBlank { fallback }
        return SourceProvider(id,name,url,enabled,rules)
    }

    fun add(address: String): SourceProvider {
        val url = ManifestRules.address(address)
        val existing = read()
        if (existing.any { it.manifest==url }) throw ServiceError("This provider is already saved.")
        if (existing.size>=MAX_PROVIDERS) throw ServiceError("Onibi can save up to $MAX_PROVIDERS providers.")
        val new = describe(url,UUID.randomUUID().toString(),true,"Stream provider ${existing.size+1}")
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        save(existing + new)
        return new
    }

    fun refresh(id: String) {
        val old = read().singleOrNull { it.id==id } ?: throw ServiceError("Reopen the provider list.")
        val fresh = describe(old.manifest,old.id,old.enabled,old.name)
        val current = read()
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        if (current.none { it.id==id && it.manifest==old.manifest && it.enabled==old.enabled })
            throw ServiceError("This provider changed. Reopen its settings.")
        save(current.map { if (it.id==id) fresh else it })
    }

    fun save(providers: List<SourceProvider>) {
        val result = JSONArray()
        providers.forEach {
            result.put(JSONObject().put("id", it.id).put("name", it.name)
                .put("manifest", it.manifest).put("enabled", it.enabled).put("streams",it.rules?.encode()))
        }
        secrets.write(KEY, result.toString())
    }

    companion object {
        private const val KEY = "stream_provider_manifests"
        private const val MAX_PROVIDERS = 24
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
        val enabled = providers.filter { it.enabled && it.rules?.supports(title)!=false }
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
                    .sortedWith(SourcePriority.quality).filter { seen.add(it.identity) }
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

    internal fun find(provider: SourceProvider, title: PlaybackTitle, requests: RequestGroup): List<StreamChoice> {
        if (!provider.enabled) return emptyList()
        if (title.animeOnly && provider.rules==null) return emptyList()
        val route = if (provider.rules==null) ManifestRoute(title.providerType,title.lookupId)
            else provider.rules.route(title) ?: return emptyList()
        val parts = OnibiHttp.parseUrl(ManifestRules.address(provider.manifest))
        val endpoint = "${parts.scheme}://${parts.rawAuthority}${parts.rawPath.removeSuffix("/manifest.json")}" +
            "/stream/${route.type}/${OnibiHttp.encode(route.id)}.json" +
            parts.rawQuery?.let { "?$it" }.orEmpty()
        val response = fetch(endpoint,requests)
        return parse(provider.name, response.body).map { it.copy(providerId = provider.id) }
    }

    companion object {
        internal fun fetch(endpoint: String, requests: RequestGroup?, headers: Map<String,String> = emptyMap(),
            followRedirects: Boolean = true, postBody: String? = null,
            indexSearch: Boolean = false, metadataOnly: Boolean = false): OnibiHttp.Response {
            checkPause(endpoint)
            val response = OnibiHttp.request(endpoint,method=if (postBody==null) "GET" else "POST",
                headers=headers,body=postBody,followRedirects=followRedirects,group=requests,indexSearch=indexSearch,metadataOnly=metadataOnly)
            if (response.code==429) pause(endpoint,response.retryAfterSeconds)
            if (response.code in listOf(401,403)) throw ProviderAccess()
            if (response.code !in 200..299) throw ServiceError("This stream provider returned an error.")
            return response
        }

        private val cooldowns = java.util.concurrent.ConcurrentHashMap<String,Long>()
        internal fun checkPause(endpoint: String) {
            val origin = OnibiHttp.parseUrl(endpoint).rawAuthority.lowercase()
            if ((cooldowns[origin] ?: 0L)>epochNow()) throw ProviderPause()
        }
        internal fun pause(endpoint: String,seconds: Long?): Nothing {
            val origin = OnibiHttp.parseUrl(endpoint).rawAuthority.lowercase()
            val until = epochNow()+(seconds ?: 60L).coerceIn(60L,31536000L)
            synchronized(cooldowns) { cooldowns[origin] = maxOf(until,cooldowns[origin] ?: 0L) }
            throw ProviderPause()
        }
        private val hash = Regex("(?i)([0-9a-f]{40}|[a-z2-7]{32})")
        private val magnetPrefix = Regex("(?i)^magnet:\\?xt=urn:btih:([0-9a-f]{40}|[a-z2-7]{32})(?:&.*)?$")
        private val quality = Regex("""(?i)\b(4320p?|2160p?|1440p|1080p?|720p?|576p|480p?|360p|8k|4k|(?:7680|3840|2560|1920|1280)[x×](?:4320|2160|1440|1080|720)p?)\b""")
        private val qualityName = Regex("""(?i)\b(uhd|fhd|full[ .-]?hd)\b""")

        internal fun pixels(text: String): Int? {
            val names = text.replace('_','.')
            val label = quality.find(names)?.value?.lowercase()
                ?: return qualityName.find(names)?.let { if (it.value.equals("uhd",true)) 2160 else 1080 }
            return when (label) {
                "8k" -> 4320
                "4k" -> 2160
                else -> label.substringAfterLast('x').substringAfterLast('×').removeSuffix("p").toIntOrNull()
            }
        }

        internal fun parse(provider: String, body: String): List<StreamChoice> {
            val data = JSONObject(body)
            val streams = data.optJSONArray("streams") ?: throw ServiceError("Provider did not return a stream list.")
            if (streams.length()==0 && !data.isNull("error")) throw ServiceError("Provider reported an error.")
            val choices = (0 until minOf(streams.length(), 60)).mapNotNull { index ->
                val item = streams.optJSONObject(index) ?: return@mapNotNull null
                val raw = item.optString("url").takeIf { !it.equals("null", true) }.orEmpty()
                if (SourceSafety.blocked(provider,item.optString("name"),item.optString("title"),item.optString("description"),
                        item.optString("filename"),item.optJSONObject("behaviorHints")?.optString("filename").orEmpty(),
                        item.optString("indexer"),item.optString("source"),item.optString("provider")) ||
                    SourceSafety.blockedUrl(raw) || SourceSafety.blockedMagnet(raw)) return@mapNotNull null
                val uri = runCatching { OnibiHttp.parseUrl(raw) }.getOrNull()
                val direct = uri?.takeIf { it.scheme=="https" && !it.host.trimEnd('.').equals("api.torbox.app",true) }?.toString()
                val magnet = raw.takeIf { it.matches(magnetPrefix) } ?: item.optString("infoHash")
                    .takeIf { it.matches(hash) }?.let { "magnet:?xt=urn:btih:${it.lowercase()}" }
                if (direct == null && magnet == null) return@mapNotNull null
                val label = (item.optString("description").ifBlank {
                    item.optString("title").ifBlank { item.optString("name") }
                }).cleanLabel().ifBlank { "Stream ${index + 1}" }
                val fileName = item.optJSONObject("behaviorHints")?.optString("filename").orEmpty()
                    .ifBlank { item.optString("filename") }.substringAfterLast('/').substringBefore('?').cleanLabel(512).takeIf { it != "null" }.orEmpty()
                val hints = item.optJSONObject("behaviorHints")
                if (direct!=null && (hints?.optJSONObject("proxyHeaders")!=null || !item.isNull("headers")))
                    return@mapNotNull null
                val resolution = pixels(fileName) ?: pixels("${item.optString("name")} $label")
                val size = hints?.optLong("videoSize",-1L)?.takeIf { it>0L }
                    ?: item.optLong("size",-1L).takeIf { it>0L }
                val pending = item.optBoolean("pending") || item.optString("status").lowercase() in
                    setOf("waiting","queued","downloading","pending","uncached") ||
                    Regex("""(?i)\b(uncached|pending download|downloading|not cached)\b""").containsMatchIn(label)
                StreamChoice(provider, label, resolution, direct, magnet, fileName = fileName,
                    fileIndex = item.optInt("fileIdx",-1).takeIf { it>=0 }, bytes = size, pending = pending,
                    audioLanguages = AnimeAudio.declared(item),
                    language = item.optString("language").takeIf { it.matches(Regex("[A-Za-z-]{2,12}")) },
                    hls = direct != null && isHls(direct, item.optString("mimeType").ifBlank { item.optString("format") }))
            }
            if (streams.length()>0 && choices.isEmpty()) throw UnsupportedStreams()
            return choices
        }
    }
}

internal fun String.cleanLabel(limit: Int = 230): String = take(720)
    .replace(Regex("(?:https?://|stremio://|magnet:\\?|(?:api[_-]?key|token|password)=)\\S+", RegexOption.IGNORE_CASE), "")
    .replace(Regex("[\\p{Cc}\\s]+"), " ").trim().take(limit)
