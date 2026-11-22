package tv.onibi.app

import android.content.Context
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class ConnectedShelves(val spotlight: MediaItem?, val rows: Map<String, List<MediaItem>>)

internal class ConnectedShelfLoader(context: Context) {
    private val trakt = TraktClient(context)
    private val aniList = AniListClient(context)
    private val tmdb = TmdbClient(context)
    val metadataConnection: String? get() = tmdb.connectionKey()

    fun connectionKey(section: String): String? = when (section) {
        "tv", "movies" -> trakt.connectionKey()?.let { "$it/${tmdb.connectionKey().orEmpty()}" }
        "anime-otaku" -> aniList.connectionKey()
        else -> null
    }

    fun fetch(section: String): ConnectedShelves {
        val calls = when (section) {
            "tv" -> mapOf(
                SPOTLIGHT to { trakt.shows("trending").map(::media) },
                "TV Shows Recommended" to { trakt.shows("recommended").map(::media) },
                "In Progress Episodes" to { trakt.shows("progress").map(::media) },
                "TV Shows Watchlist" to { trakt.shows("watchlist").map(::media) }
            )
            "movies" -> mapOf(
                SPOTLIGHT to { trakt.movies("box_office").map(::media) },
                "Trending Recent" to { trakt.movies("trending").map(::media) },
                "Movies Recommended" to { trakt.movies("recommended").map(::media) },
                "In Progress" to { trakt.movies("progress").map(::media) },
                "Movies Watchlist" to { trakt.movies("watchlist").map(::media) }
            )
            "anime-otaku" -> listOf("Airing This Season", "Next Up", "Current", "Rewatching", "Plan to Watch")
                .associateWith { label -> { aniList.list(label).map(::media) } } +
                (SPOTLIGHT to { aniList.list("Trending This Year").map(::media) })
            else -> emptyMap()
        }
        val pool = Executors.newFixedThreadPool(3)
        val found = try {
            val results = pool.invokeAll(calls.map { (label, fetch) ->
                Callable { label to fetch() }
            }, 22, TimeUnit.SECONDS)
            results.mapNotNull { runCatching { it.get() }.getOrNull() }.toMap()
        } finally {
            pool.shutdownNow()
        }
        val spotlight = found[SPOTLIGHT]?.firstOrNull()
        val rows = found.filterKeys { it != SPOTLIGHT }
        if (section == "anime-otaku" || !tmdb.connected) return ConnectedShelves(spotlight, rows)

        val targets = (listOfNotNull(spotlight) + rows.values.flatMap { it.take(4) })
            .mapNotNull(::detailKey).distinct()
            .take(16)
        val metadata = fetchDetails(targets)
        fun merge(item: MediaItem): MediaItem =
            metadata[detailKey(item)]?.let { item.withTmdbDetails(it) } ?: item
        return ConnectedShelves(spotlight?.let(::merge), rows.mapValues { (_, items) -> items.map(::merge) })
    }

    fun enrich(item: MediaItem): MediaItem = detailKey(item)?.let { key ->
        tmdb.title(key.tmdbId, key.imdbId, key.isTv)?.let { item.withTmdbDetails(it) }
    } ?: item

    fun searchMetadata(query: String, isTv: Boolean): List<MediaItem> = tmdb.search(query, isTv).map { details ->
        val kind = if (isTv) ItemKind.SHOW else ItemKind.MOVIE
        MediaItem(
            "tmdb:${kind.name}:${details.id}", details.title, "", "", kind, fromAccount = true
        ).withTmdbDetails(details)
    }

    private data class DetailKey(val tmdbId: Int?, val imdbId: String?, val isTv: Boolean)

    private fun detailKey(item: MediaItem): DetailKey? {
        if (item.tmdbId == null && item.imdbId == null) return null
        return DetailKey(item.tmdbId, item.imdbId, item.kind != ItemKind.MOVIE)
    }

    private fun fetchDetails(
        targets: List<DetailKey>
    ): Map<DetailKey, TmdbTitle> {
        if (targets.isEmpty()) return emptyMap()
        val workers = Executors.newFixedThreadPool(4)
        return try {
            workers.invokeAll(targets.map { key ->
                Callable { tmdb.title(key.tmdbId, key.imdbId, key.isTv)?.let { key to it } }
            }, 14, TimeUnit.SECONDS).mapNotNull { runCatching { it.get() }.getOrNull() }.toMap()
        } finally {
            workers.shutdownNow()
        }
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
        "anilist:${entry.id}", entry.title, entry.subtitle, entry.description, ItemKind.SHOW, fromAccount = true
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
        posterUrl = details.posterUrl,
        backdropUrl = details.backdropUrl,
        rating = details.rating.takeUnless { episodeDetails },
        tags = (tags + details.genres).distinct()
    )
}
