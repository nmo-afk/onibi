package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject

internal data class AnimeMark(val done: Boolean,val percent: Double?,val at: Long)

/** AniList numbering is local to an entry, including sequels that restart at 1.
 * Neither a TV season length nor the order of streaming links establishes episode numbers. */
internal data class AnimeGuide(val entry: AnimeTitle, val names: Map<Int,String> = emptyMap(),
                               val refreshed: Boolean = false,val pictures: Map<Int,String> = emptyMap(),
                               val plots: Map<Int,String> = emptyMap(),
                               val airDates: Map<Int,java.time.LocalDate> = emptyMap()) {
    fun airDate(number: Int): java.time.LocalDate? {
        val time=entry.airingAt?.takeIf { it>0 && entry.unaired==number }
        return time?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
            ?: airDates[number]
    }
    fun upcomingLabel(n: Int)=airDate(n)?.let { "Episode $n airs ${it.airLabel()}." }
        ?: "AniList lists episode $n as upcoming."

    fun canPlay(n: Int,route: PlaybackTitle?): Boolean {
        if (film || released(n)!=true || n !in 1..last) return false
        return route==null || route.anime==entry.id && route.absolute==n && route.released==true && route.series
    }

    val film = entry.format=="MOVIE"
    val total = if (film) 1 else entry.total?.takeIf { it in 1..10000 }
    val next = entry.next?.takeIf { it in 1..10001 }
    val upcoming = when (entry.status) {
        "NOT_YET_RELEASED" -> 1
        else -> entry.unaired?.takeIf { it in 1..10001 }
    }
    val last = minOf(total ?: 10000, (upcoming ?: 10001)-1)
    val watched get() = ((next ?: 1)-1).coerceAtMost(last)
    fun released(n: Int): Boolean? = when {
        n !in 1..last -> false
        !refreshed -> null
        entry.status=="FINISHED" && total!=null -> true
        entry.status=="RELEASING" && upcoming!=null && n<upcoming -> true
        else -> null
    }

    fun reconcile(marks: Map<Int,AnimeMark>): Map<Int,AnimeMark> {
        val changed=entry.progressAt ?: return marks
        if (!refreshed || next==null) return marks
        // An edit from another client can supersede old local completions or
        // reversals. Keep a partial seek position for an episode still unwatched.
        return marks.filter { (number,mark) ->
            mark.at>=changed || mark.percent!=null && number>watched
        }
    }

    fun focus(history: Map<Int,AnimeMark>, requested: Int?=null): Int {
        if (last<=0) return 1
        if (requested!=null && requested in 1..last) return requested
        // For account entries only advance through a continuous, finished run.
        // Without a list position, resume the most recently viewed local episode.
        val recent = if (next==null) history.filterKeys { it in 1..last }.maxByOrNull { it.value.at }?.key else null
        var n = (next ?: recent ?: 1).coerceIn(1,last)
        while (n<last && history[n]?.done==true) n++
        return n
    }

    fun rows(history: Map<Int,AnimeMark>,focus: Int): Int = total ?:
        maxOf(upcoming ?: 0,focus,next ?: 0,names.keys.maxOrNull() ?: 0,
            history.keys.maxOrNull() ?: 0).coerceIn(1,10000)

    companion object {
        // Do not infer the order from a feed which may contain multiple languages,
        // specials, recaps or a nonzero starting episode.
        private val episode = Regex("""(?i)^\s*(?:episode|ep\.?)\s*#?0*(\d{1,4})\s*(?:[-–—:]\s*)(.+)$""")
        private val range = Regex("""^(?:\d{1,4}\s*(?:$|[-:–—])|(?:ep(?:isode)?\s*)?\d+\s*[-+&]\s*\d+)""",RegexOption.IGNORE_CASE)
        fun thumbnails(array: JSONArray?,names: Map<Int,String>): Map<Int,String> {
            if (array==null || names.isEmpty()) return emptyMap()
            val photos=mutableMapOf<Int,String>()
            val conflict=mutableSetOf<Int>()
            for (i in 0 until minOf(array.length(),10000)) {
                val row=array.optJSONObject(i) ?: continue
                val title=(row.opt("title") as? String)?.cleanLabel(200) ?: continue
                val match=episode.matchEntire(title) ?: continue
                val n=match.groupValues[1].toIntOrNull() ?: continue
                if (n in conflict || names[n]!=match.groupValues[2].trim()) continue
                val url=animeStill(row.opt("thumbnail") as? String)?.toString() ?: continue
                if (photos[n]!=null && photos[n]!=url) { photos.remove(n); conflict.add(n) }
                else photos[n]=url
            }
            return photos
        }

        fun labels(array: JSONArray?): Map<Int,String> {
            if (array==null) return emptyMap()
            val result = mutableMapOf<Int,String>()
            val conflicts = mutableSetOf<Int>()
            for (i in 0 until minOf(array.length(),10000)) {
                val raw = (array.optJSONObject(i)?.opt("title") as? String)?.cleanLabel(200) ?: continue
                val match = episode.matchEntire(raw) ?: continue
                val n = match.groupValues[1].toIntOrNull()?.takeIf { it in 1..10000 } ?: continue
                val name = match.groupValues[2].trim()
                if (n in conflicts || name.isBlank() || range.containsMatchIn(name)) continue
                val prior = result[n]
                if (prior!=null && prior!=name) { result.remove(n); conflicts.add(n) }
                else result[n]=name
            }
            return result
        }
    }
}

/** Viewer-local progress from ID-verified anime sources. No TV coordinates or remote writes. */
internal class AnimeProgress(private val app: android.content.Context) {
    private val prefs = app.getSharedPreferences("device_progress",android.content.Context.MODE_PRIVATE)
    private val owner = TraktClient(app).connectionKey()
    private val viewer = AniListClient(app).connectionKey()
    val scope = opaque("anime-local/${owner ?: "local"}/${viewer ?: "device"}")
    private fun prefix(id: Int) = "anime/$scope/$id/"
    fun current() = owner==TraktClient(app).connectionKey() && viewer==AniListClient(app).connectionKey()

    /** One record per series. Avoid writing hundreds of episode preferences or
     * evicting the other shows in the bounded resume cache on a bulk edit. */
    fun markSeries(id: Int,last: Int,watched: Boolean,name: String) {
        require(current() && id>0 && last in 1..10000)
        val record=JSONObject().put("at",System.currentTimeMillis()).put("last",last)
            .put("name",name.cleanLabel(180)).put("done",watched)
        prefs.edit().putString("animeSeries/$scope/$id",record.toString()).apply()
    }

    fun read(id: Int): Map<Int,AnimeMark> {
        if (id<=0 || !current()) return emptyMap()
        val values = LocalProgress(app,owner).animeMarks(id).toMutableMap()
        prefs.getString("animeSeries/$scope/$id",null)?.let { raw ->
            val range=runCatching { JSONObject(raw) }.getOrNull() ?: return@let
            val action=AnimeMark(range.optBoolean("done"),null,range.optLong("at"))
            for (n in 1..range.optInt("last").coerceIn(0,10000)) {
                if (action.at>=(values[n]?.at ?: 0L)) values[n]=action
            }
        }
        val prefix = prefix(id)
        for ((k,v) in prefs.all) {
            if (!k.startsWith(prefix) || v !is String) continue
            val n = k.removePrefix(prefix).toIntOrNull()?.takeIf { it in 1..10000 } ?: continue
            val data = runCatching { JSONObject(v) }.getOrNull() ?: continue
            val at = data.optLong("at")
            if (at < (values[n]?.at ?: 0L)) continue
            val percent = data.optDouble("percent").takeIf { it>0 && it<95 }
            if (data.optBoolean("undo")) values[n]=AnimeMark(false,null,at)
            else if (percent!=null || data.optBoolean("done")) values[n]=AnimeMark(data.optBoolean("done"),percent,at)
        }
        return if (current()) values else emptyMap()
    }

    data class Recent(val id: Int,val number: Int,val title: String,val at: Long,val percent: Double?)
    fun recent(includeFilms: Boolean=false): List<Recent> {
        val prefix="anime/$scope/"
        if (!current()) return emptyList()
        val all=prefs.all
        val result=all.mapNotNull { (k,v) ->
            if (!k.startsWith(prefix) || v !is String) return@mapNotNull null
            val row=runCatching { JSONObject(v) }.getOrNull() ?: return@mapNotNull null
            val id=k.removePrefix(prefix).substringBefore('/').toIntOrNull()?.takeIf { it>0 } ?: return@mapNotNull null
            val n=k.substringAfterLast('/').toIntOrNull()?.takeIf { it in 1..10000 } ?: return@mapNotNull null
            if (!includeFilms && row.optBoolean("film")) return@mapNotNull null
            val range=all["animeSeries/$scope/$id"] as? String
            if (range!=null && JSONObject(range).optLong("at")>row.optLong("at")) return@mapNotNull null
            val percent=row.optDouble("percent").takeIf { it>0 && it<95 }
            if (percent==null && !row.optBoolean("done")) return@mapNotNull null
            Recent(id,n,row.optString("name"),row.optLong("at"),percent)
        }
        return if (current()) result else emptyList()
    }

    fun mark(id: Int,n: Int,watched: Boolean,name: String,film: Boolean) {
        if (!current() || n !in 1..10000 || id<=0) return
        if (watched) save(id,n,100,100,name,film)
        else prefs.edit().putString(prefix(id)+n,JSONObject().put("at",System.currentTimeMillis())
            .put("undo",true).put("name",name).put("film",film).toString()).apply()
    }

    fun save(id: Int,n: Int,position: Long,duration: Long,name: String?=null,film: Boolean=false) {
        if (id<=0 || n !in 1..10000 || !current()) return
        val progress = resumePoint(position,duration) ?: return
        val done = playbackComplete(position,duration,!film)
        if (!done && progress<=0) return
        val key = prefix(id)+n
        val edit = prefs.edit()
        if (!prefs.contains(key)) {
            val rows = prefs.all.filterKeys { it.startsWith("anime/$scope/") }
            if (rows.size>=400) rows.minByOrNull {
                runCatching { JSONObject(it.value as String).optLong("at") }.getOrDefault(0L)
            }?.let { edit.remove(it.key) }
        }
        val data = JSONObject().put("at",System.currentTimeMillis()).put("done",done).put("percent",if (done) null else progress.toDouble())
        data.put("name",name?.cleanLabel(180)).put("film",film)
        edit.putString(key,data.toString()).apply()
    }
}
