package tv.onibi.app

import android.content.Context
import org.json.JSONObject

/** Display hints only. Never infer a watched range from an aggregate season count. */
internal data class SeriesHistory(
    val watched: Set<Pair<Int,Int>> = emptySet(),
    val next: Pair<Int,Int>? = null
) {
    companion object {
        fun parse(data: JSONObject): SeriesHistory {
            val watched=mutableSetOf<Pair<Int,Int>>()
            val seasons=data.optJSONArray("seasons")
            for (s in 0 until (seasons?.length() ?: 0)) {
                val row=seasons?.optJSONObject(s) ?: continue
                val season=row.optInt("number",-1).takeIf { it>=0 } ?: continue
                val episodes=row.optJSONArray("episodes") ?: continue
                for (i in 0 until episodes.length()) {
                    val episode=episodes.optJSONObject(i) ?: continue
                    val number=episode.optInt("number").takeIf { it>0 } ?: continue
                    if (episode.opt("completed")==true) watched.add(season to number)
                }
            }
            val next=data.optJSONObject("next_episode")?.let { it.optInt("season") to it.optInt("number") }
                ?.takeIf { it.first>0 && it.second>0 && it !in watched }
            return SeriesHistory(watched,next)
        }
    }
}

internal fun sameTvSeries(show: PlaybackTitle,episode: PlaybackTitle): Boolean =
    episode.series && episode.anime==null && episode.mapping==null && episode.absolute==null &&
        show.imdbId.isNotEmpty() && episode.imdbId==show.imdbId &&
        (show.releaseYear==null || episode.releaseYear==null || show.releaseYear==episode.releaseYear) &&
        (show.tmdbId==null || episode.tmdbId==null || show.tmdbId==episode.tmdbId)

internal fun startingSeason(seasons: List<SeasonDetails>,latest: PlaybackTitle?,history: SeriesHistory): Int {
    val current=seasons.firstOrNull { it.number==latest?.season && it.number>0 }
    if (current!=null && latest?.progressPercent!=null) return current.number
    history.next?.first?.let { n -> if (seasons.any { it.number==n }) return n }
    if (current!=null) {
        if (current.count!=null && current.count==latest?.episode &&
            seasons.any { it.number==current.number+1 }) return current.number+1
        return current.number
    }
    return seasons.first().number
}

/** Only fill art and missing plot text. Preserve the original edition, release state and numbering. */
internal fun addEpisodeArt(rows: List<PlaybackTitle>,stills: List<PlaybackTitle>): List<PlaybackTitle> {
    val candidates=stills.groupBy { it.providerId }
    return rows.map { row ->
        val other=candidates[row.providerId]?.singleOrNull() ?: return@map row
        if (!sameTvSeries(row,other) || row.tmdbId==null || other.tmdbId!=row.tmdbId) return@map row
        val a=row.episodeTmdbId
        val b=other.episodeTmdbId
        if (a!=null && b!=null) {
            if (a!=b) return@map row
        } else {
            val title=searchText(row.title)
            if (title.isBlank() || title==searchText("Episode ${row.episode}") || title!=searchText(other.title)) return@map row
        }
        row.copy(airDate=row.airDate ?: other.airDate,still=row.still ?: other.still,overview=row.overview?.takeIf { it.isNotBlank() } ?: other.overview)
    }
}

internal data class TvSeason(val episodes: List<PlaybackTitle>,val lines: List<EpisodeLine>)

/** The activity passes a selection to the source picker. Browsing here only reads metadata. */
internal class TvEpisodes(
    context: Context,val show: PlaybackTitle,val owner: String?,private val directId: Int?,
    backdrop: String?,private val display: EpisodeDisplay
) {
    private val app=context.applicationContext
    private val trakt=TraktClient(app)
    private val tmdb=TmdbClient(app)
    private val progress=LocalProgress(app,owner)
    private val data=object : LinkedHashMap<Int,List<PlaybackTitle>>(4,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int,List<PlaybackTitle>>?)=size>4
    }
    private val decorated=mutableSetOf<Int>()
    var seasons=emptyList<SeasonDetails>()
        private set
    private var history=SeriesHistory()
    private var titleArt=backdrop

    fun current()=owner==trakt.connectionKey()
    private fun check() {
        if (Thread.currentThread().isInterrupted || !current()) throw InterruptedException()
    }

    fun open(): Int {
        check()
        val raw=if (directId!=null) tmdb.seasonDetails(directId) else trakt.seasonDetails(show,owner)
        seasons=orderedSeasons(raw,display.showSpecials)
        if (seasons.isEmpty()) throw ServiceError("No seasons were listed for this title.")
        check()
        val account=owner
        if (account!=null && directId==null) {
            history=runCatching { trakt.episodeHistory(show,account) }.getOrDefault(SeriesHistory())
        }
        check()
        val latest=progress.latest(true).firstOrNull { sameTvSeries(show,it) }
        return if (display.autoFocus) startingSeason(seasons,latest,history) else seasons.first().number
    }

    fun read(n: Int): TvSeason {
        check()
        val rows=data[n] ?: run {
            val result=if (directId!=null) tmdb.episodes(directId,show,n,true) else trakt.episodes(show,n,owner)
            val unique=result.filter { it.season==n && it.imdbId==show.imdbId }
                .groupBy { it.providerId }.values.mapNotNull { it.singleOrNull() }.sortedBy { it.episode }
            check()
            if (unique.isNotEmpty()) {
                data[n]=unique
                decorated.remove(n)
                progress.remember(unique,seasons.map { it.number })
            }
            unique
        }
        return render(n,rows)
    }

    fun enrich(n: Int): TvSeason? {
        check()
        val rows=data[n] ?: return null
        if (directId!=null || !tmdb.connected || n in decorated ||
            (!display.artwork && (!display.synopsis || rows.none { it.overview.isNullOrBlank() }))) return null
        val id=show.tmdbId?.takeIf { it>0 } ?: return null
        if (titleArt==null && display.artwork) {
            val title=runCatching { tmdb.title(id,show.imdbId,true) }.getOrNull()
            if (title!=null) {
                if (title.id!=id || (title.imdbId!=null && title.imdbId!=show.imdbId)) return null
                titleArt=title.backdropUrl ?: title.posterUrl
            }
        }
        check()
        val pictures=tmdb.episodes(id,show,n,true)
        check()
        val merged=addEpisodeArt(rows,pictures)
        data[n]=merged
        decorated.add(n)
        return render(n,merged)
    }

    private fun render(n: Int,rows: List<PlaybackTitle>): TvSeason {
        check()
        val poster=titleArt ?: seasons.firstOrNull { it.number==n }?.poster
        val lines=rows.map { t ->
            val number=requireNotNull(t.episode)
            val percent=progress.read(t)
            val watched=t.released!=false && percent==null && (progress.decision(t) ?: (progress.finished(t) || (n to number) in history.watched))
            EpisodeLine(t.providerId,number,t.title,n,t.overview,t.still,poster,
                percent=percent,watched=watched,upcoming=t.released==false,airDate=t.airDate)
        }
        val anchor=progress.nextEpisode(rows)?.providerId
        val resume=lines.firstOrNull { it.key==anchor && it.progress!=null && !it.upcoming }
        val remote=lines.firstOrNull { history.next==(n to it.number) && !it.upcoming && !it.watched }
        val local=lines.firstOrNull { it.key==anchor && !it.upcoming && !it.watched }
        val current=resume ?: remote ?: local ?: lines.firstOrNull { !it.upcoming && !it.watched }
        check()
        return TvSeason(rows,lines.map { if (it===current) it.copy(current=true) else it })
    }
}
