package tv.onibi.app

import android.content.Context
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class ConnectedShelves(
    val spotlight: MediaItem? = null,
    val rows: Map<String, List<MediaItem>> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val source: String = "",
    val incomplete: Boolean = false
) {
    private val catalogue by lazy { HomeCollections.titles(rows.values.asSequence().flatten()) }
    fun homeRow(row: MediaRow): MediaRow? {
        val name = row.title
        if (row.items.firstOrNull()?.kind == ItemKind.SEARCH) return row
        HomeCollections.row(name,catalogue)?.let { list -> return if (list.isEmpty()) null else row.copy(items=list) }
        if (name in listOf("Genres","Genres & Tags","Anime Genres")) {
            val genres = rows.values.flatten().flatMap { it.tags }.distinctBy { it.lowercase() }.sorted()
            return if (genres.isEmpty()) null else row.copy(items = genres.map {
                MediaItem("genre:$it", it, "Browse collection", "From the current shelves",
                    ItemKind.CATEGORY, listOf(it))
            })
        }
        val items = rows[name]?.takeIf { it.isNotEmpty() } ?: return null
        return row.copy(title = labels[name] ?: name, items = items)
    }
}

internal fun discoveryItem(details: TmdbTitle, isTv: Boolean): MediaItem {
    val kind = if (isTv) ItemKind.SHOW else ItemKind.MOVIE
    return MediaItem("tmdb:${kind.name}:${details.id}", details.title, "", "", kind, fromAccount = true)
        .withTmdbDetails(details)
}

internal class ConnectedShelfLoader(context: Context) {
    private val app = context.applicationContext
    private val nextCache = java.util.concurrent.ConcurrentHashMap<String,Pair<Long,PlaybackTitle?>>()
    private val refreshLock = Any()
    private var lastHistory = mutableMapOf<String,Long>()
    private val trakt = TraktClient(context)
    private val aniList = AniListClient(context)
    private val tmdb = TmdbClient(context)
    val metadataConnection: String? get() = tmdb.connectionKey()

    fun connectionKey(section: String): String? = when (section) {
        "tv", "movies" -> {
            val account = trakt.connectionKey()
            val metadata = tmdb.connectionKey()
            val provider = app.xtream()?.scope
            if (account == null && metadata == null && provider==null) null
            else "${account.orEmpty()}${provider?.let { "|$it" }.orEmpty()}/${metadata.orEmpty()}"
        }
        "anime-lists" -> "anime-lists:${trakt.connectionKey().orEmpty()}/${aniList.connectionKey().orEmpty()}"
        "anime-otaku" -> "anime/${aniList.connectionKey().orEmpty()}"
        else -> null
    }

    private class Feed(
        val slot: String, val label: String = slot, val spotlightPriority: Int = 0,
        val cached: (() -> List<MediaItem>)? = null,
        val load: () -> List<MediaItem>
    )

    private fun feeds(section: String): List<Feed> = buildList {
        if (section=="anime-lists") {
            add(Feed("Anime Trending",spotlightPriority=2) { aniList.list("Trending").map(::media) })
            if (aniList.connected) {
                add(Feed("Anime Watchlist","Anime Watchlist  ·  Plan to Watch") { aniList.list("Plan to Watch").map(::media) })
                add(Feed("Anime Next Episodes","Anime Next Episodes  ·  AniList") { aniList.list("Next Up").map(::media) })
            }
            return@buildList
        }
        if (section == "anime-otaku") {
            val signedIn = aniList.connected
            add(Feed("Airing This Season", spotlightPriority = 1) { aniList.list("Airing This Season").map(::media) })
            add(Feed(if (signedIn) SPOTLIGHT else "Next Up", "Trending This Year", 2) {
                aniList.list("Trending This Year").map(::media)
            })
            if (signedIn) {
                for (label in listOf("Next Up", "Current", "Rewatching", "Plan to Watch")) {
                    add(Feed(label) { aniList.list(label).map(::media) })
                }
            } else {
                add(Feed("Current", "Top Rated") { aniList.list("Top Rated").map(::media) })
            }
            return@buildList
        }
        val tv = section == "tv"
        val account = trakt.connectionKey() != null
        val public = tmdb.connected
        val recommended = if (tv) "TV Shows Recommended" else "Movies Recommended"
        val discovery = if (tv) "Random Because You Watched TV Shows" else "Random Because You Watched Movies"
        if (public) {
            val trending = if (!tv) "Trending Recent" else if (account) discovery else recommended
            fun cached(isTrending: Boolean) = tmdb.cachedDiscovery(tv, isTrending).map { discoveryItem(it, tv) }
            add(Feed(trending, "Trending This Week", 2, { cached(true) }) {
                tmdb.discovery(tv, trending = true).map { discoveryItem(it, tv) }
            })
            if (!tv || !account) {
                add(Feed(discovery, if (tv) "Popular TV Shows" else "Popular Movies", 1, { cached(false) }) {
                    tmdb.discovery(tv, trending = false).map { discoveryItem(it, tv) }
                })
            }
        }
        val owner = trakt.connectionKey()
        val store = LocalProgress(app,owner)
        val progressSlot = if (tv) "In Progress Episodes" else "In Progress"
        add(Feed(progressSlot,cached={ store.continuing(tv).map(::progressCard) }) {
            if (owner != null) {
                val records = if (tv) trakt.shows("progress") else trakt.movies("progress")
                records.forEach { store.importRemote(it.title) }
                if (!tv) runCatching { recentHistory(store,owner,false) }
                val missingDates = records.map { it.title }.filter { it.updatedAt==null && !store.finished(it) && it.season!=0 }
                (store.continuing(tv) + missingDates).distinctBy { it.imdbId }.map(::progressCard)
            } else store.continuing(tv).map(::progressCard)
        })
        if (tv) {
            add(Feed("Next Episodes",cached={ store.upcoming().map(::progressCard) }) {
                val remote = mutableListOf<PlaybackTitle>()
                if (owner!=null) {
                    val latest = recentHistory(store,owner,true)
                    for (show in latest.distinctBy { it.imdbId }.take(3)) {
                        if (Thread.currentThread().isInterrupted || trakt.connectionKey()!=owner) break
                        val key = "$owner/${show.providerId}/${show.updatedAt}"
                        val saved = nextCache[key]
                        val next = if (saved!=null && epochNow()-saved.first in 0L..599L) saved.second else {
                            val new = try { trakt.nextAired(show,owner) } catch (_: Exception) { break }
                            if (nextCache.size>=40) nextCache.clear()
                            nextCache[key] = epochNow() to new
                            new
                        }
                        if (next!=null && !store.finished(next)) remote.add(next)
                    }
                }
                val paused = store.continuing(true).map { it.imdbId }.toSet()
                (store.upcoming()+remote).filter { it.imdbId !in paused }.distinctBy { it.imdbId }.map(::progressCard)
            })
        }
        val subscription = app.xtream()
        if (subscription!=null) {
            add(Feed(if (tv) "Networks" else "Providers",if (tv) "Networks & provider groups" else "Provider groups") {
                ProviderCatalog(app,subscription).categories(tv).take(36).map { name ->
                    MediaItem("provider/${opaque(name)}",name,"Xtream","Browse saved provider titles",ItemKind.CATEGORY)
                }
            })
        }
        if (account) {
            for ((id,label) in HomeLayout(app).custom(section)) {
                add(Feed(id,label) { (if (tv) trakt.shows(id) else trakt.movies(id)).map(::media) })
            }
            fun list(name: String) = (if (tv) trakt.shows(name) else trakt.movies(name)).map(::media)
            add(Feed(SPOTLIGHT, if (tv) "Trakt Trending Recent" else "Trakt Top 10 Box Office", 3) {
                list(if (tv) "trending" else "box_office")
            })
            add(Feed(recommended) { list("recommended") })

            add(Feed(if (tv) "TV Shows Watchlist" else "Movies Watchlist") { list("watchlist") })
            if (!tv && !public) add(Feed("Trending Recent") { list("trending") })
        }
    }

    private fun recentHistory(store: LocalProgress,owner: String,tv: Boolean): List<PlaybackTitle> {
        val id = "$owner/$tv"
        val previous = synchronized(refreshLock) { lastHistory[id] }
        if (previous == null || epochNow()-previous>=300) {
            val entries = if (tv) trakt.shows("history") else trakt.movies("history")
            entries.forEach { store.importRemote(it.title,true) }
            synchronized(refreshLock) { lastHistory[id] = epochNow() }
        }
        return store.latest(tv).filter { it.progressPercent==null }
    }

    private fun progressCard(t: PlaybackTitle) = media(TraktEntry(t,false,Edition.label(t),t.tmdbId))
    fun local(section: String,source: ConnectedShelves): ConnectedShelves {
        if (section=="anime-otaku") return source
        if (section=="anime-lists") {
            val saved = LocalProgress(app)
            val history = saved.latest(true).filter { it.anime!=null }
            val rows = source.rows.toMutableMap()
            val paused = history.filter { it.progressPercent!=null }.distinctBy { it.anime }
            rows["Anime In Progress Episodes"] = paused.take(30).map(::progressCard)
            rows["Anime Most Watched"] = history.filter { saved.finished(it) }.groupBy { it.anime }
                .values.sortedByDescending { it.size }.take(20).map { episodes ->
                    val t = episodes.first()
                    MediaItem("anilist:${t.anime}",Edition.name(t),"${episodes.size} watched here",
                        "Based on completed episodes saved on this device.",ItemKind.SHOW,fromAccount=true,
                        next=if (aniList.connected) null else t.absolute?.let { it+1 })
                }
            val labels = source.labels + ("Anime Most Watched" to "Anime Most Watched  ·  On this device")
            return source.copy(rows=rows,labels=labels,spotlight=source.spotlight ?: rows.values.flatten().firstOrNull())
        }
        val tv = section=="tv"
        val store = LocalProgress(app)
        val rows = source.rows.toMutableMap()
        val slot = if (tv) "In Progress Episodes" else "In Progress"
        val history = store.latest(tv)
        val existing = rows[slot].orEmpty().filter { item -> history.none { it.providerId==item.id } }
        val paused = (history.filter { it.progressPercent!=null }.map(::progressCard)+existing).distinctBy { it.imdbId }.take(30)
        rows[slot] = paused
        if (tv) {
            rows["In Progress"] = paused.map(::showCard)
            rows["Next Episodes"] = (store.upcoming().map(::progressCard)+rows["Next Episodes"].orEmpty())
                .filter { candidate -> paused.none { it.imdbId==candidate.imdbId } && history.none { it.providerId==candidate.id } }
                .distinctBy { it.imdbId }
        }
        return source.copy(rows=rows)
    }

    private fun showCard(ep: MediaItem) = MediaItem("show/${ep.imdbId}",ep.subtitle.substringBefore("  ·"),
        ep.year?.toString().orEmpty(),ep.description,ItemKind.SHOW,imdbId=ep.imdbId,tmdbId=ep.tmdbId,year=ep.year,fromAccount=true)

    /** Publish completed rows without waiting for the slowest account or a second metadata batch. */
    fun fetch(section: String, cached: ConnectedShelves?, publish: (ConnectedShelves) -> Unit): ConnectedShelves {
        val hidden = HomeLayout(app).hidden(section)
        val calls = feeds(section).filter { it.slot !in hidden ||
            (section=="tv" && it.slot=="In Progress Episodes" && "In Progress" !in hidden) }
        val pool = Executors.newFixedThreadPool(3)
        val queue = ExecutorCompletionService<Pair<Feed, List<MediaItem>>>(pool)
        val byRow = cached?.rows.orEmpty().toMutableMap()
        if (section=="tv") byRow["Networks"] = byRow["Networks"].orEmpty().filter { it.id.startsWith("provider/") }
        val labels = cached?.labels.orEmpty().toMutableMap()
        var featured = cached?.spotlight
        var source = cached?.source.orEmpty()
        var rank = 0
        var failed = false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(24)
        fun snapshot(): ConnectedShelves {
            val active = byRow.toMutableMap()
            if (section=="tv") {
                val paused = active["In Progress Episodes"].orEmpty()
                active["In Progress"] = paused.map(::showCard)
                active["Next Episodes"] = active["Next Episodes"].orEmpty().filter { ep -> paused.none { it.imdbId==ep.imdbId } }
                val networks = byRow.values.asSequence().flatten().mapNotNull { it.network }.distinct().sorted().take(24).map {
                    MediaItem("network/$it",it,"Network","Shows on these shelves",ItemKind.CATEGORY)
                }.toList()
                active["Networks"] = networks + byRow["Networks"].orEmpty()
            }
            return ConnectedShelves(featured,active,labels.toMap(),source,failed)
        }
        try {
            if (cached == null) {
                for (feed in calls) {
                    val items = feed.cached?.invoke()?.takeIf { it.isNotEmpty() } ?: continue
                    byRow[feed.slot] = items
                    labels[feed.slot] = feed.label
                    if (featured == null) {
                        featured = items.firstOrNull { it.backdropUrl != null } ?: items.first()
                        source = "Saved  ·  ${feed.label}"
                    }
                }
                if (featured != null) publish(snapshot())
            }
            calls.forEach { feed -> queue.submit { feed to feed.load() } }
            for (index in calls.indices) {
                val result = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                if (result == null) {
                    failed = true
                    break
                }
                val (feed, items) = try {
                    result.get()
                } catch (_: java.util.concurrent.ExecutionException) {
                    failed = true
                    continue
                }
                if (feed.slot != SPOTLIGHT) {
                    byRow[feed.slot] = items
                    labels[feed.slot] = feed.label
                }
                if (items.isNotEmpty() && items.first().kind!=ItemKind.CATEGORY && (featured == null || feed.spotlightPriority > rank)) {
                    featured = items.firstOrNull { it.backdropUrl != null } ?: items.first()
                    source = feed.label
                    rank = feed.spotlightPriority
                }
                if (featured != null) publish(snapshot())
            }
        } finally {
            pool.shutdownNow()
        }
        if (featured==null) {
            featured = byRow.values.firstOrNull { it.isNotEmpty() }?.first()
            if (featured!=null) source = "Provider library"
        }
        return local(section,snapshot().copy(incomplete = failed || featured == null))
    }

    fun enrich(item: MediaItem, includeImages: Boolean = false): MediaItem = detailKey(item)?.let { key ->
        tmdb.title(key.tmdbId, key.imdbId, key.isTv, includeImages)?.let { item.withTmdbDetails(it) }
    } ?: item

    fun animeCollection(label: String,genre: Boolean) =
        (if (genre) aniList.genre(label) else aniList.list(label)).map(::media)

    fun searchMetadata(query: String, isTv: Boolean): List<MediaItem> =
        tmdb.search(query, isTv).map { discoveryItem(it, isTv) }

    private data class DetailKey(val tmdbId: Int?, val imdbId: String?, val isTv: Boolean)

    private fun detailKey(item: MediaItem): DetailKey? {
        if (item.tmdbId == null && item.imdbId == null) return null
        return DetailKey(item.tmdbId, item.imdbId, item.kind != ItemKind.MOVIE)
    }

    private fun media(entry: TraktEntry): MediaItem {
        val title = entry.title
        val kind = if (entry.isShow) ItemKind.SHOW else if (title.series) ItemKind.EPISODE else ItemKind.MOVIE
        return MediaItem(
            title.providerId, title.title, title.subtitle, entry.summary, kind,
            imdbId = title.imdbId, season = title.season, episode = title.episode,
            fromAccount = true, progressPercent = title.progressPercent, tmdbId = entry.tmdbId,
            tags=entry.genres,language=entry.language,certificate=entry.certificate,rating=entry.rating,
            year=title.releaseYear,progressTime=title.updatedAt,released=title.released,network=entry.network,
            anime=title.anime,mapping=title.mapping,lookupSeason=title.lookupSeason,lookupEpisode=title.lookupEpisode,
            absolute=title.absolute,tvdbSeason=title.tvdbSeason,tvdbEpisode=title.tvdbEpisode
        )
    }

    private fun media(entry: AnimeTitle) = MediaItem(
        "anilist:${entry.id}", entry.title, entry.subtitle, entry.description, ItemKind.SHOW,
        tags = entry.genres, fromAccount = true, posterUrl = entry.posterUrl, backdropUrl = entry.backdropUrl,
        total=entry.total,next=entry.next,unaired=entry.unaired,romaji=entry.romaji,malId=entry.malId,
        year=entry.year,airingAt=entry.airingAt,animeFormat=entry.format,animeStatus=entry.status
    )

    private companion object {
        const val SPOTLIGHT = "spotlight"
    }
}

internal fun MediaItem.withTmdbDetails(details: TmdbTitle): MediaItem {
    val episodeDetails = kind == ItemKind.EPISODE
    val subtitle = if (episodeDetails) subtitle else listOf(details.year, details.genres.firstOrNull().orEmpty())
        .filter(String::isNotBlank).joinToString("  ·  ").ifBlank { subtitle }
    return copy(
        description = if (episodeDetails) description else details.overview.ifBlank { description },
        subtitle = subtitle,
        imdbId = imdbId ?: details.imdbId,
        tmdbId = details.id,
        year = year ?: details.year.toIntOrNull(),
        released = if (kind==ItemKind.MOVIE) released ?: details.released else released,
        posterUrl = details.posterUrl ?: posterUrl,
        backdropUrl = details.backdropUrl ?: backdropUrl,
        rating = details.rating.takeUnless { episodeDetails } ?: rating,
        language = details.language ?: language,
        network = network ?: details.network,
        logoUrl = if (episodeDetails) null else details.logoUrl ?: logoUrl,
        tags = (tags + details.genres).distinct()
    )
}
