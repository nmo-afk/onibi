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
        if (canonical.tmdbId!=show.tmdbId) return null
        return canonical.copy(anime=anime,mapping=token,absolute=n,lookupSeason=if (localOrder) 1 else null,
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
            val binding = get(c,id)
            if (t.absolute!=null && (binding==null || t.mapping!=binding.token)) return AnimeRoutes(c).permits(t)
            if (binding==null || t.tvdbSeason!=null || t.tvdbEpisode!=null) return false
            val mapped = binding.map(t) ?: return false
            val n = (t.episode ?: return false)-binding.first+1
            if ((t.absolute!=null && t.absolute!=n) || AnimeRoutes(c).get(id,n)?.correction==true) return false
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
    private lateinit var guide: AnimeGuide
    private val name get() = guide.entry.title
    private val total get() = guide.total
    private var next = 0
    private val unaired get() = guide.upcoming ?: Int.MAX_VALUE
    private val last get() = guide.last
    private var subpage = false
    private var viewer: String? = null
    private val local by lazy { AnimeProgress(applicationContext) }
    private var browser: AnimeEpisodeBrowser? = null
    private var progress = emptyMap<Int,AnimeMark>()
    private var inList = false
    private var opened = false
    private var returning = false
    private var continuing: Intent?=null
    private var playSelection=false
    private var returnAfterPlay=false

    private fun playSelected(route: PlaybackTitle?=null): Boolean {
        if (!playSelection) return false
        playSelection=false
        if (!sameViewer() || !guide.canPlay(number,route) || isFinishing) return false
        if (route!=null && !AnimeBinding.permits(this,route)) return false
        returnAfterPlay=true
        if (route==null) directAnime(false,manual=false) else launchSources(route,manual=false)
        return true
    }

    private fun Intent.episodeMetadata(run: Int)=apply {
        putExtra(RUN_NUMBER,run)
        putExtra(REPLAY_EPISODE,!guide.film && (progress[number]?.done ?: (number<=guide.watched)))
        if (guide.refreshed) {
            val next=number+1
            putExtra("anilist_next",if (!guide.film && guide.released(next)==true) next else 0)
            putExtra("next_name",guide.names[next])
        }
        putExtra("from_anime_browser",true)
        putExtra("series_backdrop",guide.entry.backdropUrl)
        putExtra("loading_poster",guide.entry.posterUrl)
    }

    private fun beginNext(n: Int,request: Intent) {
        if (!sameViewer() || guide.film || guide.released(n)!=true ||
            (progress[n]?.done==true && !request.getBooleanExtra(REPLAY_HANDOFF,false))) {
            browse(n)
            return
        }
        continuing=request
        find(n)
    }

    private fun launchNextIfReady(route: PlaybackTitle?=null): Boolean {
        val request=continuing ?: return false
        continuing=null
        if (!sameViewer() || guide.film || guide.released(number)!=true ||
            request.getIntExtra("next_number",0)!=number || request.getIntExtra("id",0)!=anime ||
            (progress[number]?.done==true && !request.getBooleanExtra(REPLAY_HANDOFF,false)) || isFinishing) return false
        val run=request.getIntExtra(RUN_NUMBER,1).coerceIn(1,10000)
        val manual=request.getBooleanExtra("manual",false)
        if (route!=null && !request.getBooleanExtra(DIRECT_ADVANCE,false)) {
            if (route.absolute!=number || route.anime!=anime || route.released!=true || !route.series ||
                !AnimeBinding.permits(this,route)) return false
            launchSources(route,manual,run)
        } else directAnime(false,manual,run)
        return true
    }
    private fun sameViewer() = viewer==account.connectionKey() && local.current()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (anime<=0 || intent.getStringExtra("name").isNullOrBlank()) return finish()
        viewer = account.connectionKey()
        local.scope
        val seed = AnimeTitle(anime,intent.getStringExtra("name").orEmpty(),"","AniList",null,null,emptyList(),
            total=intent.getIntExtra("total",0).takeIf { it>0 },
            next=intent.getIntExtra("next",0).takeIf { it>0 && viewer!=null && viewer==intent.getStringExtra("viewer") },
            unaired=intent.getIntExtra("unaired",0).takeIf { it>0 },
            romaji=intent.getStringExtra("romaji"),malId=intent.getIntExtra("mal_id",0).takeIf { it>0 },
            year=intent.getIntExtra("year",0).takeIf { it in 1900..2200 },
            format=intent.getStringExtra("format"),status=intent.getStringExtra("status"))
        guide = AnimeGuide(seed)
        val saved = savedInstanceState?.getInt("number",0)?.takeIf { it>0 }
        val reopen = savedInstanceState?.getBoolean("detail")==true
        val requested = intent.getIntExtra("requested_episode",0).takeIf { savedInstanceState==null && it in 1..10000 }
        readGuide(saved ?: requested,reopen || requested!=null,
            savedInstanceState?.getBoolean("show_information") ?: (requested==null))
    }

    private val descriptions=java.util.concurrent.Executors.newSingleThreadExecutor()
    override fun onDestroy() {
        descriptions.shutdownNow()
        super.onDestroy()
    }
    private fun readGuide(saved: Int?,reopen: Boolean=false,information:Boolean=false) {
        screen(name,"AniList  ·  Checking episode numbers and your progress…") { note("Back cancels.") }
        load("Opening AniList…",{
            val fresh = runCatching { account.guide(anime,viewer) }.getOrNull()
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            fresh to local.read(anime)
        }) { (fresh,marks) ->
            if (!sameViewer()) return@load finish()
            if (fresh!=null) {
                guide=fresh
                if (!fresh.film && (fresh.pictures.isEmpty() || fresh.plots.isEmpty())) descriptions.execute {
                    val result=runCatching { AnimeDetails.enrich(fresh) }.getOrNull() ?: return@execute
                    runOnUiThread {
                        if (isDestroyed || isFinishing || guide!==fresh || !sameViewer()) return@runOnUiThread
                        guide=result
                        browser?.details(result)
                    }
                }
            }
            next=guide.next ?: 0
            progress=guide.reconcile(marks)
            val start=if (saved==null && !EpisodeDisplay(this).autoFocus) 1 else guide.focus(progress,saved)
            when {
                last==0 -> {
                    number=1
                    screen(name,"AniList  ·  No released episodes yet") {
                        note(guide.upcomingLabel(1))
                        action("Refresh AniList") { readGuide(null) }
                        action("Back") { finish() }
                    }
                }
                intent.getBooleanExtra(ANIME_ADVANCE,false) && start==saved && !guide.film -> {
                    intent.removeExtra(ANIME_ADVANCE)
                    beginNext(start,intent)
                }
                guide.film && intent.getBooleanExtra("film_start",false) -> {
                    intent.removeExtra("film_start")
                    intent.putExtra("return_to_film",true)
                    number=1
                    directAnime(true,intent.getBooleanExtra("film_manual",false))
                }
                guide.film || (reopen && start==saved) -> find(start)
                else -> browse(start,information)
            }
        }
    }

    private fun browse(at: Int?=null,information:Boolean=false) {
        if (!sameViewer()) return finish()
        current=null
        visible=null
        returning=false
        continuing=null
        playSelection=false
        returnAfterPlay=false
        inList=true
        subpage=false
        number=guide.focus(progress,at)
        browser=AnimeEpisodeBrowser(this,tv,guide,progress,number,{ n ->
            if (n<=last) find(n,play=true)
            else android.widget.Toast.makeText(this,guide.upcomingLabel(n),android.widget.Toast.LENGTH_SHORT).show()
        },{ jump(browser?.selected ?: number) }).also { ui ->
            ui.optionsFor={ n -> find(n) }
            ui.change={ n,done ->
                if (sameViewer() && n<=last) {
                    val api=AniListClient(applicationContext)
                    val viewer=api.connectionKey()
                    local.mark(anime,n,done,name,guide.film)
                    progress=guide.reconcile(local.read(anime))
                    browse(n)
                    ShelfChanges.changed(true)
                    if (viewer!=null) WatchActions.execute(this,{
                        api.syncEpisode(anime,n,viewer,if (done) "watched" else "unwatched")
                        ShelfChanges.changed(true)
                    }) {}
                }
            }
            ui.startOnInformation=information
            ui.display()
        }
    }

    private fun returnToList(keep: Int?=null) {
        val selected = keep ?: number
        visible=null
        current=null
        returning=true
        screen(name,"Updating your place…") {}
        load("Reading saved progress…",{ local.read(anime) }) {
            if (!sameViewer()) return@load finish()
            val advanced = it[selected]?.done==true && progress[selected]?.done!=true
            progress=guide.reconcile(it)
            browse(if (advanced && keep==null) null else selected)
        }
    }

    private fun jump(from: Int) {
        val input = android.widget.EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = from.toString()
        }
        AlertDialog.Builder(this).setTitle("AniList episode  ·  1–$last").setView(input)
            .setOnKeyListener(RemoteGuard()).setPositiveButton("Go") { _,_ ->
                val n = input.text.toString().toIntOrNull() ?: 0
                if (n in 1..last) {
                    if (inList) browse(n) else find(n)
                } else android.widget.Toast.makeText(this,"Choose an available episode.",android.widget.Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Cancel",null).show()
    }

    override fun onRestart() {
        super.onRestart()
        if (!sameViewer()) return finish()
        if (returning || returnAfterPlay || continuing!=null) return
        if (browser?.showingInformation==true) return
        if (inList) {
            browser?.let { returnToList(it.selected) }
            return
        }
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
        outState.putInt("number",browser?.selected ?: number)
        outState.putBoolean("detail",!inList && current!=null)
        outState.putBoolean("show_information",inList && browser?.showingInformation==true)
        super.onSaveInstanceState(outState)
    }

    private fun find(n: Int,play: Boolean=false) {
        playSelection=play
        if (n !in 1..minOf(total ?: 10000,10000)) return message("Enter a listed AniList episode.")
        if (!sameViewer()) return finish()
        browser = null
        inList = false
        opened = true
        number = n
        current = null
        visible = null
        subpage = false
        if (n>=unaired) return missing("AniList lists this episode as upcoming.")
        if (continuing?.getBooleanExtra(DIRECT_ADVANCE,false)==true)
            return missing("Playing through the AniList entry.")
        if (!client.connected && routes.reusable(anime,n)==null)
            return missing("AniList numbering  ·  No linked TV edition")
        screen(name,"AniList #$anime  ·  Episode $number") {
            note("Checking the episode and edition. Back cancels.")
        }
        load("Matching episode $n…",{
            runCatching { resolver.resolve(anime,n) }
        }) { result ->
            if (!sameViewer()) return@load finish()
            val route = result.getOrNull()
            when {
                result.isFailure -> missing("TV metadata is unavailable. AniList sources are still available.")
                route==null -> missing("No unique TV match. Use the AniList entry or review the TV mapping.")
                route.title.released==false -> missing("TMDb lists this episode as upcoming.",allowDirect=false)
                else -> {
                    if (route.title.absolute!=null && !route.correction && route.revision!=null &&
                        !routes.permits(route.title)) routes.save(route)
                    if (AnimeBinding.permits(this,route.title)) show(route)
                    else missing("The saved match changed. Check this episode again.",allowDirect=false)
                }
            }
        }
    }

    private fun directAnime(film: Boolean,manual: Boolean=true,run: Int=1) {
        if (!sameViewer() || number !in 1..last || (film && number!=1)) return
        startActivityForResult(Intent(this,TitleSourcesActivity::class.java)
            .putExtra("anime_only",anime).putExtra("anime_number",if (film) 0 else number)
            .putExtra("manual",manual).putExtra("anime_episode_label",guide.names[number])
            .putExtra("title",name).putExtra("search_alias",guide.entry.romaji)
            .putExtra("search_mal",guide.entry.malId ?: 0)
            .putExtra("release_year",guide.entry.year ?: 0)
            .putExtra("anilist_released",guide.released(number)==true && film==guide.film)
            .putExtra("anime_scope",local.scope).episodeMetadata(run),FIND_NEXT)
    }

    private fun missing(why: String,allowDirect: Boolean=true) {
        if (allowDirect && (launchNextIfReady() || playSelected())) return
        playSelection=false
        continuing=null
        val play = allowDirect && guide.released(number)==true && number in 1..last
        screen(name,episodeHeading(),if (play) "play" else "native") {
            if (number<unaired) {
                if (allowDirect && number in 1..last) {
                    if (play) {
                        val label = when {
                            progress[number]?.done==true -> "Watch again"
                            progress[number]?.percent!=null -> "Resume"
                            guide.film -> "Play film"
                            else -> "Play episode $number"
                        }
                        action(label,"play") { directAnime(guide.film,manual=false) }
                    }
                    nativeAction()
                    if (number==1 && (total==null || total==1) && guide.entry.format==null)
                        action("Find direct anime sources  ·  Film") { directAnime(true) }
                }
                note(why)
                if (!client.connected) action("Connect TMDb") {
                    startActivity(Intent(this@AnimeMappingActivity,TmdbActivity::class.java))
                }
                mappingList()
                action("Try again") { find(number) }
                action("Correct this match") { home() }
            }
            if (number>=unaired) note(why)
            navigate()
        }
    }

    private fun episodeHeading() = listOfNotNull("AniList",guide.entry.year?.toString(),
        if (guide.film) "Film" else "Episode $number",guide.names[number]).joinToString("  ·  ")

    private fun android.widget.LinearLayout.nativeAction() {
        action(if (guide.film) "Find AniList film sources" else "Find AniList sources  ·  Episode $number","native") {
            directAnime(guide.film)
        }
        note(if (guide.released(number)==true) "Verified anime files can save your place locally. Other sources need confirmation."
            else "Release unconfirmed. Choose a direct file manually. History stays unchanged.")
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
        if (!guide.film) {
            action("All AniList episodes") { returnToList() }
            if (last>1) action("Jump to an AniList episode") { jump(number) }
        }
        if (!guide.refreshed) action("Refresh AniList details") { readGuide(number,true) }
    }

    private fun show(route: AnimeRoute) {
        current = route
        visible = null
        subpage = false
        val t = route.title
        if (launchNextIfReady(t) || playSelected(t)) return
        val checked = t.released==true && number in 1..last
        val store = LocalProgress(this)
        val watched = store.finished(t)
        val code = if (t.series) "S${t.season} E${t.episode}" else "Film"
        val label = when {
            watched -> "Watch again"
            store.read(t)!=null -> "Resume"
            t.series -> "Play episode $number"
            else -> "Play film"
        }
        screen(name,episodeHeading()) {
            val continueHere = watched && checked && t.series && number<last
            if (continueHere) {
                val local = if (t.absolute!=null) store.resumeAnimeAt(anime,number,last) else null
                if (local!=null && local>number+1)
                    action("Continue on this device  ·  Episode $local","local_next") { find(local) }
                action("Find AniList episode ${number+1}","next") { find(number+1) }
            }
            if (checked) action(label,"play") {
                if (AnimeBinding.permits(this@AnimeMappingActivity,t))
                    launchSources(t,manual=t.absolute==null)
                else find(number)
            }
            if (!checked) note("Release date unconfirmed. Check the release before choosing a file.")
            action("Choose a source") { playMapped(t) }
            t.overview?.takeIf { it.isNotBlank() }?.let { note(it) }
            val provider = if (t.lookupEpisode!=null) "  ·  Provider S${t.lookupSeason} E${t.lookupEpisode}" else ""
            val tvdb = if (t.tvdbEpisode!=null) "  ·  TVDB S${t.tvdbSeason} E${t.tvdbEpisode}" else ""
            nativeAction()
            note("TV match  ·  ${Edition.label(t)}  ·  $code  ·  ${t.title}")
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
                        }) {
                            next=n+1
                            guide=guide.copy(entry=guide.entry.copy(next=next))
                            show(route)
                            message("Saved on AniList through episode $n.")
                        }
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
                    load("Loading episodes…",{ client.episodes(requireNotNull(existing.show.tmdbId),existing.show,existing.season,uniqueOnly=true) }) {
                        episodes(existing,it,-1)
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
                            load("Checking episode numbers…",{ client.episodes(m.id,show,s,uniqueOnly=true) }) { rows -> assign(show,s,rows) }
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
                            episodes(binding,rows,-1)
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

    private fun episodes(binding: AnimeBinding,rows: List<PlaybackTitle>,pageStart: Int) {
        subpage = true
        val list = rows.mapNotNull(binding::map).filter { AnimeBinding.permits(this,it) }.sortedBy { it.episode }
        val at = list.indexOfFirst { it.absolute==number }.coerceAtLeast(0)
        val start = if (pageStart<0) at/40*40 else pageStart
        val selected = if (at in start until start+40) at else start
        visible = Triple(binding,rows,start)
        val progress = LocalProgress(this)
        progress.remember(list)
        val resume = progress.nextEpisode(list)
        screen(name,"${Edition.label(binding.show)} · AniList numbers on the left. Choose a source to confirm the file.",
            list.getOrNull(selected)?.providerId) {
            val preferred = resume ?: list.firstOrNull { (it.episode ?: 0)-binding.first+1==next && !progress.finished(it) }
            if (preferred!=null && preferred.released==true && (preferred.episode ?: 0)-binding.first+1 < unaired)
                action("Continue  ·  ${preferred.title}") { playMapped(preferred) }
            for (ep in list.drop(start).take(40)) {
                val n = requireNotNull(ep.episode)-binding.first+1
                val label = "$n  →  S${ep.season} E${ep.episode}  ·  ${ep.title}"
                if (n>=unaired || ep.released==false) note("$label · ${guide.airDate(n)?.airLabel() ?: ep.airDate?.airLabel() ?: "Upcoming"}")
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
                                }) {
                                    next=n+1
                                    guide=guide.copy(entry=guide.entry.copy(next=next))
                                    message("AniList saved through episode $n.")
                                }
                            }.show()
                    }.setNegativeButton("Cancel",null).show()
            }
            action("Review match") { home() }
        }
    }

    private fun launchSources(t: PlaybackTitle,manual: Boolean,run: Int=1) {
        if (!sameViewer()) return finish()
        startActivityForResult(TitleSourcesActivity.intent(this,t,manual)
            .putExtra("search_alias",guide.entry.romaji.orEmpty().ifBlank { name })
            .putExtra("search_anime",name)
            .putExtra("anime_year",guide.entry.year ?: 0)
            .putExtra("anime_film",guide.film)
            .putExtra("anime_episode_label",guide.names[number])
            .putExtra("search_mal",guide.entry.malId ?: 0)
            .episodeMetadata(run),FIND_NEXT)
    }

    @Deprecated("Fire TV activity result")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode!=FIND_NEXT) return
        if (intent.getBooleanExtra("return_to_film",false)) return finish()
        val fromList=returnAfterPlay
        returnAfterPlay=false
        if ((resultCode==PreviewActivity.RETURN_TO_BROWSE || (fromList && resultCode!=RESULT_OK)) && !guide.film) {
            cancelRequest()
            return returnToList(number)
        }
        if (resultCode!=RESULT_OK || data==null) {
            if (current==null && !guide.film && opened && !inList) returnToList(number)
            return
        }
        val n=data.getIntExtra("next_number",0)
        if (n!=number+1 || n>last || !sameViewer() || data.getIntExtra("id",0)!=anime) return
        if (!data.getBooleanExtra(DIRECT_ADVANCE,false)) {
            val t=current?.title ?: return
            if (t.absolute!=number || !AnimeBinding.permits(this,t)) return
        }
        beginNext(n,data)
    }

    private fun playMapped(t: PlaybackTitle) {
        if (AnimeBinding.permits(this,t)) launchSources(t,manual=true)
        else home()
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        if (browser?.closeInformation()==true) return
        continuing=null
        cancelRequest()
        when {
            subpage -> find(number)
            inList || guide.film || last==0 || !opened || returning -> finish()
            else -> returnToList()
        }
    }

    companion object {
        private const val FIND_NEXT = 981
        fun request(context: Context,title: AnimeTitle) = Intent(context,AnimeMappingActivity::class.java)
            .putExtra("format",title.format).putExtra("status",title.status).putExtra("year",title.year ?: 0)
            .putExtra("viewer",AniListClient(context).connectionKey())
            .putExtra("romaji",title.romaji).putExtra("mal_id",title.malId ?: 0)
            .putExtra("id",title.id).putExtra("name",title.title).putExtra("total",title.total ?: 0)
            .putExtra("next",title.next ?: 0).putExtra("unaired",title.unaired ?: Int.MAX_VALUE)
    }
}
