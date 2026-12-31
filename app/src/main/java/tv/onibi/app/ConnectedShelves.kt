package tv.onibi.app

import android.content.Context
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object ShelfChanges {
    private val anime=java.util.concurrent.atomic.AtomicLong()
    private val other=java.util.concurrent.atomic.AtomicLong()
    @Volatile var listener: ((Boolean)->Unit)?=null
    fun version(section: String)=(if (section=="anime-otaku") anime else other).get()
    fun changed(animeSection: Boolean) {
        (if (animeSection) anime else other).incrementAndGet()
        if (listener!=null) android.os.Handler(android.os.Looper.getMainLooper()).post { listener?.invoke(animeSection) }
    }
}

internal data class ConnectedShelves(
    val spotlight: MediaItem? = null,
    val rows: Map<String, List<MediaItem>> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val source: String = "",
    val incomplete: Boolean = false,
    val tvProgress: TraktTvProgress = TraktTvProgress(),
    val featured: List<MediaItem> = emptyList(),
    val additionalAnime: Set<String> = emptySet()
) {
    fun animePreview(row:MediaRow,slot:String):MediaRow {
        val personal=slot in setOf("Plan to Watch","Current","On Hold","Rewatching","Next Up") && labels[slot]!="Top Rated"
        val capped=personal && row.items.size>20
        val sample=if(capped) row.copy(items=row.items.take(20)) else row
        if (!capped && slot !in additionalAnime && slot!=HomeCollections.CALENDAR) return sample
        return sample.withCatalogue("anime-otaku",slot,labels[slot])
    }
    private val catalogue by lazy { HomeCollections.titles(rows.values.asSequence().flatten()) }
    fun homeRow(row: MediaRow,section: String?=null): MediaRow? {
        val name = row.title
        if (row.items.firstOrNull()?.kind == ItemKind.SEARCH) return row
        if (name==HomeCollections.STUDIOS) {
            val studios=(HomeCollections.row(name,catalogue,section).orEmpty()+rows[name].orEmpty())
                .distinctBy { it.id }.sortedBy { it.title.lowercase() }
            return if (studios.isEmpty()) null else row.copy(items=studios)
        }
        HomeCollections.row(name,catalogue,section)?.let { list ->
            val all=if (name==HomeCollections.RATINGS)
                (rows[name].orEmpty()+list).distinctBy { traktFilter(it) } else list
            return if (all.isEmpty()) null else row.copy(items=all)
        }
        if (name in listOf("Genres","Genres & Tags","Anime Genres")) {
            val tags=catalogue.flatMap { it.tags }
            if (name!="Genres") {
                // Keep AniList's genres and a small set of broad, non-spoiler themes.
                // Prefer a real genre over a tag with the same name.
                val themes=setOf("Isekai","School","Coming of Age","Super Power","Time Travel","Historical",
                    "Martial Arts","Space","Military","Vampire","Survival","Cyberpunk","Detective","Samurai")
                val directory=rows[name].orEmpty()
                val genres=directory.filter { it.id.startsWith("genre:") }.ifEmpty {
                    listOf("Action","Adventure","Comedy","Drama","Ecchi","Fantasy","Horror","Mahou Shoujo","Mecha",
                        "Music","Mystery","Psychological","Romance","Sci-Fi","Slice of Life","Sports","Supernatural",
                        "Thriller").map { MediaItem("genre:$it",it,"Genre","Browse $it titles",ItemKind.CATEGORY,listOf(it)) }
                }
                val choices=genres+directory.filter { it.id.startsWith("tag/") && it.title in themes }
                return row.copy(items=choices.distinctBy { searchText(it.title) }.sortedBy { it.title.lowercase() })
            }
            val genres=run {
                    val tv=section?.let { it=="tv" } ?: (row.items.firstOrNull()?.id?.startsWith("movies-")!=true)
                    val extra=if (tv) listOf("Horror","History","Music","Romance","Thriller","Anime","Sport","Biography","Crime","Mini Series")
                        else listOf("Sport","Biography","Anime")
                    (CatalogueBrands.genres(tv)+tags+extra).distinctBy {
                        CatalogueBrands.genre(it,tv)?.toString() ?: it.lowercase()
                    }.sorted()
                }
            val choices=genres.map {
                MediaItem("genre:$it", it, "Browse collection", "Browse $it titles",ItemKind.CATEGORY, listOf(it))
            }
            val combined=run {
                // Keep TMDb's native categories. Trakt also lists separate, more
                // specific genres (e.g. Action, Adventure and Mini-Series).
                val native=CatalogueBrands.genres(section=="tv").toSet()
                (choices.filter { it.title in native }+rows[name].orEmpty()+choices)
                    .distinctBy { searchText(it.title) }.sortedBy { it.title.lowercase() }
            }
            return if (combined.isEmpty()) null else row.copy(items=combined)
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
    private val refreshLock = Any()
    private var lastHistory = mutableMapOf<String,Long>()
    val trakt = TraktClient(context)
    val aniList = AniListClient(context)
    val tmdb = TmdbClient(context)
    private val tvProviders by lazy { Directory.bundled(app,true) }
    private val movieProviders by lazy { Directory.bundled(app,false) }
    val metadataConnection: String? get() = tmdb.connectionKey()

    fun connectionKey(section: String): String? = when (section) {
        "tv", "movies" -> {
            val account = trakt.connectionKey()
            val metadata = tmdb.connectionKey()
            if (account==null && metadata==null) null else "${account.orEmpty()}/${metadata.orEmpty()}"
        }
        "anime-otaku" -> "anime/${aniList.connectionKey().orEmpty()}/${trakt.connectionKey().orEmpty()}"
        else -> null
    }

    private class Feed(
        val slot: String, val label: String = slot, val spotlightPriority: Int = 0,
        val cached: (() -> List<MediaItem>)? = null,
        val progress: (() -> TraktTvProgress)? = null,
        val additional: () -> Boolean = { false },
        val load: () -> List<MediaItem>
    )

    private fun feeds(section: String): List<Feed> = buildList {
        if (section == "anime-otaku") {
            fun chart(slot:String,query:String,label:String=slot,rank:Int=0) {
                var more=false
                add(Feed(slot,label,rank,additional={ more }) {
                    aniList.list(query) { more=it }.map(::media)
                })
            }
            val signedIn = aniList.connected
            if (signedIn) {
                // Next Up and Current are two views of the same AniList query.
                val current by lazy { aniList.personal("Current") }
                add(Feed("Next Up") {
                    current.mapNotNull { item ->
                        val n=item.next ?: return@mapNotNull null
                        if (n>(item.total ?: 10000) || n>=(item.unaired ?: 10001) ||
                            item.status=="NOT_YET_RELEASED" || item.format=="MOVIE") null
                        else media(item.copy(subtitle="Next episode $n"))
                    }
                })
                add(Feed("Current") { current.map(::media) })
            }
            chart("Airing This Season","Airing This Season",rank=1)
            chart("Anime Trending","Trending","Trending on AniList",2)
            add(Feed(SPOTLIGHT,"Trending This Year",3) { aniList.list("Trending This Year").map(::media) })
            if (signedIn) {
                for (label in listOf("Rewatching","Plan to Watch","On Hold")) add(Feed(label) {
                    val all=aniList.personal(label).map(::media)
                    if (label=="Plan to Watch" && all.size>20) all.shuffled() else all
                })
            } else chart("Current","Top Rated","Top Rated")
            add(Feed("Genres & Tags") { aniList.directory() })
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
        if (public) add(Feed("Providers") { tmdb.providerDirectory(app,tv) })
        val owner = trakt.connectionKey()
        val store = LocalProgress(app,owner)
        val progressSlot = if (tv) "In Progress Episodes" else "In Progress"
        add(Feed(progressSlot,cached={ store.continuing(tv).map(::progressCard) }) {
            pausedItems(tv,owner,store)
        })
        if (tv) {
            if (owner!=null) add(Feed("In Progress",progress={ trakt.tvProgress(owner) }) { emptyList() })
            add(Feed("Next Episodes",cached={ store.upcoming().map(::progressCard) }) {
                if (owner!=null) recentHistory(store,owner,true)
                store.upcoming().map(::progressCard)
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
        add(Feed("Genres") { trakt.filterDirectory(tv,true) })
        add(Feed(HomeCollections.RATINGS) { trakt.filterDirectory(tv,false) })
    }

    private fun pausedItems(tv: Boolean,owner: String?,store: LocalProgress): List<MediaItem> {
        if (owner==null) return store.continuing(tv).map(::progressCard)
        val records=if (tv) trakt.pausedEpisodes(owner) else trakt.movies("progress").map(::media)
        if (trakt.connectionKey()!=owner) throw ServiceError("Trakt account changed.")
        store.importPauses(records.mapNotNull { it.playbackTitle() })
        if (!tv) runCatching { recentHistory(store,owner,false) }
        val history=store.latest(tv).filter { it.forTrakt }
        val known=history.mapTo(hashSetOf()) { it.providerId }
        return (history.filter { it.progressPercent!=null }.map(::progressCard) + records.filterNot { it.id in known })
            .distinctBy { it.id }.sortedByDescending { it.progressTime }
    }

    /** Browse Trakt uses the same episode, show and next-up rules as the TV shelves. */
    fun tvCollection(slot: String,owner: String): Pair<List<MediaItem>,Boolean> {
        val store=LocalProgress(app,owner)
        val paused=pausedItems(true,owner,store)
        if (slot=="In Progress Episodes") return paused to false
        val remote=trakt.tvProgress(owner)
        if (owner!=trakt.connectionKey()) throw ServiceError("Trakt account changed.")
        val rows=local("tv",ConnectedShelves(rows=mapOf("In Progress Episodes" to paused),tvProgress=remote)).rows
        return rows[slot].orEmpty() to remote.partial
    }

    private fun recentHistory(store: LocalProgress,owner: String,tv: Boolean) {
        val id = "$owner/$tv"
        val previous = synchronized(refreshLock) { lastHistory[id] }
        if (previous == null || epochNow()-previous>=300) {
            val entries = if (tv) trakt.shows("history") else trakt.movies("history")
            entries.forEach { store.importRemote(it.title,true) }
            synchronized(refreshLock) { lastHistory[id] = epochNow() }
        }
    }

    private fun progressCard(t: PlaybackTitle) = media(TraktEntry(t,false,Edition.label(t),t.tmdbId))
    fun local(section: String,source: ConnectedShelves): ConnectedShelves {
        if (section=="anime-otaku") {
            val mapped=LocalProgress(app).latest(true).mapNotNull { t ->
                val id=t.anime ?: return@mapNotNull null
                val n=t.absolute ?: return@mapNotNull null
                AnimeProgress.Recent(id,n,Edition.name(t),t.updatedAt ?: 0L,t.progressPercent)
            }
            val history=(mapped+AnimeProgress(app).recent()).sortedByDescending { it.at }.distinctBy { it.id to it.number }
            val rows=source.rows.toMutableMap()
            rows.remove("Anime In Progress Episodes")
            rows.remove("Anime Most Watched")
            val available=rows.values.flatten().associateBy { it.id }
            fun card(mark: AnimeProgress.Recent): MediaItem {
                val key="anilist:${mark.id}"
                return available[key] ?: MediaItem(key,mark.title.ifBlank { "AniList #${mark.id}" },
                    "","Open this AniList entry to continue.",ItemKind.SHOW,fromAccount=true)
            }
            rows["Anime In Progress Episodes"]=history.filter { it.percent!=null }.distinctBy { it.id }.map {
                card(it).copy(subtitle="Episode ${it.number}",progressPercent=it.percent,progressTime=it.at,
                    absolute=it.number)
            }
            val active=history.distinctBy { it.id }.mapNotNull { mark ->
                val prior=card(mark)
                if ((prior.progressTime ?: 0L)>mark.at) return@mapNotNull null
                val next=maxOf(prior.next ?: 1,mark.number+if (mark.percent==null) 1 else 0)
                if (prior.total?.let { next>it }==true) null else
                    prior.copy(next=next,progressTime=mark.at,progressPercent=mark.percent.takeIf { next==mark.number })
            }
            if (active.isNotEmpty() && aniList.connected) {
                val recent=active.filter { it.progressTime!=null && System.currentTimeMillis()-it.progressTime<120_000L }
                rows["Current"]=(recent+rows["Current"].orEmpty()).distinctBy { it.id }
                rows["Next Up"]=(recent.filter { it.animeFormat!="MOVIE" && (it.unaired ?: 10001)>(it.next ?: 0) }
                    .map { it.copy(subtitle="Next episode ${it.next}") }+rows["Next Up"].orEmpty()).distinctBy { it.id }
            }
            val labels=source.labels+
                ("Anime In Progress Episodes" to "Continue watching")
            val local=rows["Anime In Progress Episodes"]?.firstOrNull()
            return source.copy(rows=rows,labels=labels,spotlight=source.spotlight ?: local)
        }
        val tv = section=="tv"
        val store = LocalProgress(app)
        val rows = source.rows.toMutableMap()
        val slot = if (tv) "In Progress Episodes" else "In Progress"
        val history = store.latest(tv).filter { it.forTrakt }
        val recorded=history.mapTo(hashSetOf()) { it.providerId }
        val existing=rows[slot].orEmpty().filterNot { it.id in recorded }
        rows[slot]=(history.filter { it.progressPercent!=null }.map(::progressCard)+existing)
            .distinctBy { it.id }.sortedByDescending { it.progressTime }
        if (tv) {
            val finished=history.filter { it.progressPercent==null && store.finished(it) }.mapTo(hashSetOf()) { it.providerId }
            tvRows(rows,source.tvProgress,store.upcoming().map(::progressCard),finished)
        }
        return source.copy(rows=rows)
    }

    /** Publish completed rows without waiting for the slowest account or a second metadata batch. */
    fun fetch(section: String, cached: ConnectedShelves?, personalOnly: Boolean=false,publish: (ConnectedShelves) -> Unit): ConnectedShelves {
        val hidden = HomeLayout(app).hidden(section)
        val calls = feeds(section).filter { !personalOnly || (it.spotlightPriority==0 && it.slot !in setOf("Networks","Providers","Genres","Genres & Tags",HomeCollections.STUDIOS,HomeCollections.RATINGS)) }.filter { it.slot !in hidden ||
            (section=="tv" && it.slot=="In Progress Episodes" && "In Progress" !in hidden) ||
            (it.progress!=null && "Next Episodes" !in hidden) }
        val pool = Executors.newFixedThreadPool(3)
        val queue = ExecutorCompletionService<Triple<Feed,List<MediaItem>,TraktTvProgress?>>(pool)
        var progress=cached?.tvProgress ?: TraktTvProgress()
        val localStore=if (section=="tv") LocalProgress(app) else null
        val finished=localStore?.latest(true).orEmpty().filter { it.forTrakt && it.progressPercent==null && localStore?.finished(it)==true }.mapTo(hashSetOf()) { it.providerId }
        var localEpisodes=localStore?.upcoming().orEmpty().map(::progressCard)
        val additional=cached?.additionalAnime.orEmpty().toMutableSet()
        val byRow = cached?.rows.orEmpty().toMutableMap()
        if (section in setOf("tv","movies") && tmdb.connected)
            byRow.putIfAbsent("Providers",if (section=="tv") tvProviders else movieProviders)
        if (section=="tv" || section=="movies") {
            Directory.bundledFilters(app,section=="tv").forEach { (slot,entries) ->
                if (slot !in hidden) byRow.putIfAbsent(slot,entries)
            }
        }
        if (section=="tv" && "Networks" !in hidden) {
            byRow["Networks"]=NetworkDirectory.load(app)
            if (!personalOnly) NetworkDirectory.refresh(app,trakt)
        }
        val labels = cached?.labels.orEmpty().toMutableMap()
        var featured = cached?.spotlight
        var picks = cached?.featured.orEmpty()
        var source = cached?.source.orEmpty()
        var rank = if (personalOnly) Int.MAX_VALUE else 0
        var failed = false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(24)
        fun snapshot(): ConnectedShelves {
            val active = byRow.toMutableMap()
            if (section=="tv") tvRows(active,progress,localEpisodes,finished)
            return ConnectedShelves(featured,active,labels.toMap(),source,failed,progress,picks,additional.toSet())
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
                        picks=items
                    }
                }
                if (featured != null) publish(snapshot())
            }
            calls.forEach { feed -> queue.submit { Triple(feed,feed.load(),feed.progress?.invoke()) } }
            for (index in calls.indices) {
                val result = queue.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                if (result == null) {
                    failed = true
                    break
                }
                val (feed, loaded, tvResult) = try {
                    result.get()
                } catch (_: java.util.concurrent.ExecutionException) {
                    failed = true
                    continue
                }
                if (tvResult!=null) {
                    if (tvResult.partial) failed=true
                    progress=if (!tvResult.partial) tvResult else tvResult.copy(
                        shows=(tvResult.shows+progress.shows).distinctBy { it.seriesKey() },
                        next=(tvResult.next+progress.next).distinctBy { it.seriesKey() })
                }
                if (section=="tv" && feed.slot=="Next Episodes") localEpisodes=loaded
                val items = tvResult?.shows ?: loaded
                if(feed.additional()) additional.add(feed.slot) else additional.remove(feed.slot)
                if (feed.slot != SPOTLIGHT) {
                    byRow[feed.slot] = if (feed.slot=="Genres" || feed.slot==HomeCollections.RATINGS)
                        (items+byRow[feed.slot].orEmpty()).distinctBy { it.id } else items
                    labels[feed.slot] = feed.label
                }
                if (items.isNotEmpty() && items.first().kind!=ItemKind.CATEGORY && (featured == null || feed.spotlightPriority > rank)) {
                    featured = items.firstOrNull { it.backdropUrl != null } ?: items.first()
                    source = feed.label
                    picks=items
                    rank = feed.spotlightPriority
                }
                if (featured != null) publish(snapshot())
            }
        } finally {
            pool.shutdownNow()
        }
        if (featured==null) {
            picks=byRow.values.firstOrNull { it.firstOrNull()?.kind in setOf(ItemKind.SHOW,ItemKind.MOVIE,ItemKind.EPISODE) }.orEmpty()
            featured=picks.firstOrNull()
            if (featured!=null) source = "Library"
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

    fun media(entry: TraktEntry): MediaItem {
        val title = entry.title
        val kind = if (entry.isShow) ItemKind.SHOW else if (title.series) ItemKind.EPISODE else ItemKind.MOVIE
        return MediaItem(
            title.providerId.ifBlank { "tmdb:${kind.name}:${entry.tmdbId}" }, title.title, title.subtitle, entry.summary, kind,
            imdbId = title.imdbId.takeIf { it.isNotBlank() }, season = title.season, episode = title.episode,
            fromAccount = true, progressPercent = title.progressPercent, tmdbId = entry.tmdbId,
            posterUrl=entry.poster,tags=entry.genres,language=entry.language,certificate=entry.certificate,rating=entry.rating,
            year=title.releaseYear,progressTime=title.updatedAt,released=title.released,network=entry.network,
            anime=title.anime,mapping=title.mapping,lookupSeason=title.lookupSeason,lookupEpisode=title.lookupEpisode,
            absolute=title.absolute,tvdbSeason=title.tvdbSeason,tvdbEpisode=title.tvdbEpisode
        )
    }

    fun media(entry: AnimeTitle) = MediaItem(
        "anilist:${entry.id}", entry.title, entry.subtitle, entry.description, ItemKind.SHOW,
        tags = entry.genres, fromAccount = true, posterUrl = entry.posterUrl, backdropUrl = entry.backdropUrl,
        total=entry.total,next=entry.next,unaired=entry.unaired,romaji=entry.romaji,malId=entry.malId,
        year=entry.year,airingAt=entry.airingAt,animeFormat=entry.format,animeStatus=entry.status,studios=entry.studios,
        rating=entry.rating,progressTime=entry.progressAt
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

internal fun List<MediaItem>.titleCount()=size-if(lastOrNull()?.let { it.kind==ItemKind.CATEGORY && it.title=="View all" }==true) 1 else 0
internal fun List<MediaItem>.alphabetical()=sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER,MediaItem::title).thenBy { it.id })
