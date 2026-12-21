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
            val id = t.anime ?: return t.mapping==null && t.lookupSeason==null && t.lookupEpisode==null &&
                t.absolute==null && t.tvdbSeason==null && t.tvdbEpisode==null
            if (t.absolute!=null) return AnimeRoutes(c).permits(t)
            if (t.tvdbSeason!=null || t.tvdbEpisode!=null) return false
            val binding = get(c,id) ?: return false
            val mapped = binding.map(t) ?: return false
            val n = (t.episode ?: return false)-binding.first+1
            if (AnimeRoutes(c).get(id,n)?.correction==true) return false
            return t.mapping==binding.token && mapped.lookupSeason==t.lookupSeason && mapped.lookupEpisode==t.lookupEpisode &&
                t.tmdbId == binding.show.tmdbId
        }
    }
}

internal class AnimeMappingActivity : ServiceScreen() {
    private val account by lazy { AniListClient(this) }
    private var visible: Triple<AnimeBinding,List<PlaybackTitle>,Int>? = null
    private val client by lazy { TmdbClient(this) }
    private val anime by lazy { intent.getIntExtra("id",0) }
    private val name by lazy { intent.getStringExtra("name").orEmpty() }
    private var total: Int? = null
    private var next = 0
    private var unaired = Int.MAX_VALUE
    private var subpage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (anime<=0 || name.isBlank()) return finish()
        total = intent.getIntExtra("total",0).takeIf { it>0 }
        next = intent.getIntExtra("next",0)
        unaired = intent.getIntExtra("unaired",Int.MAX_VALUE).takeIf { it>0 } ?: Int.MAX_VALUE
        viewer = account.connectionKey()
        val saved = savedInstanceState?.getInt("number",0)?.takeIf { it>0 }
        if (next<=0 && viewer!=null) readPosition(saved) else begin(saved)
    }

    private var viewer: String? = null
    private val last get() = minOf(total ?: 10000,unaired-1,10000)

    private fun readPosition(saved: Int?) {
        screen(name,"Reading your AniList position…") { note("Back cancels.") }
        load("Checking progress…",{ runCatching { account.position(anime) }.getOrNull() }) { point ->
            if (viewer!=account.connectionKey()) return@load finish()
            if (point==null) {
                screen(name,"Couldn’t confirm your progress. Choose an episode or retry.") {
                    action("Read AniList progress again") { readPosition(saved) }
                    action("Start at episode 1") { find(1) }
                    navigate(false)
                }
            } else {
                next = point.next
                total = point.total ?: total
                unaired = point.unaired ?: unaired
                begin(saved)
            }
        }
    }

    private fun begin(saved: Int?) {
        if (saved!=null && saved<=last) return find(saved)
        if (next>last || last<=0) {
            number = last.coerceAtLeast(1)
            screen(name,if (total!=null && next>requireNotNull(total)) "All listed episodes completed." else "Caught up with the available episodes.") {
                if (last>0) action("Review episode $last") { find(last) }
                if (last>1) action("Watch from the beginning") { find(1) }
                if (last>0) navigate(false)
                action("Back") { finish() }
            }
            return
        }
        find(next.coerceAtLeast(1))
    }

    override fun onRestart() {
        super.onRestart()
        if (viewer!=account.connectionKey()) return finish()
        current?.let { if (AnimeBinding.permits(this,it.title)) show(it) else find(number) }
        visible?.let { (binding,rows,start) ->
            if (AnimeBinding.get(this,anime)?.token==binding.token) episodes(binding,rows,start) else home()
        }
    }

    private val resolver by lazy { AnimeResolver(applicationContext,client) }
    private val routes by lazy { AnimeRoutes(applicationContext) }
    private val index by lazy { AnimeIndex(applicationContext) }
    private var number = 1
    private var current: AnimeRoute? = null

    override fun onSaveInstanceState(outState: Bundle) {
        if (current!=null) outState.putInt("number",number)
        super.onSaveInstanceState(outState)
    }

    private fun find(n: Int) {
        if (n !in 1..minOf(total ?: 10000,10000)) return message("Enter a listed AniList episode.")
        if (viewer!=account.connectionKey()) return finish()
        number = n
        current = null
        visible = null
        subpage = false
        if (n>=unaired) return missing("AniList lists this episode as upcoming.")
        if (!client.connected && routes.reusable(anime,n)==null)
            return missing("Connect TMDb to check the exact series and release date.")
        screen(name,"AniList #$anime  ·  Episode $number") {
            note("Checking the episode and edition. Back cancels.")
        }
        load("Matching episode $n…",{
            runCatching { resolver.resolve(anime,n) }
        }) { result ->
            val route = result.getOrNull()
            when {
                result.isFailure -> missing("Couldn’t check the metadata. Check your connection or try again.")
                route==null -> missing("No single verified match. Try the full list or choose the edition once.")
                route.title.released==false -> missing("TMDb lists this episode as upcoming.",allowDirect=false)
                else -> {
                    if (route.title.absolute!=null && !route.correction) routes.save(route)
                    if (AnimeBinding.permits(this,route.title)) show(route)
                    else missing("The saved match changed. Check this episode again.")
                }
            }
        }
    }

    private fun directAnime(film: Boolean) {
        if (account.connectionKey()!=viewer || number !in 1..last || (film && number!=1)) return
        startActivity(Intent(this,TitleSourcesActivity::class.java)
            .putExtra("anime_only",anime).putExtra("anime_number",if (film) 0 else number)
            .putExtra("title",name).putExtra("search_alias",intent.getStringExtra("romaji"))
            .putExtra("search_mal",intent.getIntExtra("mal_id",0)))
    }

    private fun missing(why: String,allowDirect: Boolean=true) {
        screen(name,"AniList #$anime  ·  Episode $number") {
            note(why)
            if (number<unaired) {
                if (allowDirect && number in 1..last) {
                    action("Find direct anime sources  ·  Episode $number") { directAnime(false) }
                    if (number==1 && (total==null || total==1))
                        action("Find direct anime sources  ·  Film") { directAnime(true) }
                    note("Choose the file yourself. Direct search won’t save a match or update watch history.")
                }
                if (!client.connected) action("Connect TMDb") {
                    startActivity(Intent(this@AnimeMappingActivity,TmdbActivity::class.java))
                }
                mappingList()
                action("Try again") { find(number) }
                action("Correct this match") { home() }
            }
            navigate()
        }
    }

    private fun android.widget.LinearLayout.mappingList() {
        val label = if (index.installed) "Refresh" else "Download"
        action("$label full AniBridge list  ·  about 9 MB") {
            load("Reading public AniBridge mappings…",{ index.update() }) { find(number) }
        }
        note("One download from GitHub. This request sends no watch history. No scheduled refresh.")
    }

    private fun android.widget.LinearLayout.navigate(offerNext: Boolean=true) {
        if (offerNext && number<last)
            action("Next  ·  AniList ${number+1}") { find(number+1) }
        if (number>1) action("Previous  ·  AniList ${number-1}") { find(number-1) }
        if (total!=1) action("Jump to an AniList episode") {
            val input = android.widget.EditText(this@AnimeMappingActivity).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                hint = number.toString()
            }
            AlertDialog.Builder(this@AnimeMappingActivity).setTitle("AniList episode").setView(input)
                .setPositiveButton("Find") { _,_ -> find(input.text.toString().toIntOrNull() ?: 0) }
                .setNegativeButton("Cancel",null).show()
        }
    }

    private fun show(route: AnimeRoute) {
        current = route
        visible = null
        subpage = false
        val t = route.title
        val checked = t.released==true
        val store = LocalProgress(this)
        val watched = store.finished(t)
        val code = if (t.series) "S${t.season} E${t.episode}" else "Film"
        val label = when {
            watched -> "Watch again"
            store.read(t)!=null -> "Resume"
            t.series -> "Play episode $number"
            else -> "Choose film source"
        }
        screen(name,"AniList #$anime  ·  $number  →  ${Edition.label(t)}  ·  $code  ·  ${t.title}") {
            val continueHere = watched && checked && t.series && number<last
            if (continueHere) {
                val local = if (t.absolute!=null) store.resumeAnimeAt(anime,number,last) else null
                if (local!=null && local>number+1)
                    action("Continue on this device  ·  Episode $local","local_next") { find(local) }
                action("Find AniList episode ${number+1}","next") { find(number+1) }
            }
            if (checked) action(label,"play") {
                if (AnimeBinding.permits(this@AnimeMappingActivity,t))
                    launchSources(t,manual=!t.series || t.absolute==null)
                else find(number)
            }
            if (!checked) note("Release date unconfirmed. Check the release before choosing a file.")
            if (t.series || !checked) action("Choose a source") { playMapped(t) }
            t.overview?.takeIf { it.isNotBlank() }?.let { note(it) }
            val provider = if (t.lookupEpisode!=null) "  ·  Provider S${t.lookupSeason} E${t.lookupEpisode}" else ""
            val tvdb = if (t.tvdbEpisode!=null) "  ·  TVDB S${t.tvdbSeason} E${t.tvdbEpisode}" else ""
            note("${route.origin}  ·  TMDb ${t.tmdbId}  ·  ${t.imdbId}$provider$tvdb")
            val owner = account.connectionKey()
            if (watched && owner!=null && owner==viewer && checked && number>=next) action("Update AniList through episode $number") {
                val n = number
                AlertDialog.Builder(this@AnimeMappingActivity).setOnKeyListener(RemoteGuard()).setTitle(name)
                    .setMessage("Mark episode $n and all earlier episodes watched on AniList?")
                    .setPositiveButton("Save") { _,_ ->
                        load("Updating AniList…",{
                            if (!AnimeBinding.permits(applicationContext,t)) throw ServiceError("The match changed.")
                            account.markThrough(anime,n,owner)
                        }) { next=n+1; show(route); message("Saved on AniList through episode $n.") }
                    }.setNegativeButton("Cancel",null).show()
            }
            navigate(!continueHere)
            action("Review or correct this match") { home() }
            if (route.correction && t.mapping!=null) {
                val span = routes.corrections(anime,t.mapping)
                if (span.size>1) action("Remove this range   ·   ${span.size} corrections") {
                    AlertDialog.Builder(this@AnimeMappingActivity).setTitle("Remove the remaining corrections for this range?")
                        .setMessage("AniList $anime · Episodes ${span.first()}–${span.last()}. Other corrections will stay in place.")
                        .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                        .setPositiveButton("Remove") { _,_ ->
                            routes.forgetRange(anime,t.mapping)
                            find(number)
                        }.show()
                }
            }
            if (route.correction) action("Remove my correction") {
                routes.forget(anime,number)
                find(number)
            }
            mappingList()
        }
    }

    private fun films(rows: List<TmdbTitle>) {
        screen(name,"Which film corresponds to AniList episode $number?") {
            for (row in rows) action("${row.title}  ·  ${row.year}  ·  TMDb ${row.id}") {
                load("Checking film edition…",{
                    val movie = client.title(row.id,null,false) ?: throw ServiceError("No film details.")
                    val imdb = movie.imdbId ?: throw ServiceError("This film has no IMDb match.")
                    if (movie.id!=row.id || movie.released==false) throw ServiceError("Review the edition and release date.")
                    PlaybackTitle(movie.title,movie.year,imdb,tmdbId=movie.id,releaseYear=movie.year.toIntOrNull(),
                        released=movie.released)
                }) { confirm(it) }
            }
            action("Change search") { home() }
        }
    }

    private fun confirm(t: PlaybackTitle) {
        val label = if (t.series) "S${t.season} E${t.episode} · ${t.title}" else "Film"
        AlertDialog.Builder(this).setTitle("Correct AniList episode $number?")
            .setMessage("$name → ${Edition.label(t)} · ${t.imdbId} · $label")
            .setOnKeyListener(RemoteGuard()).setPositiveButton("Save match") { _,_ ->
                val route = routes.corrected(anime,number,t)
                routes.save(route)
                show(route)
            }.setNegativeButton("Cancel",null).show()
    }

    private fun home() {
        current = null
        visible = null
        subpage = true
        val existing = AnimeBinding.get(this,anime)
        screen(name,"AniList #$anime · Episode $number · Correct this episode or confirm an entire season.") {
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
            val text = field("Title or original name",name)
            action("Find series on TMDb") {
                val term = text.text.toString().trim()
                if (term.isNotEmpty()) load("Matching series…",{ client.search(term,true) }) { choose(it) }
            }
            action("Find a film on TMDb") {
                val term = text.text.toString().trim()
                if (term.isNotEmpty()) load("Looking for films…",{ client.search(term,false) }) { films(it) }
            }
            action("Return to episode $number") { find(number) }
        }
    }

    private fun choose(results: List<TmdbTitle>) {
        subpage = true
        screen(name,"Choose the exact series, then its season or specials.") {
            if (results.isEmpty()) note("No series found. Try the original title.")
            for (m in results) action("${m.title}  ·  ${m.year}  ·  TMDb ${m.id}","tmdb:${m.id}") {
                load("Checking series identity…",{
                    val detail = client.title(m.id,null,true) ?: throw ServiceError("Missing series details.")
                    val id = detail.imdbId ?: throw ServiceError("No IMDb match. Choose another edition.")
                    val show = PlaybackTitle(detail.title,detail.year,id,releaseYear=detail.year.toIntOrNull(),tmdbId=m.id)
                    show to client.seasons(m.id)
                }) { (show,numbers) ->
                    screen(Edition.label(show),"Select the matching season for $name") {
                        if (numbers.isEmpty()) note("No numbered seasons found.")
                        for (s in numbers) action(if (s==0) "Specials" else "Season $s") {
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
            action("Correct only AniList episode $number") {
                val choices = rows.filter { it.released!=false }.sortedBy { it.episode }
                if (choices.isEmpty()) message("No released episodes in this season.")
                else AlertDialog.Builder(this@AnimeMappingActivity).setTitle("AniList $number matches…")
                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                    .setItems(choices.map { "S$season E${it.episode}  ·  ${it.title}" }.toTypedArray()) { _,i ->
                        confirm(choices[i])
                    }.show()
            }
            action("Correct a range starting at AniList $number") { correctSpan(show,season,rows) }
            note("Or match a continuous range starting at AniList episode 1.")
            val start = field("First TV episode","1")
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

    private fun correctSpan(show: PlaybackTitle, season: Int, rows: List<PlaybackTitle>) {
        screen(name,"AniList $number onward  ·  ${Edition.label(show)}  ·  Season $season") {
            note("Choose up to 100 released episodes within this TV season. You can add another range for the next season.")
            val start = field("First TV episode","1")
            val length = field("Number of episodes")
            for (local in listOf(false,true)) action(if (local) "Provider restarts at S1 E1" else "Use TV numbers") {
                val first = start.text.toString().toIntOrNull() ?: 0
                val count = length.text.toString().toIntOrNull() ?: 0
                val span = AnimeSpan.map(anime,number,first,count,last,rows,local)
                if (span.isEmpty()) message("Check the episode numbers, release dates and range length.")
                else {
                    val replaced = span.count { routes.get(anime,requireNotNull(it.title.absolute))?.correction==true }
                    val details = "AniList $number–${number+count-1} → ${Edition.label(show)} · ${show.imdbId} · S$season E$first–${first+count-1}" +
                        (if (local) "\nSearch as S1 E1–$count." else "\nUse TV episode numbers.") +
                        (if (replaced>0) "\nThis replaces $replaced previous corrections." else "")
                    AlertDialog.Builder(this@AnimeMappingActivity).setTitle("Save this range?")
                        .setMessage(details).setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                        .setPositiveButton(if (replaced>0) "Replace" else "Save") { _,_ ->
                            routes.saveRange(span)
                            show(span.first())
                        }.show()
                }
            }
            action("Back to this season") { assign(show,season,rows) }
        }
    }

    private fun episodes(binding: AnimeBinding,rows: List<PlaybackTitle>,start: Int) {
        subpage = true
        visible = Triple(binding,rows,start)
        val list = rows.mapNotNull(binding::map).filter { AnimeBinding.permits(this,it) }.sortedBy { it.episode }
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
                else episodeRow(ep,label+if (progress.finished(ep)) "  ✓" else "") { playMapped(ep) }
            }
            if (start+40<list.size) action("More episodes") { episodes(binding,rows,start+40) }
            if (start>0) action("Previous episodes") { episodes(binding,rows,start-40) }
            val owner = account.connectionKey()
            val done = list.filter { progress.finished(it) && it.released==true }
                .map { requireNotNull(it.episode)-binding.first+1 }.filter { it in 1 until unaired }
            if (owner!=null && done.isNotEmpty()) action("Update AniList progress…") {
                AlertDialog.Builder(this@AnimeMappingActivity).setOnKeyListener(RemoteGuard())
                    .setTitle("Watched through which episode?")
                    .setItems(done.map { "Episode $it" }.toTypedArray()) { _,i ->
                        val n = done[i]
                        AlertDialog.Builder(this@AnimeMappingActivity).setOnKeyListener(RemoteGuard())
                            .setTitle(name).setMessage("Save progress through episode $n on AniList? This includes all earlier episodes.")
                            .setNegativeButton("Cancel",null).setPositiveButton("Save") { _,_ ->
                                load("Saving AniList progress…",{
                                    if (AnimeBinding.get(applicationContext,anime)?.token!=binding.token || routes.get(anime,n)?.correction==true)
                                        throw ServiceError("Confirm the anime match again.")
                                    account.markThrough(anime,n,owner)
                                }) { message("AniList saved through episode $n.") }
                            }.show()
                    }.setNegativeButton("Cancel",null).show()
            }
            action("Review match") { home() }
        }
    }

    private fun launchSources(t: PlaybackTitle,manual: Boolean) {
        if (account.connectionKey()!=viewer) return finish()
        val canContinue = t.series && t.absolute==number && number<last && t.released==true
        startActivityForResult(TitleSourcesActivity.intent(this,t,manual)
            .putExtra("search_alias",intent.getStringExtra("romaji").orEmpty().ifBlank { name })
            .putExtra("search_anime",name)
            .putExtra("search_mal",intent.getIntExtra("mal_id",0))
            .putExtra("find_next_anime",canContinue),FIND_NEXT)
    }

    @Deprecated("Fire TV activity result")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode!=FIND_NEXT || resultCode!=RESULT_OK || data==null) return
        val t = current?.title ?: return
        if (data.getIntExtra("next_number",0)==number+1 && t.absolute==number && number<last &&
            viewer==account.connectionKey() && AnimeBinding.permits(this,t) && LocalProgress(this).finished(t))
            find(number+1)
    }

    private fun playMapped(t: PlaybackTitle) {
        if (AnimeBinding.permits(this,t)) launchSources(t,manual=true)
        else home()
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        cancelRequest()
        if (subpage) find(number) else finish()
    }

    companion object {
        private const val FIND_NEXT = 981
        fun request(context: Context,title: AnimeTitle) = Intent(context,AnimeMappingActivity::class.java)
            .putExtra("romaji",title.romaji).putExtra("mal_id",title.malId ?: 0)
            .putExtra("id",title.id).putExtra("name",title.title).putExtra("total",title.total ?: 0)
            .putExtra("next",title.next ?: 0).putExtra("unaired",title.unaired ?: Int.MAX_VALUE)
    }
}
