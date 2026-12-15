package tv.onibi.app

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import java.text.DateFormat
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

internal class SearchActivity : ServiceScreen() {
    private data class Hit(val key: String,val title: String,val label: String,val open: () -> Unit)
    private val workerPool = Executors.newFixedThreadPool(3)
    private val jobs = mutableListOf<Future<*>>()
    private var version = 0
    private val tmdb by lazy { TmdbClient(this) }
    private val results = linkedMapOf<String,List<Hit>?>()
    private val errors = mutableSetOf<String>()
    private var term = ""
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
        screen("Search all","Saved TV listings and provider titles stay on the Stick. Online search sends the words to TMDb and AniList.") {
            val query = field("Title, channel or event",term)
            fun submit(online: Boolean) {
                term = query.text.toString().trim().take(120)
                if (searchText(term).isBlank()) message("Enter a name.") else search(online)
            }
            action("Search all") { submit(true) }
            action("Search saved data only") { submit(false) }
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
                val found = runCatching { lookup().distinctBy { it.key }.sortedBy { searchRank(query,it.title) }.take(12) }
                runOnUiThread {
                    if (generation!=version || isFinishing) return@runOnUiThread
                    results[name] = found.getOrDefault(emptyList())
                    if (found.isFailure) errors.add(name)
                    if (!choosing) display()
                }
            }
        }
        val account = xtream()
        if (account != null) {
            group("Channels") {
                GuideStore(applicationContext,account.scope).use { guide ->
                    val channels = guide.channels()
                    val matches = channels.asSequence().filter { searchRank(query,it.name)<4 }.take(300).toList()
                    matches.map { c -> Hit("live/${c.id}",c.name,c.name) { startActivity(liveIntent(matches,c)) } }
                }
            }
            group("Sports and programmes") {
                GuideStore(applicationContext,account.scope).use { guide ->
                    val programmes = guide.findProgrammes(guide.channels(),query,epochNow())
                    programmes.map { row ->
                            val p = row.programme
                            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(p.start*1000))
                            Hit("show/${p.start}/${p.title}",p.title,"$time · ${p.title} · ${row.feedLabel}") {
                                AlertDialog.Builder(this).setTitle(p.title).setItems(
                                    row.channels.map { (if (p.start>epochNow()) "Remind me · " else "Watch · ")+it.name }.toTypedArray()
                                ) { _,i ->
                                    val c = row.channels[i]
                                    if (p.start>epochNow()) message(MatchReminders.toggle(this,p,c))
                                    else if (p.end>epochNow()) startActivity(liveIntent(row.channels,c))
                                    else message("This programme has ended.")
                                }.show()
                            }
                        }
                }
            }
            for (tv in listOf(true,false)) group(if (tv) "Saved series" else "Saved movies") {
                ProviderCatalog(applicationContext,account).query(tv,search=query).map { v ->
                    Hit("library/$tv/${v.id}",v.name,v.label) {
                        startActivity(Intent(this,VideoLibrary::class.java).putExtra("query",query)
                            .putExtra("series",tv).putExtra("select",v.id))
                    }
                }
            }
        }
        if (online) {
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
                val t = PlaybackTitle(detail.title,detail.year,id,releaseYear=detail.year.toIntOrNull(),tmdbId=detail.id)
                val target = if (tv) TraktActivity.showIntent(this,t,detail.id) else TitleSourcesActivity.intent(this,t)
                startActivity(target.withDiscovery(discoveryItem(detail,tv)))
            }
        }
    }

    private fun display() {
        val waiting = results.values.count { it==null }
        screen("Results for “$term”",if (waiting>0) "Still searching $waiting sections…" else "Choose a result or change the search.") {
            action("Change search") { edit() }
            if (results.isEmpty()) note("Connect Xtream and save a catalogue or guide to search offline.")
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
