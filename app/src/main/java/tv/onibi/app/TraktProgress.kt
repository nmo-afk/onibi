package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject

internal class TraktEndpointUnavailable : ServiceError("Trakt does not offer this progress list.")

/** Finish a coherent snapshot or leave the previous one in place. Decode each page before reading the next. */
internal fun <T> traktPages(path: String, request: (String)->OnibiHttp.Response, decode: (JSONArray)->List<T>): List<T> {
    val items = mutableListOf<T>()
    val separator = if ('?' in path) '&' else '?'
    val hashes = mutableSetOf<String>()
    var count = 0
    for (page in 1..200) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val reply = request("$path${separator}page=$page&limit=100")
        if (reply.pageNumber!=null && reply.pageNumber!=page) throw ServiceError("Trakt returned the wrong page.")
        val rows = runCatching { JSONArray(reply.body) }.getOrNull()
            ?: throw ServiceError("Invalid Trakt progress page.")
        if (rows.length()>0 && !hashes.add(opaque(reply.body))) throw ServiceError("Trakt repeated a progress page.")
        count+=rows.length()
        val more = when {
            reply.pageCount!=null -> page<reply.pageCount
            reply.itemCount!=null -> count<reply.itemCount
            else -> rows.length()==(reply.pageLimit?.takeIf { it>0 } ?: 100)
        }
        if (rows.length()==0 && more) throw ServiceError("A Trakt progress page was missing.")
        items+=decode(rows)
        if (!more) {
            if (reply.itemCount!=null && count<reply.itemCount) throw ServiceError("Trakt returned incomplete progress.")
            return items
        }
    }
    throw ServiceError("Trakt progress exceeded the page safety limit.")
}

internal enum class TvFeed { WATCHED, UP_NEXT, PAUSED, LEGACY }
internal data class TraktSeriesProgress(val show: MediaItem,val next: MediaItem?)
internal data class TraktTvProgress(
    val shows: List<MediaItem> = emptyList(),
    val next: List<MediaItem> = emptyList(),
    val partial: Boolean = false
) {
    companion object {
        fun from(watched: List<TraktSeriesProgress>,upNext: List<TraktSeriesProgress>,partial: Boolean=false): TraktTvProgress {
            val shows=(watched+upNext).map { it.show }.distinctBy { it.id }.sortedByDescending { it.progressTime }
            val next=(upNext+watched).mapNotNull { it.next }.distinctBy { it.seriesKey() }
            return TraktTvProgress(shows,next,partial)
        }
    }
}

internal fun MediaItem.seriesKey() = imdbId ?: tmdbId?.let { "tmdb/$it" } ?: id.removePrefix("show/").substringBefore(':')

private fun JSONObject.count(name: String) = (opt(name) as? Number)?.let {
    it.toInt().takeIf { n -> n>=0 && n.toDouble()==it.toDouble() }
}

private fun watchedCount(record: JSONObject): Int? {
    val seasons=record.optJSONArray("seasons") ?: return null
    val seen=mutableSetOf<Pair<Int,Int>>()
    for (i in 0 until seasons.length()) {
        val season=seasons.optJSONObject(i) ?: continue
        val number=season.optInt("number")
        if (number<=0) continue
        val episodes=season.optJSONArray("episodes") ?: continue
        for (j in 0 until episodes.length()) {
            val ep=episodes.optJSONObject(j) ?: continue
            val n=ep.optInt("number")
            if (n>0 && ep.optInt("plays")>0) seen+=number to n
        }
    }
    return seen.size
}

/** A series with watched episodes can be active without a single partially played file. */
internal fun parseTvPage(rows: JSONArray,feed: TvFeed): List<TraktSeriesProgress> {
    val result=mutableListOf<TraktSeriesProgress>()
    var recognized=0
    for (i in 0 until rows.length()) {
        val record=rows.optJSONObject(i) ?: continue
        val series=record.optJSONObject("show") ?: continue
        val ids=series.optJSONObject("ids") ?: continue
        val imdb=(ids.opt("imdb") as? String)?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) }
        val tmdb=ids.optInt("tmdb").takeIf { it>0 }
        val key=imdb ?: tmdb?.let { "tmdb/$it" } ?: ids.optLong("trakt").takeIf { it>0 }?.let { "trakt/$it" } ?: continue
        val name=(series.opt("title") as? String)?.cleanLabel(200)?.takeIf { it.isNotBlank() } ?: continue
        val progress=record.optJSONObject("progress") ?: record
        val next=record.optJSONObject("episode") ?: progress.optJSONObject("next_episode")
            ?: record.optJSONObject("next_episode") ?: record.optJSONObject("up_next")
            ?: progress.optJSONObject("episode")
        val completed=if (feed==TvFeed.LEGACY) watchedCount(record)
            else progress.count("completed") ?: progress.count("completed_episodes")
        val airedCount=progress.count("aired") ?: series.count("aired_episodes")
        val file=feed==TvFeed.UP_NEXT || feed==TvFeed.PAUSED
        if (file && next==null) continue
        if (!file) {
            if (completed==null || airedCount==null) continue
            recognized++
            if (completed==0 || completed>=airedCount) continue
        } else recognized++
        if (record.optBoolean("hidden") || progress.optBoolean("hidden") || progress.opt("completed")==true) continue
        val paused=if (feed==TvFeed.PAUSED) record.optDouble("progress").takeIf { it>0 && it<100 } ?: continue else null
        val year=series.optInt("year").takeIf { it in 1880..2200 }
        val stamp=if (paused!=null) instantMillis(record.optString("paused_at")) else
            instantMillis(progress.optString("last_watched_at")) ?: instantMillis(record.optString("last_watched_at"))
        val label=if (completed!=null && airedCount!=null) "$completed of $airedCount watched" else year?.toString().orEmpty()
        val show=MediaItem("show/$key",name,label,(series.opt("overview") as? String)?.cleanLabel(400).orEmpty(),
            ItemKind.SHOW,imdbId=imdb,tmdbId=tmdb,fromAccount=true,year=year,progressTime=stamp,
            progressPercent=if (completed!=null && airedCount!=null && completed in 1 until airedCount)
                (100.0*completed/airedCount).coerceIn(1.0,94.0) else null)
        val season=next?.optInt("season") ?: 0
        val number=next?.optInt("number") ?: 0
        val released=next?.let { aired(it.optString("first_aired")) }
        val episode=if (next==null || season<=0 || number<=0 || released==false) null else {
            val title=(next.opt("title") as? String)?.cleanLabel()?.takeIf { it.isNotBlank() } ?: "Episode $number"
            MediaItem("$key:$season:$number",title,"$name  ·  S$season E$number",
                (next.opt("overview") as? String)?.cleanLabel(400).orEmpty(),ItemKind.EPISODE,
                imdbId=imdb,tmdbId=tmdb,season=season,episode=number,year=year,fromAccount=true,
                progressTime=stamp,progressPercent=paused,released=released ?: true.takeIf { paused!=null })
        }
        if (!file || episode!=null) result+=TraktSeriesProgress(show,episode)
    }
    if (rows.length()>0 && recognized==0) throw ServiceError("Trakt returned unrecognized TV progress.")
    return result
}

/** Keep one show card per edition, one next episode per show and every distinct paused file. */
internal fun tvRows(
    rows: MutableMap<String,List<MediaItem>>,remote: TraktTvProgress,
    upcoming: List<MediaItem>, finished: Set<String>
) {
    val paused=rows["In Progress Episodes"].orEmpty().filterNot { it.id in finished }.distinctBy { it.id }
    rows["In Progress Episodes"]=paused
    val pauses=paused.associateBy { it.id }
    val next=(upcoming+remote.next).filterNot { it.id in finished }.distinctBy { it.seriesKey() }
        .map { pauses[it.id] ?: it }
    rows["Next Episodes"]=next
    fun show(ep: MediaItem)=MediaItem("show/${ep.seriesKey()}",ep.subtitle.substringBefore("  ·"),
        ep.year?.toString().orEmpty(),ep.description,ItemKind.SHOW,imdbId=ep.imdbId,tmdbId=ep.tmdbId,
        year=ep.year,fromAccount=true,progressTime=ep.progressTime)
    // A stale next-episode suggestion must not hide an entire active series.
    rows["In Progress"]=(remote.shows+paused.map(::show)+next.map(::show))
        .sortedByDescending { it.progressTime }.distinctBy { it.seriesKey() }
}

internal fun MediaItem.playbackTitle() = imdbId?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) }?.let {
    PlaybackTitle(title,subtitle,it,season,episode,progressPercent,year,tmdbId,
        released,progressTime,lookupSeason,lookupEpisode,anime,mapping,absolute,tvdbSeason,tvdbEpisode)
}
