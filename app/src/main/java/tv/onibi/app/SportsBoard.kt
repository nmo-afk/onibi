package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject

internal fun Context.xtream(): XtreamAccount? = OnibiSecrets(this).read(XtreamActivity.KEY)
    ?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }

internal class TeamFilter(context: Context) {
    private val prefs = context.getSharedPreferences("sports_teams", Context.MODE_PRIVATE)
    val disabled = prefs.getStringSet("hidden",emptySet()).orEmpty().toSet()
    val custom = prefs.getStringSet("custom",emptySet()).orEmpty().sorted()
    val label get() = ((teams.keys - disabled).toList() + custom.map { it.substringBefore(",") }).joinToString(" · ")
    fun toggle(name: String) {
        prefs.edit().putStringSet("hidden",if (name in disabled) disabled - name else disabled + name).apply()
    }
    fun save(values: List<String>) = prefs.edit().putStringSet("custom",values.take(40).toSet()).apply()
    fun accepts(title: String, sport: Sport): Boolean {
        val category = Sports.categories(title)
        if (sport != Sport.MINE) return sport in category
        val normal = " ${Sports.normalize(title)} "
        if (!Sports.exhibition(title) && custom.any { row -> row.split(",").any {
            val phrase = Sports.normalize(it)
            phrase.length >= 3 && " $phrase " in normal
        } }) return true
        if (Sport.MINE !in category) return false
        if (disabled.isEmpty()) return true
        val matches = teams.filterValues { it.containsMatchIn(normal) }.keys.toMutableSet()
        if (Sport.F1 in category) matches += "Formula 1"
        if (category.any { it in setOf(Sport.UFC,Sport.BOXING,Sport.OTHER_COMBAT) }) matches += "Major fights"
        return matches.any { it !in disabled }
    }
    companion object {
        val teams = linkedMapOf(
            "Liverpool" to "liverpool|liv|l f c|lfc",
            "San Francisco 49ers" to "49 ?ers|niners|sf 49|san francisco 49|sfo",
            "Colombia" to "col|colombia|columbia|colombien|colombie|kolumbien|cafeteros|colombiana",
            "Boston Red Sox" to "red ?sox|bo ?sox|boston red socks",
            "LA Lakers" to "lakers|lal",
            "Real Madrid" to "real ?madrid|r madrid|real mad|rma|rmcf|r m cf",
            "Atlético Nacional" to "(?:atl|at|a|atletico|athletico) (?:nacional|nal)|nacional de medellin|atn",
            "Borussia Dortmund" to "dortmund|bvb|b v b",
            "Formula 1" to "formula one|formula 1|f1",
            "Major fights" to "ufc|boxing|boxeo|mma"
        ).mapValues { Regex("\\b(?:${it.value})\\b") }
    }
}

internal class TeamsActivity : ServiceScreen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edit()
    }
    private fun edit() {
        val filter = TeamFilter(this)
        screen("My Sports","Select a team or category to include it in My Sports.") {
            for (name in TeamFilter.teams.keys) action("${if (name in filter.disabled) "Off" else "On"}   ·   $name",name) {
                filter.toggle(name)
                edit()
            }
            for (row in filter.custom) action("Remove   ·   $row") {
                filter.save(filter.custom - row)
                edit()
            }
            val input = field("Add a team and optional aliases, separated by commas")
            action("Add to My Sports") {
                val value = input.text.toString().split(",").map { it.trim().take(48) }
                    .filter { Sports.normalize(it).length >= 3 }.distinct().take(8).joinToString(", ")
                if (value.isBlank() || filter.custom.size >= 40) message("Use at least three characters. Save up to 40 teams.")
                else {
                    filter.save(filter.custom + value)
                    edit()
                }
            }
        }
    }
}

/** The complete lineup stays in memory. Only a small fallback page crosses the activity boundary. */
internal object LiveLineups {
    private val lists = linkedMapOf<String,List<XtreamChannel>>()
    @Synchronized fun keep(stations: List<XtreamChannel>): String {
        val token = java.util.UUID.randomUUID().toString()
        if (lists.size>=2) lists.remove(lists.keys.first())
        lists[token] = stations.toList()
        return token
    }
    @Synchronized fun read(token: String?) = lists[token]
    @Synchronized fun forget(token: String) { lists.remove(token) }
}

internal fun Context.liveIntent(stations: List<XtreamChannel>, c: XtreamChannel): Intent {
    val start = stations.indexOfFirst { it.id == c.id }.coerceAtLeast(0) / 40 * 40
    val slice = stations.asSequence().drop(start).take(40).toList()
        .takeIf { list -> list.any { it.id == c.id } } ?: listOf(c)
    return Intent(this,PreviewActivity::class.java)
        .putExtra(PreviewActivity.EXTRA_TITLE,c.name)
        .putExtra(PreviewActivity.EXTRA_LIVE,true)
        .putExtra("playlist",c.id.startsWith("m3u_"))
        .putExtra("lineup",LiveLineups.keep(if (stations.any { it.id==c.id }) stations else slice))
        .putExtra("lineup_scope",if (c.id.startsWith("m3u_")) M3uProfile.current(this)?.scope else xtream()?.scope)
        .putExtra("tuned_id",c.id)
        .putExtra("channel_ids",slice.map { it.id }.toTypedArray())
        .putExtra("channel_labels",slice.map { it.name.take(100) }.toTypedArray())
        .putExtra("channel_guides",slice.map { it.guideId }.toTypedArray())
        .putExtra("channel_index",slice.indexOfFirst { it.id == c.id })
}

internal object MatchReminders {
    private fun prefs(context: Context) = context.getSharedPreferences("event_reminders", Context.MODE_PRIVATE)
    fun toggle(context: Context, show: XtreamProgramme, channel: XtreamChannel): String {
        val key = opaque("${show.title}|${show.start}")
        val p = prefs(context)
        if (p.contains(key)) {
            p.edit().remove(key).apply()
            return "Reminder removed"
        }
        val data = JSONObject().put("start",show.start).put("end",show.end)
            .put("name",show.title.take(140)).put("channel",channel.name)
        p.edit().putString(key,data.toString()).apply()
        return "Onibi will remind you while you browse, from five minutes before the start."
    }
    fun showDue(context: Context) {
        val p = prefs(context)
        val now = epochNow()
        for ((key,value) in p.all) {
            val entry = runCatching { JSONObject(value.toString()) }.getOrNull() ?: continue
            if (entry.optLong("start") > now+300) continue
            p.edit().remove(key).apply()
            if (entry.optLong("end") > now) {
                android.widget.Toast.makeText(context,"${entry.optString("name")}   ·   ${entry.optString("channel")}",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}

internal class SportsBoard : ServiceScreen() {
    private lateinit var feed: LiveFeed
    private var stations = emptyList<XtreamChannel>()
    private var events = emptyList<Airing>()
    private var page = 0
    private var mode = 0
    private val sport by lazy { Sport.valueOf(intent.getStringExtra("sport") ?: "MINE") }
    private val modes = listOf("Next 24 hours","Live now","Starting in 2 hours")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        feed = LiveFeed.open(this,intent) ?: return finish()
        screen(sport.label,"Browse saved listings from all channels.") {
            action("Open saved guide") { read() }
            action("Download guide") { update() }
        }
        read()
    }

    private fun read() {
        val context = applicationContext
        load("Looking for events…", {
            GuideStore(context,feed.scope).use { db ->
                val all = db.channels()
                Triple(all,db.sports(all,epochNow(),sport,TeamFilter(context)),db.stamp("xml"))
            }
        }) { (all,results,stamp) ->
            stations = all
            events = results
            render(stamp)
        }
    }

    private fun update() {
        val context = applicationContext
        load("Updating channel list and XMLTV guide…", {
            GuideStore(context,feed.scope).use {
                feed.channels(it,XtreamGroup(null,"All channels"))
                feed.download(it)
            }
        }) { read() }
    }
    private fun render(stamp: Long) {
        val now = epochNow()
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT)
        val visible = events.filter { e -> e.programme.end > now && when(mode) {
            1 -> e.programme.start <= now
            2 -> e.programme.start in (now+1)..(now+7200)
            else -> true
        } }
        if (page*24 >= visible.size) page = 0
        val info = if (stamp == 0L) "Saved listings only. Download the guide for broader coverage."
            else "Guide updated ${date.format(Date(stamp*1000))}   ·   ${stations.size} channels"
        screen(sport.label,info) {
            action("${modes[mode]}   ·   ${visible.size} events","filter") {
                mode = (mode+1) % modes.size
                page = 0
                render(stamp)
            }
            if (sport==Sport.MINE) action("Browse all sports and competitions") {
                val choices = Sport.entries.filter { it!=Sport.MINE && !it.league }
                AlertDialog.Builder(this@SportsBoard).setTitle("Sports").setOnKeyListener(RemoteGuard())
                    .setItems(choices.map { it.label }.toTypedArray()) { _,i ->
                        if (choices[i]==Sport.TOP_FIVE) {
                            val leagues = listOf(Sport.TOP_FIVE) + Sport.entries.filter { it.league }
                            AlertDialog.Builder(this@SportsBoard).setTitle("Top 5")
                                .setItems(leagues.map { if (it.league) it.label else "All five leagues" }.toTypedArray()) { _,j ->
                                    openCategory(leagues[j])
                                }.show()
                        } else openCategory(choices[i])
                    }.show()
            }
            if (visible.isEmpty()) note("No matching listings for this filter. The provider may have gaps.")
            for (row in visible.drop(page*24).take(24)) {
                val p = row.programme
                val time = if (p.start <= now) "Live" else date.format(Date(p.start*1000))
                action("$time  ·  ${p.title}  ·  ${row.feedLabel}","${p.start}|${p.title}") {
                    val live = p.start <= epochNow() && epochNow() < p.end
                    if (live) AlertDialog.Builder(this@SportsBoard).setTitle(p.title)
                        .setItems(row.channels.map { it.name }.toTypedArray()) { _,i ->
                            if (epochNow() < p.end) startActivity(liveIntent(stations,row.channels[i])) else read()
                        }.show()
                    else if (p.start > epochNow()) AlertDialog.Builder(this@SportsBoard).setTitle(p.title)
                        .setMessage(row.channels.joinToString(" · ") { it.name })
                        .setPositiveButton("Toggle reminder") { _,_ -> message(MatchReminders.toggle(this@SportsBoard,p,row.channels.first())) }
                        .setNegativeButton("Back",null).show()
                    else read()
                }
            }
            if ((page+1)*24 < visible.size) action("More events") { page++; render(stamp) }
            if (page > 0) action("Previous events") { page--; render(stamp) }
            action("Refresh from saved listings") { read() }
            action("Download channel list and full guide") { update() }
            if (sport == Sport.MINE) action("Manage My Sports") {
                startActivity(Intent(this@SportsBoard,TeamsActivity::class.java))
            }
        }
    }
    private fun openCategory(choice: Sport) {
        startActivity(Intent(this,SportsBoard::class.java).putExtra("sport",choice.name))
    }

    override fun onRestart() {
        super.onRestart()
        if (::feed.isInitialized) read()
    }

    override fun onStop() {
        cancelRequest()
        super.onStop()
    }
}

