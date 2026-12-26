package tv.onibi.app

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal enum class SourceKind { MANIFEST, INDEX, SITE, SAVED, EASYNEWS, CLOUD, CATALOGUE, JELLYFIN, DEVICE, FOLDERS, PLAYLIST }
internal enum class DiscoveryState(val label: String) {
    READY("Ready"), SETUP("Set up"), DISABLED("Disabled"), CHECK("Check library"),
    EMPTY("No matches"), LISTED("Pages to inspect"), FOUND("Matches"), FAILED("Unavailable"), PAUSED("Rate limited"),
    ORDER("Missing TVDB episode"), UNSUPPORTED("No compatible streams"), ACCESS("Check provider access"), RESTRICTED("Excluded for this title"),
    QUEUED("Search limit reached before start"), TIMEOUT("Timed out"), CONFLICT("Edition mismatch"), FILTERED("Filtered out"), STALE("Refresh catalogue")
}

internal class CatalogueConflict : ServiceError("The provider’s series details conflict with the saved catalogue. Refresh it before playing.")
internal class ProviderAccess : ServiceError("Check the provider’s account settings or personal install link.")
internal class UnsupportedStreams : ServiceError("No supported video links were returned.")
internal class ProviderPause : ServiceError("Provider requested a pause.")

internal data class Origin(val key: String,val name: String,val kind: SourceKind,
    val enabled: Boolean,val state: DiscoveryState,val manifest: SourceProvider?=null, val index: IndexProfile?=null,
    val saved: SavedService?=null,val site: AnimeSite?=null)

internal data class SourceResult(val state: DiscoveryState, val offers: List<StreamChoice> = emptyList(),
    val browse: List<ProviderVideo> = emptyList(),val excluded: Int=0)

internal class Adapter(val key: String,val discover: (RequestGroup) -> SourceResult)

/** One deadline and cancellation group for metadata lookups. Playback links are resolved separately. */
internal object Discovery {
    fun run(adapters: List<Adapter>, limitSeconds: Int=20, emit: (String,SourceResult) -> Unit) {
        if (adapters.isEmpty()) return
        val pool = Executors.newFixedThreadPool(minOf(3,adapters.size))
        val queue = ExecutorCompletionService<Pair<String,SourceResult>>(pool)
        val requests = RequestGroup()
        val waiting = adapters.map { it.key }.toMutableSet()
        val started = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(limitSeconds.coerceIn(1,30).toLong())
        try {
            for (a in adapters) queue.submit {
                if (System.nanoTime()>=end || Thread.currentThread().isInterrupted)
                    return@submit a.key to SourceResult(DiscoveryState.QUEUED)
                started.add(a.key)
                val result = try { a.discover(requests) }
                catch (cancel: InterruptedException) { throw cancel }
                catch (_: CatalogueConflict) { SourceResult(DiscoveryState.CONFLICT) }
                catch (_: ProviderAccess) { SourceResult(DiscoveryState.ACCESS) }
                catch (_: UnsupportedStreams) { SourceResult(DiscoveryState.UNSUPPORTED) }
                catch (_: ProviderPause) { SourceResult(DiscoveryState.PAUSED) }
                catch (_: TorBoxCooldown) { SourceResult(DiscoveryState.PAUSED) }
                catch (e: XtreamError) { SourceResult(if (e.rateLimited) DiscoveryState.PAUSED else DiscoveryState.FAILED) }
                catch (_: Exception) { SourceResult(DiscoveryState.FAILED) }
                a.key to result
            }
            while (waiting.isNotEmpty()) {
                val left=end-System.nanoTime()
                if (left<=0L) break
                val future = queue.poll(left, TimeUnit.NANOSECONDS) ?: break
                val (key,result) = future.get()
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                waiting.remove(key)
                emit(key,result)
            }
            waiting.forEach {
                emit(it,SourceResult(if (it in started) DiscoveryState.TIMEOUT else DiscoveryState.QUEUED))
            }
        } finally {
            pool.shutdownNow()
            requests.cancel()
        }
    }
}

/** A short, in-memory snapshot of a library the viewer already opened. No signed URLs, no refresh job. */
internal object CloudIndex {
    private class Snapshot(val owner: String,val time: Long,val rows: List<TorBoxItem>)
    @Volatile private var last: Snapshot? = null
    // Only the last explicitly requested query, separate from the full torrent snapshot.
    private var query: Pair<String,Snapshot>? = null
    @Synchronized fun clear() { last = null; query = null }
    @Synchronized fun keepResults(owner: String, text: String, rows: List<TorBoxItem>) {
        if (!Thread.currentThread().isInterrupted)
            query = text to Snapshot(owner,SystemClock.elapsedRealtime(),rows)
    }
    @Synchronized fun results(owner: String, text: String): List<TorBoxItem>? {
        val (key,value) = query ?: return null
        if (SystemClock.elapsedRealtime()-value.time !in 0L..60000L) {
            query = null
            return null
        }
        return value.rows.takeIf { key==text && value.owner==owner }
    }
    @Synchronized fun store(owner: String,rows: List<TorBoxItem>) {
        if (!Thread.currentThread().isInterrupted)
            last = Snapshot(owner,SystemClock.elapsedRealtime(),rows)
    }
    // The selected torrent was just returned by the existing cache-only playback request.
    // Do not create a partial library, extend its lifetime or retain a signed stream link.
    @Synchronized fun includeSelected(owner: String,item: TorBoxItem) {
        if (Thread.currentThread().isInterrupted || item.kind!=CloudKind.TORRENT) return
        val rows = read(owner) ?: return
        val snapshot = last ?: return
        last = Snapshot(owner,snapshot.time,listOf(item) + rows.filterNot { it.key==item.key })
    }
    @Synchronized fun read(owner: String?): List<TorBoxItem>? {
        val value = last ?: return null
        if (SystemClock.elapsedRealtime()-value.time !in 0L..600000L) {
            last = null
            return null
        }
        if (value.owner!=owner) return null
        return value.rows
    }
}

internal object PlayDefaults {
    fun autoplay(series: Boolean,configured: Boolean?,manual: Boolean,released: Boolean?,verified: Boolean): Boolean =
        !manual && verified && released!=false && (!series || released==true) && (configured ?: series)
}

internal fun providerMatch(t: PlaybackTitle, parent: ProviderVideo, v: ProviderVideo): Match {
    val wrong = v.imdb?.let { it!=t.imdbId }==true ||
        (v.tmdb!=null && t.tmdbId!=null && v.tmdb!=t.tmdbId) ||
        (v.year!=null && t.releaseYear!=null && v.year!=t.releaseYear) ||
        parent.imdb?.let { it!=t.imdbId }==true ||
        (parent.tmdb!=null && t.tmdbId!=null && parent.tmdb!=t.tmdbId) ||
        (parent.year!=null && t.releaseYear!=null && parent.year!=t.releaseYear)
    if (wrong || parent.series!=t.series || v.series!=t.series) return Match.CONFLICT
    if (t.series && (v.season!=t.season || v.episode!=t.episode)) return Match.WRONG_EPISODE
    val evidence = Edition.evaluate(t.copy(lookupSeason=null,lookupEpisode=null),
        parent.name+" "+v.name,strict=true)
    if (evidence.blocked) return evidence
    if (Edition.evaluate(t.copy(lookupSeason=null,lookupEpisode=null),v.name,true).blocked) return Match.CONFLICT
    val canonical = t.copy(lookupSeason=null,lookupEpisode=null)
    if (v.seriesName?.let { Edition.evaluate(canonical,it,true).blocked }==true) return Match.CONFLICT
    val exact = parent.imdb==t.imdbId || (parent.tmdb!=null && parent.tmdb==t.tmdbId) ||
        (v.seriesName!=null && (v.imdb==t.imdbId || (v.tmdb!=null && v.tmdb==t.tmdbId)))
    if (!exact || FileEvidence.multiple(v.name)) return Match.UNKNOWN
    return Match.CHECKED
}

/** Project only the provider request. The player and tracking always retain the original coordinates. */
internal fun libraryOrder(t: PlaybackTitle, tvdb: Boolean): PlaybackTitle? {
    if (!tvdb || !t.series || t.anime==null) return t
    if (t.mapping==null || t.absolute==null) return null
    val season = t.tvdbSeason?.takeIf { it in 0..999 } ?: return null
    val episode = t.tvdbEpisode?.takeIf { it in 1..10000 } ?: return null
    return t.copy(season=season,episode=episode,lookupSeason=null,lookupEpisode=null)
}

internal class SourceRegistry(private val app: Context) {
    private val prefs = app.getSharedPreferences("discovery_sources",Context.MODE_PRIVATE)
    private val manifests = SourceProviders(app)
    // Start every known source/category on once for 1.0.3. New exclusions survive restarts.
    // Keep old preferences and the encrypted install links intact for upgrade recovery.
    private fun enabled(id: String) = prefs.getBoolean("sources103/active/$id",true)
    fun enableAll() {
        val changes = prefs.edit()
        prefs.all.keys.filter { it.startsWith("sources103/active/") || it.startsWith("sources103/allow/") }
            .forEach { changes.remove(it) }
        changes.apply()
    }
    val explicitOrder get() = remembered().isNotEmpty()
    private fun remembered() = runCatching {
        val keys = JSONArray(prefs.getString("order","[]"))
        (0 until keys.length()).map { keys.getString(it) }.distinct()
    }.getOrDefault(emptyList())

    fun entries(): List<Origin> {
        val cloud = TorBoxClient(app)
        fun builtIn(key: String,name: String,kind: SourceKind,state: DiscoveryState) =
            Origin(key,name,kind,enabled(key),state)
        val builtIns = listOf(
            builtIn(XTREAM,"Xtream movies and series",SourceKind.CATALOGUE,if (app.xtream()!=null) DiscoveryState.READY else DiscoveryState.SETUP),
            builtIn(CLOUD,"TorBox library",SourceKind.CLOUD,when {
                !cloud.connected -> DiscoveryState.SETUP
                TorBoxRequests(app).blocked() -> DiscoveryState.PAUSED
                CloudIndex.read(cloud.owner)==null -> DiscoveryState.CHECK
                else -> DiscoveryState.READY
            }),
            builtIn(Easynews.KEY,"Easynews",SourceKind.EASYNEWS,if (Easynews.connected(app)) DiscoveryState.READY else DiscoveryState.SETUP),
            builtIn(JELLY,"Jellyfin",SourceKind.JELLYFIN,if (JellySession.read(app)!=null) DiscoveryState.READY else DiscoveryState.SETUP),
            builtIn(PLAYLIST,"M3U on demand",SourceKind.PLAYLIST,if (PlaylistVideos.current(app)?.ready==true)
                DiscoveryState.READY else DiscoveryState.SETUP),
            builtIn(FOLDERS,"Selected folders",SourceKind.FOLDERS,if (FolderVideos.ready(app)) DiscoveryState.READY else DiscoveryState.SETUP),
            builtIn(DEVICE,"Device videos",SourceKind.DEVICE,if (DeviceVideos.allowed(app)) DiscoveryState.READY else DiscoveryState.SETUP)
        )
        val savedLinks = manifests.read()
        val installed = savedLinks.map {
            Origin(it.id,it.name,SourceKind.MANIFEST,it.enabled,DiscoveryState.READY,it)
        }
        val libraries = SavedService.values().map {
            Origin(it.key,it.label,SourceKind.SAVED,enabled(it.key),
                if (it.connected(app)) DiscoveryState.READY else DiscoveryState.SETUP,saved=it)
        }
        val sites = AnimeSite.values().map {
            Origin(it.key,it.label,SourceKind.SITE,enabled(it.key),DiscoveryState.READY,site=it)
        }
        val indexes = IndexProfiles(app).origins(::enabled,savedLinks)
        val (priority,other) = indexes.partition { it.index?.let { p -> p.custom || p.format.animeOnly }==true }
        val entries = installed + builtIns + libraries + priority + sites + other
        val order = remembered()
        if (order.isEmpty()) return defaultOrigins(entries)
        val saved=entries.sortedBy { order.indexOf(it.key).takeIf { i -> i>=0 } ?: Int.MAX_VALUE }
        // Upgrade the old order once. Any subsequent move in Settings remains authoritative.
        if (!prefs.getBoolean("torrentio_first",false)) {
            val promoted=defaultOrigins(saved)
            prefs.edit().putString("order",JSONArray(promoted.map { it.key }).toString())
                .putBoolean("torrentio_first",true).apply()
            return promoted
        }
        return saved
    }
    fun pausePublicIndexes() {
        val changes = prefs.edit()
        AnimeSite.values().forEach { changes.putBoolean("sources103/active/${it.key}",false) }
        val overrides = runCatching { IndexProfiles(app).read().map { it.id }.toSet() }.getOrDefault(emptySet())
        IndexFormat.values().filter { it.root.isNotBlank() && it.key !in overrides }
            .forEach { changes.putBoolean("sources103/active/${it.key}",false) }
        changes.apply()
    }
    fun change(origin: Origin,on: Boolean) {
        prefs.edit().putBoolean("sources103/active/${origin.key}",on).apply()
    }
    fun enable(key: String) { prefs.edit().putBoolean("sources103/active/$key",true).apply() }
    fun clearStatus(key: String) { prefs.edit().remove("last/$key").apply() }
    fun move(key: String,delta: Int) {
        val keys = entries().map { it.key }.toMutableList()
        val i = keys.indexOf(key)
        if (i<0 || i+delta !in keys.indices) return
        keys.removeAt(i)
        keys.add(i+delta,key)
        prefs.edit().putString("order",JSONArray(keys).toString()).putBoolean("torrentio_first",true).apply()
    }
    fun status(key: String) = prefs.getString("last/$key",null)
    fun record(key: String,state: DiscoveryState) = prefs.edit().putString("last/$key",state.label).apply()
    // The new default applies only when the viewer has never chosen On or Off.
    val includeCloud get() = prefs.getBoolean("cloud_on_play",true)
    fun autoCloud(on: Boolean) = prefs.edit().putBoolean("cloud_on_play",on).apply()

    fun useTvdb(key: String) = prefs.getBoolean("tvdb/$key",false)
    fun useTvdb(key: String,on: Boolean) = prefs.edit().putBoolean("tvdb/$key",on).apply()

    fun includes(key: String,category: VideoCategory) = prefs.getBoolean("sources103/allow/$key/${category.name}",true)
    fun include(key: String,category: VideoCategory,on: Boolean) =
        prefs.edit().putBoolean("sources103/allow/$key/${category.name}",on).apply()

    fun permitted(source: Origin,t: PlaybackTitle) =
        AnimeSources.supports(source,t) &&
            includes(source.key,VideoCategory.of(t)) && source.manifest?.rules?.supports(t)!=false &&
            source.site?.supports(t)!=false &&
            source.index?.format?.accepts(VideoCategory.of(t))!=false &&
            (t.mapping!=null || t.animeOnly || (source.index?.format!=IndexFormat.SEADEX && source.index?.format!=IndexFormat.NNMCLUB))

    fun plan(origins: List<Origin>,t: PlaybackTitle,cap: Int,strict: Boolean,memory: SourceMemory,
        pack: SeasonPack?,cloudOnly: Boolean=false,allDownloads: Boolean=false): List<Adapter> {
        val limits=SourceLimits.read(app.getSharedPreferences("onibi_settings",Context.MODE_PRIVATE))
        val manifestSearch = StreamSources(emptyList())
        val torrentOwner = if (pack?.torrent!=null) TorBoxClient(app).owner else null
        return origins.mapNotNull { source ->
            if (!source.enabled || !permitted(source,t) || source.state in listOf(DiscoveryState.SETUP,DiscoveryState.PAUSED,DiscoveryState.DISABLED) ||
                (cloudOnly && source.kind!=SourceKind.CLOUD) || (!cloudOnly && !includeCloud && source.state==DiscoveryState.CHECK)) return@mapNotNull null
            val audio = if (source.kind==SourceKind.CLOUD && t.anime!=null) PlaybackPreferences.requiredAudio(app) else null
            val cloudOwner = if (source.kind==SourceKind.CLOUD) TorBoxClient(app).owner else null
            Adapter(source.key) discovery@{ requests ->
                val target = if (source.kind==SourceKind.CATALOGUE || source.kind==SourceKind.JELLYFIN) {
                    libraryOrder(t,useTvdb(source.key)) ?: return@discovery SourceResult(DiscoveryState.ORDER)
                } else t
                val result = when(source.kind) {
                    SourceKind.SITE -> requireNotNull(source.site).search(t,requests)
                    SourceKind.EASYNEWS -> Easynews.lookup(app,t,requests)
                    SourceKind.SAVED -> requireNotNull(source.saved).search(app,t,requests)
                    SourceKind.INDEX -> {
                        if (source.state==DiscoveryState.ACCESS) throw ProviderAccess()
                        requireNotNull(source.index).lookup(t,requests)
                    }
                    SourceKind.MANIFEST -> {
                        val provider = requireNotNull(source.manifest)
                        val route = provider.rules?.route(t)
                        val byAnime = route!=null && route.id!=t.lookupId && t.anime!=null
                        val targetAnime = if (byAnime) AnimeSources.entry(t) else null
                        if (t.animeOnly && targetAnime==null) return@discovery SourceResult(DiscoveryState.RESTRICTED)
                        val raw = manifestSearch.find(provider,t,requests)
                        val hits = raw.mapNotNull { file ->
                            if (targetAnime!=null) AnimeSources.manifest(targetAnime,file)
                            else file.copy(match=FileEvidence.provider(t,file,strict))
                        }
                        if (byAnime && raw.isNotEmpty() && hits.isEmpty()) SourceResult(DiscoveryState.UNSUPPORTED)
                        else SourceResult(DiscoveryState.EMPTY,hits)
                    }
                    SourceKind.CLOUD -> {
                        val client = TorBoxClient(app)
                        val owner = cloudOwner ?: return@discovery SourceResult(DiscoveryState.SETUP)
                        if (client.owner!=owner) return@discovery SourceResult(DiscoveryState.FAILED)
                        if (TorBoxRequests(app).blocked()) return@discovery SourceResult(DiscoveryState.PAUSED)
                        val rows = if (cloudOnly && allDownloads) client.searchSaved(Edition.name(t),owner)
                            else if (cloudOnly) client.library() else CloudIndex.read(owner)
                            ?: if (includeCloud) client.library() else return@discovery SourceResult(DiscoveryState.CHECK)
                        if (owner!=client.owner) return@discovery SourceResult(DiscoveryState.FAILED)
                        var limited = false
                        val files = libraryMatches(t,rows,0,compatible={ choice ->
                            limits.automatic(choice.resolution) && PlaybackRanking.decodable(choice) &&
                                (audio==null || (choice.verified && AnimeAudio.read(choice).allows(audio)))
                        }) { file ->
                            if (cap>0 && (file.resolution ?: 0)>cap) {
                                limited = true
                                return@libraryMatches null
                            }
                            val offer = file.copy(provider="TorBox · ${file.cloudKind.label}",providerId=CLOUD,owner=owner)
                            memory.preferVerified(offer,pack,owner)
                        }
                        SourceResult(if (limited) DiscoveryState.FILTERED else DiscoveryState.EMPTY,files)
                    }
                    SourceKind.CATALOGUE -> catalogue(target,pack?.key)
                    SourceKind.JELLYFIN -> JellySearch(requireNotNull(JellySession.read(app))).lookup(target,requests)
                    SourceKind.PLAYLIST -> PlaylistVideos.current(app)?.lookup(t) ?: SourceResult(DiscoveryState.SETUP)
                    SourceKind.FOLDERS -> FolderVideos.lookup(app,t)
                    SourceKind.DEVICE -> DeviceVideos.lookup(app,t)
                }
                val safe = result.offers.filterNot { it.match.blocked }
                val capped = safe.filter { cap==0 || (it.resolution ?: 0)<=cap }
                val offers = if (pack!=null && (source.kind==SourceKind.MANIFEST || source.kind==SourceKind.INDEX))
                    capped.map { memory.preferVerified(it,pack,torrentOwner) } else capped
                val excluded = result.offers.size-safe.size
                val state = when {
                    offers.isNotEmpty() && offers.all { it.releasePage!=null || it.animePage!=null } -> DiscoveryState.LISTED
                    offers.isNotEmpty() || result.browse.isNotEmpty() -> DiscoveryState.FOUND
                    safe.isNotEmpty() -> DiscoveryState.FILTERED
                    excluded>0 -> DiscoveryState.CONFLICT
                    else -> result.state
                }
                result.copy(state=state,offers=offers,excluded=excluded)
            }
        }
    }

    private fun catalogue(t: PlaybackTitle,pack: String?): SourceResult {
        val account = app.xtream() ?: return SourceResult(DiscoveryState.SETUP)
        val kind = if (t.series) "series" else "movie"
        val saved = GuideStore(app,account.scope).use { it.stamp("catalog:$kind") }
        if (saved==0L) return SourceResult(DiscoveryState.STALE)
        val catalog = ProviderCatalog(app,account)
        val possible = catalog.query(t.series,target=t)
        val rows = possible.take(30)
        if (possible.size>=201) return SourceResult(DiscoveryState.EMPTY,browse=rows)
        val preferred = if (!t.series || pack==null) null else possible.singleOrNull {
            XtreamEdition.fingerprint(account.scope,it)==pack
        }
        val verified = preferred ?: possible.filter { it.imdb==t.imdbId || (it.tmdb!=null && it.tmdb==t.tmdbId) }.singleOrNull()
            ?: return SourceResult(DiscoveryState.EMPTY,browse=rows)
        val file = if (!t.series) verified else catalog.episodes(verified)
            .singleOrNull { it.season==t.season && it.episode==t.episode }
            ?: return SourceResult(DiscoveryState.EMPTY,browse=rows)
        val offer = XtreamEdition.offer(t,account.scope,verified,file)
        val choice = if (preferred!=null && offer.match==Match.CHECKED && offer.catalogPack==pack)
            offer.copy(match=Match.PACK) else offer
        return SourceResult(DiscoveryState.EMPTY,listOf(choice),rows-verified)
    }

    companion object {
        const val XTREAM = "builtin/xtream"
        const val CLOUD = "builtin/cloud"
        const val JELLY = "builtin/jelly"
        const val PLAYLIST = "builtin/m3u"
        const val FOLDERS = "builtin/folders"
        const val DEVICE = "builtin/device"
    }
}
