package tv.onibi.app

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.Future

private val diacritics = Regex("\\p{M}+")
private val breaks = Regex("[^\\p{L}\\p{N}]+")
internal fun searchText(raw: String): String = java.text.Normalizer.normalize(raw.take(500),java.text.Normalizer.Form.NFD)
    .lowercase().replace(diacritics,"").replace(breaks," ").trim()

internal fun searchRank(term: String, title: String): Int {
    val needle = searchText(term)
    val candidate = searchText(title)
    return when {
        needle.isBlank() -> 5
        candidate == needle -> 0
        candidate.startsWith("$needle ") -> 1
        " $needle " in " $candidate " -> 2
        candidate.contains(needle) -> 3
        else -> 4
    }
}

/** Scan the whole list before trimming so exact numbers on late pages still win. */
internal fun stationMatches(stations: List<XtreamChannel>,query: String): List<XtreamChannel> {
    val term=searchText(query)
    if (term.isEmpty()) return emptyList()
    val tokens=term.split(' ')
    val buckets=List(6) { ArrayList<XtreamChannel>() }
    for (c in stations) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val text=searchText(c.name)
        val rank=when {
            c.number==query -> 0
            text==term -> 1
            text.startsWith("$term ") -> 2
            " $term " in " $text " -> 3
            text.contains(term) -> 4
            tokens.size>1 && tokens.all { " $it " in " $text " } -> 5
            else -> continue
        }
        if (buckets[rank].size<300) buckets[rank].add(c)
    }
    return buckets.flatten().take(300)
}

internal fun android.content.Context.liveSearch(feed: String?=null,group: String?=null,label: String?=null,ids: Array<String>?=null) =
    Intent(this,SearchActivity::class.java).putExtra("live_search",true).putExtra("feed",feed)
        .putExtra("group",group).putExtra("group_name",label).putExtra("favourites",ids)

internal class SearchActivity : ServiceScreen() {
    private data class Hit(val key: String,val title: String,val label: String,val open: () -> Unit)
    private val workerPool = Executors.newFixedThreadPool(3)
    private val jobs = mutableListOf<Future<*>>()
    private var version = 0
    private val tmdb by lazy { TmdbClient(this) }
    private val results = linkedMapOf<String,List<Hit>?>()
    private val errors = mutableSetOf<String>()
    private var term = ""
    private var liveField: android.widget.EditText?=null
    private var range=ListingRange.DAY
    private val pages=mutableMapOf<String,Int>()
    private val starred by lazy { intent.getBooleanExtra("starred",false) }
    private val animeOnly by lazy { intent.getBooleanExtra("anime_only",false) }
    private val liveOnly by lazy { intent.getBooleanExtra("live_search",false) }
    private val feedFilter by lazy { intent.getStringExtra("feed") }
    private val groupFilter by lazy { intent.getStringExtra("group") }
    private val stationIds by lazy { intent.getStringArrayExtra("favourites")?.toSet() }
    private val groupLabel by lazy { intent.getStringExtra("group_name") ?: feedFilter ?: "All connections" }
    private var browsing = false
    private var choosing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        term=savedInstanceState?.getString("term").orEmpty()
        range=ListingRange.values().firstOrNull { it.name==savedInstanceState?.getString("range") } ?: ListingRange.DAY
        edit()
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("term",if (browsing) term else liveField?.text?.toString() ?: term)
        out.putString("range",range.name)
        super.onSaveInstanceState(out)
    }

    private fun cancelJobs() {
        version++
        jobs.forEach { it.cancel(true) }
        jobs.clear()
    }
    private fun edit() {
        cancelJobs()
        browsing = false
        choosing = false
        val hint = if (animeOnly) "Search AniList for an anime title." else if (liveOnly) "$groupLabel  ·  Saved channels and listings. Search by name, number, programme or team."
            else "Search Watch later, recent titles and saved TV data. Online search sends the words to TMDb and AniList."
        screen(if (animeOnly) "Search Anime" else if (liveOnly) "Search Live TV" else "Search all",hint) {
            val query = field(if (liveOnly) "Channel, programme or team" else "Title, channel or event",term)
            fun submit(online: Boolean) {
                term = query.text.toString().trim().take(120)
                if (searchText(term).isBlank()) message("Enter a name.") else search(online)
            }
            if (liveOnly) {
                liveField=query
                query.imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                query.setOnEditorActionListener { _,action,_ ->
                    if (action==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { submit(false); true } else false
                }
                action("Search window   ·   ${range.label}","range") {
                    val options=ListingRange.values().filter { it!=ListingRange.REPLAY || feedFilter!="M3U" && xtream()!=null }
                    AlertDialog.Builder(this@SearchActivity).setTitle("Saved TV listings")
                        .setOnKeyListener(RemoteGuard()).setItems(options.map { it.label }.toTypedArray()) { _,i ->
                            term=query.text.toString()
                            range=options[i]
                            edit()
                        }.setNegativeButton("Back",null).show()
                }
            }
            if (!liveOnly) action(if (animeOnly) "Search AniList" else "Search all") { submit(true) }
            if (!animeOnly) action(when {
                !liveOnly -> "Search saved data only"
                range==ListingRange.CHANNELS -> "Find channels"
                range==ListingRange.REPLAY -> "Find available replays"
                else -> "Find channels and programmes"
            }) { submit(false) }
            if (liveOnly) {
                val account=xtream()?.takeIf { feedFilter!="M3U" }
                if (account!=null && stationIds==null) {
                    val group=XtreamGroup(groupFilter,groupLabel)
                    action(if (groupFilter==null) "Refresh Xtream channels for search" else "Refresh channels in this group") {
                        term=query.text.toString().trim()
                        load("Updating the channel index…",{
                            GuideStore(applicationContext,account.scope).use { it.refreshChannels(account,group) { applicationContext.xtream()?.scope==account.scope } }
                        }) { count -> message("Saved $count channels. Search by name or channel number.") }
                    }
                }
                if (account!=null) action("Update Xtream programme listings") {
                    load("Downloading TV listings…",{
                        GuideStore(applicationContext,account.scope).use { it.importGuide(account) }
                    }) { count -> message("Saved $count TV listings.") }
                }
                val m3u=M3uProfile.current(this@SearchActivity)?.takeIf { feedFilter!="Xtream" && it.xml.isNotBlank() }
                if (m3u!=null) action("Update M3U programme listings") {
                    load("Downloading TV listings…",{
                        GuideStore(applicationContext,m3u.scope).use { m3u.download(it) }
                    }) { count -> message("Saved $count TV listings.") }
                }
            }
        }
    }
    private fun search(online: Boolean) {
        cancelJobs()
        browsing = true
        liveField=null
        choosing = false
        val query = term
        results.clear()
        pages.clear()
        errors.clear()
        val generation = version
        fun group(name: String,ranked: Boolean=false,lookup: () -> List<Hit>) {
            results[name] = null
            jobs += workerPool.submit {
                val found = runCatching {
                    val hits=lookup().distinctBy { it.key }
                    (if (ranked) hits else hits.sortedBy { searchRank(query,it.title) }).take(if (liveOnly) 300 else 12)
                }
                runOnUiThread {
                    if (generation!=version || isFinishing) return@runOnUiThread
                    results[name] = found.getOrDefault(emptyList())
                    if (found.isFailure) errors.add(name)
                    if (!choosing) display()
                }
            }
        }
        if (animeOnly) {
            group("Anime") {
                AniListClient(applicationContext).search(query).map { t ->
                    Hit("anime/${t.id}",t.title,"${t.title}  ·  ${t.subtitle}") {
                        startActivity(AnimeMappingActivity.request(this,t))
                    }
                }
            }
            display()
            return
        }
        val account = xtream()
        val owner = TraktClient(this).connectionKey()
        if (!liveOnly) group("Watch later and recent titles") {
            val history = LocalProgress(applicationContext,owner)
            val saved = WatchLater(applicationContext).list()
            val recent = (history.latest(true)+history.latest(false)).map { SavedTitle(it,false,it.updatedAt ?: 0) }
            (saved+recent).mapNotNull { row ->
                val t = row.title
                val label = Edition.label(t) + if (t.series) "   ·   S${t.season} E${t.episode}   ·   ${t.title}" else ""
                if (searchRank(query,label)>=4) return@mapNotNull null
                Hit("recent/${t.providerId}",label,label) {
                    if (owner == TraktClient(this).connectionKey() && AnimeBinding.permits(this,t)) {
                        val target = if (row.show) TraktActivity.showIntent(this,t,t.tmdbId)
                            else TitleSourcesActivity.intent(this,t,manual=t.anime!=null && t.absolute==null)
                        startActivity(target)
                    } else message("Reopen search after checking this account or anime match.")
                }
            }
        }
        val feeds = listOfNotNull(account?.let { "Xtream" to it.scope },
            M3uProfile.current(this)?.let { "M3U" to it.scope })
        for ((service,scope) in feeds) {
            if (feedFilter!=null && service!=feedFilter) continue
            if (range==ListingRange.REPLAY && service!="Xtream") continue
            val matches by lazy {
                GuideStore(applicationContext,scope).use { db ->
                    if (starred || stationIds!=null) db.favouriteChannels(groupFilter) else db.channels(groupFilter)
                }
            }
            fun stillConnected(): Boolean {
                val current = if (service=="M3U") M3uProfile.current(this)?.scope else xtream()?.scope
                if (scope==current) return true
                message("The selected connection changed. Search again.")
                return false
            }
            fun guide(c: XtreamChannel,time: Long?=null) {
                if (!stillConnected()) return
                startActivity(Intent(this,TimelineActivity::class.java).putExtra("playlist",service=="M3U")
                    .putExtra("group",groupFilter).putExtra("group_name",groupLabel)
                    .putExtra("favourites",intent.getStringArrayExtra("favourites")).putExtra("starred",starred)
                    .putExtra("channel",c.id).putExtra("guide_scope",scope).putExtra("saved_only",true)
                    .apply { if (time!=null) putExtra("guide_time",time) })
            }
            if (range!=ListingRange.REPLAY) group("$service channels",true) {
                val found=stationMatches(matches,query)
                found.map { c ->
                    val label=listOfNotNull(c.number,c.name,c.groupId.takeIf { service=="M3U" && it.isNotBlank() }).joinToString("  ·  ")
                    Hit("$service/live/${c.id}",c.name,label) {
                        if (stillConnected()) {
                            val saved=c.id in LiveFavourites.ids(this,scope)
                            AlertDialog.Builder(this).setTitle(c.name).setOnKeyListener(RemoteGuard())
                                .setItems(arrayOf("Watch live","Open channel in guide",LiveFavourites.label(saved))) { _,i ->
                                    if (!stillConnected()) return@setItems
                                    when (i) {
                                        0 -> startActivity(liveIntent(matches,c))
                                        1 -> guide(c)
                                        else -> load("Saving favourites…",{
                                            LiveFavourites.set(applicationContext,scope,c,!saved)
                                        }) {
                                            if (starred || stationIds!=null) search(false)
                                            else message(if (saved) "Removed from Favourites" else "Added to Favourites")
                                        }
                                    }
                                }.show()
                        }
                    }
                }
            }
            if (range!=ListingRange.CHANNELS) group("$service programmes  ·  ${range.label}",true) {
                GuideStore(applicationContext,scope).use { db ->
                    val now=epochNow()
                    val date=java.text.SimpleDateFormat("EEE HH:mm",java.util.Locale.getDefault())
                    db.findProgrammes(matches,query,now,range).map { row ->
                        val p=row.programme
                        val replay=range==ListingRange.REPLAY
                        val first=row.channels.first()
                        val archive=if (replay) p.shift(-db.rules.offset(first)) else null
                        val time=if (!replay && p.start<=now) "Live" else date.format(Date(p.start*1000))
                        val label="$time  ·  ${p.title}  ·  ${first.name}"+if (row.channels.size>1) "  ·  ${row.feedLabel}" else ""
                        Hit("$service/show/${p.start}/${first.id}/${p.title}",p.title,label) {
                            if (stillConnected()) {
                                val options=mutableListOf<Pair<String,()->Unit>>()
                                for (channel in row.channels) {
                                    val name=when { replay -> "Replay"; p.start>epochNow() -> "Remind me"; else -> "Watch" }
                                    options.add("$name  ·  ${channel.name}" to {
                                        if (stillConnected()) when {
                                            archive!=null -> if (channel.canReplay(archive,epochNow())) {
                                                startActivity(Intent(this,PreviewActivity::class.java)
                                                    .putExtra(PreviewActivity.EXTRA_TITLE,archive.title)
                                                    .putExtra(PreviewActivity.EXTRA_SUBTITLE,"Catch-up · ${channel.name}")
                                                    .putExtra("archive_id",channel.id).putExtra("archive_days",channel.archiveDays)
                                                    .putExtra("archive_from",archive.start).putExtra("archive_end",archive.end))
                                            } else message("This replay has expired.")
                                            p.start>epochNow() -> message(ProgrammeReminders.toggle(this,p,channel))
                                            p.end>epochNow() -> startActivity(liveIntent(matches,channel))
                                            else -> message("This programme has ended.")
                                        }
                                    })
                                    options.add("Open guide  ·  ${channel.name}" to { guide(channel,p.start) })
                                }
                                AlertDialog.Builder(this).setTitle(p.title).setOnKeyListener(RemoteGuard())
                                    .setItems(options.map { it.first }.toTypedArray()) { _,i -> options[i].second() }.show()
                            }
                        }
                    }
                }
            }
        }
        if (!liveOnly && online) {
            if (tmdb.connected) for (tv in listOf(true,false)) group(if (tv) "TV series" else "Movies") {
                tmdb.search(query,tv).map { m ->
                    Hit("tmdb/$tv/${m.id}",m.title,"${m.title}  ·  ${m.year}") { openTitle(m,tv) }
                }
            }
            group("Anime") {
                AniListClient(applicationContext).search(query).map { t ->
                    Hit("anime/${t.id}",t.title,"${t.title}  ·  ${t.subtitle}") { startActivity(AnimeMappingActivity.request(this,t)) }
                }
            }
        }
        display()
    }

    private fun openTitle(m: TmdbTitle,tv: Boolean) {
        choosing = true
        load("Looking up the edition…",{ runCatching { tmdb.title(m.id,null,tv) }.getOrNull() }) { detail ->
            choosing = false
            display()
            val id = detail?.imdbId
            if (detail==null || id==null) startActivity(TitleRecoveryActivity.request(this,discoveryItem(m,tv)))
            else {
                val t = PlaybackTitle(detail.title,detail.year,id,releaseYear=detail.year.toIntOrNull(),tmdbId=detail.id,released=detail.released)
                val target = if (tv) TraktActivity.showIntent(this,t,detail.id) else TitleSourcesActivity.intent(this,t)
                startActivity(target.withDiscovery(discoveryItem(detail,tv)))
            }
        }
    }

    private fun display(changed: String?=null) {
        val waiting = results.values.count { it==null }
        screen("Results for “$term”",if (waiting>0) "Still searching $waiting sections…" else "Choose a result or change the search.",
            changed?.let { results[it]?.getOrNull(pages[it] ?: 0)?.key } ?: currentFocus?.tag as? String) {
            action("Change search") { edit() }
            if (waiting==0 && results.values.all { it.isNullOrEmpty() }) note(if (liveOnly)
                "No matches in $groupLabel. Choose Change search to save channels or update programme listings." else "No matches. Try a shorter title or check your saved catalogues.")
            for ((name,list) in results) {
                if (name in errors) note("$name · Unavailable")
                else if (list != null) {
                    note(name+if (list.isEmpty()) " · No matches" else "")
                    val start=pages[name] ?: 0
                    if (start>0) action("Previous results  ·  $name","before/$name") { pages[name]=start-24; display(name) }
                    list.drop(start).take(24).forEach { hit -> action(hit.label,hit.key,hit.open) }
                    if (start+24<list.size) action("More results  ·  ${list.size-start-24} left","more/$name") {
                        pages[name]=start+24
                        display(name)
                    }
                }
            }
            action("Search again") { edit() }
        }
    }
    override fun onStop() {
        cancelJobs()
        cancelRequest()
        choosing = false
        if (browsing && !isFinishing) {
            results.filterValues { it==null }.keys.toList().forEach { errors.add(it); results[it]=emptyList() }
            display()
        }
        super.onStop()
    }
    override fun onDestroy() {
        cancelJobs()
        workerPool.shutdownNow()
        super.onDestroy()
    }
    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        cancelRequest()
        if (browsing) edit() else finish()
    }
}
