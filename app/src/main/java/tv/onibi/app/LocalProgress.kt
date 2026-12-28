package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal fun instantMillis(text: String) = runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
internal fun aired(text: String): Boolean? = instantMillis(text)?.let { it <= System.currentTimeMillis() }
    ?: runCatching {
        val day = java.time.LocalDate.parse(text)
        val now = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
        if (day==now) null else day<now
    }.getOrNull()

internal fun PlaybackTitle.encodeTitle() = JSONObject().put("title",title).put("sub",subtitle).put("id",imdbId)
    .put("s",season).put("e",episode).put("percent",progressPercent).put("year",releaseYear)
    .put("tmdb",tmdbId).put("released",released).put("time",updatedAt).put("as",lookupSeason)
    .put("ae",lookupEpisode).put("anime",anime).put("binding",mapping)
    .put("absolute",absolute).put("ts",tvdbSeason).put("te",tvdbEpisode)

internal fun JSONObject.decodeTitle(): PlaybackTitle {
    fun int(key: String) = optInt(key,-1).takeIf { it >= 0 }
    return PlaybackTitle(getString("title"),getString("sub"),getString("id"),int("s"),int("e"),
        optDouble("percent").takeIf { it.isFinite() && it > 0 },int("year"), int("tmdb"),
        opt("released") as? Boolean,optLong("time").takeIf { it>0 },int("as"),int("ae"),int("anime"),opt("binding") as? String,int("absolute"),int("ts"),int("te"))
}

internal fun contiguousEpisode(start: Int, last: Int, done: (Int) -> Boolean): Int? {
    if (start !in 1 until last || last>10000) return null
    var n = start
    while (n<=last && n-start<=400 && done(n)) n++
    return n.takeIf { it in (start+1)..last && it-start<=400 }
}

internal class LocalProgress(private val context: Context, private val owner: String? = TraktClient(context).connectionKey()) {
    private val prefs = context.getSharedPreferences("device_progress",Context.MODE_PRIVATE)
    private val prefix = (owner ?: "local")+"/"
    private val animeUser by lazy { AniListClient(context).connectionKey() }
    private val animeScope by lazy { opaque("anilist/"+(animeUser ?: "device")) }
    private fun previousKey(t: PlaybackTitle) = prefix+t.providerId +
        if (t.absolute!=null) "/ani/${t.anime}/${t.absolute}/${t.mapping}" else ""
    private fun key(t: PlaybackTitle) = previousKey(t) + if (t.absolute==null) "" else "/viewer/$animeScope"
    private fun progress(t: PlaybackTitle): JSONObject? {
        data(key(t))?.let { return it }
        if (t.absolute==null || animeUser!=null) return null
        data(previousKey(t))?.let { return it }
        // Before Step 3 a confirmed season used its canonical TV key. Never borrow a
        // normal TV record or attribute viewer-less data to a signed-in AniList user.
        val legacy = data(prefix+t.providerId) ?: return null
        val old = runCatching { legacy.decodeTitle() }.getOrNull() ?: return null
        if (old.absolute!=null || t.anime==null || old.anime!=t.anime || old.mapping!=t.mapping ||
            old.providerId!=t.providerId || old.tmdbId!=t.tmdbId || old.lookupSeason!=t.lookupSeason ||
            old.lookupEpisode!=t.lookupEpisode || !AnimeBinding.permits(context,old) ||
            !AnimeBinding.permits(context,t)) return null
        return legacy
    }

    fun captureAnimeViewer() = animeUser
    fun sameViewer() = animeUser==AniListClient(context).connectionKey()

    // A local suggestion never changes the account's progress or fills a missing episode.
    fun resumeAnimeAt(id: Int, start: Int, last: Int): Int? {
        val routes = AnimeRoutes(context)
        if (start !in 1 until last || !sameViewer()) return null
        return contiguousEpisode(start,last) { n ->
            val route = routes.get(id,n)?.title
            route!=null && route.series && route.released==true && AnimeBinding.permits(context,route) &&
                data(key(route))?.optBoolean("done")==true
        }
    }

    // Read only this viewer's progress for this exact AniList entry. A correction
    // invalidates the old mapped file rather than transferring its watched flag.
    fun animeMarks(id: Int): Map<Int,AnimeMark> {
        if (id<=0 || !sameViewer() || owner!=TraktClient(context).connectionKey()) return emptyMap()
        val result = mutableMapOf<Int,AnimeMark>()
        val binding = AnimeBinding.get(context,id)
        for ((k,value) in prefs.all) {
            if (!k.startsWith(prefix+"tt") || value !is String ||
                ("/ani/$id/" !in k && (binding==null || animeUser!=null || "/ani/" in k))) continue
            val data = runCatching { JSONObject(value) }.getOrNull() ?: continue
            val t = runCatching { data.decodeTitle() }.getOrNull() ?: continue
            if (t.anime!=id || t.released!=true || (k!=key(t) && !(animeUser==null &&
                k==previousKey(t) && !prefs.contains(key(t)))) || !AnimeBinding.permits(context,t)) continue
            val n = t.absolute ?: binding?.let { (t.episode ?: return@let null)-it.first+1 } ?: continue
            val at = t.updatedAt ?: 0L
            if (n in 1..10000 && at>=(result[n]?.at ?: 0L))
                result[n]=AnimeMark(data.optBoolean("done"),t.progressPercent,at)
        }
        return result
    }

    private fun data(k: String) = prefs.getString(k,null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun point(t: PlaybackTitle) = runCatching { progress(t)?.decodeTitle() }.getOrNull()
    fun read(title: PlaybackTitle) = point(title)?.progressPercent ?: if (title.absolute==null && owner == null && !prefs.contains(key(title)))
        prefs.getFloat(title.providerId,0f).takeIf { it>0 }?.toDouble() else null
    fun finished(title: PlaybackTitle) = progress(title)?.optBoolean("done")
        ?: (title.absolute==null && owner == null && prefs.getBoolean("done:${title.providerId}",false))
    fun resume(title: PlaybackTitle): Double? {
        val local = point(title) ?: return title.progressPercent ?: read(title)
        return if ((title.updatedAt ?: 0L) > (local.updatedAt ?: 0L)) title.progressPercent else local.progressPercent
    }

    fun save(title: PlaybackTitle,position: Long,duration: Long) {
        if (!AnimeBinding.permits(context,title) || (title.absolute!=null && !sameViewer())) return
        val amount = resumePoint(position,duration) ?: return
        val done = playbackComplete(position,duration,title.anime!=null && title.series && title.animeFilm!=true)
        if (!done && amount <= 0) return
        write(title.copy(progressPercent=amount.takeIf { !done }?.toDouble(),updatedAt=System.currentTimeMillis()),done,position,duration)
    }

    /** Null means there is no local decision, including on upgrades. Keep a timestamped
     * unwatched record so a stale Trakt response cannot resurrect the old position. */
    fun decision(t: PlaybackTitle): Boolean? = progress(t)?.let {
        if (it.optBoolean("manual")) it.optBoolean("done") else null
    }
    fun mark(t: PlaybackTitle,watched: Boolean) {
        require(t.forTrakt && t.released!=false)
        write(t.copy(progressPercent=null,updatedAt=System.currentTimeMillis()),watched,manual=true)
    }
    fun markAll(rows: List<PlaybackTitle>,watched: Boolean) = synchronized(lock) {
        if (TraktClient(context).connectionKey()!=owner) throw ServiceError("Account changed.")
        val at=System.currentTimeMillis()
        val editor=prefs.edit()
        val recent=prefs.all.keys.filter { it.startsWith(prefix+"tt") }.associateWith {
            data(it)?.optLong("time") ?: 0L
        }.toMutableMap()
        for (row in rows) {
            require(row.forTrakt && row.released==true)
            val k=key(row)
            if ((recent[k] ?: 0L)>at) continue
            recent[k]=at
            val record=row.copy(progressPercent=null,updatedAt=at).encodeTitle().put("manual",true).put("done",watched)
            editor.putString(k,record.toString())
        }
        if (recent.size>400) recent.entries.sortedBy { it.value }.take(recent.size-400).forEach { editor.remove(it.key) }
        editor.apply()
    }
    fun importRemote(t: PlaybackTitle, done: Boolean = false) {
        if (t.updatedAt != null && (done || t.progressPercent != null)) write(t,done)
    }

    /** One preference transaction, regardless of the number of Trakt pages. Larger lists are
     * still available in the live response without evicting newer local viewing history. */
    fun importPauses(entries: List<PlaybackTitle>) = synchronized(lock) {
        if (entries.isEmpty() || TraktClient(context).connectionKey()!=owner) return@synchronized
        val times=prefs.all.asSequence().filter { it.key.startsWith(prefix+"tt") }
            .associate { it.key to (data(it.key)?.optLong("time") ?: 0L) }.toMutableMap()
        val updates=mutableMapOf<String,String>()
        for (title in entries) {
            val stamp=title.updatedAt ?: continue
            if (title.progressPercent==null || title.released==false || title.absolute!=null) continue
            val k=key(title)
            if (stamp<=(times[k] ?: 0L) || (times.size>=400 && k !in times)) continue
            times[k]=stamp
            updates[k]=title.encodeTitle().put("done",false).toString()
        }
        if (updates.isEmpty() || TraktClient(context).connectionKey()!=owner) return@synchronized
        val editor=prefs.edit()
        for ((k,value) in updates) editor.putString(k,value)
        editor.apply()
    }

    private fun write(t: PlaybackTitle,done: Boolean,position: Long?=null,duration: Long?=null,manual: Boolean=false) = synchronized(lock) {
        if (TraktClient(context).connectionKey() != owner) return@synchronized
        val key = key(t)
        val prior = point(t)?.updatedAt ?: 0L
        if (prior > (t.updatedAt ?: 0L) || (!manual && position==null && prior==t.updatedAt)) return@synchronized
        val record = t.encodeTitle().put("manual",manual).put("done",done).put("position",position).put("duration",duration)
        val editor = prefs.edit()
        if (!prefs.contains(key)) {
            val keys = prefs.all.keys.filter { it.startsWith(prefix) && !it.startsWith(prefix+"season/") }
            if (keys.size >= 400) keys.minByOrNull { data(it)?.optLong("time") ?: 0L }?.let { editor.remove(it) }
        }
        editor.putString(key,record.toString()).apply()
    }

    fun remember(episodes: List<PlaybackTitle>, seasons: List<Int> = emptyList()) {
        val first = episodes.firstOrNull() ?: return
        if (!first.series || TraktClient(context).connectionKey() != owner) return
        val k = prefix+"season/"+first.imdbId+"/"+(first.mapping?.let { "$it/" } ?: "")+first.season
        val values = JSONArray()
        episodes.sortedBy { it.episode }.take(500).forEach { values.put(it.encodeTitle()) }
        val data = JSONObject().put("entries",values).put("time",System.currentTimeMillis())
            .put("next", seasons.filter { it > (first.season ?: 0) }.minOrNull())
        val editor = prefs.edit()
        val keys = prefs.all.keys.filter { it.startsWith(prefix+"season/") }
        if (keys.size >= 24 && k !in keys) keys.minByOrNull { this.data(it)?.optLong("time") ?: 0L }?.let { editor.remove(it) }
        editor.putString(k,data.toString()).apply()
    }

    fun nextEpisode(episodes: List<PlaybackTitle>): PlaybackTitle? {
        val ordered = episodes.filter { it.season != 0 && it.released != false }.sortedBy { it.episode }
        ordered.filter { read(it) != null }.maxByOrNull { point(it)?.updatedAt ?: 0L }?.let { return it }
        val last = ordered.filter { finished(it) }.maxByOrNull { point(it)?.updatedAt ?: it.episode?.toLong() ?: 0L } ?: return null
        return ordered.firstOrNull { it.episode == (last.episode ?: 0)+1 && it.season == last.season && it.released != false && !finished(it) }
    }

    fun latest(tv: Boolean) = prefs.all.keys.asSequence().filter { it.startsWith(prefix+"tt") }
        .mapNotNull { k ->
            val t = runCatching { data(k)?.decodeTitle() }.getOrNull() ?: return@mapNotNull null
            t.takeIf { it.absolute==null || k==key(it) ||
                (animeUser==null && k==previousKey(it) && !prefs.contains(key(it))) }
        }
        .filter { it.series == tv && it.season != 0 && it.released != false && AnimeBinding.permits(context,it) }
        .sortedByDescending { it.updatedAt }.toList()

    fun continuing(tv: Boolean): List<PlaybackTitle> = latest(tv).filter { it.forTrakt && it.progressPercent != null }
        .distinctBy { it.providerId }

    // The end-of-episode card needs an exact neighbour before the current file is marked watched.
    fun cachedFollowing(t: PlaybackTitle): PlaybackTitle? {
        if (!t.series || t.anime!=null || t.mapping!=null || t.season==0) return null
        val source=data(prefix+"season/"+t.imdbId+"/"+t.season)?.optJSONArray("entries") ?: return null
        val rows=(0 until source.length()).mapNotNull { i ->
            runCatching { source.getJSONObject(i).decodeTitle() }.getOrNull()
        }
        if (rows.none { it.providerId==t.providerId }) return null
        return rows.singleOrNull { follows(t,it) }
    }

    fun nextAfter(t: PlaybackTitle): PlaybackTitle? {
        if (!t.series || t.season==0 || !finished(t) || !AnimeBinding.permits(context,t)) return null
        if (t.absolute!=null && t.anime!=null) return AnimeRoutes(context).get(t.anime,t.absolute+1)?.title
            ?.takeIf { it.imdbId==t.imdbId && it.series && it.released==true && !finished(it) && AnimeBinding.permits(context,it) }
        return upcoming().firstOrNull { next ->
            next.imdbId==t.imdbId && t.mapping==next.mapping &&
                ((next.season==t.season && next.episode==(t.episode ?: 0)+1) ||
                    (next.episode==1 && (next.season ?: 0)>(t.season ?: 0)))
        }
    }

    fun upcoming(): List<PlaybackTitle> {
        val all = latest(true)
        return all.filter { it.forTrakt }.distinctBy { it.imdbId to it.mapping }.filter { it.progressPercent == null && finished(it) }.mapNotNull { last ->
            val index = prefix+"season/"+last.imdbId+"/"+(last.mapping?.let { "$it/" } ?: "")
            val season = data(index+last.season) ?: return@mapNotNull null
            fun rows(o: JSONObject): List<PlaybackTitle> {
                val entries = o.optJSONArray("entries") ?: return emptyList()
                return (0 until entries.length()).mapNotNull { runCatching { entries.getJSONObject(it).decodeTitle() }.getOrNull() }
            }
            val list = rows(season)
            val number = last.episode ?: return@mapNotNull null
            val next = list.firstOrNull { it.episode == number+1 } ?: if (list.lastOrNull()?.episode == number) {
                data(index+season.optInt("next",-1))?.let { rows(it).firstOrNull { t -> t.episode == 1 } }
            } else null
            next?.takeIf { it.released == true && !finished(it) && AnimeBinding.permits(context,it) }
        }
    }

    companion object {
        private val lock = Any()
        fun detach(context: Context, key: String) = synchronized(lock) {
            val prefs = context.getSharedPreferences("device_progress", Context.MODE_PRIVATE)
            val edit = prefs.edit()
            prefs.all.keys.filter { it.startsWith("$key/") }.forEach { edit.remove(it) }
            edit.apply()
        }
    }
}
