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
        edit()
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
        val hint = if (animeOnly) "Search AniList for an anime title." else if (liveOnly) "$groupLabel  ·  Saved channels and the next 24 hours. Update your guide for missing listings."
            else "Search Watch later, recent titles and saved TV data. Online search sends the words to TMDb and AniList."
        screen(if (animeOnly) "Search Anime" else if (liveOnly) "Search Live TV" else "Search all",hint) {
            val query = field(if (liveOnly) "Channel, programme or team" else "Title, channel or event",term)
            fun submit(online: Boolean) {
                term = query.text.toString().trim().take(120)
                if (searchText(term).isBlank()) message("Enter a name.") else search(online)
            }
            if (!liveOnly) action(if (animeOnly) "Search AniList" else "Search all") { submit(true) }
            if (!animeOnly) action(if (liveOnly) "Find channels and programmes" else "Search saved data only") { submit(false) }
        }
    }
    private fun search(online: Boolean) {
        cancelJobs()
        browsing = true
        choosing = false
        val query = term
        results.clear()
        errors.clear()
        val generation = version
        fun group(name: String, lookup: () -> List<Hit>) {
            results[name] = null
            jobs += workerPool.submit {
                val found = runCatching { lookup().distinctBy { it.key }.sortedBy { searchRank(query,it.title) }.take(if (liveOnly) 40 else 12) }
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
            fun saved(db: GuideStore) = db.channels(groupFilter).filter { c -> stationIds?.contains(c.id)!=false }
            fun stillConnected(): Boolean {
                val current = if (service=="M3U") M3uProfile.current(this)?.scope else xtream()?.scope
                if (scope==current) return true
                message("The selected connection changed. Search again.")
                return false
            }
            group("$service channels") {
                GuideStore(applicationContext,scope).use { guide ->
                    val matches = saved(guide).asSequence().filter {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        searchRank(query,it.name)<4 || it.number==query
                    }.take(300).toList()
                    matches.map { c ->
                        val label = listOfNotNull(c.number,c.name,c.groupId.takeIf { service=="M3U" && it.isNotBlank() }).joinToString("  ·  ")
                        Hit("live/${c.id}",c.name,label) { if (stillConnected()) startActivity(liveIntent(matches,c)) }
                    }
                }
            }
            group("$service sports and programmes") {
                GuideStore(applicationContext,scope).use { guide ->
                    val programmes = guide.findProgrammes(saved(guide),query,epochNow())
                    programmes.map { row ->
                            val p = row.programme
                            val time = if (p.start<=epochNow()) "Live" else java.text.SimpleDateFormat("EEE HH:mm",java.util.Locale.getDefault()).format(Date(p.start*1000))
                            Hit("$service/show/${p.start}/${p.title}",p.title,"$time · ${p.title} · ${row.channels.first().name} · ${row.feedLabel}") {
                                if (stillConnected()) AlertDialog.Builder(this).setTitle(p.title).setOnKeyListener(RemoteGuard()).setItems(
                                    row.channels.map { (if (p.start>epochNow()) "Remind me · " else "Watch · ")+it.name }.toTypedArray()
                                ) { _,i ->
                                    val c = row.channels[i]
                                    if (!stillConnected()) return@setItems
                                    if (p.start>epochNow()) message(MatchReminders.toggle(this,p,c))
                                    else if (p.end>epochNow()) startActivity(liveIntent(row.channels,c))
                                    else message("This programme has ended.")
                                }.show()
                            }
                        }
                }
            }
        }
        if (!liveOnly && account != null) {
            for (tv in listOf(true,false)) group(if (tv) "Saved series" else "Saved movies") {
                ProviderCatalog(applicationContext,account).query(tv,search=query).map { v ->
                    Hit("library/$tv/${v.id}",v.name,v.label) {
                        startActivity(Intent(this,VideoLibrary::class.java).putExtra("query",query)
                            .putExtra("series",tv).putExtra("select",v.id))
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
            if (detail==null || id==null) message("No verified IMDb match. Try another edition.")
            else {
                val t = PlaybackTitle(detail.title,detail.year,id,releaseYear=detail.year.toIntOrNull(),tmdbId=detail.id,released=detail.released)
                val target = if (tv) TraktActivity.showIntent(this,t,detail.id) else TitleSourcesActivity.intent(this,t)
                startActivity(target.withDiscovery(discoveryItem(detail,tv)))
            }
        }
    }

    private fun display() {
        val waiting = results.values.count { it==null }
        screen("Results for “$term”",if (waiting>0) "Still searching $waiting sections…" else "Choose a result or change the search.") {
            action("Change search") { edit() }
            if (waiting==0 && results.values.all { it.isNullOrEmpty() }) note(if (liveOnly)
                "No matches in $groupLabel. Save channels and update XMLTV for programme listings." else "No matches. Try a shorter title or check your saved catalogues.")
            for ((name,list) in results) {
                if (name in errors) note("$name · Unavailable")
                else if (list != null) {
                    note(name+if (list.isEmpty()) " · No matches" else "")
                    list.forEach { hit -> action(hit.label,hit.key,hit.open) }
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
