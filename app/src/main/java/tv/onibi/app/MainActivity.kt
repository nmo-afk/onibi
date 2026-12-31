package tv.onibi.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.app.Activity
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.Locale

class MainActivity : BrowsingActivity() {
    private sealed interface Page {
        data object Home : Page
        data object Live : Page
        data class Detail(val item: MediaItem, val checked: Boolean = false) : Page
        class Category(val item: MediaItem,val wall: Wall=Wall()) : Page
        class Search(var query: String = "",var wall: Wall?=null) : Page
    }

    private class Wall {
        var pager: CataloguePager?=null
        var result: PosterPage?=null
        var requested=0
        var loading=false
        var failed=false
    }
    private lateinit var marks: CardMarks

    private data class BackEntry(val page: Page, val focusKey: String?, val shelf: ShelfFocus? = null)

    // At most one detached home screen. Image views shed their bitmaps and listeners on detach.
    private data class HomeView(
        val screen: LinearLayout,
        val spotlight: HomeSpotlight,
        val update: () -> Unit,
        val cards: List<List<View>>,
        val focus: Map<String, View>,
        val artwork: Runnable?,
        val connection: String?
    )

    private var savedHome: HomeView? = null
    private val backStack = ArrayDeque<BackEntry>()
    private val focusViews = mutableMapOf<String, View>()
    private lateinit var tv: TvStyle
    private lateinit var screen: LinearLayout
    private var page: Page = Page.Home
    private var section = DemoCatalog.sections.first()
    private var layoutRevision = ""
    private var visibleWidgets = section.rows
    private val progressWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var progressRequest: java.util.concurrent.Future<*>? = null
    private val reminderHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val due = object : Runnable {
        override fun run() {
            ProgrammeReminders.showDue(this@MainActivity)
            LiveRefresh.check(this@MainActivity)
            reminderHandler.postDelayed(this,60_000)
        }
    }
    private var liveGroup = Guide.ALL
    private data class ShelfSnapshot(val connection: String, val fetchedAt: Long, val contents: ConnectedShelves,val activity: Long)
    private val onActivityChanged: (Boolean)->Unit = { anime ->
        if (hasWindowFocus() && page==Page.Home && anime==(section.id=="anime-otaku"))
            window.decorView.post { if (!isDestroyed && hasWindowFocus()) refreshShelves() }
    }
    private val shelfLoader by lazy { ConnectedShelfLoader(applicationContext) }
    private val shelfThread = Executors.newSingleThreadExecutor()
    private val metadataThread = Executors.newSingleThreadExecutor()
    private val shelves = mutableMapOf<String, ShelfSnapshot>()
    private var shelfRequest: Future<*>? = null
    private var pageRequest: Future<*>? = null
    private var requestedSection: Pair<String, String>? = null
    private var shelfGeneration = 0

    private var homeSpotlight: HomeSpotlight? = null
    private var updateHome: (() -> Unit)? = null
    private var homeCards: List<List<View>> = emptyList()
    private var restartRow = -1
    private var rowSizes=emptyMap<String,Int>()
    private var direction = 1
    private var remoteGeneration = 0
    private var currentConnection: String? = null
    private val loadFailures = mutableSetOf<String>()
    private val artworkThread = Executors.newFixedThreadPool(2)
    private val pendingArt = mutableMapOf<String, Future<*>>()
    private val resolvedArt = mutableMapOf<String, MediaItem>()
    private var artGeneration = 0
    private var checkArtwork: Runnable? = null

    private val compactTv: Boolean get() = resources.configuration.screenHeightDp < 590
    private val preferences by lazy { getSharedPreferences("onibi_preview", MODE_PRIVATE) }
    private val favourites by lazy {
        preferences.getStringSet("favourite_channels", emptySet()).orEmpty().toMutableSet()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BrowsePerformance.configure(this)
        tv = TvStyle(this)
        marks=CardMarks(this)
        val start = intent.getStringExtra("from_live") ?: getSharedPreferences("onibi_settings",MODE_PRIVATE).getString("start_tab","tv")
        section = DemoCatalog.sections.firstOrNull { it.id == DemoCatalog.homeId(start) } ?: section
        savedInstanceState?.let { saved ->
            section = DemoCatalog.sections.firstOrNull { it.id == DemoCatalog.homeId(saved.getString("section")) } ?: section
            liveGroup = saved.getString("liveGroup", Guide.ALL)
            if (saved.getBoolean("live")) {
                backStack.addLast(BackEntry(Page.Home, null))
                page = Page.Live
            }
        }
        currentConnection = shelfLoader.connectionKey(section.id)
        layoutRevision = HomeLayout(this).revision
        render(savedInstanceState?.getString("focus"))
    }

    override fun onResume() {
        super.onResume()
        BrowsePerformance.observe(window)
        ShelfChanges.listener=onActivityChanged
        marks=CardMarks(this).also { it.update(accountShelves()) }
        reminderHandler.post(due)
        val revision = HomeLayout(this).revision
        if (revision!=layoutRevision) {
            layoutRevision = revision
            shelfGeneration++
            shelfRequest?.cancel(true)
            requestedSection = null
            shelves.clear()
            savedHome = null
            currentConnection = shelfLoader.connectionKey(section.id)
            if (page==Page.Home) render(currentFocus?.tag as? String)
        }
        refreshShelves()
        val id = section.id
        val before = shelves[id] ?: return
        progressRequest?.cancel(true)
        progressRequest = progressWorker.submit {
            val rows = shelfLoader.local(id,before.contents)
            runOnUiThread {
                if (!isDestroyed && !isFinishing && shelves[id]===before && section.id==id && before.connection==shelfLoader.connectionKey(id)) {
                    shelves[id] = before.copy(contents=rows)
                    if (page==Page.Home) updateHome?.invoke()
                }
            }
        }
    }

    override fun onPause() {
        if (ShelfChanges.listener===onActivityChanged) ShelfChanges.listener=null
        reminderHandler.removeCallbacks(due)
        BrowsePerformance.stop(window)
        TmdbArtworkView.cancelPrefetch()
        super.onPause()
    }

    override fun onDestroy() {
        homeSpotlight?.detach()
        clearArtworkRequests()
        artworkThread.shutdownNow()
        progressWorker.shutdownNow()
        shelfGeneration++
        shelfRequest?.cancel(true)
        pageRequest?.cancel(true)
        shelfThread.shutdownNow()
        metadataThread.shutdownNow()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("section", section.id)
        outState.putString("liveGroup", liveGroup)
        outState.putBoolean("live", page == Page.Live)
        outState.putString("focus", currentFocus?.tag as? String)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("This activity opts out of predictive back to support older Fire TV versions.")
    override fun onBackPressed() {
        pageRequest?.cancel(true)
        val previous = backStack.removeLastOrNull()
        if (previous == null) {
            if (page==Page.Home && shelfFocus()!=null) {
                focusViews["nav:${section.id}"]?.requestFocus()
                return
            }
            finish()
        } else {
            page = previous.page
            if (previous.page != Page.Home || !restoreHome(previous)) {
                render(previous.focusKey, previous.shelf)
            }
            if (previous.page is Page.Detail && !previous.page.checked) loadDetailArtwork(previous.page)
            refreshShelves()
        }
    }

    private fun open(destination: Page,origin: View?=null) {
        if (destination is Page.Detail && destination.item.fromAccount && destination.item.isCatalogueTitle()) {
            openTitlePage(destination.item)
            return
        }
        pageRequest?.cancel(true)
        (page as? Page.Category)?.wall?.loading=false
        (page as? Page.Search)?.wall?.loading=false
        backStack.addLast(BackEntry(page, (origin ?: screen.findFocus() ?: currentFocus)?.tag as? String, shelfFocus()))
        val spotlight = homeSpotlight
        val update = updateHome
        if (page == Page.Home && spotlight != null && update != null) {
            savedHome = HomeView(screen, spotlight, update, homeCards, focusViews.toMap(),
                checkArtwork, currentConnection)
        }
        page = destination
        render()
        if (destination is Page.Detail) loadDetailArtwork(destination)
    }

    private fun restoreHome(previous: BackEntry): Boolean {
        val saved = savedHome ?: return false
        savedHome = null
        if (saved.connection != shelfLoader.connectionKey(section.id)) return false
        screen = saved.screen
        homeSpotlight = saved.spotlight
        homeCards = saved.cards
        focusViews.clear()
        focusViews.putAll(saved.focus)
        checkArtwork = saved.artwork
        updateHome = saved.update
        setContentView(screen)
        saved.spotlight.resumeArtwork()
        val target = focusViews[previous.focusKey] ?: resolveFocus(previous.shelf) ?: saved.spotlight.action
        target.requestFocus()
        // Reconcile any rows that finished while a detail or search screen was open.
        saved.update()
        return true
    }

    private fun loadDetailArtwork(destination: Page.Detail) {
        val item = destination.item
        if (section.id.startsWith("anime-") || !item.fromAccount ||
            (item.tmdbId == null && item.imdbId == null) ||
            (item.imdbId != null && (item.logoUrl != null || item.kind == ItemKind.EPISODE && item.backdropUrl != null))
        ) return
        val connection = shelfLoader.metadataConnection ?: return
        pageRequest = metadataThread.submit {
            val enriched = runCatching {
                shelfLoader.enrich(item, includeImages = item.kind != ItemKind.EPISODE)
            }.getOrDefault(item)
            runOnUiThread {
                if (isDestroyed || isFinishing || page !== destination ||
                    shelfLoader.metadataConnection != connection
                ) return@runOnUiThread
                page = Page.Detail(enriched, checked = true)
                if (item.imdbId == null || item != enriched) render(currentFocus?.tag as? String)
            }
        }
    }

    private fun switchTo(next: Section) {
        if (page == Page.Home && section == next) {
            focusViews["spotlight"]?.requestFocus()
            return
        }
        section = next
        currentConnection = shelfLoader.connectionKey(section.id)
        clearArtworkRequests()
        pageRequest?.cancel(true)
        backStack.clear()
        savedHome = null
        page = Page.Home
        render()
        refreshShelves()
    }

    private fun refreshShelves(force: Boolean = false) {
        if (page != Page.Home) return
        val id = section.id
        val connection = shelfLoader.connectionKey(id)
        if (connection != currentConnection) {
            currentConnection = connection
            shelfGeneration++
            shelfRequest?.cancel(true)
            requestedSection = null
            clearArtworkRequests()
            shelves.clear()
            loadFailures.clear()
            updateHome?.invoke()
        }
        if (connection == null) {
            BrowsePerformance.catalogue = "No connection configured"
            return
        }
        val snapshot = shelves[id]?.takeIf { it.connection == connection }
        val refreshAfter = if (id in loadFailures) 20_000L else 120_000L
        val activity=ShelfChanges.version(id)
        val fresh=snapshot!=null && SystemClock.elapsedRealtime()-snapshot.fetchedAt<refreshAfter
        val personalOnly=!force && snapshot!=null && id !in loadFailures &&
            snapshot.activity!=activity && SystemClock.elapsedRealtime()-snapshot.fetchedAt<1_800_000L
        if (!force && fresh && !personalOnly) return
        if (requestedSection == (id to connection) && shelfRequest?.isDone == false) return
        shelfRequest?.cancel(true)
        requestedSection = id to connection
        val generation = ++shelfGeneration
        if (force) {
            resolvedArt.entries.removeAll { it.value.posterUrl == null && it.value.backdropUrl == null }
            fun retryArt(view: View) {
                if (view is TmdbArtworkView) view.retryFailed()
                if (view is ViewGroup) for (i in 0 until view.childCount) retryArt(view.getChildAt(i))
            }
            retryArt(screen)
        }
        updateHome?.invoke()
        shelfRequest = shelfThread.submit {
            fun deliver(result: ConnectedShelves, complete: Boolean) {
                if (Thread.currentThread().isInterrupted || shelfLoader.connectionKey(id) != connection) return
                runOnUiThread {
                    if (isDestroyed || isFinishing || shelfGeneration != generation) return@runOnUiThread
                    if (complete) {
                        requestedSection = null
                        val count = result.rows.values.sumOf { it.size }
                        val state = when {
                            result.spotlight == null -> "No live rows · Try Refresh"
                            result.incomplete -> "Some rows unavailable"
                            else -> "Updated"
                        }
                        BrowsePerformance.catalogue = "${tabLabel(section)}  ·  $count cards  ·  $state"
                        if (result.incomplete || result.spotlight==null) loadFailures.add(id) else loadFailures.remove(id)
                    }
                    if (result.spotlight != null || result.rows["Providers"]?.isNotEmpty()==true || result.rows["Networks"]?.isNotEmpty()==true) {
                        val stamp = if (!complete) -120_000L else if (personalOnly) requireNotNull(snapshot).fetchedAt else SystemClock.elapsedRealtime()
                        shelves[id] = ShelfSnapshot(connection, stamp, result,activity)
                        if (complete && activity!=ShelfChanges.version(id) && section.id==id) screen.post { refreshShelves() }
                    }
                    if (page == Page.Home && section.id == id && connection == currentConnection) updateHome?.invoke()
                }
            }
            try {
                val data = shelfLoader.fetch(id, snapshot?.contents,personalOnly) { if (!personalOnly) deliver(it, false) }
                deliver(shelfLoader.local(id,data), true)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                deliver(ConnectedShelves(incomplete = true), true)
            }
        }
    }

    private fun focusedCard(): View? = currentFocus ?: screen.findFocus()
        ?: homeCards.firstNotNullOfOrNull { row -> row.firstOrNull { it.isFocused } }

    private fun shelfFocus(): ShelfFocus? {
        val focused = focusedCard() ?: return null
        val row = homeCards.indexOfFirst { focused in it }
        if (row < 0) return null
        return ShelfFocus(focused.tag as String, row, homeCards[row].indexOf(focused))
    }

    private fun resolveFocus(saved: ShelfFocus?): View? {
        if (saved == null) return null
        val key = saved.resolve(homeCards.map { row -> row.map { it.tag as String } })
        return focusViews[key]
    }

    internal fun library(page: String = "") {
        startActivity(Intent(this,MediaHubActivity::class.java).putExtra("page",page)
            .putExtra("section",section.id.takeIf { page in listOf("continue","later","next","history") }))
    }

    private fun liveDestination() {
        val playlist=M3uProfile.current(this)!=null
        val provider=xtream()!=null
        val target=if (playlist || provider) LiveBrowserActivity::class.java else LivePlaylistActivity::class.java
        startActivity(Intent(this,target).putExtra("playlist",playlist && (!provider || preferences.getBoolean("live_playlist",false))))
    }

    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        val target=intent.getStringExtra("from_live") ?: return
        if (target=="more") homeOptions()
        else DemoCatalog.sections.firstOrNull { it.id==target }?.let { switchTo(it) }
    }

    private fun homeOptions(status:String="") {
        val anime=section.id.startsWith("anime-")
        val options=linkedMapOf<String,()->Unit>(
            "Browse rows" to { jumpToShelf() },
            "Browse teams" to { startActivity(liveSearch()) },
            "Search "+tabLabel(section) to { open(Page.Search()) },
            "Refresh" to { refreshShelves(force=true) },
            (if (anime) "Browse AniList" else "Browse Trakt") to {
                startActivity(Intent(this,if (anime) AniListActivity::class.java else TraktActivity::class.java))
            })
        if (!anime) options["Watch later"]={ library("later") }
        options["TorBox"]={ startActivity(Intent(this,TorBoxActivity::class.java)) }
        options["Library"]={ library() }
        android.app.AlertDialog.Builder(this).setTitle(status.ifBlank { "Browse" }).setOnKeyListener(RemoteGuard())
            .setItems(options.keys.toTypedArray()) { _,i -> options.values.elementAt(i)() }.show()
    }

    private fun shortcutRow(): MediaRow {
        val tiles=buildList {
            fun tile(page: String,label: String,hint: String) {
                add(MediaItem("shortcut/$page",label,"On this device",hint,ItemKind.CATEGORY))
            }
            if (!section.id.startsWith("anime-")) {
                tile("continue","Continue watching","Resume from your saved position.")
                if (section.id=="tv") tile("next","Next episodes","Continue a series from your local viewing history.")
                tile("later","Watch later","Open titles you saved on this device.")
                tile("history","Viewing history","Recent playback and Trakt activity.")
            }
            tile("torbox","TorBox","Open the files already in your TorBox library.")
            tile("files","Files and folders","Browse files you have made available to Onibi.")
            tile("apps","TV apps","Manage and launch your favorite apps.")
            tile("setup","Connections","Edit accounts, sources and your start screen.")
        }
        return MediaRow(HomeCollections.SHORTCUTS,RowStyle.TILE,tiles)
    }

    override fun dispatchBrowseKey(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU && page == Page.Home) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) homeOptions()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            remoteGeneration++
            if (page == Page.Home) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        BrowsePerformance.frames.press(SystemClock.uptimeMillis())
                        direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        BrowsePerformance.frames.press(SystemClock.uptimeMillis())
                        val focus = shelfFocus()
                        if (focus != null) {
                            val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                            var dest = focus.row + step
                            while (dest in homeCards.indices && homeCards[dest].isEmpty()) dest += step
                            if (dest in homeCards.indices) {
                                restartRow=dest
                                try { updateHome?.invoke() } finally { restartRow=-1 }
                                homeCards.getOrNull(dest)?.firstOrNull()?.requestFocus()
                                return true
                            }
                            if (step < 0) {
                                // The first shelf may have hidden the preview, including its focus target.
                                homeSpotlight?.let { hero ->
                                    hero.shell.visibility=View.VISIBLE
                                    hero.action.visibility=View.VISIBLE
                                    hero.action.requestFocus()
                                    return true
                                }
                                val button = currentFocus?.nextFocusUpId
                                if (button != null) screen.findViewById<View>(button)?.requestFocus()
                            }
                            return true
                        }
                    }
                }
            }
        }
        return super.dispatchBrowseKey(event)
    }

    private fun render(restoreFocus: String? = null, restoreShelf: ShelfFocus? = null) {
        homeSpotlight?.detach()
        homeSpotlight = null
        clearArtworkRequests(reset = false)
        updateHome = null
        homeCards = emptyList()
        checkArtwork?.let { if (::screen.isInitialized) screen.removeCallbacks(it) }
        checkArtwork = null
        focusViews.clear()
        val screen = tv.column().apply {
            background=OnibiBackdrop()
            clipChildren = true
        }
        this.screen = screen
        val navigation = navigation(screen)
        val content = tv.column().apply {
            setPadding(tv.dp(MARGIN), tv.dp(12), tv.dp(MARGIN), tv.dp(28))
            clipChildren = true
        }
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        screen.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val current = page
        val rows = mutableListOf<List<View>>()
        val default = when (current) {
            Page.Home -> home(content, rows, navigation)
            Page.Live -> live(content, rows)
            is Page.Detail -> detail(content, rows, current.item)
            is Page.Category -> category(content, rows, current)
            is Page.Search -> search(content, navigation, current)
        }
        if (current !is Page.Search) linkFocus(navigation, rows)
        setContentView(screen)

        val generation = remoteGeneration
        val view = focusViews[restoreFocus] ?: resolveFocus(restoreShelf) ?: default
        fun focusAfterLayout() {
            if (this.screen !== screen || generation!=remoteGeneration || !view.isAttachedToWindow || nowPlayingFocused()) return
            val bounds=Rect(0,0,view.width,view.height)
            if (current is Page.Category || current is Page.Search) {
                // An off-screen poster must be visible before ScrollView restores focus.
                val target=Rect(bounds)
                scroll.offsetDescendantRectToMyCoords(view,target)
                scroll.scrollTo(0,(target.bottom-scroll.height+tv.dp(12)).coerceAtLeast(0))
            }
            view.requestFocus()
            view.requestRectangleOnScreen(bounds,true)
        }
        if (view.isLaidOut) screen.post { focusAfterLayout() }
        else screen.addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View,l: Int,t: Int,r: Int,b: Int,ol: Int,ot: Int,or: Int,ob: Int) {
                v.removeOnLayoutChangeListener(this)
                v.post { focusAfterLayout() }
            }
        })
    }

    private fun navigation(parent: LinearLayout): List<View> {
        val header = tv.row().apply { setPadding(tv.dp(MARGIN), 0, tv.dp(MARGIN), 0) }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.onibi_icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        header.addView(logo, LinearLayout.LayoutParams(tv.dp(33), tv.dp(33)))
        header.addView(tv.label("ONIBI", 23, bold = true).apply { letterSpacing = 0.17f },
            tv.wrap().apply { marginStart = tv.dp(8); marginEnd = tv.dp(26) })
        val controls = tv.row()
        val buttons = DemoCatalog.sections.map { target ->
            val selected = page != Page.Live && target == section
            navButton(tabLabel(target), "nav:${target.id}", selected) { switchTo(target) }
        } + navButton("Live TV", "nav:live", page == Page.Live) {
            liveDestination()
        } + navButton("Search","nav:search",false) {
            startActivity(Intent(this,SearchActivity::class.java))
        } + navButton("More","nav:more",false) { homeOptions() } + navButton("Settings", "nav:settings", false) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        for (button in buttons) {
            controls.addView(button, tv.wrap().apply { marginEnd = tv.dp(7) })
        }
        header.addView(horizontal(controls), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        if (resources.configuration.screenWidthDp >= 900) {
            header.addView(android.widget.TextClock(this).apply {
                setTextColor(tv.muted)
                textSize = 15f
                format24Hour = "EEE  HH:mm"
                format12Hour = "EEE  h:mm a"
            },tv.wrap().apply { marginStart=tv.dp(10) })
        }
        parent.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, tv.dp(if (compactTv) 60 else 68)))
        return buttons
    }

    private fun tabLabel(target: Section) = target.label.substringBefore(" ·")

    private fun navButton(label: String, key: String, selected: Boolean, onClick: () -> Unit): View =
        bind(tv.control(label, selected).apply {
            setSingleLine()
            val pad=if (resources.configuration.screenWidthDp<1000) 10 else 16
            setPadding(tv.dp(pad),0,tv.dp(pad),0)
            if (!selected) {
                val drawable=background as? android.graphics.drawable.StateListDrawable
                background=android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused),drawable)
                    addState(intArrayOf(),android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                }
            }
        }, key, onClick)

    private fun previewTitle(item:MediaItem,slot:String):Boolean =
        item.kind in setOf(ItemKind.MOVIE,ItemKind.SHOW) && item.absolute==null &&
            slot !in setOf("Next Episodes","Next Episode","Next Up","In Progress Episodes","Anime In Progress Episodes")

    private fun home(content: LinearLayout, rows: MutableList<List<View>>, navigation: List<View>): View {
        val hero = HomeSpotlight(tv, artwork())
        homeSpotlight = hero
        val header = tv.column().apply { setPadding(tv.dp(MARGIN), tv.dp(3), tv.dp(MARGIN), 0) }
        screen.addView(header, 1, fullWidth(WRAP_CONTENT))
        header.addView(hero.shell, fullWidth(tv.dp(285)))
        fun loading() = currentConnection != null && accountShelves() == null && section.id !in loadFailures
        bind(hero.action, "spotlight") {
            if (loading()) refreshShelves()
            else if (hero.displayed?.id == "setup") library("setup")
            else hero.displayed?.let(::select)
        }
        val shortcutsRow=shortcutRow()
        val status = tv.label("",13,tv.muted)
        hero.action.setOnLongClickListener { homeOptions(status.text.toString()); true }
        content.setPadding(tv.dp(MARGIN), 0, tv.dp(MARGIN), tv.dp(20))

        val widgets = HomeLayout(this).rows(section)
        visibleWidgets = widgets
        val slots = widgets.map { tv.column().also { view -> content.addView(view, fullWidth(WRAP_CONTENT)) } }
        val boundRows = MutableList<MediaRow?>(slots.size) { null }
        val tails=mutableMapOf<Int,ShelfPages>()
        val offsets=IntArray(slots.size)
        val totals=IntArray(slots.size)
        val fullRows=MutableList<List<MediaItem>>(slots.size) { emptyList() }
        var moveTo: String?=null
        val cards = MutableList<List<View>>(slots.size) { emptyList() }
        homeCards = cards
        val media = mutableMapOf<View, MediaItem>()
        var featuredId: String?=null
        fun picks()=accountShelves()?.let {
            (listOfNotNull(it.spotlight)+it.featured).distinctBy { entry -> entry.id }
        }.orEmpty()
        fun spotlight() {
            val data = accountShelves()
            if (loading()) {
                val placeholder = MediaItem("loading", tabLabel(section), "", "Loading titles and artwork…", ItemKind.CATEGORY)
                hero.show(placeholder, "Spotlight", false)
            } else {
                val choices=picks()
                val index=choices.indexOfFirst { it.id==featuredId }.coerceAtLeast(0)
                val item=choices.getOrNull(index)
                if (item == null) {
                    val offline = section.id in loadFailures
                    hero.show(MediaItem("setup", if (offline) "Catalogue unavailable" else "Welcome to Onibi", "",
                        if (offline) "Try Refresh or press Menu to open your saved titles, files and TV channels."
                        else "Connect your catalogue and playback services. Press Menu for your library, files and TV apps.",
                        ItemKind.CATEGORY),tabLabel(section),false)
                } else {
                    featuredId=item.id
                    hero.action.text=if (choices.size>1) "‹   Details    ${index+1} / ${choices.size}   ›" else "Details"
                    val target=decorated(item)
                    hero.show(target,"Spotlight  ·  ${data?.source.orEmpty()}",false)
                    marks.draw(tv,hero.shell,target)
                }
            }
        }
        hero.action.setOnKeyListener { _,code,event ->
            val step=when (code) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                else -> return@setOnKeyListener false
            }
            val choices=picks()
            if (choices.size<2) return@setOnKeyListener false
            if (event.action==KeyEvent.ACTION_DOWN) {
                val index=choices.indexOfFirst { it.id==featuredId }.coerceAtLeast(0)
                featuredId=choices[(index+choices.size+step)%choices.size].id
                spotlight()
                checkArtwork?.let { screen.removeCallbacks(it); screen.postDelayed(it,140) }
            }
            true
        }
        val artCheck = Runnable {
            if (homeSpotlight === hero && !isDestroyed) requestVisibleArtwork(media, hero)
        }
        checkArtwork = artCheck
        val ahead = Runnable {
            if (homeSpotlight !== hero || isDestroyed || !hasWindowFocus() || BrowsePerformance.light) return@Runnable
            val selected = shelfFocus() ?: return@Runnable
            val bounds = Rect()
            val viewport = Rect()
            val upcoming = nearbyCards(cards.map { it.size }, selected.row, selected.column, direction)
                .mapNotNull { (row, column) ->
                    val card = cards[row][column]
                    val window = card.parent?.parent as? View ?: return@mapNotNull null
                    if (card.getGlobalVisibleRect(bounds) && window.getGlobalVisibleRect(viewport) &&
                        bounds.intersect(viewport)) return@mapNotNull null
                    val entry = media[card]?.let(::decorated) ?: return@mapNotNull null
                    Artwork.forItem(entry, boundRows[row]?.style == RowStyle.LANDSCAPE).choices.firstOrNull()
                }
            TmdbArtworkView.prefetch(this, upcoming)
        }
        fun deferArt() {
            screen.removeCallbacks(artCheck)
            screen.postDelayed(artCheck, 140)
            screen.removeCallbacks(ahead)
            TmdbArtworkView.cancelPrefetch()
            if (!BrowsePerformance.light) screen.postDelayed(ahead, 480)
        }
        val scroll = content.parent as ScrollView
        // Native focus scrolling uses the old header height. Align again after compacting it
        // and after earlier widgets arrive so the heading and the focused row stay together.
        fun alignRow() {
            if (homeSpotlight !== hero) return
            val row = shelfFocus()?.row ?: return
            val y = slots[row].top
            if (scroll.scrollY != y) scroll.scrollTo(0, y)
        }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignRow() }
        scroll.setOnScrollChangeListener { _, _, _, _, _ ->
            if (homeSpotlight === hero) deferArt()
        }
        (navigation + hero.action).forEach { button ->
            button.setOnFocusChangeListener { _, focused ->
                if (focused && hero === homeSpotlight) {
                    spotlight()
                    if (button.tag=="nav:${section.id}") scroll.scrollTo(0,0)
                    deferArt()
                }
            }
        }

        fun extend(index: Int,base: MediaRow,link: MediaItem,origin: View,key: String): Boolean {
            val connection=currentConnection ?: return false
            val id=section.id
            val tail=tails.getOrPut(index) {
                ShelfPages(base,connection,link,shelfLoader.collection(id,link,null))
            }
            if (!tail.more) return false
            if (tail.loading) return true
            tail.loading=true
            status.text="Loading more…"
            val requested=tail.next
            val from=origin.tag
            metadataThread.submit {
                val result=runCatching { tail.read(requested) }.getOrNull()
                runOnUiThread {
                    tail.loading=false
                    if (isDestroyed || isFinishing || tails[index]!==tail || id!=section.id ||
                        currentConnection!=connection || connection!=shelfLoader.connectionKey(id)) return@runOnUiThread
                    val destination=result?.let(tail::append)
                    if (homeSpotlight!==hero || page!=Page.Home) return@runOnUiThread
                    val same=focusedCard()?.tag==from
                    val target=destination ?: if (!tail.more) {
                        if (link.id=="directory/studios") base.items.first().id else link.id
                    } else null
                    if (same && target!=null) moveTo="$key:$target"
                    try { updateHome?.invoke() } finally { moveTo=null }
                    if (same && target==null) status.text=if (result?.sparse==true) "Right to continue" else "Right to retry"
                }
            }
            return true
        }

        var seedKey: Pair<String?,Long>?=null
        var seeds=emptyList<Watched>()
        updateHome = {
            val data = accountShelves()
            marks.update(data)
            val saved = shelfFocus()
            val focus = focusedCard()
            val waiting = loading()
            hero.action.text = if (waiting) "Loading…" else if (data?.spotlight == null) "Connections" else "Details"
            status.text = when {
                requestedSection?.first == section.id || waiting -> "Updating…"
                section.id in loadFailures && data == null -> "Offline  ·  Refresh to retry"
                section.id in loadFailures -> "Some lists unavailable  ·  Refresh to retry"
                data == null -> "Connect a catalogue"
                section.id.startsWith("anime-") -> "AniList"
                currentConnection?.startsWith("/") == true -> "TMDb  ·  Connect Trakt for your lists"
                currentConnection?.endsWith("/") == true -> "Trakt"
                else -> "TMDb  ·  Trakt"
            }
            for ((index, widget) in widgets.withIndex()) {
                val preview = when {
                    widget.title==HomeCollections.SHORTCUTS -> shortcutsRow
                    waiting -> null
                    data == null -> null
                    else -> data.homeRow(widget,section.id)?.let { row ->
                        if (widget.title.startsWith("Random Because You Watched")) {
                            val active = data.rows[if (section.id=="tv") "In Progress Episodes" else "In Progress"].orEmpty()
                            val version=currentConnection to ShelfChanges.version(section.id)
                            if (seedKey!=version) {
                                seeds=ViewingHistory(this).recent(section.id=="tv")
                                seedKey=version
                            }
                            personalised(row,seeds,active.mapNotNull { it.tmdbId }.toSet())
                        } else row
                    }
                }
                val base=preview?.withCatalogue(section.id,widget.title,data?.labels?.get(widget.title))
                val tail=tails[index]
                if (tail!=null && (base==null || !tail.matches(base,currentConnection))) tails.remove(index)
                val full=base?.let { tails[index]?.display(it) ?: it }
                val link=base?.let { ShelfPages.link(it,widget.title) }
                val key = "row:${section.id}:${widget.title}"
                val all=full?.items.orEmpty()
                fullRows[index]=all
                val anchor=if (saved?.row==index) moveTo ?: media[focus]?.let { "$key:${it.id}" } else null
                val target=if (anchor==null) -1 else all.indexOfFirst { "$key:${it.id}"==anchor }
                val start=if (restartRow==index) 0 else shelfWindowStart(all.size,offsets[index],target)
                val next=if (all.size<=SHELF_WINDOW) full else full?.copy(items=all.subList(start,minOf(all.size,start+SHELF_WINDOW)))
                if (next==boundRows[index] && totals[index]==all.size && start==offsets[index]) continue
                offsets[index]=start
                totals[index]=all.size
                val slot = slots[index]
                cards[index].forEach {
                    media.remove(it)
                    focusViews.remove(it.tag as? String)
                }
                slot.removeAllViews()
                boundRows[index] = next
                cards[index] = if (next == null) emptyList() else {
                    mediaRow(slot, next.title, next.items, next.style, key,all.size).also { newCards ->
                        newCards.forEachIndexed { column, card ->
                            val entry = next.items[column]
                            media[card] = entry
                            if (all.isNotEmpty()) card.setOnKeyListener { _,code,event ->
                                if (event.action!=KeyEvent.ACTION_DOWN || homeSpotlight!==hero) return@setOnKeyListener false
                                val lastTitle=if (link!=null && all.last()==link) all.lastIndex-1 else all.lastIndex
                                if (code==KeyEvent.KEYCODE_DPAD_RIGHT && start+column==lastTitle &&
                                    base!=null && link!=null && extend(index,base,link,card,key)) return@setOnKeyListener true
                                val destination=when {
                                    code==KeyEvent.KEYCODE_DPAD_RIGHT && column==next.items.lastIndex -> (start+column+1)%all.size
                                    code==KeyEvent.KEYCODE_DPAD_LEFT && column==0 -> (start+all.size-1)%all.size
                                    else -> return@setOnKeyListener false
                                }
                                if (destination !in all.indices) return@setOnKeyListener false
                                val live=fullRows[index].getOrNull(destination) ?: return@setOnKeyListener true
                                moveTo="$key:${live.id}"
                                try { updateHome?.invoke() } finally { moveTo=null }
                                true
                            }
                            var expand: Runnable? = null
                            var wide: View? = null
                            val originalFocus=card.onFocusChangeListener
                            card.setOnFocusChangeListener { view, focused ->
                                originalFocus?.onFocusChange(view,focused)
                                if (card is FrameLayout && next.style == RowStyle.POSTER) {
                                    expand?.let(card::removeCallbacks)
                                    expand = null
                                    if (!focused && wide != null) {
                                        card.removeView(wide)
                                        wide = null
                                        card.layoutParams = card.layoutParams.apply { width = tv.dp(118) }
                                    } else if (focused) {
                                        val action = Runnable {
                                            if (!card.isAttachedToWindow || !card.isFocused || homeSpotlight !== hero || wide != null) return@Runnable
                                            val art = Artwork.forItem(decorated(entry),true)
                                            if (art.first == null || art.first == art.poster || card.getChildAt(0) !is TmdbArtworkView) return@Runnable
                                            wide = TmdbArtworkView(this,art)
                                            card.addView(wide,1,FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
                                            card.layoutParams = card.layoutParams.apply { width = tv.dp(258) }
                                        }
                                        expand = action
                                        card.postDelayed(action,if (BrowsePerformance.light) 260L else 145L)
                                    }
                                }
                                if (focused && homeSpotlight === hero) {
                                    val target = decorated(entry)
                                    if (!previewTitle(target,widget.title)) hero.hide()
                                    else {
                                    marks.draw(tv,hero.shell,target)
                                    hero.show(target, target.reason ?: "${next.title}  ·  ${start + column + 1} / ${all.size}", true)
                                    }
                                    scroll.post { alignRow() }
                                    if (!scroll.isLayoutRequested) alignRow()
                                    deferArt()
                                }
                            }
                        }
                    }
                }
            }
            rowSizes=widgets.indices.associate { widgets[it].title to fullRows[it].size }
            media.forEach { (v,item) -> if (v is FrameLayout) marks.draw(tv,v,item) }
            rows.clear()
            rows += listOf(hero.action)
            rows.addAll(cards)
            linkFocus(navigation, rows)
            if (saved == null) {
                spotlight()
            } else {
                val target = moveTo?.let { focusViews[it] } ?: focus?.takeIf { it in media } ?: resolveFocus(saved) ?: hero.action
                if (!target.hasFocus()) target.requestFocus()
                scroll.requestLayout()
            }
            deferArt()
        }
        updateHome?.invoke()
        return hero.action
    }

    private fun jumpToShelf() {
        val available=homeCards.indices.filter { homeCards[it].isNotEmpty() && it in visibleWidgets.indices }
        val labels=available.map { index ->
            val slot=visibleWidgets[index].title
            val count=rowSizes[slot] ?: homeCards[index].size
            "${accountShelves()?.labels?.get(slot) ?: slot}   ·   $count"
        }+"Manage home rows"
        android.app.AlertDialog.Builder(this).setTitle(tabLabel(section)).setOnKeyListener(RemoteGuard())
            .setItems(labels.toTypedArray()) { _,i ->
                val row=available.getOrNull(i)
                if (row==null) startActivity(Intent(this,HomeRowsActivity::class.java))
                else {
                    restartRow=row
                    try { updateHome?.invoke() } finally { restartRow=-1 }
                    homeCards.getOrNull(row)?.firstOrNull()?.requestFocus()
                }
            }.setNegativeButton("Back",null).show()
    }

    private fun accountShelves(): ConnectedShelves? =
        shelves[section.id]?.takeIf { it.connection == currentConnection }?.contents

    private fun clearArtworkRequests(reset: Boolean = true) {
        TmdbArtworkView.cancelPrefetch()
        artGeneration++
        pendingArt.values.forEach { it.cancel(true) }
        pendingArt.clear()
        if (reset) resolvedArt.clear()
    }

    private fun decorated(item: MediaItem): MediaItem {
        val details = resolvedArt[item.id] ?: return item
        return item.copy(description=details.description,posterUrl=details.posterUrl,backdropUrl=details.backdropUrl,
            rating=details.rating,logoUrl=details.logoUrl,subtitle=details.subtitle,imdbId=item.imdbId ?: details.imdbId,
            tmdbId=item.tmdbId ?: details.tmdbId,tags=details.tags,year=item.year ?: details.year)
    }

    private fun requestVisibleArtwork(media: Map<View, MediaItem>, hero: HomeSpotlight?) {
        if (section.id.startsWith("anime-") || currentConnection?.substringAfter('/')?.isBlank() != false) return
        val visible = Rect()
        val targets = buildList {
            hero?.displayed?.let { add(it) }
            media[currentFocus]?.let { add(it) }
            media.forEach { (view, item) -> if (view.getGlobalVisibleRect(visible)) add(item) }
        }.filter { it.fromAccount && it.posterUrl == null && it.backdropUrl == null &&
            (it.tmdbId != null || it.imdbId != null) }.distinctBy { it.id }.take(if (hero==null) 35 else 12)
        val ids = targets.map { it.id }.toSet()
        pendingArt.keys.filterNot(ids::contains).forEach { pendingArt.remove(it)?.cancel(true) }
        for (item in targets) {
            val cached = resolvedArt[item.id]
            if (cached != null) {
                bindMissingArtwork(media, cached)
                continue
            }
            if (item.id in pendingArt) continue
            val session = artGeneration
            val key = currentConnection
            val sectionId = section.id
            val task = object : java.util.concurrent.FutureTask<MediaItem>({
                runCatching { shelfLoader.enrich(item) }.getOrDefault(item)
            }) {
                override fun done() {
                    runOnUiThread {
                        if (isCancelled || isDestroyed || session != artGeneration || key != currentConnection ||
                            pendingArt[item.id] !== this || section.id != sectionId) return@runOnUiThread
                        pendingArt.remove(item.id)
                        val updated = get()
                        if (updated.posterUrl!=null || updated.backdropUrl!=null) {
                            if (resolvedArt.size>=250) resolvedArt.remove(resolvedArt.keys.first())
                            resolvedArt[item.id] = updated
                        }
                        if (homeSpotlight !== hero) {
                            checkArtwork?.let { screen.post(it) }
                            return@runOnUiThread
                        }
                        bindMissingArtwork(media, updated)
                        if (hero!=null && hero.displayed?.id == updated.id) {
                            val focus = shelfFocus()
                            val label = if (focus == null) "Spotlight  ·  ${accountShelves()?.source.orEmpty()}"
                                else {
                                    val slot = visibleWidgets.getOrNull(focus.row)?.title ?: return@runOnUiThread
                                    val name = accountShelves()?.labels?.get(slot) ?: slot
                                    "$name  ·  ${focus.column + 1} / ${homeCards[focus.row].size}"
                                }
                            val target = media[currentFocus]?.takeIf { it.id==updated.id }?.let(::decorated) ?: updated
                            if (focus==null || previewTitle(target,visibleWidgets.getOrNull(focus.row)?.title.orEmpty()))
                                hero.show(target, target.reason ?: label, focus != null)
                        }
                    }
                }
            }
            pendingArt[item.id] = task
            artworkThread.execute(task)
        }
    }

    private fun bindMissingArtwork(media: Map<View, MediaItem>, item: MediaItem) {
        if (item.posterUrl == null && item.backdropUrl == null) return
        for ((card, original) in media) {
            if (original.id != item.id || card !is FrameLayout || card.getChildAt(0) is TmdbArtworkView) continue
            val art = Artwork.forItem(item, original.kind == ItemKind.EPISODE)
            card.addView(TmdbArtworkView(this, art), 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    @Suppress("DEPRECATION") // Fire OS 8 still sends running low memory notifications.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            savedHome = null
            TmdbArtworkView.trimCache()
            StationLogos.trimMemory()
        }
    }


    private class Hero(val shell: FrameLayout, val action: View)

    private fun hero(item: MediaItem, kicker: String, action: String, key: String, onClick: () -> Unit): Hero {
        val frame = tv.artwork(item.id, if (item.fromAccount) null else artwork()).apply { tv.outlineClip(this, 20) }
        val art = Artwork.spotlight(item)
        if (art.choices.isNotEmpty()) {
            frame.addView(TmdbArtworkView(this, art, ArtRole.SPOTLIGHT), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        frame.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xf5100d16.toInt(), 0xdc100d16.toInt(), 0x10100d16)
            )
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val description = tv.column().apply {
            setPadding(tv.dp(30), tv.dp(16), tv.dp(20), tv.dp(19))
        }
        val sectionName = tv.label(kicker, 14, tv.accent, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        description.addView(sectionName)
        val name = tv.label(item.title, 34, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val mark = Artwork.address(item.logoUrl)
        if (mark == null) {
            description.addView(name, tv.wrap().apply { topMargin = tv.dp(8) })
        } else {
            val heading = FrameLayout(this)
            heading.addView(name)
            val logo = TmdbArtworkView(this, Artwork(mark, null), ArtRole.LOGO) { loaded ->
                name.visibility = if (loaded) View.GONE else View.VISIBLE
                sectionName.text = if (loaded) "$kicker  ·  ${item.title}" else kicker
            }
            heading.addView(logo, FrameLayout.LayoutParams(tv.dp(330), tv.dp(68)))
            description.addView(heading, tv.wrap().apply { topMargin = tv.dp(8) })
        }
        val rating = item.rating?.takeIf { it > 0.0 }?.let { String.format(Locale.ROOT, "★ %.1f", it) }
        val subtitle = listOfNotNull(item.subtitle.takeIf(String::isNotBlank), rating).joinToString("  ·  ")
        description.addView(tv.label(subtitle, 15, tv.muted, true).apply {
            maxLines=1
            ellipsize=TextUtils.TruncateAt.END
        },
            tv.wrap().apply { topMargin = tv.dp(5) })
        description.addView(tv.label(item.description, 15).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }, tv.wrap().apply { topMargin = tv.dp(9) })
        val button = bind(tv.control(action, primary = true), key, onClick)
        description.addView(button, tv.wrap().apply { topMargin = tv.dp(15) })
        val width = minOf(550, (resources.configuration.screenWidthDp - MARGIN * 2).coerceAtLeast(1))
        frame.addView(description, FrameLayout.LayoutParams(tv.dp(width), WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        return Hero(frame, button)
    }

    private fun artwork(): Int = when (section.id) {
        "movies" -> R.drawable.hero_movies
        "anime-otaku" -> if (page is Page.Detail) R.drawable.hero_anime else R.drawable.hero_otaku
        else -> R.drawable.hero_tv
    }

    private fun sectionMedia(): List<MediaItem> {
        val account = accountShelves() ?: return emptyList()
        return (listOfNotNull(account.spotlight) +
            HomeLayout(this).rows(section).flatMap { account.homeRow(it,section.id)?.items.orEmpty() })
            .filter { it.kind != ItemKind.CATEGORY && it.kind != ItemKind.SEARCH }
            .distinctBy { it.id }
    }

    private fun detail(content: LinearLayout, rows: MutableList<List<View>>, item: MediaItem): View {
        val playable = item.playbackTitle()
        val anime = section.id.startsWith("anime-")
        val checking = item.fromAccount && playable == null && !anime && item.tmdbId != null &&
            (page as? Page.Detail)?.checked == false && shelfLoader.metadataConnection != null
        val action = when {
            checking -> "Checking title…"
            !item.fromAccount -> "Play preview"
            playable == null && anime -> if (item.animeFormat=="MOVIE") "Open film" else "Browse episodes"
            playable == null -> "Find the right title"
            item.kind == ItemKind.SHOW -> "Browse episodes"
            item.progressPercent != null -> "Resume"
            else -> "Play"
        }
        val feature = hero(item, tabLabel(section), action, "detail:preview") {
            when {
                checking -> Unit
                !item.fromAccount -> preview(item.title, item.subtitle)
                playable == null && anime -> {
                    val id = item.id.substringAfter("anilist:","").toIntOrNull()
                    if (id!=null) startActivity(AnimeMappingActivity.request(this,AnimeTitle(id,item.title,item.description,
                        item.subtitle,item.posterUrl,item.backdropUrl,item.tags,item.total,item.next,item.unaired,item.romaji,item.malId,
                        item.year,item.airingAt,item.animeFormat,item.animeStatus)).apply {
                        item.absolute?.let { putExtra("requested_episode",it) }
                    })
                    else startActivity(Intent(this,AniListActivity::class.java))
                }
                playable == null -> startActivity(TitleRecoveryActivity.request(this,item))
                item.kind == ItemKind.SHOW -> startActivity(TraktActivity.showIntent(this, playable, item.tmdbId).withDiscovery(item))
                else -> startActivity(TitleSourcesActivity.intent(this, playable).withDiscovery(item))
            }
        }
        content.addView(feature.shell, fullWidth(tv.dp(306)))
        marks.draw(tv,feature.shell,item)
        rows += listOf(feature.action)
        if (item.description.isNotBlank()) {
            val info=bind(tv.control("Full information"),"detail:info") {
                val details=listOfNotNull(item.subtitle,item.year?.toString(),item.network,item.certificate,
                    item.language,item.tags.joinToString(" · "),item.rating?.let { String.format(Locale.ROOT,"★ %.1f",it) })
                    .filter { it.isNotBlank() }.distinct().joinToString("  ·  ")
                android.app.AlertDialog.Builder(this).setTitle(item.title)
                    .setMessage(listOf(details,item.description).filter { it.isNotBlank() }.joinToString("\n\n"))
                    .setPositiveButton("Close",null).setOnKeyListener(RemoteGuard()).show()
            }
            content.addView(info,tv.wrap().apply { topMargin=tv.dp(10) })
            rows += listOf(info)
        }
        if (playable != null && item.kind != ItemKind.SHOW) {
            val manual = bind(tv.control("Choose a source"), "detail:manual") {
                startActivity(TitleSourcesActivity.intent(this, playable, manual = true).withDiscovery(item))
            }
            content.addView(manual, tv.wrap().apply { topMargin = tv.dp(12) })
            rows += listOf(manual)
        } else {
            val note = if (checking) "Looking up the title ID for playback."
                else if (item.fromAccount && playable == null && !anime) "Missing playback ID. Find the edition, retry the lookup or open your library."
                else if (item.fromAccount && playable == null) "Use your AniList number to find the episode."
                else if (item.fromAccount) "Select a season and episode." else "Sample playback"
            content.addView(tv.label(note, 14, tv.muted), tv.wrap().apply { topMargin = tv.dp(12) })
        }

        if (item.fromAccount && playable != null) {
            val pins = WatchLater(this)
            val show = item.kind == ItemKind.SHOW
            fun pinLabel() = if (pins.contains(playable,show)) "Remove from Watch later" else "Save to Watch later"
            val save = tv.control(pinLabel())
            bind(save,"detail:save") {
                val message = pins.toggle(playable,show)
                save.text = pinLabel()
                android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_SHORT).show()
            }
            content.addView(save,tv.wrap().apply { topMargin=tv.dp(8) })
            rows += listOf(save)
        }
        if (item.fromAccount && playable!=null && !anime && TraktClient(this).connected &&
            TraktClient(this).allowed(playable,item.kind==ItemKind.SHOW)) {
            val bar = tv.row()
            val actions = mutableListOf<View>()
            fun trakt(label: String,change: String) {
                val button = bind(tv.control(label),"detail:$change") {
                    startActivity(Intent(this,SyncActivity::class.java)
                        .putExtra("media",playable.encodeTitle().toString())
                        .putExtra("show",item.kind==ItemKind.SHOW).putExtra("change",change))
                }
                bar.addView(button,tv.wrap().apply { marginEnd=tv.dp(10) })
                actions += button
            }
            if (item.kind!=ItemKind.SHOW) trakt("Mark watched","watched")
            if (item.kind!=ItemKind.EPISODE) trakt("Watchlist","list")
            if (actions.isNotEmpty()) {
                content.addView(bar,tv.wrap().apply { topMargin=tv.dp(8) })
                rows += actions
            }
        }
        val related = sectionMedia()
            .filter { related -> related.id != item.id && related.tags.any(item.tags::contains) }
        if (related.isNotEmpty()) {
            val more=MediaItem("related/${item.id}","View all","Related titles","Browse titles with similar genres",
                ItemKind.CATEGORY,item.tags,tmdbId=item.tmdbId)
            rows += mediaRow(content, "Related titles", related+more, RowStyle.LANDSCAPE, "related")
        }
        return feature.action
    }

    private fun category(content: LinearLayout,rows: MutableList<List<View>>,current: Page.Category): View {
        val item=current.item
        heading(content,if (item.title=="View all") item.subtitle else item.title,item.description)
        return wall(content,rows,current,current.wall) {
            val local=if (item.id.startsWith("shelf/") || item.id.startsWith("trakt/")) {
                val name=item.tags.firstOrNull() ?: item.id.substringAfter('/')
                val data=accountShelves()
                data?.homeRow(MediaRow(name,RowStyle.POSTER,emptyList()),section.id)?.items.orEmpty()
            } else if (item.id.startsWith("related/")) {
                val id=item.id.substringAfter('/')
                sectionMedia().filter { it.id!=id && it.tags.any(item.tags::contains) }
            } else HomeCollections.matching(item,sectionMedia())
            shelfLoader.collection(section.id,item,null,local)
        }
    }

    @Suppress("DEPRECATION")
    private fun wall(content: LinearLayout,rows: MutableList<List<View>>,owner: Page,model: Wall,
                     create: ()->CataloguePager): View {
        val result=model.result
        val host=screen
        val token=currentConnection
        fun load(index: Int) {
            if (model.loading || page!==owner) return
            model.loading=true
            model.failed=false
            model.requested=index
            val pager=model.pager ?: create().also { model.pager=it }
            pageRequest?.cancel(true)
            val status=tv.label("Loading page ${index+1}…",15,tv.accent)
            content.addView(status,tv.wrap())
            pageRequest=metadataThread.submit {
                val answer=try { pager.page(index) } catch (_: InterruptedException) { return@submit }
                    catch (_: Exception) { null }
                if (!Thread.currentThread().isInterrupted) runOnUiThread {
                    if (isDestroyed || isFinishing || page!==owner || screen!==host || !model.loading) return@runOnUiThread
                    model.loading=false
                    model.failed=answer==null || token!=shelfLoader.connectionKey(section.id)
                    if (!model.failed) model.result=answer
                    render(if (model.failed) "wall:retry" else null)
                }
            }
        }
        fun button(label: String,key: String,page: Int)=bind(tv.control(label),"wall:$key") { load(page) }
        if (result==null && !model.failed) {
            val back=bind(tv.control("Back"),"wall:back") { onBackPressed() }
            content.addView(back,tv.wrap().apply { topMargin=tv.dp(9) })
            rows+=listOf(back)
            load(0)
            return back
        }
        if (result!=null) {
            val sub="Page ${result.index+1}    ·    ${result.source}    ·    ${result.items.size} titles"
            content.addView(tv.label(sub,15,tv.muted),tv.wrap().apply { topMargin=tv.dp(8) })
        }
        val media=linkedMapOf<View,MediaItem>()
        val grid=posterWall(content,tv,marks,result?.items.orEmpty().map(::decorated)) { card,item ->
            media[card]=item
            bind(card,"wall:${result?.index}:${item.id}") {
                // Window focus can move to the IME or a dialog before Back is dispatched.
                if (!model.loading) open(Page.Detail(decorated(item)),card)
            }
        }
        rows.addAll(grid)
        if (media.isNotEmpty()) {
            val check=Runnable { if (screen===host && page===owner && !isDestroyed) requestVisibleArtwork(media,null) }
            checkArtwork=check
            (content.parent as ScrollView).setOnScrollChangeListener { _,_,_,_,_ ->
                host.removeCallbacks(check)
                host.postDelayed(check,140)
            }
            host.post(check)
        }
        val actions=mutableListOf<View>()
        if (result!=null && result.index>0) actions+=button("Previous page","prev",result.index-1)
        if (model.failed || result?.retry==true) {
            val sparse=!model.failed && result?.sparse==true
            if (!sparse) content.addView(tv.label("Couldn’t finish loading this page.",15,tv.accent))
            actions+=button(if (sparse) "Continue loading" else "Retry","retry",model.requested)
        } else if (result?.more==true) actions+=button("Next page","next",result.index+1)
        if (actions.isNotEmpty()) {
            val bar=tv.row()
            for (v in actions) bar.addView(v,tv.wrap().apply { marginEnd=tv.dp(12) })
            content.addView(bar,fullWidth(WRAP_CONTENT).apply { topMargin=tv.dp(14) })
            rows+=actions
            if (grid.isEmpty()) return actions.first()
        }
        return grid.firstOrNull()?.firstOrNull() ?: emptyPage(content,rows,"No matching titles")
    }

    private fun search(content: LinearLayout,navigation: List<View>,current: Page.Search): View {
        heading(content,"Search ${tabLabel(section)}",if (section.id.startsWith("anime-")) "AniList" else
            if (shelfLoader.metadataConnection!=null) "TMDb catalogue" else "Your saved titles")
        val field=EditText(this).apply {
            setSingleLine()
            setTextColor(tv.text)
            setHintTextColor(tv.muted)
            background=tv.shape(tv.panel,12,tv.accent)
            setPadding(tv.dp(15),0,tv.dp(15),0)
            setTextSize(18f)
            hint="Title"
            imeOptions=EditorInfo.IME_ACTION_SEARCH
            setText(current.query)
            setSelection(length())
        }
        bind(field,"search:field")
        fun submit() {
            val term=field.text.toString().trim().take(120)
            if (term.isEmpty()) { field.requestFocus(); return }
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(field.windowToken,0)
            pageRequest?.cancel(true)
            current.query=term
            current.wall=Wall()
            render()
        }
        field.setOnEditorActionListener { _,action,_ ->
            if (action==EditorInfo.IME_ACTION_SEARCH || action==EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        val bar=tv.row()
        bar.addView(field,LinearLayout.LayoutParams(tv.dp(420),tv.dp(48)))
        val button=bind(tv.control("Search"),"search:submit",::submit)
        bar.addView(button,tv.wrap().apply { marginStart=tv.dp(14) })
        content.addView(bar,fullWidth(WRAP_CONTENT).apply { topMargin=tv.dp(12) })
        val rows=mutableListOf<List<View>>(listOf(field,button))
        val focus=current.wall?.let {
            wall(content,rows,current,it) {
                shelfLoader.collection(section.id,null,current.query,sectionMedia().filter { m ->
                    searchText(m.title).contains(searchText(current.query))
                })
            }
        }
        linkFocus(navigation,rows)
        return focus ?: field
    }

    private fun live(content: LinearLayout, rows: MutableList<List<View>>): View {
        heading(content, "Live TV", "Sample guide")
        val connect = bind(tv.control("Connect Xtream Codes"), "guide:connect") {
            startActivity(Intent(this, XtreamActivity::class.java))
        }
        content.addView(connect, tv.wrap().apply { topMargin = tv.dp(13) })
        val groups = listOf(Guide.ALL, Guide.FAVOURITES) + DemoCatalog.channels.map { it.group }.distinct()
        val groupRow = tv.row()
        val groupButtons = groups.map { group ->
            bind(tv.control(group, selected = liveGroup == group), "guide:group:$group") {
                liveGroup = group
                render("guide:group:$group")
            }.also { button ->
                groupRow.addView(button, tv.wrap().apply { marginEnd = tv.dp(9) })
            }
        }
        rows += listOf(connect)
        rows += groupButtons
        content.addView(horizontal(groupRow), fullWidth(WRAP_CONTENT).apply { topMargin = tv.dp(15) })
        val channels = DemoCatalog.channels.filter { channel ->
            channel.group == liveGroup || liveGroup == Guide.ALL ||
                (liveGroup == Guide.FAVOURITES && channel.id in favourites)
        }
        if (channels.isEmpty()) {
            content.addView(tv.label("Star a channel to see it here.", 16, tv.muted),
                tv.wrap().apply { topMargin = tv.dp(20) })
            return groupButtons[groups.indexOf(liveGroup).coerceAtLeast(0)]
        }
        for (channel in channels) {
            rows += channelRow(content, channel)
        }
        return rows[2].first()
    }

    private fun channelRow(content: LinearLayout, channel: Channel): List<View> {
        val row = tv.row()
        val summary = FrameLayout(this).apply {
            background = tv.shape(tv.panel, 12)
            tv.focusOutline(this, 12)
        }
        val information = tv.row().apply { setPadding(tv.dp(15), tv.dp(11), tv.dp(15), tv.dp(11)) }
        fun guideColumn(label: String, value: String, weight: Float) {
            val textColumn = tv.column()
            textColumn.addView(tv.label(label, 12, tv.accent, true))
            textColumn.addView(tv.label(value, 19, bold = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, tv.wrap().apply { topMargin = tv.dp(4) })
            information.addView(textColumn, LinearLayout.LayoutParams(0, WRAP_CONTENT, weight).apply {
                marginEnd = tv.dp(10)
            })
        }
        guideColumn(channel.number.toString(), channel.name, 1.1f)
        val now = channel.programmes.firstOrNull()?.title ?: "Schedule unavailable"
        val next = channel.programmes.getOrNull(1)?.title ?: "Schedule unavailable"
        guideColumn("Now", now, 1f)
        guideColumn("Next", next, 1f)
        summary.addView(information, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        summary.contentDescription = "${channel.number}, ${channel.name}. Now $now. Next $next."
        bind(summary, "guide:channel:${channel.id}") { preview(channel.name, now) }
        row.addView(summary, LinearLayout.LayoutParams(0, tv.dp(65), 1f))
        val favouriteKey = "guide:favourite:${channel.id}"
        val starred = channel.id in favourites
        val star = bind(tv.control(if (starred) "★" else "☆", selected = starred), favouriteKey) {
            val removed = favourites.remove(channel.id)
            if (!removed) favourites.add(channel.id)
            preferences.edit().putStringSet("favourite_channels", favourites.toSet()).apply()
            render(if (removed && liveGroup == Guide.FAVOURITES) "guide:group:$liveGroup" else favouriteKey)
        }.apply {
            contentDescription = if (starred) "Remove ${channel.name} from favourites"
                else "Add ${channel.name} to favourites"
        }
        row.addView(star, LinearLayout.LayoutParams(tv.dp(49), tv.dp(48)).apply { marginStart = tv.dp(10) })
        content.addView(row, fullWidth(WRAP_CONTENT).apply { topMargin = tv.dp(9) })
        return listOf(summary, star)
    }

    private object Guide {
        const val ALL = "All channels"
        const val FAVOURITES = "Favourites"
    }

    private fun heading(content: LinearLayout, title: String, subtitle: String) {
        content.addView(tv.label(title, 36, bold = true))
        content.addView(tv.label(subtitle, 16, tv.muted), tv.wrap().apply { topMargin = tv.dp(5) })
    }

    private fun emptyPage(content: LinearLayout, rows: MutableList<List<View>>, message: String): View {
        content.addView(tv.label(message, 17, tv.muted), tv.wrap().apply { topMargin = tv.dp(16) })
        val back = bind(tv.control("Back"), "empty:back") {
            @Suppress("DEPRECATION")
            onBackPressed()
        }
        content.addView(back, tv.wrap().apply { topMargin = tv.dp(12) })
        rows += listOf(back)
        return back
    }

    private fun mediaRow(
        content: LinearLayout, title: String, items: List<MediaItem>, style: RowStyle, rowKey: String, total: Int=items.size
    ): List<View> {
        val heading=tv.row()
        heading.addView(tv.label(title,21,bold=true).apply {
            maxLines=1
            ellipsize=TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        if (total>1) heading.addView(tv.label("$total",14,tv.muted,true),tv.wrap())
        content.addView(heading, fullWidth(WRAP_CONTENT).apply {
            topMargin = tv.dp(if (compactTv) 14 else 23)
            bottomMargin = tv.dp(if (compactTv) 6 else 10)
        })
        if (items.isEmpty()) {
            content.addView(tv.label("Nothing in this list yet.", 15, tv.muted), fullWidth(WRAP_CONTENT))
            return emptyList()
        }
        val track = tv.row()
        val (width, height) = when (style) {
            RowStyle.POSTER -> 118 to 169
            RowStyle.LANDSCAPE -> 235 to 113
            RowStyle.TILE -> 172 to 99
        }
        val cards = items.map { item ->
            mediaCard(item, style, "$rowKey:${item.id}").also { card ->
                track.addView(card, LinearLayout.LayoutParams(tv.dp(width), tv.dp(if (item.brandCard()) height+29 else height)).apply {
                    marginEnd = tv.dp(11)
                })
            }
        }
        content.addView(PosterShelf(track), fullWidth(WRAP_CONTENT))
        return cards
    }

    private fun MediaItem.brandCard()=kind==ItemKind.CATEGORY && (id.startsWith("network/") || id.startsWith("provider/"))

    private fun brandCard(item:MediaItem,key:String):View {
        val wrapper=FrameLayout(this)
        val card=tv.artwork(item.id)
        card.outlineProvider=object:android.view.ViewOutlineProvider() {
            override fun getOutline(v:View,o:android.graphics.Outline) {
                o.setRoundRect(0,0,v.width,v.height,tv.dp(12).toFloat())
            }
        }
        card.clipToOutline=true
        tv.focusOutline(wrapper,12)
        val fallback=CollectionArt(this,item,centered=true)
        card.addView(fallback,FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
        val art=CatalogueBrands.logo(item)
        if (art.choices.isNotEmpty()) card.addView(TmdbArtworkView(this,art,ArtRole.LOGO,onLoaded={
            fallback.visibility=if (it) View.GONE else View.VISIBLE
        }).apply { scaleType=ImageView.ScaleType.FIT_XY },FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
        wrapper.addView(card,FrameLayout.LayoutParams(MATCH_PARENT,tv.dp(99)))
        val name=tv.label(item.title,14,tv.text,true).apply {
            gravity=Gravity.CENTER; isSingleLine=true; ellipsize=TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit=-1
        }
        wrapper.addView(name,FrameLayout.LayoutParams(MATCH_PARENT,tv.dp(29),Gravity.BOTTOM))
        wrapper.contentDescription=item.title
        wrapper.setOnFocusChangeListener { _,has -> card.isSelected=has; name.isSelected=has }
        return bind(wrapper,key) { select(item) }
    }

    private fun mediaCard(item: MediaItem, style: RowStyle, key: String): View {
        if (style==RowStyle.TILE && item.brandCard()) return brandCard(item,key)
        val art = if (item.id == section.spotlight.id) artwork() else null
        val images = Artwork.forItem(item, style == RowStyle.LANDSCAPE)
        return tv.artwork(item.id, art).apply {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, tv.dp(12).toFloat())
                }
            }
            clipToOutline = true
            tv.focusOutline(this, 12)
            if (style==RowStyle.TILE && (item.kind==ItemKind.CATEGORY || item.kind==ItemKind.SEARCH)) {
                val logo=CatalogueBrands.logo(item)
                if (logo.choices.isEmpty()) addView(CollectionArt(this@MainActivity,item),FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
                else addView(TmdbArtworkView(this@MainActivity,logo,ArtRole.LOGO).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                },
                    FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT,Gravity.TOP).apply {
                        topMargin=tv.dp(6); bottomMargin=tv.dp(36)
                    })
            } else if (images.choices.isNotEmpty()) {
                addView(TmdbArtworkView(this@MainActivity, images), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            if (art != null || images.choices.isNotEmpty() || item.fromAccount) addView(View(this@MainActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0x09100d16, 0x3a100d16, 0xfb100d16.toInt())
                )
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            if (style!=RowStyle.TILE && item.rating?.let { it>=7.0 }==true) {
                val badge=String.format(Locale.ROOT,"★ %.1f",item.rating)
                addView(tv.label(badge,11,tv.text,true).apply {
                    background=tv.shape(0xdf161321.toInt(),6)
                    setPadding(tv.dp(6),tv.dp(3),tv.dp(6),tv.dp(3))
                }, FrameLayout.LayoutParams(WRAP_CONTENT,WRAP_CONTENT,Gravity.TOP or Gravity.START).apply {
                    topMargin=tv.dp(8); marginStart=tv.dp(8)
                })
            }
            val labels = tv.column().apply { setPadding(tv.dp(12), tv.dp(9), tv.dp(12), tv.dp(11)) }
            labels.addView(tv.label(item.title, if (style == RowStyle.TILE) 15 else 17, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            if (style != RowStyle.TILE && item.subtitle.isNotBlank()) {
                labels.addView(tv.label(item.subtitle, 12, tv.muted).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, tv.wrap().apply { topMargin = tv.dp(4) })
            }
            addView(labels, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            marks.draw(tv,this,item)
            contentDescription = listOf(item.title,item.subtitle,marks.state(item)?.state.orEmpty()).filter { it.isNotBlank() }.joinToString(", ")
            bind(this, key) { select(decorated(item)) }
        }
    }

    private fun select(item: MediaItem) {
        if (item.id.startsWith("decade/")) {
            val choices=HomeCollections.years(item)
            android.app.AlertDialog.Builder(this).setTitle(item.title).setOnKeyListener(RemoteGuard())
                .setItems(choices.map { it.title }.toTypedArray()) { _,i ->
                    open(Page.Category(if (i==0) item else choices[i]))
                }.show()
            return
        }
        if (item.kind==ItemKind.CATEGORY && item.id.startsWith("shortcut/")) {
            when (val name=item.id.substringAfter('/')) {
                "files" -> startActivity(Intent(this,LocalFilesActivity::class.java))
                "torbox" -> startActivity(Intent(this,TorBoxActivity::class.java))
                else -> library(name)
            }
            return
        }
        open(when (item.kind) {
        ItemKind.SEARCH -> Page.Search()
        ItemKind.CATEGORY -> Page.Category(item)
        else -> Page.Detail(item)
        })
    }

    private fun preview(title: String, subtitle: String) {
        startActivity(Intent(this, PreviewActivity::class.java).apply {
            putExtra(PreviewActivity.EXTRA_TITLE, title)
            putExtra(PreviewActivity.EXTRA_SUBTITLE, subtitle)
        })
    }

    private fun <T : View> bind(view: T, key: String, onClick: (() -> Unit)? = null): T = view.apply {
        id = View.generateViewId()
        tag = key
        isFocusable = true
        isFocusableInTouchMode = true
        if (onClick != null) setOnClickListener { onClick() }
        if (view is ViewGroup) view.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        focusViews[key] = this
    }

    private fun linkFocus(navigation: List<View>, contentRows: List<List<View>>) {
        val rows = contentRows.filter { it.isNotEmpty() }
        TvFocus().apply {
            addRow(navigation)
            rows.forEach(::addRow)
            apply()
            if (page !is Page.Category && page !is Page.Search) for (row in rows) {
                if (row.size>1 && row.first().parent?.parent is PosterShelf)
                    row.last().nextFocusRightId=row.first().id
            }
        }
        val activeNav = focusViews[if (page == Page.Live) "nav:live" else "nav:${section.id}"]
        if (activeNav != null && rows.isNotEmpty()) {
            rows.first().forEach { it.nextFocusUpId = activeNav.id }
        }
        if (page == Page.Live && rows.size >= 3) {
            val groups = rows[1]
            val firstChannel = rows[2]
            val activeGroup = focusViews.getValue("guide:group:$liveGroup")
            groups.forEach { it.nextFocusDownId = firstChannel.first().id }
            firstChannel.forEach { it.nextFocusUpId = activeGroup.id }
        }
    }

    private fun horizontal(content: LinearLayout) = HorizontalScrollView(this).apply {
        isFocusable = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
    }

    private fun fullWidth(height: Int) = LinearLayout.LayoutParams(MATCH_PARENT, height)

    private companion object {
        const val MARGIN = 34
    }
}
