package tv.onibi.app

import android.os.Bundle
import android.content.Intent
import java.text.DateFormat
import java.util.Date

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
        favourites = LiveFavourites.read(this)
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
                    LiveRefresh.check(applicationContext,true)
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
            action("Backup live TV server") { startActivity(Intent(this@XtreamActivity,BackupActivity::class.java)) }
            disconnect()
        }
        load("Loading groups…", {
            GuideStore(applicationContext,connected.scope).use { db ->
                val saved=db.savedGroups(enabledOnly=db.stamp("selection")>0)
                // A pre-upgrade database may have stations without any saved category names.
                if (saved.any { it.id!=null } || db.stamp("groups")>0) saved
                else client.groups(connected).also {
                    if (applicationContext.xtream()?.scope==connected.scope) db.saveGroups(it)
                }
            }
        }) { displayGroups(it) }
    }

    private fun displayGroups(items: List<XtreamGroup>) {
        val choice=LiveSelection.current(this,account?.scope ?: return)
        groups = listOf(XtreamGroup(FAVOURITE_GROUP,"Favourites")) + items.filter {
            it.id==null || choice.groupEnabled(it.name,it.id)
        }
        showGroups(currentFocus?.tag as? String)
    }

    private val refreshed: (String)->Unit = { owner ->
        val current=group
        if (owner==account?.scope && !configuring && current!=null && channel==null && guideStart==null && !isFinishing) {
            load("Reading saved channels…",{
                GuideStore(applicationContext,owner).use {
                    if (current.id==FAVOURITE_GROUP) LiveDirectory.sorted(it.favouriteChannels()) else it.channels(current.id)
                }
            }) { saved ->
                if (group==current && channel==null && guideStart==null && saved!=channels) {
                    channels=saved
                    paged=minOf(paged,(saved.size-1).coerceAtLeast(0)/PAGE_SIZE)
                    showChannels(currentFocus?.tag as? String)
                }
            }
        } else if (owner==account?.scope && !configuring && current==null && !isFinishing) {
            load("Reading saved groups…",{
                GuideStore(applicationContext,owner).use { it.savedGroups(enabledOnly=true) }
            }) { if (group==null && it.isNotEmpty()) displayGroups(it) }
        }
    }

    override fun onStart() {
        super.onStart()
        LiveRefresh.observe(refreshed)
        LiveRefresh.check(this)
    }

    private fun showGroups(restore: String? = null) {
        stopGuide()
        guideStart = null
        group = null
        channel = null
        screen("Live TV", "Select a group for the guide   ·   Menu for the channel list   ·   Left for controls", restore, pinned=2) {
            action("Search channels and programmes") { startActivity(liveSearch("Xtream")) }
            action("TV guide   ·   All channels") { timeline(null) }
            action("Download guide and channel list") { importAll() }
            action(LiveRefresh.label(this@XtreamActivity),"live_selection") {
                LiveRefresh.options(this@XtreamActivity) { showGroups("live_selection") }
            }
            account?.let {
                categoryManager(it.scope)
                note(LiveRefresh.status(this@XtreamActivity,it.scope))
            }
            action("Backup live TV server") { startActivity(Intent(this@XtreamActivity,BackupActivity::class.java)) }
            for (item in groups) {
                liveCategory(item.name,groupKey(item),{
                    if (item.id==FAVOURITE_GROUP && favourites.isEmpty()) loadChannels(item)
                    else timeline(item)
                }) { loadChannels(item) }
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
        load("Saving channels and listings…", {
            GuideStore(applicationContext,a.scope).use { store ->
                val valid={ applicationContext.xtream()?.scope==a.scope }
                val remote=client.groups(a)
                if (!valid()) throw InterruptedException()
                store.saveGroups(remote)
                val count=store.refreshChannels(a,XtreamGroup(null,"All channels"),valid)
                val status=try {
                    val programmes=store.importGuide(a,valid)
                    "$count channels  ·  $programmes listings"
                } catch (failure: Exception) {
                    if (failure is InterruptedException) throw failure
                    "$count channels saved. "+((failure as? XtreamError)?.message ?: "Guide update failed. Previous guide kept.")
                }
                getSharedPreferences("guide_${a.scope}",MODE_PRIVATE).edit().putString("refresh_status",status).apply()
                store.savedGroups(enabledOnly=true)
            }
        }) { displayGroups(it) }
    }

    private fun loadChannels(selected: XtreamGroup) {
        if (selected.id == FAVOURITE_GROUP) {
            val owner=account?.scope ?: return signIn()
            load("Reading favourites…", { GuideStore(applicationContext,owner).use { LiveDirectory.sorted(it.favouriteChannels()) } }) {
                group=selected
                channels=it
                paged=0
                showChannels()
            }
            return
        }
        val connected = account ?: return signIn()
        load("Loading channels…", { GuideStore(applicationContext,connected.scope).use { it.loadChannels(connected, selected) } }) {
            group = selected
            channels = it
            paged = 0
            showChannels()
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
        val updated=LiveFavourites.read(this)
        if (updated!=favourites) {
            favourites=updated
            if (group?.id==FAVOURITE_GROUP) {
                channels=updated
                paged=minOf(paged,(channels.size-1).coerceAtLeast(0)/PAGE_SIZE)
                if (channel?.let { c -> updated.none { it.id==c.id } }==true) channel=null
            }
            if (group!=null && guideStart==null) {
                channel?.let { showChannel(it) } ?: showChannels(currentFocus?.tag as? String)
            }
        }
        val start=guideStart
        if (start!=null && channel==null && group!=null) {
            if (start>=channels.size) showChannels() else guide(start)
        }
    }

    override fun onStop() {
        LiveRefresh.remove(refreshed)
        stopGuide()
        if (!configuring && cancelRequest()) message("Request stopped. Select again to continue.")
        super.onStop()
    }

    override fun onDestroy() {
        stopGuide()
        guideWorkers.shutdownNow()
        super.onDestroy()
    }

    private fun guide(start: Int) {
        val connected = account ?: return
        stopGuide()
        val token = guideGeneration
        guideStart = start
        paged = start / PAGE_SIZE
        channel = null
        val visible = channels.drop(start).take(8)
        val rows = mutableMapOf<XtreamChannel, List<XtreamProgramme>>()
        val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        fun render() {
            val now = System.currentTimeMillis() / 1000
            screen("Now & next", group?.name.orEmpty()) {
                note("Channels ${start + 1}–${start + visible.size} of ${channels.size}  ·  ${rows.size} checked")
                for (item in visible) {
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
                if (start + 8 < channels.size) action("Next channels") { guide(start + 8) }
                if (start > 0) action("Previous channels") { guide(start - 8) }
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
        val selected = group ?: return showGroups()
        channel = null
        val start = paged * PAGE_SIZE
        val connection=account ?: return signIn()
        val saved=favourites.map { it.id }.toSet()
        screen(selected.name, "${channels.size} channels   ·   Left for controls", restore, pinned=if (channels.isEmpty()) 0 else 2) {
            if (channels.isEmpty()) note("Star a channel to keep it in Favourites.")
            if (channels.isNotEmpty()) {
                action("Search this group and its programmes") {
                    val fav = selected.id==FAVOURITE_GROUP
                    startActivity(liveSearch("Xtream",if (fav) null else selected.id,selected.name,
                        if (fav) favourites.map { it.id }.toTypedArray() else null))
                }
                action("TV guide   ·   Browse and replay") { timeline(selected) }
                action("Now & next") { guide(start) }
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
            action(LiveFavourites.label(starred)) {
                val changed = if (starred) favourites.filterNot { it.id == selected.id } else favourites + selected
                load("Saving favourites…", { LiveFavourites.save(applicationContext,changed) }) {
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
        if (start == null) showChannels("channel:${channel?.id}") else guide(start)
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
                        LiveFavourites.clear(applicationContext)
                        secrets.write(KEY, null)
                        LiveRefresh.check(applicationContext,true)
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
            guideStart != null -> showChannels()
            group != null -> showGroups(group?.let(::groupKey))
            else -> finish()
        }
    }

    private fun groupKey(group: XtreamGroup) = "group:${group.id ?: "all"}"

    companion object {
        const val KEY = "xtream_connection"
        private const val FAVOURITE_GROUP = "onibi-favourites"
        private const val PAGE_SIZE = 40
    }
}
