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
    fun homeRow(row: MediaRow): MediaRow? {
        val name = row.title
        if (row.items.firstOrNull()?.kind == ItemKind.SEARCH) return row
        if (name == "Genres" || name == "Genres & Tags") {
            val genres = rows.values.flatten().flatMap { it.tags }.distinct().sorted()
            return if (genres.isEmpty()) null else row.copy(items = genres.map {
                MediaItem("genre:$it", it, "Browse collection", "From the current shelves",
                    ItemKind.CATEGORY, listOf(it))
            })
        }
        val items = rows[name] ?: return null
        return row.copy(title = labels[name] ?: name, items = items)
    }
}

internal fun discoveryItem(details: TmdbTitle, isTv: Boolean): MediaItem {
    val kind = if (isTv) ItemKind.SHOW else ItemKind.MOVIE
    return MediaItem("tmdb:${kind.name}:${details.id}", details.title, "", "", kind, fromAccount = true)
        .withTmdbDetails(details)
}

internal class ConnectedShelfLoader(context: Context) {
    private val trakt = TraktClient(context)
    private val aniList = AniListClient(context)
    private val tmdb = TmdbClient(context)
    val metadataConnection: String? get() = tmdb.connectionKey()

    fun connectionKey(section: String): String? = when (section) {
        "tv", "movies" -> {
            val account = trakt.connectionKey()
            val metadata = tmdb.connectionKey()
            if (account == null && metadata == null) null else "${account.orEmpty()}/${metadata.orEmpty()}"
        }
        "anime-otaku" -> "anime/${aniList.connectionKey().orEmpty()}"
        else -> null
    }

    private class Feed(
        val slot: String, val label: String = slot, val spotlightPriority: Int = 0,
        val cached: (() -> List<MediaItem>)? = null,
        val load: () -> List<MediaItem>
    )

    private fun feeds(section: String): List<Feed> = buildList {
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
        if (account) {
            fun list(name: String) = (if (tv) trakt.shows(name) else trakt.movies(name)).map(::media)
            add(Feed(SPOTLIGHT, if (tv) "Trakt Trending Recent" else "Trakt Top 10 Box Office", 3) {
                list(if (tv) "trending" else "box_office")
            })
            add(Feed(recommended) { list("recommended") })
            add(Feed(if (tv) "In Progress Episodes" else "In Progress") { list("progress") })
            add(Feed(if (tv) "TV Shows Watchlist" else "Movies Watchlist") { list("watchlist") })
            if (!tv && !public) add(Feed("Trending Recent") { list("trending") })
        }
    }

    /** Publish completed rows without waiting for the slowest account or a second metadata batch. */
    fun fetch(section: String, cached: ConnectedShelves?, publish: (ConnectedShelves) -> Unit): ConnectedShelves {
        val calls = feeds(section)
        val pool = Executors.newFixedThreadPool(3)
        val queue = ExecutorCompletionService<Pair<Feed, List<MediaItem>>>(pool)
        val byRow = cached?.rows.orEmpty().toMutableMap()
        val labels = cached?.labels.orEmpty().toMutableMap()
        var featured = cached?.spotlight
        var source = cached?.source.orEmpty()
        var rank = 0
        var failed = false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(24)
        fun snapshot() = ConnectedShelves(featured, byRow.toMap(), labels.toMap(), source, failed)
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
                if (items.isNotEmpty() && (featured == null || feed.spotlightPriority > rank)) {
                    featured = items.firstOrNull { it.backdropUrl != null } ?: items.first()
                    source = feed.label
                    rank = feed.spotlightPriority
                }
                if (featured != null) publish(snapshot())
            }
        } finally {
            pool.shutdownNow()
        }
        return snapshot().copy(incomplete = failed || featured == null)
    }

    fun enrich(item: MediaItem, includeImages: Boolean = false): MediaItem = detailKey(item)?.let { key ->
        tmdb.title(key.tmdbId, key.imdbId, key.isTv, includeImages)?.let { item.withTmdbDetails(it) }
    } ?: item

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
            fromAccount = true, progressPercent = title.progressPercent, tmdbId = entry.tmdbId
        )
    }

    private fun media(entry: AnimeTitle) = MediaItem(
        "anilist:${entry.id}", entry.title, entry.subtitle, entry.description, ItemKind.SHOW,
        tags = entry.genres, fromAccount = true, posterUrl = entry.posterUrl, backdropUrl = entry.backdropUrl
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
        posterUrl = details.posterUrl ?: posterUrl,
        backdropUrl = details.backdropUrl ?: backdropUrl,
        rating = details.rating.takeUnless { episodeDetails },
        logoUrl = if (episodeDetails) null else details.logoUrl ?: logoUrl,
        tags = (tags + details.genres).distinct()
    )
}
