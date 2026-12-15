package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONObject
import java.util.UUID

/** A binding maps one AniList entry to a bounded part of one canonical season. */
internal data class AnimeBinding(val anime: Int,val show: PlaybackTitle,val season: Int,val first: Int,
    val count: Int,val localOrder: Boolean,val token: String=UUID.randomUUID().toString()) {
    fun map(canonical: PlaybackTitle): PlaybackTitle? {
        val n = (canonical.episode ?: return null)-first+1
        if (n !in 1..count || canonical.imdbId!=show.imdbId || canonical.season!=season) return null
        return canonical.copy(anime=anime,mapping=token,lookupSeason=if (localOrder) 1 else null,
            lookupEpisode=if (localOrder) n else null)
    }
    fun save(context: Context) {
        prefs(context).edit().putString(anime.toString(),JSONObject().put("show",show.encodeTitle())
            .put("season",season).put("first",first).put("count",count).put("local",localOrder)
            .put("token",token).toString()).apply()
    }
    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("confirmed_anime",Context.MODE_PRIVATE)
        fun remove(c: Context,id: Int) = prefs(c).edit().remove(id.toString()).apply()
        fun get(c: Context,id: Int): AnimeBinding? = runCatching {
            val obj = JSONObject(prefs(c).getString(id.toString(),null) ?: return@runCatching null)
            AnimeBinding(id,obj.getJSONObject("show").decodeTitle(),obj.getInt("season"),obj.getInt("first"),
                obj.getInt("count"),obj.getBoolean("local"),obj.getString("token"))
        }.getOrNull()
        fun permits(c: Context,t: PlaybackTitle): Boolean {
            val id = t.anime ?: return t.mapping==null && t.lookupSeason==null && t.lookupEpisode==null
            val binding = get(c,id) ?: return false
            val mapped = binding.map(t) ?: return false
            return t.mapping==binding.token && mapped.lookupSeason==t.lookupSeason && mapped.lookupEpisode==t.lookupEpisode &&
                t.tmdbId == binding.show.tmdbId
        }
    }
}

internal class AnimeMappingActivity : ServiceScreen() {
    private val client by lazy { TmdbClient(this) }
    private val anime by lazy { intent.getIntExtra("id",0) }
    private val name by lazy { intent.getStringExtra("name").orEmpty() }
    private val total by lazy { intent.getIntExtra("total",0).takeIf { it>0 } }
    private val next by lazy { intent.getIntExtra("next",0) }
    private val unaired by lazy { intent.getIntExtra("unaired",Int.MAX_VALUE) }
    private var subpage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (anime<=0) return finish()
        home()
    }

    private fun home() {
        subpage = false
        val existing = AnimeBinding.get(this,anime)
        screen(name,"AniList #$anime · Confirm the edition and numbering before watching. Progress uses the matched IMDb series.") {
            if (!client.connected) {
                action("Connect TMDb") { startActivity(Intent(this@AnimeMappingActivity,TmdbActivity::class.java)) }
            }
            if (existing!=null) {
                note("${Edition.label(existing.show)} · S${existing.season} E${existing.first}–${existing.first+existing.count-1}")
                action("Choose episode") {
                    load("Loading episodes…",{ client.episodes(requireNotNull(existing.show.tmdbId),existing.show,existing.season) }) {
                        episodes(existing,it,0)
                    }
                }
                action("Forget this match") { AnimeBinding.remove(this@AnimeMappingActivity,anime); home() }
            }
            val text = field(if (existing==null) "Series title" else "Find another match",name)
            action("Find series on TMDb") {
                val term = text.text.toString().trim()
                if (term.isNotEmpty()) load("Matching series…",{ client.search(term,true) }) { choose(it) }
            }
        }
    }

    private fun choose(results: List<TmdbTitle>) {
        subpage = true
        screen(name,"Choose the exact series. Films and specials require a separate match.") {
            if (results.isEmpty()) note("No series found. Try the original title.")
            for (m in results) action("${m.title}  ·  ${m.year}  ·  TMDb ${m.id}","tmdb:${m.id}") {
                load("Checking series identity…",{
                    val detail = client.title(m.id,null,true) ?: throw ServiceError("Missing series details.")
                    val id = detail.imdbId ?: throw ServiceError("No IMDb match. Choose another edition.")
                    val show = PlaybackTitle(detail.title,detail.year,id,releaseYear=detail.year.toIntOrNull(),tmdbId=m.id)
                    show to client.seasons(m.id).filter { it>0 }
                }) { (show,numbers) ->
                    screen(Edition.label(show),"Select the matching season for $name") {
                        if (numbers.isEmpty()) note("No numbered seasons found.")
                        for (s in numbers) action("Season $s") {
                            load("Checking episode numbers…",{ client.episodes(m.id,show,s) }) { rows -> assign(show,s,rows) }
                        }
                        action("Back to matches") { choose(results) }
                    }
                }
            }
            action("Change search") { home() }
        }
    }

    private fun assign(show: PlaybackTitle,season: Int,rows: List<PlaybackTitle>) {
        val available = rows.mapNotNull { it.episode }.toSet()
        screen(name,"${Edition.label(show)} · Season $season · ${available.size} episodes listed") {
            val start = field("AniList episode 1 corresponds to TV episode","1")
            val length = field("Episodes in this part",(total ?: available.size).toString())
            for (local in listOf(false,true)) action(if (local) "Provider numbers this part from S1 E1" else "Provider uses TV numbering") {
                val first = start.text.toString().toIntOrNull() ?: 0
                val count = length.text.toString().toIntOrNull() ?: 0
                if (first !in 1..10000 || count !in 1..minOf(total ?: 10000,10000) || (first until first+count).any { it !in available }) {
                    message("Enter a complete range listed in this season.")
                } else {
                    val binding = AnimeBinding(anime,show,season,first,count,local)
                    AlertDialog.Builder(this@AnimeMappingActivity).setTitle("Confirm $name")
                        .setMessage("AniList 1–$count → ${Edition.label(show)} · ${show.imdbId} · S$season E$first–${first+count-1}\n"+
                            if (local) "Search as season 1, episodes 1–$count." else "Search using the TV numbers.")
                        .setPositiveButton("Confirm match") { _,_ ->
                            binding.save(this@AnimeMappingActivity)
                            episodes(binding,rows,0)
                        }.setNegativeButton("Cancel",null).show()
                }
            }
        }
    }

    private fun episodes(binding: AnimeBinding,rows: List<PlaybackTitle>,start: Int) {
        subpage = true
        val list = rows.mapNotNull(binding::map).sortedBy { it.episode }
        val progress = LocalProgress(this)
        progress.remember(list)
        val resume = progress.nextEpisode(list)
        screen(name,"${Edition.label(binding.show)} · AniList numbers on the left. Choose a source to confirm the file.") {
            val preferred = resume ?: list.firstOrNull { (it.episode ?: 0)-binding.first+1==next && !progress.finished(it) }
            if (preferred!=null && preferred.released==true && (preferred.episode ?: 0)-binding.first+1 < unaired)
                action("Continue  ·  ${preferred.title}") { playMapped(preferred) }
            for (ep in list.drop(start).take(40)) {
                val n = requireNotNull(ep.episode)-binding.first+1
                val label = "$n  →  S${ep.season} E${ep.episode}  ·  ${ep.title}"
                if (n>=unaired || ep.released==false) note("$label · Upcoming")
                else action(label+if (progress.finished(ep)) "  ✓" else "") { playMapped(ep) }
            }
            if (start+40<list.size) action("More episodes") { episodes(binding,rows,start+40) }
            if (start>0) action("Previous episodes") { episodes(binding,rows,start-40) }
            action("Review match") { home() }
        }
    }

    private fun playMapped(t: PlaybackTitle) {
        if (AnimeBinding.permits(this,t)) startActivity(TitleSourcesActivity.intent(this,t,manual=true))
        else home()
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        cancelRequest()
        if (subpage) home() else finish()
    }

    companion object {
        fun request(context: Context,title: AnimeTitle) = Intent(context,AnimeMappingActivity::class.java)
            .putExtra("id",title.id).putExtra("name",title.title).putExtra("total",title.total ?: 0)
            .putExtra("next",title.next ?: 0).putExtra("unaired",title.unaired ?: Int.MAX_VALUE)
    }
}
