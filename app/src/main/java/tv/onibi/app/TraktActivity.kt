package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

internal class TraktActivity : ServiceScreen() {
    private val client by lazy { TraktClient(this) }
    private val tmdb by lazy { TmdbClient(this) }
    private var catalogueId: Int? = null
    private var selection: List<MediaItem>? = null
    private var listStart=0
    private var listPartial=false
    private var listKey: String?=null
    private val shelves by lazy { ConnectedShelfLoader(applicationContext) }
    private var listTitle = "Trakt"
    private var selected: TraktEntry? = null
    private var season: Int? = null
    private var grant: DeviceGrant? = null
    private var lastCheck = 0L
    private var episodeStart = 0
    private var returnEpisode: String? = null
    private var visibleEpisodes = emptyList<PlaybackTitle>()
    override fun onResume() {
        super.onResume()
        val entry = selected ?: return
        val current = season ?: return
        val parked=NowPlaying.episodeId?.takeIf { id -> returnEpisode!=null && visibleEpisodes.any { it.providerId==id } }
        val restore = parked ?: returnEpisode ?: currentFocus?.tag as? String
        returnEpisode = null
        val index = visibleEpisodes.indexOfFirst { it.providerId==restore }
        if (index>=0) episodeStart = index/40*40
        showEpisodes(entry, current, visibleEpisodes,restore)
    }

    private var seasonInfo=emptyList<SeasonDetails>()
    private val selectedSeasons get() = seasonInfo.map { it.number }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val imdb = intent.getStringExtra("show_imdb")
        val title = intent.getStringExtra("show_title")
        catalogueId = intent.getIntExtra("tmdb_id", 0).takeIf { it > 0 && tmdb.connected && !client.connected }
        if ((client.connected || catalogueId != null) && imdb?.matches(Regex("tt[0-9]{6,12}")) == true && !title.isNullOrBlank()) {
            val entry = TraktEntry(PlaybackTitle(title, "", imdb, tmdbId = intent.getIntExtra("tmdb_id",0).takeIf { it>0 }).fromRequest(intent), true, "")
            showTitle(entry)
            load("Loading seasons…", { catalogueId?.let { id -> tmdb.seasonDetails(id) } ?: client.seasonDetails(entry.title) }) {
                seasonInfo = it
                showSeasons(entry)
            }
        } else showAccount()
    }

    private fun showAccount() {
        selection = null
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
            load("Loading Trakt…", {
                if (shows && list in listOf("In Progress Episodes","In Progress","Next Episodes"))
                    shelves.tvCollection(list,owner)
                else (if (shows) client.shows(list) else client.movies(list)).map(shelves::media) to false
            }) { (items,partial) ->
                if (client.connectionKey()!=owner) return@load showAccount()
                selection=items
                listPartial=partial
                listStart=0
                listTitle=label
                showCatalogue()
            }
        }
    }

    private fun showCatalogue(restore: String? = null) {
        selected=null
        season=null
        val items=selection.orEmpty()
        val count=items.size
        val end=minOf(count,listStart+40)
        val page=if (count==0) "Trakt" else "Trakt   ·   ${listStart+1}–$end of $count"
        screen(listTitle,page,restore) {
            if (listPartial) note("Some episode details are unavailable. Try again later.")
            if (items.isEmpty() && !listPartial) note("Trakt didn’t return any titles for this list.")
            if (listStart>0) action("Previous titles") {
                listStart-=40
                showCatalogue(items[listStart+39].id)
            }
            for (item in items.subList(listStart,end)) {
                val label=if (item.kind==ItemKind.EPISODE) "${item.subtitle}  ·  ${item.title}" else item.title
                action(label,item.id) {
                    listKey=item.id
                    val title=item.playbackTitle()
                    if (title==null) startActivity(TitleRecoveryActivity.request(this@TraktActivity,item))
                    else showTitle(TraktEntry(title,item.kind==ItemKind.SHOW,item.description,item.tmdbId))
                }
            }
            if (end<count) action("More titles") {
                listStart=end
                showCatalogue(items[end].id)
            }
            action("Back to Trakt") { showAccount() }
        }
    }

    private fun showTitle(entry: TraktEntry) {
        selected = entry
        season = null
        screen(entry.title.title, entry.summary.ifBlank { entry.title.subtitle }) {
            if (entry.isShow) action("Browse seasons") {
                load("Loading seasons…", { catalogueId?.let { id -> tmdb.seasonDetails(id) } ?: client.seasonDetails(entry.title) }) {
                    seasonInfo = it
                    showSeasons(entry)
                }
            } else playbackButtons(entry.title)
            syncActions(entry.title,entry.isShow)
            action("Back") { if (selection == null) finish() else showCatalogue(listKey) }
        }
    }

    private fun showSeasons(entry: TraktEntry, restore: String? = null) {
        season = null
        episodeStart = 0
        screen(entry.title.title, "Seasons", restore) {
            val backdrop = Artwork.address(intent.getStringExtra("series_backdrop"))
            val logo = Artwork.address(intent.getStringExtra("series_logo"))
            if (!BrowsePerformance.light && (backdrop!=null || logo!=null)) {
                val band = android.widget.FrameLayout(this@TraktActivity)
                if (backdrop!=null) band.addView(TmdbArtworkView(this@TraktActivity,Artwork(backdrop,null)),
                    android.widget.FrameLayout.LayoutParams(-1,-1))
                if (logo!=null) band.addView(TmdbArtworkView(this@TraktActivity,Artwork(logo,null),ArtRole.LOGO).apply {
                    setBackgroundColor(0x800e0b14.toInt())
                    setPadding(tv.dp(14),tv.dp(10),tv.dp(14),tv.dp(10))
                },android.widget.FrameLayout.LayoutParams(tv.dp(230),tv.dp(94),android.view.Gravity.CENTER_VERTICAL))
                addView(band,android.widget.LinearLayout.LayoutParams(-1,tv.dp(124)))
            }
            if (selectedSeasons.isEmpty()) note("No seasons are available.")
            for (info in seasonInfo) {
                val number=info.number
                seasonRow(info) {
                    load("Loading episodes…", { catalogueId?.let { id -> tmdb.episodes(id, entry.title, number) } ?: client.episodes(entry.title, number) }) {
                        showEpisodes(entry, number, it)
                    }
                }
            }
            action("Back to title") { showTitle(entry) }
        }
    }

    private fun showEpisodes(entry: TraktEntry, number: Int, episodes: List<PlaybackTitle>,
                             restore: String?=currentFocus?.tag as? String) {
        season = number
        visibleEpisodes = episodes
        val progress = LocalProgress(this)
        progress.remember(episodes,selectedSeasons)
        val next = progress.nextEpisode(episodes)
        val done = episodes.count { progress.finished(it) }
        val upcoming = episodes.count { it.released == false }
        val label = if (number==0) "Specials" else "Season $number"
        if (episodeStart >= episodes.size) episodeStart = 0
        screen(entry.title.title, "$label   ·   $done of ${episodes.size} watched" + if (upcoming>0) "   ·   $upcoming upcoming" else "",restore) {
            if (episodes.isEmpty()) note("No episodes found for this season.")
            if (next != null) {
                val label = if (progress.read(next) == null) "Next on this device" else "Resume on this device"
                action("$label  ·  ${next.episode}. ${next.title}", "continue") {
                    returnEpisode=next.providerId
                    startActivity(TitleSourcesActivity.intent(this@TraktActivity, next).carryDiscovery(this@TraktActivity.intent))
                }
            }
            if (episodes.size>12) action("Jump to episode…","jump") {
                val labels=episodes.map { "${it.episode}. ${it.title}"+if (progress.finished(it)) "  ✓" else "" }
                android.app.AlertDialog.Builder(this@TraktActivity).setTitle(label)
                    .setItems(labels.toTypedArray()) { _,i ->
                        episodeStart=i/40*40
                        showEpisodes(entry,number,episodes,episodes[i].providerId)
                    }.setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
            }
            if (episodeStart > 0) action("Previous episodes") { episodeStart-=40; showEpisodes(entry,number,episodes) }
            for (episode in episodes.drop(episodeStart).take(40)) {
                val mark = if (progress.finished(episode)) "  ✓" else if (episode.released == false) "  ·  Upcoming"
                    else progress.read(episode)?.let { "  ·  ${it.toInt()}%" }.orEmpty()
                episodeRow(episode,"${episode.episode}. ${episode.title}$mark") {
                    returnEpisode=episode.providerId
                    startActivity(TitleSourcesActivity.intent(this@TraktActivity, episode).carryDiscovery(this@TraktActivity.intent))
                }
            }
            if (episodes.size > episodeStart+40) action("More episodes") { episodeStart+=40; showEpisodes(entry,number,episodes) }
            if (client.connected && episodes.any { it.released != false }) action("Mark an episode watched…") {
                val options = episodes.filter { it.released != false }
                android.app.AlertDialog.Builder(this@TraktActivity).setTitle("Mark watched")
                    .setItems(options.map { "${it.episode}. ${it.title}" }.toTypedArray()) { _,i ->
                        sendChange("watched",options[i],false)
                    }.show()
            }
            action("Back to seasons") { showSeasons(entry, "season:$number") }
        }
    }

    private fun android.widget.LinearLayout.syncActions(t: PlaybackTitle, show: Boolean) {
        val pins = WatchLater(this@TraktActivity)
        action(if (pins.contains(t,show)) "Remove from Watch later" else "Save to Watch later","pin") {
            val result = pins.toggle(t,show)
            selected?.let { showTitle(it) }
            message(result)
        }
        if (!client.connected) return
        if (!show) action("Mark watched") { sendChange("watched",t,false) }
        if (!t.series) {
            action("Add to watchlist") { sendChange("add",t,show) }
            action("Remove from watchlist") { sendChange("remove",t,show) }
        }
    }

    private fun sendChange(action: String,t: PlaybackTitle,show: Boolean) {
        val key = client.connectionKey() ?: return
        load("Saving change…",{
            if (action == "watched") LocalProgress(applicationContext,key).save(t,100,100)
            SyncQueue(applicationContext,key).submit(action,t,show=show)
        }) { sent ->
            selected?.let { entry -> season?.let { showEpisodes(entry,it,visibleEpisodes) } }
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
            season != null && entry != null -> showSeasons(entry, "season:$season")
            entry != null -> if (selection == null) finish() else showCatalogue(listKey)
            selection != null || grant != null -> showAccount()
            else -> finish()
        }
    }

    companion object {
        private const val GET_DEVICE_CODE = "trakt:get-code"

        fun showIntent(context: Context, title: PlaybackTitle, tmdbId: Int? = null) = Intent(context, TraktActivity::class.java)
            .copyIdentity(title.copy(tmdbId=tmdbId ?: title.tmdbId)).putExtra("tmdb_id", tmdbId ?: title.tmdbId ?: 0).putExtra("show_title", title.title).putExtra("show_imdb", title.imdbId)
    }
}
