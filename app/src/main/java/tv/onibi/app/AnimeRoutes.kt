package tv.onibi.app

import android.content.Context
import org.json.JSONObject
import java.util.UUID

internal data class AnimeRoute(val title: PlaybackTitle,val origin: String,val correction: Boolean=false,val revision: String?=null)

/** Keep a separate record per AniList number. Corrections remain in force across index updates. */
internal class AnimeRoutes(context: Context) {
    private val app = context.applicationContext
    private val index = AnimeIndex(app)
    private val prefs = context.getSharedPreferences("anime_routes",Context.MODE_PRIVATE)
    private fun key(id: Int,n: Int) = "$id/$n"

    fun get(id: Int,n: Int): AnimeRoute? = runCatching {
        val value = JSONObject(prefs.getString(key(id,n),null) ?: return@runCatching null)
        val t = value.getJSONObject("t").decodeTitle().copy(overview=(value.opt("overview") as? String)?.take(360))
        if (t.anime!=id || t.absolute!=n || t.mapping==null) return@runCatching null
        val origin = value.getString("source")
        val manual = value.optBoolean("manual")
        val revision = value.opt("revision") as? String
        if (!manual && revision!=index.revision &&
            !(revision==null && origin=="AniBridge · bundled" && !index.installed)) return@runCatching null
        AnimeRoute(t,origin,manual,revision)
    }.getOrNull()

    fun reusable(id: Int,n: Int): AnimeRoute? = get(id,n)?.takeIf {
        it.correction || (it.title.released==true && permits(it.title))
    }

    fun permits(t: PlaybackTitle): Boolean {
        val id = t.anime ?: return false
        val n = t.absolute ?: return false
        val saved = get(id,n) ?: return false
        if (!saved.correction && n in 1..(AnimeBinding.get(app,id)?.count ?: 0)) return false
        val original = saved.title
        return original.mapping==t.mapping && original.imdbId==t.imdbId && original.tmdbId==t.tmdbId &&
            original.season==t.season && original.episode==t.episode && original.lookupSeason==t.lookupSeason &&
            original.lookupEpisode==t.lookupEpisode && original.tvdbSeason==t.tvdbSeason && original.tvdbEpisode==t.tvdbEpisode &&
            original.released==t.released && t.released!=false
    }

    fun corrections(id: Int,token: String): List<Int> = prefs.all.keys.asSequence()
        .filter { it.startsWith("$id/") }.mapNotNull { it.substringAfter('/').toIntOrNull() }
        .filter { n -> get(id,n)?.let { it.correction && it.title.mapping==token }==true }
        .sorted().toList()

    fun forgetRange(id: Int,token: String) {
        val editor = prefs.edit()
        corrections(id,token).forEach { editor.remove(key(id,it)) }
        editor.apply()
    }

    fun forget(id: Int,n: Int) = prefs.edit().remove(key(id,n)).apply()
    fun saveRange(routes: List<AnimeRoute>) {
        require(routes.size in 1..100 && routes.all { it.correction })
        val editor = prefs.edit()
        for (route in routes) {
            val t = route.title
            val entry = JSONObject().put("t",t.encodeTitle()).put("source",route.origin).put("manual",true)
                .put("saved",System.currentTimeMillis())
            editor.putString(key(requireNotNull(t.anime),requireNotNull(t.absolute)),entry.toString())
        }
        editor.apply()
    }

    fun save(route: AnimeRoute) {
        val t = route.title
        val id = requireNotNull(t.anime)
        val n = requireNotNull(t.absolute)
        if (!route.correction && (get(id,n)?.correction==true || route.revision!=index.revision)) return
        val entry = JSONObject().put("t",t.encodeTitle()).put("source",route.origin).put("manual",route.correction)
            .put("overview",t.overview?.take(360)).put("revision",route.revision)
            .put("saved",System.currentTimeMillis())
        val editor = prefs.edit()
        if (!prefs.contains(key(id,n)) && prefs.all.size>=500) {
            prefs.all.mapNotNull { (k,v) ->
                runCatching { JSONObject(v as String) }.getOrNull()?.takeUnless { it.optBoolean("manual") }
                    ?.let { k to it.optLong("saved") }
            }.minByOrNull { it.second }?.let { editor.remove(it.first) }
        }
        editor.putString(key(id,n),entry.toString()).apply()
    }

    fun corrected(id: Int,n: Int,t: PlaybackTitle) = AnimeRoute(
        t.copy(anime=id,absolute=n,mapping=UUID.randomUUID().toString()),"Your correction",true)
}

/** A confirmed span belongs to one canonical season. Separate spans can cross season boundaries. */
internal object AnimeSpan {
    fun map(id: Int, start: Int, first: Int, count: Int, last: Int, rows: List<PlaybackTitle>,
        local: Boolean, token: String=UUID.randomUUID().toString()): List<AnimeRoute> {
        if (id<=0 || token.isBlank() || count !in 1..100 || start !in 1..10000 || first !in 1..10000 ||
            start+count-1>minOf(last,10000) || first+count-1>10000) return emptyList()
        val show = rows.firstOrNull() ?: return emptyList()
        if (!show.series || show.tmdbId==null || show.imdbId.isBlank()) return emptyList()
        val byNumber = rows.groupBy { it.episode }
        return (0 until count).map { offset ->
            val item = byNumber[first+offset]?.singleOrNull() ?: return emptyList()
            if (item.season!=show.season || item.tmdbId!=show.tmdbId || item.imdbId!=show.imdbId ||
                item.released!=true) return emptyList()
            val t = item.copy(anime=id,absolute=start+offset,mapping=token,
                lookupSeason=if (local) 1 else null, lookupEpisode=if (local) offset+1 else null,
                tvdbSeason=null,tvdbEpisode=null)
            AnimeRoute(t,"Your correction · AniList $start–${start+count-1}",true)
        }
    }
}

internal class AnimeResolver(private val context: Context,private val client: TmdbClient) {
    private val index = AnimeIndex(context)
    private val routes = AnimeRoutes(context)

    // Reuse the released rows already returned by the current season request. The mapping
    // and user's corrections are still resolved separately for every AniList episode.
    private data class Season(val owner: String,val id: Int,val imdb: String,val season: Int,
        val loaded: Long,val episodes: List<PlaybackTitle>)
    @Volatile private var recent: Season? = null

    private fun episode(id: Int,show: PlaybackTitle,season: Int,n: Int): PlaybackTitle? {
        val owner = client.connectionKey() ?: return null
        val now = System.nanoTime()
        recent?.takeIf { it.owner==owner && it.id==id && it.imdb==show.imdbId && it.season==season &&
            now-it.loaded in 0L..3_600_000_000_000L }?.episodes?.singleOrNull { it.episode==n }?.let { return it }
        val rows = client.episodes(id,show,season,uniqueOnly=true)
        if (owner!=client.connectionKey() || Thread.currentThread().isInterrupted) return null
        recent = if (rows.size<=400) Season(owner,id,show.imdbId,season,now,rows.filter { it.released==true }) else null
        return rows.singleOrNull { it.episode==n }
    }

    fun resolve(id: Int,n: Int): AnimeRoute? {
        routes.reusable(id,n)?.let { return it }
        val confirmed = AnimeBinding.get(context,id)
        if (confirmed!=null && n in 1..confirmed.count) {
            val row = episode(requireNotNull(confirmed.show.tmdbId),confirmed.show,confirmed.season,confirmed.first+n-1)
                ?: return null
            return confirmed.map(row)?.let { AnimeRoute(it,"Your saved season") }
        }
        val (coords,source,revision) = index.find(id,n) ?: return null
        val primary = coords.tmdb
        val tmdbId = primary.id.toIntOrNull()?.takeIf { it>0 } ?: return null
        val detail = client.title(tmdbId,null,primary.season!=null) ?: return null
        val imdb = detail.imdbId ?: coords.imdb?.id?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) } ?: return null
        if (detail.id!=tmdbId || (coords.imdb!=null && coords.imdb.id!=imdb)) return null
        val show = PlaybackTitle(detail.title,detail.year,imdb,tmdbId=tmdbId,releaseYear=detail.year.toIntOrNull(),
            released=detail.released)
        val canonical = if (primary.season==null) show else {
            episode(tmdbId,show,primary.season,primary.episode) ?: return null
        }
        val lookup = if (canonical.series) coords.imdb ?: coords.tvdb else null
        val token = opaque("ani-v3/$id/$imdb/$tmdbId/${canonical.season}/${lookup?.id}/${lookup?.season}")
        val t = canonical.copy(anime=id,absolute=n,mapping=token,
            lookupSeason=lookup?.season,lookupEpisode=lookup?.episode,
            tvdbSeason=coords.tvdb?.season,tvdbEpisode=coords.tvdb?.episode)
        return AnimeRoute(t,source,revision=revision)
    }
}
