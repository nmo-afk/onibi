package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONObject

internal data class SavedTitle(val title: PlaybackTitle, val show: Boolean, val at: Long)

/** Local pins carry the catalogue identity only. Resolve sources anew when the user presses Play. */
internal class WatchLater(context: Context) {
    private val key = TraktClient(context).connectionKey() ?: "local"
    private val prefs = context.getSharedPreferences("watch_later_$key", Context.MODE_PRIVATE)
    private fun id(t: PlaybackTitle, show: Boolean) = (if (show) "show/" else "play/") + t.providerId
    fun contains(t: PlaybackTitle, show: Boolean) = prefs.contains(id(t, show))
    fun toggle(t: PlaybackTitle, show: Boolean): String {
        val k = id(t, show)
        if (prefs.contains(k)) {
            prefs.edit().remove(k).apply()
            return "Removed from Watch later"
        }
        if (prefs.all.size >= 250) return "Watch later is full. Remove a title first."
        val data = t.copy(progressPercent = null, updatedAt = null).encodeTitle()
            .put("isShow", show).put("savedAt", System.currentTimeMillis())
        prefs.edit().putString(k, data.toString()).apply()
        return "Saved to Watch later"
    }
    fun list() = prefs.all.values.mapNotNull { raw ->
        runCatching {
            val row = JSONObject(raw as String)
            SavedTitle(row.decodeTitle(), row.optBoolean("isShow"), row.getLong("savedAt"))
        }.getOrNull()
    }.sortedByDescending { it.at }
}

internal class MediaHubActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", MODE_PRIVATE) }
    private var page = ""
    private val shelfLoader by lazy { ConnectedShelfLoader(applicationContext) }
    private var offset = 0
    private var restore: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("page") ?: intent.getStringExtra("page").orEmpty()
        offset = savedInstanceState?.getInt("offset") ?: 0
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("page", page)
        out.putInt("offset", offset)
        super.onSaveInstanceState(out)
    }
    override fun onResume() {
        super.onResume()
        render()
    }
    override fun onStop() {
        cancelRequest()
        super.onStop()
    }
    private fun go(next: String) {
        if (page.isEmpty()) restore = currentFocus?.tag as? String
        page = next
        offset = 0
        render()
    }
    private fun open(c: Class<*>) = startActivity(Intent(this, c))
    private fun render() {
        when (page) {
            "apps" -> applications()
            "continue", "later", "history", "next" -> library()
            "setup" -> setup()
            else -> home()
        }
    }

    private fun home() {
        val pinned = settings.getStringSet("pinned_tv_apps", emptySet()).orEmpty()
        val playlist = M3uProfile.current(this)
        screen("My library", "On this Fire TV   ·   Watch later stays separate from your Trakt watchlist.", restore) {
            action("Continue watching", "continue") { go("continue") }
            action("Next episodes", "next") { go("next") }
            action("Watch later", "later") { go("later") }
            action("Viewing history", "history") { go("history") }
            action("Search all") { open(SearchActivity::class.java) }
            action("Files and folders") { open(LocalFilesActivity::class.java) }
            action("TorBox library") { open(TorBoxActivity::class.java) }
            if (xtream() != null) {
                action("TV guide") { open(TimelineActivity::class.java) }
            }
            if (playlist != null) {
                action("M3U guide") { startActivity(Intent(this@MediaHubActivity,TimelineActivity::class.java).putExtra("playlist",true)) }
            }
            action("Live playlists") { open(LivePlaylistActivity::class.java) }
            for (id in pinned.sorted()) {
                val target = packageManager.getLeanbackLaunchIntentForPackage(id) ?: continue
                val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(id, 0)) }.getOrNull() ?: continue
                action("Open $name", "app/$id") { launch(target) }
            }
            action("TV app shortcuts", "apps") { go("apps") }
            action("Connections and start screen", "setup") { go("setup") }
            action("Back to Home") { finish() }
        }
    }
    private fun setup() {
        val owner = this
        val trakt = TraktClient(this)
        val tmdb = TmdbClient(this)
        val providerCount = SourceRegistry(this).entries().count {
            it.enabled && it.state in setOf(DiscoveryState.READY,DiscoveryState.CHECK)
        }
        val section = DemoCatalog.homeId(settings.getString("start_tab", "tv"))
        fun state(connected: Boolean) = if (connected) "Saved" else "Set up"
        screen("Connections", "Browse freely. To play a title, connect the services that hold your videos.") {
            note("Catalogue and tracking")
            action("TMDb   ·   " + if (tmdb.usingBackend) "Public catalogue" else state(tmdb.connected)) { open(TmdbActivity::class.java) }
            action("Trakt   ·   " + state(trakt.connected)) { open(TraktActivity::class.java) }
            action("AniList   ·   " + state(AniListClient(owner).connected)) { open(AniListActivity::class.java) }
            note("Playback and live TV")
            action("Sources and libraries   ·   $providerCount configured") { open(SourceProvidersActivity::class.java) }
            action("TorBox   ·   " + state(TorBoxClient(owner).connected)) { open(TorBoxActivity::class.java) }
            action("Xtream   ·   " + state(xtream() != null)) { open(XtreamActivity::class.java) }
            action("M3U playlists") { open(LivePlaylistActivity::class.java) }
            note("Home")
            for (tab in DemoCatalog.sections) action("Start on " + tab.label.substringBefore(" ·") + if (section == tab.id) "   ✓" else "", tab.id) {
                settings.edit().putString("start_tab",tab.id).apply()
                setup()
                message("Saved for the next launch.")
            }
            action("Edit home rows") { open(HomeRowsActivity::class.java) }
            action("My library") { go("") }
        }
    }
    private fun library() {
        val owner = TraktClient(this).connectionKey()
        val pins = WatchLater(this)
        val requested = page
        val heading = when (page) {
            "next" -> "Next episodes"
            "later" -> "Watch later"
            "history" -> "Viewing history"
            else -> "Continue watching"
        }
        val selected = currentFocus?.tag as? String
        screen(heading) { action("My library") { go("") } }
        load("Reading saved titles…", {
            val store = LocalProgress(applicationContext, owner)
            val latest by lazy { (store.latest(false) + store.latest(true)).sortedByDescending { it.updatedAt } }
            when (requested) {
                "later" -> pins.list()
                "next" -> store.upcoming().map { SavedTitle(it, false, 0) }
                "history" -> latest.map { SavedTitle(it, false, it.updatedAt ?: 0) }
                else -> latest.filter { it.progressPercent != null }.distinctBy { it.imdbId }
                    .map { SavedTitle(it, false, it.updatedAt ?: 0) }
            }.filter { row ->
                when (intent.getStringExtra("section").takeIf { requested==intent.getStringExtra("page") }) {
                    "tv" -> row.show || row.title.series
                    "movies" -> !row.show && !row.title.series
                    else -> true
                }
            }
        }) { entries ->
            if (requested != page || owner != TraktClient(this).connectionKey()) return@load
            val size=CataloguePager.SIZE
            offset=minOf(offset.coerceAtLeast(0)/size,(entries.size-1).coerceAtLeast(0)/size)*size
            screen(heading, if (page == "history") "Saved playback and recent Trakt activity" else "Choose a title   ·   Page ${offset/size+1}",selected) {
                if (entries.isEmpty()) note(when (page) {
                    "later" -> "Open a film or series and choose Watch later to pin it here."
                    "next" -> "Finish an episode to see its next released episode here."
                    else -> "Watched titles with a catalogue match will appear here."
                })
                val visible=entries.drop(offset).take(size)
                val items=visible.map { row ->
                    val t=row.title
                    shelfLoader.media(TraktEntry(t,row.show,Edition.label(t),t.tmdbId))
                }
                val result=PosterPage(offset/size,items,offset+size<entries.size,"Saved")
                catalogueWall(result,{ offset=it*size; library() }) { card ->
                    val row=visible[items.indexOf(card)]
                    val t = row.title
                    val label = Edition.label(t) + (if (t.series) "   ·   S${t.season} E${t.episode}   ${t.title}" else "") +
                        (t.progressPercent?.let { "   ·   ${it.toInt()}%" } ?: if (page == "history") "   ✓" else "")

                    fun play() {
                        if (owner != TraktClient(this@MediaHubActivity).connectionKey()) return
                        if (!AnimeBinding.permits(this@MediaHubActivity,t)) {
                            message("Confirm this anime match again from Anime.")
                            return
                        }
                        if (card.isCatalogueTitle() && t.anime==null) openTitlePage(card)
                        else startActivity(if (row.show) TraktActivity.showIntent(this@MediaHubActivity,t,t.tmdbId)
                            else TitleSourcesActivity.intent(this@MediaHubActivity,t,manual = t.anime != null && t.absolute==null))
                    }
                    if (page != "later") play()
                    else AlertDialog.Builder(this@MediaHubActivity).setTitle(label).setOnKeyListener(RemoteGuard())
                        .setPositiveButton(if (row.show) "Episodes" else if (t.series) "Play" else "Details") { _,_ -> play() }
                        .setNeutralButton("Remove") { _,_ -> pins.toggle(t,row.show); library() }
                        .setNegativeButton("Back",null).show()
                }
                if (traktAvailable() && page == "history") action("More history on Trakt") { open(TraktActivity::class.java) }
                action("My library") { go("") }
            }
        }
    }
    private fun traktAvailable() = TraktClient(this).connected
    private fun launch(target: Intent) {
        runCatching { startActivity(target) }.onFailure { message("This TV app is unavailable.") }
    }
    private fun applications() {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val pins = settings.getStringSet("pinned_tv_apps",emptySet()).orEmpty().toSet()
        val apps = packageManager.queryIntentActivities(query,0).filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }.sortedBy { it.second.lowercase() }
        screen("TV apps","Select an app to open it or pin a shortcut in My library.") {
            if (apps.isEmpty()) note("No other TV launchers were found.")
            for ((id, name) in apps) {
                val saved = id in pins
                action(name + if (saved) "   ★" else "",id) {
                    AlertDialog.Builder(this@MediaHubActivity).setTitle(name).setOnKeyListener(RemoteGuard())
                        .setPositiveButton("Open") { _,_ -> packageManager.getLeanbackLaunchIntentForPackage(id)?.let(::launch) }
                        .setNeutralButton(if (saved) "Unpin" else "Pin") { _,_ ->
                            settings.edit().putStringSet("pinned_tv_apps", if (saved) pins - id else pins + id).apply()
                            applications()
                        }.setNegativeButton("Back",null).show()
                }
            }
            action("My library") { go("") }
        }
    }
    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        cancelRequest()
        if (page.isEmpty()) finish() else go("")
    }
}
