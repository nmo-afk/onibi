package tv.onibi.app

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray

/** Match a verified anime even if a legacy Trakt card has lost its AniList extras.
 * No title/fuzzy matches. Movie and series TMDB IDs are separate namespaces. */
internal class AnimeIdentities(context: Context) {
    private val ids=hashSetOf<String>()
    private val animeIds=hashMapOf<String,MutableSet<Int>>()
    init {
        fun add(record: JSONObject?,series: Boolean,anime:Int?) {
            fun remember(key:String) {
                ids.add(key)
                if (anime!=null && anime>0) animeIds.getOrPut(key) { hashSetOf() }.add(anime)
            }
            if (record==null) return
            (record.opt("id") as? String)?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) }?.let(::remember)
            record.optInt("tmdb").takeIf { it>0 }?.let { remember("$series/$it") }
        }
        for ((file,field) in listOf("confirmed_anime" to "show","anime_routes" to "t")) {
            for ((key,value) in context.getSharedPreferences(file,0).all) {
                if (value !is String) continue
                val t=runCatching { JSONObject(value).optJSONObject(field) }.getOrNull() ?: continue
                add(t,field=="show" || t.optInt("e")>0,key.substringBefore("/").toIntOrNull())
            }
        }
    }
    fun mapped(imdb:String?,tmdb:Int,show:Boolean):Set<Int> =
        animeIds["$show/$tmdb"].orEmpty()+imdb?.let { animeIds[it] }.orEmpty()
    fun matches(imdb: String?,tmdb: Int?,show: Boolean)=imdb in ids || "$show/$tmdb" in ids
    fun matches(media: JSONObject,show: Boolean): Boolean {
        val genres=media.optJSONArray("genres")
        if (genres!=null && (0 until genres.length()).any { genres.optString(it).equals("anime",true) }) return true
        val keys=media.optJSONObject("ids") ?: return false
        return matches(keys.optString("imdb"),keys.optInt("tmdb"),show)
    }
    fun review(history: JSONArray)=buildList {
        for (i in 0 until history.length()) {
            val entry=history.optJSONObject(i) ?: continue
            val series=entry.has("show")
            val media=entry.optJSONObject(if (series) "show" else "movie") ?: continue
            if (!matches(media,series)) continue
            val episode=entry.optJSONObject("episode")
            val label=if (episode==null) "" else " · S${episode.optInt("season")} E${episode.optInt("number")}"
            val day=entry.optString("watched_at").take(10)
            add("${media.optString("title").cleanLabel(140)}$label · $day")
        }
    }.distinct()
}

/** Even mapped anime still have IMDb identifiers. They are never Trakt tracking keys. */
internal val PlaybackTitle.forTrakt: Boolean
    get() = anime==null && absolute==null && mapping==null && !animeOnly && animeFilm!=true && animeName==null

/** AniList progress is a contiguous count. A playback completion cannot rewind a newer
 * record. An explicit undo can only remove the latest episode, never a whole later run. */
internal class AnimeTracking(private val current: ()->String?,
                             private val call: (String,JSONObject)->JSONObject) {
    private data class State(val entry: Int?,val progress: Int,val status: String,val total: Int)

    fun sync(owner: String,id: Int,episode: Int,operation: String): Int = synchronized(writer) {
        fun checkOwner() {
            if (Thread.currentThread().isInterrupted || owner!=current()) throw ServiceError("AniList account changed.")
        }
        fun state(): State {
            checkOwner()
            val data=call("query(\$id:Int!){Viewer{id} Media(id:\$id,type:ANIME){id episodes status nextAiringEpisode{episode} mediaListEntry{id status progress}}}",JSONObject().put("id",id))
            checkOwner()
            val media=data.optJSONObject("Media") ?: throw ServiceError("AniList could not verify this title.")
            val entry=media.optJSONObject("mediaListEntry")
            val total=media.optInt("episodes")
            val upcoming=media.optJSONObject("nextAiringEpisode")?.optInt("episode") ?: 0
            if (data.optJSONObject("Viewer")?.optInt("id")?.toString()!=owner || media.optInt("id")!=id ||
                !media.has("mediaListEntry") || (total>0 && episode>total) || (upcoming>0 && episode>=upcoming) ||
                media.optString("status")=="NOT_YET_RELEASED" ||
                (entry!=null && (entry.optInt("id")<=0 || entry.optInt("progress",-1)<0)))
                throw ServiceError("AniList could not confirm the account or episode.")
            return State(entry?.getInt("id"),entry?.getInt("progress") ?: 0,entry?.optString("status").orEmpty(),total)
        }
        require(id>0 && episode in 1..10000 && operation in setOf("start","finish","watched","unwatched","reset"))
        val old=state()
        val target=when (operation) {
            "reset" -> {
                if (old.progress==0) return@synchronized 0
                if (old.progress!=episode) throw ServiceError("AniList progress changed. Refresh before resetting.")
                0
            }
            "unwatched" -> {
                if (old.progress<episode) return@synchronized old.progress
                if (old.progress>episode) throw ServiceError("AniList has later episodes. Progress left unchanged.")
                episode-1
            }
            "start" -> {
                if (old.progress>=episode || old.status in listOf("CURRENT","REPEATING","COMPLETED","DROPPED"))
                    return@synchronized old.progress
                old.progress
            }
            else -> {
                if (old.progress>=episode) return@synchronized old.progress
                if (operation=="finish" && (old.status in listOf("COMPLETED","DROPPED") || old.progress+1!=episode))
                    throw ServiceError("Check earlier progress in AniList before marking through episode $episode.")
                episode
            }
        }
        val status=when {
            old.status=="REPEATING" -> "REPEATING"
            old.total>0 && target==old.total -> "COMPLETED"
            else -> "CURRENT"
        }
        checkOwner()
        val args=JSONObject().put("id",id).put("n",target).put("s",status)
        val saved=call("mutation(\$id:Int!,\$n:Int!,\$s:MediaListStatus!){SaveMediaListEntry(mediaId:\$id,progress:\$n,status:\$s){id mediaId progress status}}",args)
            .optJSONObject("SaveMediaListEntry")
        checkOwner()
        if (saved==null || saved.optInt("id")<=0 || old.entry!=null && saved.optInt("id")!=old.entry ||
            saved.optInt("mediaId")!=id || saved.optInt("progress",-1)!=target || saved.optString("status")!=status)
            throw ServiceError("AniList didn’t confirm this update. Check your list.")
        val after=state()
        if (after.entry!=saved.optInt("id") || after.progress<target ||
            (operation=="unwatched" || operation=="reset") && after.progress!=target || after.progress==target && after.status!=status)
            throw ServiceError("AniList progress could not be verified. Refresh your list.")
        after.progress
    }

    companion object { private val writer=Any() }
}
