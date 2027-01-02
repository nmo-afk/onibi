package tv.onibi.app

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

internal abstract class ServiceScreen : BrowsingActivity() {
    protected lateinit var tv: TvStyle
    private val worker = Executors.newSingleThreadExecutor()
    private val focusable = mutableListOf<View>()
    private val horizontalRows=mutableMapOf<View,List<View>>()
    private var channelRows: ChannelRows? = null
    private var rowFeed: Pair<String,String>? = null
    private var foregroundRows = false
    private var pendingRequest: java.util.concurrent.Future<*>? = null
    private var busy = false
    private var enteringAccount=false
    override fun screensaverAllowed() = !busy && !enteringAccount && super.screensaverAllowed()
    private var requestGeneration = 0
    private var status: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tv = TvStyle(this)
    }

    private var toolbar = emptyList<View>()
    private var returnRow: View? = null

    override fun dispatchBrowseKey(event: KeyEvent): Boolean {
        val focused=window.decorView.findFocus()
        if (toolbar.isNotEmpty() && focused!=null && event.action==KeyEvent.ACTION_DOWN) {
            if (event.keyCode==KeyEvent.KEYCODE_DPAD_LEFT && focused in focusable &&
                focused !in toolbar && focused !in horizontalRows) {
                returnRow=focused
                toolbar.first().requestFocus()
                return true
            }
            if (event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN && focused in toolbar) {
                val destination=returnRow
                returnRow=null
                if (destination?.isAttachedToWindow==true) {
                    destination.requestFocus()
                    destination.requestRectangleOnScreen(Rect(0,0,destination.width,destination.height),true)
                    return true
                }
            }
            if (event.keyCode==KeyEvent.KEYCODE_DPAD_UP && focused !in toolbar) returnRow=null
        }
        return super.dispatchBrowseKey(event)
    }

    protected fun screen(
        title: String, description: String = "", restore: String? = currentFocus?.tag as? String,
        pinned: Int = 0, content: LinearLayout.() -> Unit
    ) {
        channelRows?.close()
        channelRows=null
        rowFeed=null
        enteringAccount=false
        focusable.clear()
        horizontalRows.clear()
        val page = tv.column().apply {
            background=OnibiBackdrop()
            setPadding(tv.dp(42), tv.dp(25), tv.dp(42), tv.dp(30))
        }
        val header=tv.row()
        header.addView(View(this).apply { background=tv.shape(tv.accent,3) },
            LinearLayout.LayoutParams(tv.dp(4),tv.dp(28)).apply { marginEnd=tv.dp(12) })
        header.addView(tv.label(title,31,bold=true).apply {
            maxLines=2
            ellipsize=android.text.TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        header.addView(tv.label("ONIBI",13,tv.muted,true).apply { letterSpacing=0.18f },
            tv.wrap().apply { marginStart=tv.dp(12) })
        page.addView(header,full())
        if (description.isNotBlank()) {
            page.addView(tv.label(description, 16, tv.muted), full(top = 7))
        }
        status = tv.label("", 16, tv.accent).apply { visibility = View.GONE }
        page.addView(status, full(top = 9))
        page.content()
        returnRow=null
        toolbar=focusable.take(pinned).takeWhile { it.parent===page && it !is ChannelRow }
        val fixed=if (toolbar.isEmpty()) null else tv.column().apply {
            background=OnibiBackdrop()
            val heading=tv.column().apply { setPadding(tv.dp(42),tv.dp(14),tv.dp(42),tv.dp(8)) }
            while (page.getChildAt(0)!==status) {
                val child=page.getChildAt(0)
                page.removeViewAt(0)
                heading.addView(child)
            }
            val tools=tv.row()
            for (item in toolbar) {
                page.removeView(item)
                tools.addView(item,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f).apply {
                    if (item!==toolbar.first()) marginStart=tv.dp(12)
                })
            }
            registerRow(toolbar)
            heading.addView(tools,full(top=10))
            addView(heading,full())
            page.setPadding(tv.dp(42),0,tv.dp(42),tv.dp(30))
        }
        TvFocus().apply {
            focusable.forEach { view ->
                val row=horizontalRows[view]
                if (row==null) addRow(listOf(view)) else if (row.first()===view) addRow(row)
            }
            apply()
        }
        // ScrollView only reveals the focused rectangle. The non-focusable title and
        // description above row one otherwise remain out of reach on a D-pad.
        val first=focusable.firstOrNull { it !in toolbar }
        val topRow=horizontalRows[first] ?: listOfNotNull(first)
        val scroll = object:ScrollView(this) {
            override fun requestChildFocus(child:View,focused:View) {
                super.requestChildFocus(child,focused)
                if (focused in topRow) post {
                    // A held key or a deferred restore may already have moved elsewhere.
                    if (isAttachedToWindow && focused.hasFocus() && scrollY!=0) {
                        val rect=Rect(0,0,focused.width,focused.height)
                        offsetDescendantRectToMyCoords(focused,rect)
                        if (rect.bottom<=height) scrollTo(0,0)
                    }
                }
            }
        }.apply {
            // D-pad repeats must not leave a pending animation that re-clips the header.
            isSmoothScrollingEnabled = false
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(page, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        fixed?.addView(scroll,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        setContentView(fixed ?: scroll)
        rowFeed?.let { (scope,origin) ->
            channelRows=ChannelRows(scroll,focusable.filterIsInstance<ChannelRow>(),scope,origin).also {
                if (foregroundRows) it.start()
            }
        }
        val target = focusable.firstOrNull { it.tag == restore } ?: focusable.firstOrNull()
        scroll.post {
            if (target?.isAttachedToWindow == true && !nowPlayingFocused()) {
                target.requestFocus()
                target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height), true)
            }
        }
    }

    protected fun LinearLayout.action(title: String, key: String = title, onClick: () -> Unit) {
        val button = tv.control(title).apply {
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setPadding(tv.dp(18),tv.dp(9),tv.dp(18),tv.dp(9))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            register(this, key)
            setOnClickListener { if (!busy) onClick() }
        }
        addView(button, full(top = 9))
    }

    private val pageMarks by lazy { CardMarks(applicationContext) }
    protected fun LinearLayout.catalogueWall(page: PosterPage,turn: (Int)->Unit,open: (MediaItem)->Unit) {
        if (page.items.isEmpty() && !page.retry) note("No titles in this list.")
        posterWall(this,tv,pageMarks,page.items) { card,item ->
            register(card,item.id)
            card.setOnClickListener { if (!busy && it.isAttachedToWindow) open(item) }
        }.forEach(::registerRow)
        if (page.index>0) action("Previous page","posters:previous") { turn(page.index-1) }
        if (page.retry) action("Continue loading page","posters:retry") { turn(page.index) }
        else if (page.more) action("Next page","posters:next") { turn(page.index+1) }
    }

    protected fun LinearLayout.choice(view: View, key: String, select: () -> Unit) {
        register(view,key)
        view.setOnClickListener { if (!busy && it.isAttachedToWindow) select() }
        addView(view,full(top=8))
    }

    protected fun LinearLayout.stationRow(scope: String,origin: String,c: XtreamChannel,starred: Boolean,
                                         key: String=c.id,open: ()->Unit) {
        rowFeed=scope to origin
        val row=ChannelRow(this@ServiceScreen,tv,c,starred)
        register(row,key)
        row.setOnClickListener { if (!busy) open() }
        addView(row,full(top=7))
    }

    protected fun LinearLayout.liveCategory(name: String,key: String,guide: ()->Unit,list: ()->Unit) {
        action(name,key,guide)
        getChildAt(childCount-1).setOnKeyListener { _,code,event ->
            if (code!=android.view.KeyEvent.KEYCODE_MENU) false else {
                if (event.action==android.view.KeyEvent.ACTION_DOWN && event.repeatCount==0 && !busy) list()
                true
            }
        }
    }

    protected fun LinearLayout.categoryManager(scope: String) {
        action("Guide coverage by group","live_coverage") {
            load("Checking saved guide and logo links…",{
                GuideStore(applicationContext,scope).use { it.coverage() }
            }) { report ->
                if (report.isEmpty()) message("Download the channel list first.")
                else android.app.AlertDialog.Builder(this@ServiceScreen)
                    .setTitle("Saved guide · now and next 24 hours")
                    .setItems(report.map { it.label() }.toTypedArray(),null)
                    .setPositiveButton("Close",null).setOnKeyListener(RemoteGuard()).show()
            }
        }
        action("Manage categories","live_categories") {
            load("Reading categories…",{
                GuideStore(applicationContext,scope).use { it.savedGroups() }
            }) { groups ->
                categoryDialog(scope,groups) {
                    LiveRefresh.refreshCategories(applicationContext,scope)
                    message("Updating selected categories…")
                }
            }
        }
    }

    protected fun LinearLayout.logoSwitch(scope: String,refresh: ()->Unit) {
        val pref=getSharedPreferences("guide_$scope",MODE_PRIVATE)
        val on=pref.getBoolean("logos",true)
        action(if (on) "Hide channel logos" else "Show channel logos","logos") {
            pref.edit().putBoolean("logos",!on).apply()
            refresh()
        }
    }

    protected fun LinearLayout.seasonRow(info: SeasonDetails,open: ()->Unit) {
        val preview=Artwork.address(info.poster)
        if (preview==null && info.overview.isNullOrBlank()) {
            action(info.label,"season:${info.number}",open)
            return
        }
        val row=tv.row()
        if (preview!=null) {
            val frame=FrameLayout(this@ServiceScreen)
            tv.outlineClip(frame,7)
            frame.addView(TmdbArtworkView(this@ServiceScreen,Artwork(preview,null)),FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
            row.addView(frame,LinearLayout.LayoutParams(tv.dp(63),tv.dp(94)).apply { marginEnd=tv.dp(12) })
        }
        val description=info.overview?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
        val text=tv.control(info.label+description).apply {
            gravity=android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setPadding(tv.dp(16),tv.dp(10),tv.dp(16),tv.dp(10))
            setSingleLine(false)
            maxLines=4
            ellipsize=android.text.TextUtils.TruncateAt.END
            register(this,"season:${info.number}")
            setOnClickListener { if (!busy) open() }
        }
        row.addView(text,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        addView(row,full(top=9))
    }

    protected fun LinearLayout.episodeRow(item: PlaybackTitle,heading: String,onClick: () -> Unit) {
        val preview = Artwork.address(item.still)
        if (preview==null && item.overview.isNullOrBlank()) {
            if (item.released==false) note(heading) else action(heading,item.providerId,onClick)
            return
        }
        val line = tv.row()
        if (preview!=null) {
            val image = TmdbArtworkView(this@ServiceScreen,Artwork(preview,null))
            val frame=FrameLayout(this@ServiceScreen)
            tv.outlineClip(frame,9)
            frame.addView(image,FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
            val width=if (BrowsePerformance.light) 120 else 160
            line.addView(frame,LinearLayout.LayoutParams(tv.dp(width),tv.dp(width*9/16)).apply { marginEnd=tv.dp(12) })
        }
        val text = heading + item.overview?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
        val label = if (item.released==false) tv.label(text,16,tv.muted) else tv.control(text).apply {
            register(this,item.providerId)
            setOnClickListener { if (!busy) onClick() }
        }
        label.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        label.setPadding(tv.dp(14),tv.dp(9),tv.dp(14),tv.dp(9))
        label.setSingleLine(false)
        label.maxLines = 3
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.contentDescription = text
        line.addView(label,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        addView(line,full(top=8))
    }

    protected fun LinearLayout.note(text: String) {
        addView(tv.label(text, 16, tv.muted), full(top = 10))
    }

    protected fun LinearLayout.pairing(grant: DeviceGrant) {
        enteringAccount=true
        val row = tv.row()
        val size = tv.dp(157).coerceIn(144, 480)
        val qr = PairingQr.bitmap(grant.url, size)
        if (qr != null) {
            row.addView(ImageView(this@ServiceScreen).apply {
                setImageBitmap(qr)
                contentDescription = "Scan to open the activation page"
            }, LinearLayout.LayoutParams(size, size).apply { marginEnd = tv.dp(22) })
        }
        val prompt = if (qr == null) "Open this page on your phone" else "Scan with your phone or open"
        val instructions = tv.column().apply {
            addView(tv.label(prompt, 16, tv.muted))
            addView(tv.label(grant.url, 18, tv.accent, true))
            addView(tv.label("Enter this code", 16, tv.muted), full(top = 12))
            addView(tv.label(grant.code, 31, bold = true))
        }
        row.addView(instructions, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(row, full(top = 15))
    }

    protected fun LinearLayout.field(
        label: String, value: String = "", privateValue: Boolean = false, url: Boolean = false
    ): EditText {
        if (privateValue || url) enteringAccount=true
        addView(tv.label(label, 15, bold = true), full(top = 12))
        return EditText(this@ServiceScreen).apply {
            setSingleLine()
            inputType = when {
                privateValue -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                url -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (privateValue) isSaveEnabled = false
            setText(value)
            setTextColor(tv.text)
            contentDescription = label
            setPadding(tv.dp(13), tv.dp(8), tv.dp(13), tv.dp(8))
            register(this, label)
            this@field.addView(this, full())
        }
    }

    protected fun registerRow(row: List<View>) {
        for (view in row) horizontalRows[view]=row
    }

    protected fun register(view: View, key: String) {
        view.id = View.generateViewId()
        view.tag = key
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        focusable.add(view)
    }

    protected fun message(text: String) {
        status?.let {
            it.text = text
            it.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    protected fun cancelRequest(): Boolean {
        val wasBusy = busy
        pendingRequest?.cancel(true)
        pendingRequest = null
        requestGeneration++
        busy = false
        return wasBusy
    }

    protected fun <T> load(label: String, work: () -> T, success: (T) -> Unit) {
        if (busy) return
        busy = true
        val generation = ++requestGeneration
        message(label)
        pendingRequest = worker.submit {
            val result = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed || generation != requestGeneration) return@runOnUiThread
                busy = false
                result.onSuccess {
                    message("")
                    success(it)
                }.onFailure {
                    val error = when (it) {
                        is ServiceError, is XtreamError -> it.message
                        else -> null
                    } ?: "The service returned something Onibi couldn’t use."
                    message(error)
                    Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    protected fun play(
        title: String, subtitle: String, url: String, live: Boolean = false, tracking: PlaybackTitle? = null
    ) {
        startActivity(playbackIntent(title, subtitle, url, live, tracking))
    }

    protected fun playbackIntent(
        title: String, subtitle: String, url: String, live: Boolean = false, tracking: PlaybackTitle? = null
    ): Intent = Intent(this, PreviewActivity::class.java).apply {
            putExtra(PreviewActivity.EXTRA_TITLE, title)
            putExtra(PreviewActivity.EXTRA_SUBTITLE, subtitle)
            if (url.isNotBlank()) putExtra("play_token", PlaySession.claim(url))
            putExtra(PreviewActivity.EXTRA_LIVE, live)
            if (tracking != null) {
                copyIdentity(tracking)
                putExtra(PreviewActivity.EXTRA_TRAKT_IMDB, tracking.imdbId)
                if (tracking.season != null) putExtra(PreviewActivity.EXTRA_SEASON, tracking.season)
                if (tracking.episode != null) putExtra(PreviewActivity.EXTRA_EPISODE, tracking.episode)
                if (tracking.progressPercent != null) putExtra(PreviewActivity.EXTRA_RESUME, tracking.progressPercent)
            }
        }

    private fun full(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = tv.dp(top)
    }

    private val reminderHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val remind = object : Runnable {
        override fun run() {
            ProgrammeReminders.showDue(this@ServiceScreen)
            reminderHandler.postDelayed(this, 60_000)
        }
    }

    override fun onResume() {
        super.onResume()
        foregroundRows=true
        channelRows?.start()
        reminderHandler.post(remind)
    }

    override fun onPause() {
        foregroundRows=false
        channelRows?.stop()
        reminderHandler.removeCallbacks(remind)
        super.onPause()
    }

    override fun onDestroy() {
        requestGeneration++
        channelRows?.close()
        worker.shutdownNow()
        super.onDestroy()
    }
}
