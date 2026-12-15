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

internal fun JSONObject.decodeTitle(): PlaybackTitle {
    fun int(key: String) = optInt(key,-1).takeIf { it >= 0 }
    return PlaybackTitle(getString("title"),getString("sub"),getString("id"),int("s"),int("e"),
        optDouble("percent").takeIf { it.isFinite() && it > 0 },int("year"), int("tmdb"),
        opt("released") as? Boolean,optLong("time").takeIf { it>0 },int("as"),int("ae"),int("anime"),opt("binding") as? String)
}

internal class LocalProgress(private val context: Context, private val owner: String? = TraktClient(context).connectionKey()) {
    private val prefs = context.getSharedPreferences("device_progress",Context.MODE_PRIVATE)
    private val prefix = (owner ?: "local")+"/"
    private fun key(t: PlaybackTitle) = prefix+t.providerId
    private fun data(k: String) = prefs.getString(k,null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun point(t: PlaybackTitle) = runCatching { data(key(t))?.decodeTitle() }.getOrNull()
    fun read(title: PlaybackTitle) = point(title)?.progressPercent ?: if (owner == null && !prefs.contains(key(title)))
        prefs.getFloat(title.providerId,0f).takeIf { it>0 }?.toDouble() else null
    fun finished(title: PlaybackTitle) = data(key(title))?.optBoolean("done")
        ?: (owner == null && prefs.getBoolean("done:${title.providerId}",false))
    fun resume(title: PlaybackTitle): Double? {
        val local = point(title) ?: return title.progressPercent ?: read(title)
        return if ((title.updatedAt ?: 0L) > (local.updatedAt ?: 0L)) title.progressPercent else local.progressPercent
    }

    fun save(title: PlaybackTitle,position: Long,duration: Long) {
        if (!AnimeBinding.permits(context,title)) return
        val amount = resumePoint(position,duration) ?: return
        val done = position.toDouble()/duration >= .95
        if (!done && amount <= 0) return
        write(title.copy(progressPercent=amount.takeIf { !done }?.toDouble(),updatedAt=System.currentTimeMillis()),done,position,duration)
    }

    fun importRemote(t: PlaybackTitle, done: Boolean = false) {
        if (t.updatedAt != null && (done || t.progressPercent != null)) write(t,done)
    }

    private fun write(t: PlaybackTitle,done: Boolean,position: Long?=null,duration: Long?=null) = synchronized(lock) {
        if (TraktClient(context).connectionKey() != owner) return@synchronized
        val key = key(t)
        val prior = point(t)?.updatedAt ?: 0L
        if (prior > (t.updatedAt ?: 0L) || (position==null && prior==t.updatedAt)) return@synchronized
        val record = t.encodeTitle().put("done",done).put("position",position).put("duration",duration)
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
        val k = prefix+"season/"+first.imdbId+"/"+first.season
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
        .mapNotNull { runCatching { data(it)?.decodeTitle() }.getOrNull() }
        .filter { it.series == tv && it.season != 0 && it.released != false && AnimeBinding.permits(context,it) }
        .sortedByDescending { it.updatedAt }.toList()

    fun continuing(tv: Boolean): List<PlaybackTitle> = latest(tv).filter { it.progressPercent != null }
        .distinctBy { it.imdbId }.take(30)

    fun nextAfter(t: PlaybackTitle): PlaybackTitle? {
        if (!t.series || t.season==0 || !finished(t) || !AnimeBinding.permits(context,t)) return null
        return upcoming().firstOrNull { next ->
            next.imdbId==t.imdbId && t.mapping==next.mapping &&
                ((next.season==t.season && next.episode==(t.episode ?: 0)+1) ||
                    (next.episode==1 && (next.season ?: 0)>(t.season ?: 0)))
        }
    }

    fun upcoming(): List<PlaybackTitle> {
        val all = latest(true)
        val unfinished = all.filter { it.progressPercent != null }.map { it.imdbId }.toSet()
        return all.distinctBy { it.imdbId }.filter { it.imdbId !in unfinished }.mapNotNull { last ->
            val index = prefix+"season/"+last.imdbId+"/"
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
        }.take(30)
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
