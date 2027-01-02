package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

internal class TraktActivity : ServiceScreen() {
    private val client by lazy { TraktClient(this) }
    private val tmdb by lazy { TmdbClient(this) }
    private var catalogueId: Int? = null
    private var selection: PosterPage? = null
    private var pages: CataloguePager? = null
    private var listKey: String?=null
    private val shelves by lazy { ConnectedShelfLoader(applicationContext) }
    private var listTitle = "Trakt"
    private var selected: TraktEntry? = null
    private var season: Int? = null
    private var grant: DeviceGrant? = null
    private var lastCheck = 0L
    private val seasonWorker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private var seasonWork: java.util.concurrent.Future<*>?=null
    private var seasonToken=0
    private var browser: SeasonBrowser?=null
    private var catalogue: TvEpisodes?=null
    private var returnEpisode: String?=null
    private var visibleEpisodes=emptyList<PlaybackTitle>()
    private var restoreSeason: Int?=null
    private var restoreKey: String?=null

    override fun onResume() {
        super.onResume()
        val ui=browser ?: return
        val source=catalogue ?: return
        if (!source.current()) return finish()
        val prior=returnEpisode
        returnEpisode=null
        val parked=NowPlaying.episodeId?.takeIf { prior!=null && it.substringBefore(':')==source.show.imdbId }
        val n=parked?.split(':')?.getOrNull(1)?.toIntOrNull()
        if (n!=null && source.seasons.any { it.number==n }) {
            ui.open(n,true,parked)
            if (n!=season) return
        } else if (prior!=null) ui.open(ui.season,true,prior)
        if (visibleEpisodes.isNotEmpty()) readSeason(ui.season)
    }

    override fun onSaveInstanceState(out: Bundle) {
        if (intent.hasExtra("show_imdb") || catalogueTitle()!=null) browser?.let {
            out.putBoolean("show_information",it.showingInformation)
            out.putInt("open_season",it.season)
            out.putString("open_episode",it.selected?.key ?: returnEpisode)
        }
        super.onSaveInstanceState(out)
    }

    override fun onDestroy() {
        leaveBrowser()
        seasonWorker.shutdownNow()
        super.onDestroy()
    }

    private var restoreInformation:Boolean?=null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val imdb = intent.getStringExtra("show_imdb")
        val title = intent.getStringExtra("show_title")
        catalogueId = intent.getIntExtra("tmdb_id", 0).takeIf { it > 0 && tmdb.connected && !client.connected }
        val seed=catalogueTitle()
        restoreSeason=savedInstanceState?.getInt("open_season",-1)?.takeIf { it>=0 }
        restoreKey=savedInstanceState?.getString("open_episode")
        restoreInformation=savedInstanceState?.takeIf { it.containsKey("show_information") }?.getBoolean("show_information")
        if ((client.connected || catalogueId != null) && imdb?.matches(Regex("tt[0-9]{6,12}")) == true && !title.isNullOrBlank()) {
            val t=PlaybackTitle(title,"",imdb,tmdbId=intent.getIntExtra("tmdb_id",0).takeIf { it>0 }).fromRequest(intent)
            begin(TraktEntry(t,true,seed?.description.orEmpty(),t.tmdbId))
        } else if (seed!=null) {
            screen(seed.title,"Looking up this edition…") { action("Back") { finish() } }
            load("Checking the series…",{ runCatching { shelves.enrich(seed) }.getOrDefault(seed) }) { item ->
                val t=item.playbackTitle()
                if (t==null) {
                    startActivity(TitleRecoveryActivity.request(this,item))
                    finish()
                } else begin(TraktEntry(t,true,item.description,item.tmdbId))
            }
        } else showAccount()
    }

    private fun begin(entry:TraktEntry) {
        selected=entry
        screen(entry.title.title,"Opening episodes…") {
            action("Retry") { openBrowser(entry) }
            action("Back") { finish() }
        }
        openBrowser(entry)
    }

    private fun showAccount() {
        selection = null
        pages=null
        grant = null
        selected = null
        season = null
        if (client.connected) {
            screen("Trakt", "Watchlists, recommendations and viewing progress") {
                catalogue("Movie watchlist", "watchlist", false)
                catalogue("TV watchlist", "watchlist", true)
                catalogue("Movie recommendations", "recommended", false)
                catalogue("TV recommendations", "recommended", true)
                catalogue("In-progress films", "progress", false)
                catalogue("In-progress episodes", "In Progress Episodes", true)
                catalogue("In-progress shows", "In Progress", true)
                catalogue("Next episodes", "Next Episodes", true)
                catalogue("Recently watched films", "history", false)
                catalogue("Recently watched episodes", "history", true)
                catalogue("Trending films", "trending", false)
                catalogue("Trending shows", "trending", true)
                action("Review pending updates") { startActivity(Intent(this@TraktActivity,SyncActivity::class.java)) }
                action("Disconnect Trakt and clear unsent updates") { load("Disconnecting…", client::disconnect) { showAccount() } }
            }
        } else {
            val hasDefault = BuildConfig.TRAKT_CLIENT_ID.isNotEmpty()
            val instructions = if (hasDefault) "Get a device code, then approve it on your phone."
                else "Register a Development app at app.trakt.tv/settings/apps/api/new and enter its public details."
            screen("Connect Trakt", instructions, if (hasDefault) GET_DEVICE_CODE else null) {
                val id = field("Trakt client ID", BuildConfig.TRAKT_CLIENT_ID)
                val redirect = field("Registered redirect URI", "urn:ietf:wg:oauth:2.0:oob", url = true)
                action("Get a device code", GET_DEVICE_CODE) {
                    val clientId = id.text.toString()
                    val uri = redirect.text.toString()
                    load("Requesting a Trakt code…", { client.start(clientId, uri) }) {
                        grant = it
                        lastCheck = SystemClock.elapsedRealtime()
                        showGrant(it)
                    }
                }
            }
        }
    }

    private fun showGrant(value: DeviceGrant) {
        val expiresAt = value.expiresInSeconds?.let { lastCheck + it * 1_000L }
        screen("Authorise Trakt") {
            pairing(value)
            action("Check authorisation") {
                val now = SystemClock.elapsedRealtime()
                when {
                    expiresAt != null && now >= expiresAt -> {
                        showAccount()
                        message("That Trakt code expired. Get a new device code.")
                    }
                    now - lastCheck < value.interval * 1_000L -> message("Wait a moment before checking again.")
                    else -> {
                        lastCheck = now
                        load("Checking authorisation…", { client.complete(value) }) {
                            if (it) showAccount() else message("Trakt is waiting for approval.")
                        }
                    }
                }
            }
            action("Cancel") { showAccount() }
        }
    }

    private fun android.widget.LinearLayout.catalogue(label: String, list: String, shows: Boolean) {
        action(label) {
            val owner=client.connectionKey() ?: return@action showAccount()
            listTitle=label
            pages=shelves.traktList(list,shows,owner)
            turnPage(0)
        }
    }

    private fun turnPage(index: Int) {
        val pager=pages ?: return
        val owner=client.connectionKey() ?: return showAccount()
        load("Loading Trakt…",{ pager.page(index) }) { result ->
            if (client.connectionKey()!=owner) return@load showAccount()
            selection=result
            showCatalogue(result.items.firstOrNull()?.id)
        }
    }

    private fun showCatalogue(restore: String? = null) {
        selected=null
        season=null
        val page=selection ?: return showAccount()
        screen(listTitle,"${page.source}   ·   Page ${page.index+1}",restore) {
            catalogueWall(page,::turnPage) { item ->
                listKey=item.id
                val title=item.playbackTitle()
                if (item.isCatalogueTitle()) openTitlePage(item)
                else if (title==null) startActivity(TitleRecoveryActivity.request(this@TraktActivity,item))
                else showTitle(TraktEntry(title,item.kind==ItemKind.SHOW,item.description,item.tmdbId))
            }
            action("Back to Trakt") { showAccount() }
        }
    }

    private fun showTitle(entry: TraktEntry) {
        selected = entry
        season = null
        screen(entry.title.title, entry.summary.ifBlank { entry.title.subtitle }) {
            if (entry.isShow) action("Browse seasons") { openBrowser(entry) }
            else playbackButtons(entry.title)
            syncActions(entry.title,entry.isShow)
            action("Back") { if (selection == null) finish() else showCatalogue(listKey) }
        }
    }

    private fun leaveBrowser() {
        seasonToken++
        seasonWork?.cancel(true)
        seasonWork=null
        browser?.close()
        browser=null
        catalogue=null
        visibleEpisodes=emptyList()
        season=null
        returnEpisode=null
    }

    private fun openBrowser(entry: TraktEntry) {
        val prefs=EpisodeDisplay(this)
        val t=entry.title.copy(tmdbId=entry.title.tmdbId ?: entry.tmdbId)
        val data=TvEpisodes(this,t,client.connectionKey(),catalogueId,intent.getStringExtra("series_backdrop"),prefs)
        load("Loading seasons…",data::open) { initial ->
            if (!data.current()) return@load finish()
            catalogue=data
            val ui=SeasonBrowser(this,tv,entry.title.title,data.seasons,prefs,::readSeason,
                { openEpisode(it,false) },::episodeOptions) {
                cancelRequest()
                leaveBrowser()
                if (selection==null) finish() else showCatalogue(listKey)
            }
            val media=catalogueTitle()?.copy(imdbId=t.imdbId,tmdbId=t.tmdbId) ?: shelves.media(entry)
            ui.information={ media }
            browser=ui
            ui.seasonMenu={ n ->
                if (season!=n || visibleEpisodes.isEmpty()) ui.open(n,false)
                else {
                    val rows=visibleEpisodes.filter { it.season==n && it.released==true }
                    val done=rows.isNotEmpty() && ui.seasonDone()
                    val label="Season $n"
                    android.app.AlertDialog.Builder(this).setTitle(label).setOnKeyListener(RemoteGuard())
                        .setItems(arrayOf(WatchActions.label(done),"Show watchlist","View episodes")) { _,index ->
                            if (index==2) ui.open(n,true)
                            else if (index==1) WatchActions.chooseList(this,media)
                            else WatchActions.confirm(this,label,done,false,true) {
                                WatchActions.execute(this,{
                                    WatchActions.saveTv(applicationContext,t,data.owner,rows,!done,true) {
                                        runOnUiThread { if (!isDestroyed && season==n && catalogue===data) readSeason(n) }
                                    }
                                }) {}
                            }
                        }.setNegativeButton("Cancel",null).show()
                }
            }
            val restored=restoreSeason?.takeIf { n -> data.seasons.any { it.number==n } }
            ui.startOnInformation=restoreInformation ?: (restored==null && !intent.getBooleanExtra("episode_entry",false))
            restoreInformation=null
            ui.display(restored ?: initial,restoreKey.takeIf { restored!=null })
            restoreSeason=null
            restoreKey=null
        }
    }

    private fun readSeason(n: Int) {
        val data=catalogue ?: return
        val ui=browser ?: return
        val token=++seasonToken
        if (season!=n) visibleEpisodes=emptyList()
        season=n
        seasonWork?.cancel(true)
        seasonWork=seasonWorker.submit {
            fun deliver(rows: TvSeason?,error: String?=null) {
                runOnUiThread {
                    if (token!=seasonToken || isFinishing || isDestroyed || ui!==browser || n!=ui.season)
                        return@runOnUiThread
                    if (!data.current()) return@runOnUiThread finish()
                    visibleEpisodes=rows?.episodes.orEmpty()
                    ui.present(n,rows?.lines.orEmpty(),error)
                }
            }
            val rows=runCatching { data.read(n) }.getOrElse {
                if (it !is InterruptedException) deliver(null,
                    (it as? ServiceError)?.message ?: "Unable to load this season. Select it again to retry.")
                return@submit
            }
            deliver(rows)
            if (!Thread.currentThread().isInterrupted)
                runCatching { data.enrich(n) }.getOrNull()?.let { deliver(it) }
        }
    }

    private fun episode(line: EpisodeLine): PlaybackTitle? {
        if (catalogue?.current()!=true || line.season!=season) return null
        return visibleEpisodes.singleOrNull { it.providerId==line.key && it.season==season && it.episode==line.number }
    }

    private fun openEpisode(line: EpisodeLine,manual: Boolean) {
        val title=episode(line)?.takeIf { it.released!=false } ?: return
        if (returnEpisode!=null) return
        returnEpisode=title.providerId
        startActivity(TitleSourcesActivity.intent(this,title,manual).carryDiscovery(intent)
            .putExtra(REPLAY_EPISODE,line.watched))
    }

    private fun episodeOptions(line: EpisodeLine) {
        val t=episode(line) ?: return
        val options=linkedMapOf<String,()->Unit>()
        if (!line.upcoming) {
            val owner=catalogue?.owner
            options[WatchActions.label(line.watched)]={
                WatchActions.confirm(this,line.code,line.watched,false,false) {
                    if (episode(line)!=null) WatchActions.execute(this,{
                        WatchActions.saveTv(applicationContext,t,owner,listOf(t),!line.watched,false) {
                            runOnUiThread {
                                if (!isDestroyed && season==t.season && catalogue?.current()==true)
                                    readSeason(requireNotNull(t.season))
                            }
                        }
                    }) {}
                }
            }
            options["Play"]={ openEpisode(line,false) }
            options["Choose a source"]={ openEpisode(line,true) }
        }
        selected?.let { WatchActions.watchlist(this,shelves.media(it),options) }
        options["Jump to episode"]={ browser?.jump() }
        options["Season details"]={
            val info=browser?.seasons?.firstOrNull { it.number==season }
            if (info!=null) android.app.AlertDialog.Builder(this).setTitle(info.label)
                .setMessage(info.overview?.takeIf { it.isNotBlank() } ?: "No season synopsis available.")
                .setPositiveButton("Close",null).show()
        }
        android.app.AlertDialog.Builder(this).setTitle(line.code).setOnKeyListener(RemoteGuard())
            .setItems(options.keys.toTypedArray()) { _,i -> options.values.elementAt(i).invoke() }
            .setNegativeButton("Cancel",null).show()
    }

    private fun android.widget.LinearLayout.syncActions(t: PlaybackTitle, show: Boolean) {
        val pins = WatchLater(this@TraktActivity)
        action(if (pins.contains(t,show)) "Remove from Watch later" else "Save to Watch later","pin") {
            val result = pins.toggle(t,show)
            selected?.let { showTitle(it) }
            message(result)
        }
        if (!client.connected || !client.allowed(t,show)) return
        if (!show) {
            val done=LocalProgress(this@TraktActivity).finished(t)
            action(WatchActions.label(done)) {
                WatchActions.confirm(this@TraktActivity,t.title,done,false,false) {
                    sendChange(if (done) "unwatched" else "watched",t,false)
                }
            }
        }
        if (!t.series) {
            action("Add to watchlist") { sendChange("add",t,show) }
            action("Remove from watchlist") { sendChange("remove",t,show) }
        }
    }

    private fun sendChange(action: String,t: PlaybackTitle,show: Boolean) {
        val key = client.connectionKey() ?: return
        load("Saving change…",{
            if (action=="watched" || action=="unwatched")
                LocalProgress(applicationContext,key).mark(t,action=="watched")
            SyncQueue(applicationContext,key).submit(action,t,show=show)
        }) { sent ->
            season?.let(::readSeason)
            if (browser==null && action in setOf("watched","unwatched")) selected?.let(::showTitle)
            if (browser!=null) android.widget.Toast.makeText(this,
                if (sent) "Saved to Trakt." else "Saved locally. Check pending Trakt changes.",android.widget.Toast.LENGTH_SHORT).show()
            message(if (sent) "Saved to Trakt." else "Saved locally. Review Pending Trakt changes in Settings.")
        }
    }

    private fun android.widget.LinearLayout.playbackButtons(title: PlaybackTitle) {
        action("Play") { startActivity(TitleSourcesActivity.intent(this@TraktActivity, title)) }
        action("Choose a source") { startActivity(TitleSourcesActivity.intent(this@TraktActivity, title, manual = true)) }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        val entry = selected
        when {
            browser!=null && entry!=null -> {
                if (browser?.backToRail()==true) return
                leaveBrowser()
                if (selection==null) finish() else showCatalogue(listKey)
            }
            entry != null -> if (selection == null) finish() else showCatalogue(listKey)
            selection != null || grant != null -> showAccount()
            else -> finish()
        }
    }

    companion object {
        private const val GET_DEVICE_CODE = "trakt:get-code"

        fun showIntent(context: Context, title: PlaybackTitle, tmdbId: Int? = null) = Intent(context, TraktActivity::class.java)
            .putExtra("episode_entry",title.episode!=null)
            .copyIdentity(title.copy(tmdbId=tmdbId ?: title.tmdbId)).putExtra("tmdb_id", tmdbId ?: title.tmdbId ?: 0).putExtra("show_title", title.title).putExtra("show_imdb", title.imdbId)
    }
}
