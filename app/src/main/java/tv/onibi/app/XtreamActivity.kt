package tv.onibi.app

import android.os.Bundle
import android.content.Intent
import java.text.DateFormat
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject

internal class XtreamActivity : ServiceScreen() {
    private val secrets by lazy { OnibiSecrets(this) }
    private val client = XtreamClient()
    private var account: XtreamAccount? = null
    private var groups = emptyList<XtreamGroup>()
    private var group: XtreamGroup? = null
    private var channels = emptyList<XtreamChannel>()
    private var paged = 0
    private var channel: XtreamChannel? = null
    private var configuring = false
    private var favourites = emptyList<XtreamChannel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = secrets.read(KEY)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
        favourites = readFavourites()
        if (account == null) signIn() else loadGroups()
    }

    private fun signIn() {
        configuring = true
        screen("Connect Xtream Codes", "Use the server address and credentials supplied by your IPTV provider.") {
            val server = field("Server URL", url = true)
            val username = field("Username")
            val password = field("Password", privateValue = true)
            note("Choose HTTPS if your provider offers it. Entering an HTTP URL sends the login to that provider without transport encryption.")
            action("Connect") {
                val address = server.text.toString()
                val user = username.text.toString()
                val pass = password.text.toString()
                load("Checking your subscription…", {
                    client.connect(XtreamAccount.create(address, user, pass)).also {
                        GuideStore(applicationContext,it.scope).use { store -> store.clear() }
                        secrets.write(KEY, it.asPreference())
                    }
                }) {
                    account = it
                    loadGroups()
                }
            }
        }
    }

    private fun loadGroups() {
        val connected = account ?: return signIn()
        configuring = false
        screen("Live TV", "Xtream Codes") {
            action("Search saved channels and programmes") { startActivity(liveSearch("Xtream")) }
            action("Open saved TV guide") {
                startActivity(Intent(this@XtreamActivity,TimelineActivity::class.java).putExtra("saved_only",true))
            }
            action("Load channel groups") { loadGroups() }
            action("Saved sports listings") { startActivity(Intent(this@XtreamActivity,SportsBoard::class.java)) }
            action("Saved provider library") { startActivity(Intent(this@XtreamActivity,VideoLibrary::class.java)) }
            action("Backup live TV server") { startActivity(Intent(this@XtreamActivity,BackupActivity::class.java)) }
            disconnect()
        }
        load("Loading groups…", { client.groups(connected) }) {
            groups = listOf(XtreamGroup(FAVOURITE_GROUP, "Favourites")) + it
            showGroups()
        }
    }

    private fun showGroups(restore: String? = null) {
        stopGuide()
        guideStart = null
        hub = false
        group = null
        channel = null
        screen("Live TV", "Xtream channel groups", restore) {
            action("Search channels and programmes") { startActivity(liveSearch("Xtream")) }
            action("My Sports  ·  My teams, F1 and major fights","My Sports") { selectSportsGroup(Sport.MINE) }
            action("Sports") { sportsMenu() }
            action("TV guide   ·   All channels") { timeline(null) }
            action("Download full guide and channel list") { importAll() }
            action("Movies and series   ·   Provider catalogue") {
                startActivity(Intent(this@XtreamActivity,VideoLibrary::class.java))
            }
            action("Manage My Sports") { startActivity(Intent(this@XtreamActivity, TeamsActivity::class.java)) }
            action("Backup live TV server") { startActivity(Intent(this@XtreamActivity,BackupActivity::class.java)) }
            for (item in groups) {
                action(item.name, groupKey(item)) { loadChannels(item) }
            }
            disconnect()
        }
    }

    private fun timeline(g: XtreamGroup?, selected: XtreamChannel? = null) {
        val next = Intent(this,TimelineActivity::class.java).putExtra("channel",selected?.id)
            .putExtra("group_name",g?.name ?: "All channels")
        if (g?.id == FAVOURITE_GROUP) next.putExtra("favourites",favourites.map { it.id }.toTypedArray())
        else next.putExtra("group",g?.id)
        startActivity(next)
    }

    private fun importAll() {
        val a = account ?: return
        load("Updating all channels and provider listings…", {
            GuideStore(applicationContext,a.scope).use { store ->
                store.loadChannels(a,XtreamGroup(null,"All channels"),force=true)
                store.importGuide(a)
            }
        }) { count -> message("$count listings saved. Open TV guide or Sports.") }
    }

    private var hub = false
    private var leagueMenu = false
    private var choosingGroup = false
    private var category: Sport? = null

    private fun sportsMenu(leagues: Boolean = false) {
        stopGuide()
        hub = true
        leagueMenu = leagues
        choosingGroup = false
        group = null
        guideStart = null
        channel = null
        screen(if (leagues) "Top 5" else "Sports", "Live and upcoming · From your programme guide") {
            if (leagues) action("All five leagues") { selectSportsGroup(Sport.TOP_FIVE) }
            for (sport in Sport.entries.filter { it != Sport.MINE && it.league == leagues }) {
                action(sport.label) {
                    if (sport == Sport.TOP_FIVE) sportsMenu(true) else selectSportsGroup(sport)
                }
            }
            action("Back") { if (leagues) sportsMenu() else showGroups("Sports") }
        }
    }

    private fun selectSportsGroup(sport: Sport) {
        stopGuide()
        hub = true
        choosingGroup = true
        category = sport
        group = null
        channel = null
        guideStart = null
        val info = if (sport == Sport.MINE) TeamFilter(this).label
            else "Choose a group to check its guide for live and upcoming events."
        screen(sport.label, info) {
            action("All saved listings   ·   Live now and starting soon") {
                startActivity(Intent(this@XtreamActivity,SportsBoard::class.java).putExtra("sport",sport.name))
            }
            if (sport == Sport.MINE) note("Choose a channel group. Star sports channels to check Favourites together.")
            for (item in groups) {
                if (item.id == FAVOURITE_GROUP && favourites.isEmpty()) continue
                action(item.name, groupKey(item)) { loadChannels(item, sport) }
            }
        }
    }

    private fun loadChannels(selected: XtreamGroup, sport: Sport? = null) {
        fun display() {
            if (sport == null || channels.isEmpty()) showChannels() else guide(0, sport)
        }
        if (selected.id == FAVOURITE_GROUP) {
            group = selected
            channels = favourites
            paged = 0
            display()
            return
        }
        val connected = account ?: return signIn()
        load("Loading channels…", { GuideStore(applicationContext,connected.scope).use { it.loadChannels(connected, selected) } }) {
            group = selected
            channels = it
            paged = 0
            display()
        }
    }

    private val guideWorkers = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val pending = mutableListOf<java.util.concurrent.Future<*>>()
    @Volatile private var guideGeneration = 0
    private var guideStart: Int? = null


    private fun stopGuide() {
        guideGeneration++
        pending.forEach { it.cancel(true) }
        pending.clear()
    }

    override fun onRestart() {
        super.onRestart()
        val start = guideStart
        if (start!=null && channel==null && group!=null) guide(start,category)
    }

    override fun onStop() {
        stopGuide()
        if (!configuring && cancelRequest()) message("Request stopped. Select again to continue.")
        super.onStop()
    }

    override fun onDestroy() {
        stopGuide()
        guideWorkers.shutdownNow()
        super.onDestroy()
    }

    private fun guide(start: Int, sport: Sport?) {
        val connected = account ?: return
        stopGuide()
        val token = guideGeneration
        guideStart = start
        category = sport
        paged = start / PAGE_SIZE
        channel = null
        val visible = channels.drop(start).take(8)
        val teamFilter = TeamFilter(this)
        val rows = mutableMapOf<XtreamChannel, List<XtreamProgramme>>()
        val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        fun render() {
            val now = System.currentTimeMillis() / 1000
            val heading = sport?.label ?: "Now & next"
            val description = if (sport != null) "${group?.name}  ·  Possible matches in the next 24 hours" else group?.name.orEmpty()
            screen(heading, description) {
                note("Channels ${start + 1}–${start + visible.size} of ${channels.size}  ·  ${rows.size} checked")
                if (sport != null) {
                    val events = GuideWindow.group(rows.asSequence().flatMap { (station, list) ->
                        list.asSequence().filter { it.end > now && it.start < now+86400 && teamFilter.accepts(it.title,sport) }
                            .map { station to it }
                    })
                    if (events.isEmpty()) note(if (rows.size == visible.size) "No matches in these listings." else "Checking listings…")
                    for (event in events) {
                        val p = event.programme
                        val whenText = if (p.start <= now) "Live" else stamp.format(Date(p.start * 1000))
                        action("$whenText  ·  ${p.title}  ·  ${event.feedLabel}", "event:${p.title}:${p.start}") {
                            stopGuide()
                            android.app.AlertDialog.Builder(this@XtreamActivity)
                                .setOnKeyListener(RemoteGuard())
                                .setTitle(if (p.start > now) "Toggle reminder · ${p.title}" else p.title)
                                .setItems(event.channels.map { it.name }.toTypedArray()) { _, i ->
                                    val selected = event.channels[i]
                                    if (p.start > epochNow()) {
                                        val text = MatchReminders.toggle(this@XtreamActivity,p,selected)
                                        guide(start,sport)
                                        message(text)
                                    } else showChannel(selected, rows[selected])
                                }.setOnCancelListener { guide(start, sport) }.show()
                        }
                    }
                } else for (item in visible) {
                    val list = rows[item]
                    val current = list?.firstOrNull { it.start <= now && it.end > now }
                    val next = list?.firstOrNull { it.start > now }
                    val line = current?.title ?: if (list == null) "Loading…" else "No current listing"
                    action("${item.name}  ·  $line", "guide:${item.id}") {
                        stopGuide()
                        showChannel(item, list?.takeIf { it.isNotEmpty() })
                    }
                    if (next != null) note("Next  ·  ${clock.format(Date(next.start * 1000))}  ${next.title}")
                }
                if (start + 8 < channels.size) action("Next channels") { guide(start + 8, sport) }
                if (start > 0) action("Previous channels") { guide(start - 8, sport) }
                if (hub && sport != null) {
                    action("Change group") { selectSportsGroup(sport) }
                    action("All sports") { sportsMenu() }
                } else if (sport == null) action("My Sports") { guide(start, Sport.MINE) }
                else action("Now & next") { guide(start, null) }
                action("Back to channels") { showChannels() }
            }
        }
        render()
        visible.forEach { item ->
            pending += guideWorkers.submit {
                val shows = runCatching {
                    GuideStore(applicationContext,connected.scope).use { store ->
                        store.listings(item, System.currentTimeMillis() / 1000) {
                            client.guide(connected, item).also { check(token == guideGeneration) }
                        }.map { it.shift(store.rules.offset(item)) }
                    }
                }.getOrDefault(emptyList())
                if (sport != null) shows.forEach { it.categories }
                runOnUiThread {
                    if (token == guideGeneration && !isFinishing) {
                        rows[item] = shows
                        render()
                    }
                }
            }
        }
    }

    private fun watch(selected: XtreamChannel) {
        startActivity(liveIntent(channels,selected))
    }

    private fun showChannels(restore: String? = null) {
        stopGuide()
        guideStart = null
        hub = false
        val selected = group ?: return showGroups()
        channel = null
        val start = paged * PAGE_SIZE
        val connection=account ?: return signIn()
        val saved=favourites.map { it.id }.toSet()
        screen(selected.name, "${channels.size} channels", restore) {
            if (channels.isEmpty()) note("Star a channel to keep it in Favourites.")
            if (channels.isNotEmpty()) {
                action("Search this group and its programmes") {
                    val fav = selected.id==FAVOURITE_GROUP
                    startActivity(liveSearch("Xtream",if (fav) null else selected.id,selected.name,
                        if (fav) favourites.map { it.id }.toTypedArray() else null))
                }
                action("TV guide   ·   Browse and replay") { timeline(selected) }
                action("Now & next") { guide(start, null) }
                action("My Sports") { guide(start, Sport.MINE) }
                logoSwitch(connection.scope) { showChannels("logos") }
            }
            for (item in channels.drop(start).take(PAGE_SIZE)) {
                stationRow(connection.scope,connection.base,item,item.id in saved,"channel:${item.id}") { showChannel(item) }
            }
            if (start + PAGE_SIZE < channels.size) action("Next page") {
                paged++
                showChannels()
            }
            if (paged > 0) action("Previous page") {
                paged--
                showChannels()
            }
            action("Channel groups") { showGroups(groupKey(selected)) }
        }
    }

    private fun showChannel(selected: XtreamChannel, programmes: List<XtreamProgramme>? = null) {
        val connected = account ?: return signIn()
        channel = selected
        screen(selected.name, group?.name.orEmpty(), "play") {
            action("Watch live", "play") { watch(selected) }
            val starred = favourites.any { it.id == selected.id }
            action(if (starred) "Remove from favourites" else "Add to favourites") {
                val changed = if (starred) favourites.filterNot { it.id == selected.id } else favourites + selected
                load("Saving favourites…", { saveFavourites(changed) }) {
                    favourites = changed
                    if (group?.id == FAVOURITE_GROUP && starred) {
                        channels = favourites
                        paged = minOf(paged, ((channels.size - 1).coerceAtLeast(0) / PAGE_SIZE))
                        showChannels()
                    } else showChannel(selected, programmes)
                }
            }
            action("Timeline and catch-up") { timeline(group,selected) }
            action("Backup feed") {
                startActivity(Intent(this@XtreamActivity,BackupActivity::class.java)
                    .putExtra("channel",selected.id).putExtra("label",selected.name).putExtra("guide",selected.guideId))
            }
            if (programmes == null) {
                action("Load programme guide") {
                    load("Loading programmes…", { GuideStore(applicationContext,connected.scope).use { store ->
                        store.listings(selected,epochNow()) { client.guide(connected,selected) }.map { it.shift(store.rules.offset(selected)) }
                    } }) {
                        showChannel(selected, it)
                    }
                }
            } else if (programmes.isEmpty()) {
                note("This channel didn’t provide programme listings.")
            } else {
                val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                for (programme in programmes) {
                    note("${time.format(Date(programme.start * 1_000))}  ${programme.title}")
                }
            }
            action(if (guideStart == null) "Back to channels" else "Back to guide") { returnToList() }
        }
    }

    private fun returnToList() {
        val start = guideStart
        if (start == null) showChannels("channel:${channel?.id}") else guide(start, category)
    }

    private fun android.widget.LinearLayout.disconnect() {
        action("Disconnect Xtream") {
            android.app.AlertDialog.Builder(this@XtreamActivity)
                .setMessage("Remove this login, backup connection, saved channels, favourites and listings from this device?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Disconnect") { _, _ ->
                    load("Disconnecting…", {
                        account?.let { a ->
                            BackupActivity.remove(applicationContext,a)
                            GuideStore(applicationContext,a.scope).use { it.clear() }
                        }
                        getSharedPreferences("event_reminders",MODE_PRIVATE).edit().clear().apply()
                        secrets.write(FAVOURITES, null)
                        secrets.write(KEY, null)
                    }) {
                        account = null
                        favourites = emptyList()
                        signIn()
                    }
                }.show()
        }
    }

    @Deprecated("The app supports older Fire TV versions using the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            configuring -> finish()
            channel != null -> returnToList()
            hub && guideStart != null -> category?.let { selectSportsGroup(it) }
            hub && choosingGroup && category == Sport.MINE -> showGroups("My Sports")
            hub && choosingGroup -> sportsMenu(leagueMenu)
            hub && leagueMenu -> sportsMenu()
            hub -> showGroups("Sports")
            guideStart != null -> showChannels()
            group != null -> showGroups(group?.let(::groupKey))
            else -> finish()
        }
    }

    private fun groupKey(group: XtreamGroup) = "group:${group.id ?: "all"}"

    private fun readFavourites(): List<XtreamChannel> = runCatching {
        val saved = JSONArray(secrets.read(FAVOURITES) ?: "[]")
        (0 until saved.length()).map { index ->
            val item = saved.getJSONObject(index)
            XtreamChannel(item.getString("id"), item.getString("name"), item.optString("number").ifBlank { null },
                item.optString("guide"),item.optInt("days"),item.optString("group"),
                item.optString("logo").takeIf { it.isNotEmpty() })
        }
    }.getOrDefault(emptyList())

    private fun saveFavourites(channels: List<XtreamChannel>) {
        val saved = JSONArray()
        for (item in channels) {
            saved.put(JSONObject().put("id", item.id).put("name", item.name).put("number", item.number.orEmpty()).put("guide",item.guideId).put("days",item.archiveDays)
                .put("group",item.groupId).put("logo",item.logo.orEmpty()))
        }
        secrets.write(FAVOURITES, saved.toString())
    }

    companion object {
        const val KEY = "xtream_connection"
        private const val FAVOURITES = "xtream_favourites"
        private const val FAVOURITE_GROUP = "onibi-favourites"
        private const val PAGE_SIZE = 40
    }
}
