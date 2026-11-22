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

class MainActivity : Activity() {
    private sealed interface Page {
        data object Home : Page
        data object Live : Page
        data class Detail(val item: MediaItem) : Page
        data class Category(val item: MediaItem) : Page
        data class Search(var query: String = "", var catalogueResults: List<MediaItem>? = null) : Page
    }

    private data class BackEntry(val page: Page, val focusKey: String?)

    private val backStack = ArrayDeque<BackEntry>()
    private val focusViews = mutableMapOf<String, View>()
    private lateinit var tv: TvStyle
    private lateinit var screen: LinearLayout
    private var page: Page = Page.Home
    private var section = DemoCatalog.sections.first()
    private var liveGroup = Guide.ALL
    private data class ShelfSnapshot(val connection: String, val fetchedAt: Long, val contents: ConnectedShelves)
    private val shelfLoader by lazy { ConnectedShelfLoader(applicationContext) }
    private val shelfThread = Executors.newSingleThreadExecutor()
    private val metadataThread = Executors.newSingleThreadExecutor()
    private val shelves = mutableMapOf<String, ShelfSnapshot>()
    private var shelfRequest: Future<*>? = null
    private var pageRequest: Future<*>? = null
    private var requestedSection: Pair<String, String>? = null
    private var shelfGeneration = 0

    private val preferences by lazy { getSharedPreferences("onibi_preview", MODE_PRIVATE) }
    private val favourites by lazy {
        preferences.getStringSet("favourite_channels", emptySet()).orEmpty().toMutableSet()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tv = TvStyle(this)
        savedInstanceState?.let { saved ->
            section = DemoCatalog.sections.firstOrNull { it.id == saved.getString("section") } ?: section
            liveGroup = saved.getString("liveGroup", Guide.ALL)
            if (saved.getBoolean("live")) {
                backStack.addLast(BackEntry(Page.Home, null))
                page = Page.Live
            }
        }
        render(savedInstanceState?.getString("focus"))
    }

    override fun onResume() {
        super.onResume()
        refreshShelves()
    }

    override fun onDestroy() {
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
            finish()
        } else {
            page = previous.page
            render(previous.focusKey)
            refreshShelves()
        }
    }

    private fun open(destination: Page) {
        pageRequest?.cancel(true)
        backStack.addLast(BackEntry(page, currentFocus?.tag as? String))
        page = destination
        render()
        if (destination is Page.Detail) loadDetailArtwork(destination)
    }

    private fun loadDetailArtwork(destination: Page.Detail) {
        val item = destination.item
        if (section.id == "anime-otaku" || !item.fromAccount ||
            (item.tmdbId == null && item.imdbId == null) ||
            (item.imdbId != null && (item.posterUrl != null || item.backdropUrl != null))
        ) return
        val connection = shelfLoader.metadataConnection ?: return
        pageRequest = metadataThread.submit {
            val enriched = runCatching { shelfLoader.enrich(item) }.getOrNull()
                ?.takeUnless { it == item } ?: return@submit
            runOnUiThread {
                if (isDestroyed || isFinishing || page !== destination ||
                    shelfLoader.metadataConnection != connection
                ) return@runOnUiThread
                page = Page.Detail(enriched)
                render(currentFocus?.tag as? String)
            }
        }
    }

    private fun switchTo(next: Section) {
        if (page == Page.Home && section == next) {
            focusViews["spotlight"]?.requestFocus()
            return
        }
        section = next
        pageRequest?.cancel(true)
        backStack.clear()
        page = Page.Home
        render()
        refreshShelves()
    }

    private fun refreshShelves() {
        if (page != Page.Home) return
        val id = section.id
        val connection = shelfLoader.connectionKey(id)
        val snapshot = shelves[id]
        if (snapshot != null && snapshot.connection != connection) {
            shelves.remove(id)
            render(currentFocus?.tag as? String)
        }
        if (connection == null) return
        if (snapshot?.connection == connection && SystemClock.elapsedRealtime() - snapshot.fetchedAt < 120_000) return
        if (requestedSection == (id to connection) && shelfRequest?.isDone == false) return
        shelfRequest?.cancel(true)
        requestedSection = id to connection
        val generation = ++shelfGeneration
        shelfRequest = shelfThread.submit {
            val data = runCatching { shelfLoader.fetch(id) }.getOrNull() ?: return@submit
            if (shelfLoader.connectionKey(id) != connection) return@submit
            runOnUiThread {
                if (isDestroyed || isFinishing || shelfGeneration != generation) return@runOnUiThread
                shelves[id] = ShelfSnapshot(connection, SystemClock.elapsedRealtime(), data)
                if (page == Page.Home && section.id == id) render(currentFocus?.tag as? String)
            }
        }
    }

    private fun render(restoreFocus: String? = null) {
        focusViews.clear()
        val screen = tv.column().apply {
            setBackgroundColor(tv.background)
            clipChildren = false
        }
        this.screen = screen
        val navigation = navigation(screen)
        val content = tv.column().apply {
            setPadding(tv.dp(MARGIN), tv.dp(12), tv.dp(MARGIN), tv.dp(28))
            clipChildren = false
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
            Page.Home -> home(content, rows)
            Page.Live -> live(content, rows)
            is Page.Detail -> detail(content, rows, current.item)
            is Page.Category -> category(content, rows, current.item)
            is Page.Search -> search(content, navigation, current)
        }
        if (current !is Page.Search) linkFocus(navigation, rows)
        setContentView(screen)

        val view = focusViews[restoreFocus] ?: default
        screen.post {
            if (this.screen !== screen) return@post
            view.requestFocus()
            view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
        }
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
            if (OnibiSecrets(this).read(XtreamActivity.KEY) != null) {
                startActivity(Intent(this, XtreamActivity::class.java))
            } else if (page == Page.Live) {
                focusViews["guide:group:$liveGroup"]?.requestFocus()
            } else {
                open(Page.Live)
            }
        } + navButton("Settings", "nav:settings", false) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        for (button in buttons) {
            controls.addView(button, tv.wrap().apply { marginEnd = tv.dp(7) })
        }
        header.addView(horizontal(controls), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        parent.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, tv.dp(68)))
        return buttons
    }

    private fun tabLabel(target: Section) = target.label.substringBefore(" ·")

    private fun navButton(label: String, key: String, selected: Boolean, onClick: () -> Unit): View =
        bind(tv.control(label, selected), key, onClick)

    private fun home(content: LinearLayout, rows: MutableList<List<View>>): View {
        val account = accountShelves()
        val featured = account?.spotlight ?: section.spotlight
        val source = if (account?.spotlight == null) "Sample  ·  ${section.spotlightSource}" else section.spotlightSource
        val spotlight = hero(
            featured,
            "Spotlight  ·  $source",
            "Details",
            "spotlight"
        ) { select(featured) }
        content.addView(spotlight.shell, fullWidth(tv.dp(285)))
        rows += listOf(spotlight.action)
        val accountScreen = when (section.id) {
            "tv", "movies" -> TraktActivity::class.java
            "anime-otaku" -> AniListActivity::class.java
            else -> null
        }
        if (accountScreen != null) {
            val label = if (section.id == "anime-otaku") "Browse AniList" else "Browse Trakt"
            val button = bind(tv.control(label), "account:${section.id}") {
                startActivity(Intent(this, accountScreen))
            }
            content.addView(button, tv.wrap().apply { topMargin = tv.dp(12) })
            rows += listOf(button)
        }
        for ((index, row) in section.rows.withIndex()) {
            val realItems = account?.rows?.get(row.title)
            val rowTitle = if (realItems == null && account != null) "${row.title}  ·  Sample" else row.title
            rows += mediaRow(content, rowTitle, realItems ?: row.items, row.style, "row:$index")
        }
        return spotlight.action
    }

    private fun accountShelves(): ConnectedShelves? {
        val current = shelves[section.id] ?: return null
        return current.contents.takeIf { current.connection == shelfLoader.connectionKey(section.id) }
    }

    private class Hero(val shell: FrameLayout, val action: View)

    private fun hero(item: MediaItem, kicker: String, action: String, key: String, onClick: () -> Unit): Hero {
        val frame = tv.artwork(item.id, artwork()).apply { tv.outlineClip(this, 20) }
        val art = item.backdropUrl ?: item.posterUrl
        if (art != null) {
            frame.addView(TmdbArtworkView(this, art), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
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
        description.addView(tv.label(kicker, 14, tv.accent, true))
        description.addView(tv.label(item.title, 41, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, tv.wrap().apply { topMargin = tv.dp(8) })
        val rating = item.rating?.takeIf { it > 0.0 }?.let { String.format(Locale.ROOT, "★ %.1f", it) }
        val subtitle = listOfNotNull(item.subtitle.takeIf(String::isNotBlank), rating).joinToString("  ·  ")
        description.addView(tv.label(subtitle, 15, tv.muted, true),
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
        val account = accountShelves()
        return (listOf(account?.spotlight ?: section.spotlight) +
            section.rows.flatMap { account?.rows?.get(it.title) ?: it.items })
            .filter { it.kind != ItemKind.CATEGORY && it.kind != ItemKind.SEARCH }
            .distinctBy { it.id }
    }

    private fun detail(content: LinearLayout, rows: MutableList<List<View>>, item: MediaItem): View {
        val playable = item.imdbId?.let {
            PlaybackTitle(item.title, item.subtitle, it, item.season, item.episode, item.progressPercent)
        }
        val anime = section.id == "anime-otaku"
        val action = when {
            !item.fromAccount -> "Play preview"
            playable == null && anime -> "Browse AniList"
            playable == null -> "Back"
            item.kind == ItemKind.SHOW -> "Browse episodes"
            item.progressPercent != null -> "Resume"
            else -> "Play"
        }
        val feature = hero(item, tabLabel(section), action, "detail:preview") {
            when {
                !item.fromAccount -> preview(item.title, item.subtitle)
                playable == null && anime -> startActivity(Intent(this, AniListActivity::class.java))
                playable == null -> {
                    @Suppress("DEPRECATION")
                    onBackPressed()
                }
                item.kind == ItemKind.SHOW -> startActivity(TraktActivity.showIntent(this, playable))
                else -> startActivity(TitleSourcesActivity.intent(this, playable))
            }
        }
        content.addView(feature.shell, fullWidth(tv.dp(306)))
        rows += listOf(feature.action)
        if (playable != null && item.kind != ItemKind.SHOW) {
            val manual = bind(tv.control("Choose a source"), "detail:manual") {
                startActivity(TitleSourcesActivity.intent(this, playable, manual = true))
            }
            content.addView(manual, tv.wrap().apply { topMargin = tv.dp(12) })
            rows += listOf(manual)
        } else {
            val note = if (item.fromAccount && playable == null) "Playback requires a verified source match."
                else if (item.fromAccount) "Select a season and episode." else "Sample playback"
            content.addView(tv.label(note, 14, tv.muted), tv.wrap().apply { topMargin = tv.dp(12) })
        }

        val related = sectionMedia()
            .filter { related -> related.id != item.id && related.tags.any(item.tags::contains) }
        if (related.isNotEmpty()) {
            rows += mediaRow(content, "Related titles", related, RowStyle.LANDSCAPE, "related")
        }
        return feature.action
    }

    private fun category(content: LinearLayout, rows: MutableList<List<View>>, item: MediaItem): View {
        heading(content, item.title, item.description)
        val matching = sectionMedia().filter { media -> media.tags.any(item.tags::contains) }
        if (matching.isEmpty()) return emptyPage(content, rows, "No sample titles in this category.")
        rows += mediaRow(content, "Titles", matching, RowStyle.POSTER, "category")
        return rows.first().first()
    }

    private fun search(content: LinearLayout, navigation: List<View>, page: Page.Search): View {
        val metadata = shelfLoader.metadataConnection.takeIf { section.id in listOf("tv", "movies") }
        val isTv = section.id == "tv"
        val description = if (metadata != null) "Search the TMDb catalogue" else "Search titles in this section"
        heading(content, "Search ${tabLabel(section)}", description)
        val field = EditText(this).apply {
            setSingleLine()
            setTextColor(tv.text)
            setHintTextColor(tv.muted)
            background = tv.shape(tv.panel, 12, tv.accent)
            setPadding(tv.dp(15), 0, tv.dp(15), 0)
            setTextSize(18f)
            hint = if (metadata != null) "Title" else "Title, genre or episode"
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setText(page.query)
            setSelection(length())
        }
        bind(field, "search:field")
        content.addView(field, LinearLayout.LayoutParams(tv.dp(430), tv.dp(48)).apply { topMargin = tv.dp(16) })
        val searchButton = if (metadata == null) null else bind(tv.control("Search TMDb"), "search:submit")
        if (searchButton != null) content.addView(searchButton, tv.wrap().apply { topMargin = tv.dp(9) })
        val status = tv.label("", 15, tv.muted).apply { visibility = View.GONE }
        content.addView(status, fullWidth(WRAP_CONTENT).apply { topMargin = tv.dp(9) })
        val results = tv.column()
        content.addView(results, fullWidth(WRAP_CONTENT))
        val prefix = "search:result"
        fun updateResults() {
            focusViews.keys.removeAll { it.startsWith(prefix) }
            results.removeAllViews()
            val query = page.query.trim()
            val matches = if (metadata != null) page.catalogueResults else sectionMedia().filter { media ->
                media.title.contains(query, ignoreCase = true) ||
                    media.subtitle.contains(query, ignoreCase = true) ||
                    media.tags.any { it.contains(query, ignoreCase = true) }
            }
            val items = if (matches == null) {
                emptyList()
            } else if (matches.isEmpty()) {
                results.addView(tv.label("No titles match your search.", 16, tv.muted),
                    tv.wrap().apply { topMargin = tv.dp(18) })
                emptyList()
            } else {
                mediaRow(results, "Results", matches, RowStyle.POSTER, prefix)
            }
            linkFocus(navigation, listOf(listOf(field), listOfNotNull(searchButton), items))
        }
        var searchGeneration = 0
        fun showStatus(value: String) {
            status.text = value
            status.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
        }
        fun find() {
            val query = page.query.trim()
            if (query.isBlank()) {
                showStatus("Enter a title to search.")
                return
            }
            val generation = ++searchGeneration
            pageRequest?.cancel(true)
            page.catalogueResults = null
            updateResults()
            showStatus("Searching TMDb…")
            pageRequest = metadataThread.submit {
                val result = runCatching { shelfLoader.searchMetadata(query, isTv) }
                runOnUiThread {
                    if (isDestroyed || isFinishing || this.page !== page || generation != searchGeneration ||
                        !content.isAttachedToWindow
                    ) return@runOnUiThread
                    if (shelfLoader.metadataConnection != metadata) {
                        showStatus("Reopen search with the current TMDb connection.")
                        return@runOnUiThread
                    }
                    result.onSuccess {
                        showStatus("")
                        page.catalogueResults = it
                        updateResults()
                        focusViews.values.firstOrNull { (it.tag as? String)?.startsWith(prefix) == true }?.requestFocus()
                    }.onFailure {
                        showStatus((it as? ServiceError)?.message ?: "TMDb search couldn’t finish. Try again.")
                    }
                }
            }
        }
        searchButton?.setOnClickListener { find() }
        updateResults()
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                page.query = s?.toString().orEmpty()
                searchGeneration++
                pageRequest?.cancel(true)
                page.catalogueResults = null
                showStatus("")
                updateResults()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        field.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
            if (metadata != null) find()
            else focusViews.values.firstOrNull { (it.tag as? String)?.startsWith(prefix) == true }?.requestFocus()
            true
        }
        return field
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
        content: LinearLayout, title: String, items: List<MediaItem>, style: RowStyle, rowKey: String
    ): List<View> {
        content.addView(tv.label(title, 23, bold = true), tv.wrap().apply {
            topMargin = tv.dp(23)
            bottomMargin = tv.dp(10)
        })
        if (items.isEmpty()) {
            content.addView(tv.label("Nothing in this list yet.", 15, tv.muted), fullWidth(WRAP_CONTENT))
            return emptyList()
        }
        val track = tv.row()
        val (width, height) = when (style) {
            RowStyle.POSTER -> 147 to 169
            RowStyle.LANDSCAPE -> 235 to 113
            RowStyle.TILE -> 160 to 82
        }
        val cards = items.map { item ->
            mediaCard(item, style, "$rowKey:${item.id}").also { card ->
                track.addView(card, LinearLayout.LayoutParams(tv.dp(width), tv.dp(height)).apply {
                    marginEnd = tv.dp(11)
                })
            }
        }
        content.addView(horizontal(track), fullWidth(WRAP_CONTENT))
        return cards
    }

    private fun mediaCard(item: MediaItem, style: RowStyle, key: String): View {
        val art = if (item.id == section.spotlight.id) artwork() else null
        val imageUrl = if (style == RowStyle.LANDSCAPE) item.backdropUrl ?: item.posterUrl
            else item.posterUrl ?: item.backdropUrl
        return tv.artwork(item.id, art).apply {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, tv.dp(12).toFloat())
                }
            }
            clipToOutline = true
            tv.focusOutline(this, 12)
            if (imageUrl != null) {
                addView(TmdbArtworkView(this@MainActivity, imageUrl), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            if (art != null || imageUrl != null) addView(View(this@MainActivity).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, 0xf0100d16.toInt())
                )
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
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
            contentDescription = listOf(item.title, item.subtitle).filter { it.isNotBlank() }.joinToString(", ")
            bind(this, key) { select(item) }
        }
    }

    private fun select(item: MediaItem) = open(when (item.kind) {
        ItemKind.SEARCH -> Page.Search()
        ItemKind.CATEGORY -> Page.Category(item)
        else -> Page.Detail(item)
    })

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
