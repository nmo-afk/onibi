package tv.onibi.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Draw only seven channels and two hours. Cursor is an instant, not a column number. */
internal class TimelineActivity : ServiceScreen() {
    private lateinit var feed: LiveFeed
    private lateinit var rules: GuideRules
    private lateinit var grid: Grid
    private val worker = Executors.newSingleThreadExecutor()
    private var task: Future<*>? = null
    private val logoWorker = Executors.newSingleThreadExecutor()
    private val guidePrefs by lazy { getSharedPreferences("guide_${feed.scope}",MODE_PRIVATE) }
    private val showLogos get() = guidePrefs.getBoolean("logos",true)
    private var pictures: Future<*>? = null
    private var logoPage = -1
    private fun updatePictures(page: List<XtreamChannel>) {
        if (!showLogos || logoPage==start) return
        pictures?.cancel(true)
        logoPage = start
        pictures = logoWorker.submit {
            for (c in page) {
                if (Thread.currentThread().isInterrupted) break
                try {
                    if (StationLogos.load(applicationContext,feed.scope,c,feed.imageOrigin)) grid.postInvalidate()
                } catch (_: InterruptedException) { break }
                catch (_: Exception) { /* Keep the channel name. */ }
            }
        }
    }
    private var generation = 0
    private var stations = emptyList<XtreamChannel>()
    private val savedOnly by lazy { intent.getBooleanExtra("saved_only",false) }
    private var favouriteIds=emptySet<String>()
    private val starred by lazy { intent.getBooleanExtra("starred",false) }
    private val groupName by lazy { intent.getStringExtra("group_name") ?: "All channels" }
    private var channelId: String?=null
    private var guideAge: Long=0L
    private var visible = emptyMap<String, List<XtreamProgramme>>()
    private var index = 0
    private var at = epochNow()
    private var windowStart = at / 1800 * 1800
    private var followNow = true
    private var status = "Loading…"
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val date = SimpleDateFormat("EEE d MMM  HH:mm", Locale.getDefault())
    private val start get() = (index / 7 * 7).coerceIn(0,stations.size)
    private val update = object : Runnable {
        override fun run() {
            val now = epochNow()
            if (followNow) move(now,true)
            else grid.invalidate()
            grid.postDelayed(this,30000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        feed = LiveFeed.open(this,intent) ?: return finish()
        rules = GuideRules(this,feed.scope)
        index = savedInstanceState?.getInt("index") ?: 0
        channelId=savedInstanceState?.getString("station") ?: intent.getStringExtra("channel")
        if (savedInstanceState==null && intent.hasExtra("guide_time")) {
            at=intent.getLongExtra("guide_time",at).coerceIn(epochNow()-604800L,epochNow()+259200L)
            windowStart=at/1800*1800
        }
        followNow = savedInstanceState?.getBoolean("follow",true) ?: !intent.hasExtra("guide_time")
        at = savedInstanceState?.getLong("at") ?: at
        windowStart = savedInstanceState?.getLong("windowStart") ?: windowStart
        grid = Grid()
        val playlist=intent.getBooleanExtra("playlist",false)
        val header=liveHeader(tv,playlist) {
            startActivity(Intent(this,LiveBrowserActivity::class.java).putExtra("playlist",playlist)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        val root=tv.column().apply { background=OnibiBackdrop() }
        root.addView(header,android.widget.LinearLayout.LayoutParams(-1,tv.dp(58)))
        root.addView(grid,android.widget.LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        grid.requestFocus()
    }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("index",index)
        out.putString("station",stations.getOrNull(index)?.id ?: channelId)
        out.putBoolean("follow",followNow)
        out.putLong("at",at)
        out.putLong("windowStart",windowStart)
    }
    private val refreshed: (String)->Unit = { scope ->
        if (::feed.isInitialized && feed.scope==scope && !isFinishing) {
            channelId=stations.getOrNull(index)?.id ?: channelId
            LiveFeed.open(this,intent)?.takeIf { it.scope==scope }?.let { feed=it }
            loadStations()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!::grid.isInitialized) return
        if (LiveFeed.open(this,intent)?.scope!=feed.scope ||
            intent.getStringExtra("guide_scope")?.let { it!=feed.scope }==true) return finish()
        favouriteIds=LiveFavourites.ids(this,feed.scope)
        LiveRefresh.observe(refreshed)
        LiveRefresh.check(this)
        grid.post(update)
        if (stations.isNotEmpty()) {
            refresh()
            return
        }
        loadStations()
    }
    private fun loadStations() {
        val group = XtreamGroup(intent.getStringExtra("group"), groupName)
        val ids = intent.getStringArrayExtra("favourites")?.toSet()
        val selected=channelId
        load("Opening the guide…", {
            runCatching {
                GuideStore(applicationContext,feed.scope).use { store ->
                    when {
                        ids!=null || starred -> LiveDirectory.sorted(store.favouriteChannels(group.id))
                        savedOnly -> store.channels(group.id)
                        else -> feed.channels(store,group)
                    }.let { rows -> if (intent.getBooleanExtra("ordinary",false)) rows.filterNot(LiveDirectory::continuous) else rows }
                }
            }
        }) { result ->
            val list=result.getOrElse {
                status="Can’t open this list. Press Back to choose a different group or update channels."
                grid.invalidate()
                return@load
            }
            logoPage=-1
            stations = list
            if (list.isEmpty()) {
                status = if (starred || ids!=null) "Use Menu in any guide to add a favourite."
                    else "No saved channels. Choose another group or refresh your playlist."
                grid.invalidate()
            } else {
                if (selected != null) list.indexOfFirst { it.id == selected }.takeIf { it>=0 }?.let { index=it }
                index = index.coerceIn(list.indices)
                refresh()
            }
        }
    }
    override fun onStop() {
        LiveRefresh.remove(refreshed)
        generation++
        pictures?.cancel(true)
        logoPage = -1
        task?.cancel(true)
        cancelRequest()
        if (::grid.isInitialized) grid.removeCallbacks(update)
        super.onStop()
    }
    override fun onDestroy() {
        logoWorker.shutdownNow()
        worker.shutdownNow()
        super.onDestroy()
    }
    private fun refresh(force: Boolean = false) {
        if (stations.isEmpty()) return
        task?.cancel(true)
        val token = ++generation
        val page = stations.subList(start,minOf(start+7,stations.size))
        updatePictures(page)
        val from = windowStart
        status = if (force) "Downloading the provider guide…" else "Reading saved listings…"
        grid.invalidate()
        task = worker.submit {
            try {
                GuideStore(applicationContext,feed.scope).use { store ->
                    if (force) {
                        feed.download(store)
                        runOnUiThread { if (generation==token && !isFinishing) refreshed(feed.scope) }
                        return@submit
                    }
                    val savedAt = store.stamp("xml")
                    val data = linkedMapOf<String,List<XtreamProgramme>>()
                    val now = epochNow()
                    val fallback = mutableListOf<XtreamChannel>()
                    fun publish(label: String) {
                        val copy = data.toMap()
                        runOnUiThread {
                            if (generation == token && !isFinishing) {
                                guideAge=savedAt
                                visible = copy
                                status = label
                                grid.invalidate()
                            }
                        }
                    }
                    for (c in page) {
                        val base = from-rules.offset(c)
                        data[c.id] = store.window(c,base-3600,base+10800)
                        if (!savedOnly && feed.account != null && data[c.id].orEmpty().none { now in it.start until it.end } && now in (base-7200)..(base+7200)) fallback.add(c)
                    }
                    publish(if (fallback.isEmpty()) "" else "Checking missing listings…")
                    for (c in fallback) {
                        if (Thread.currentThread().isInterrupted) return@submit
                        try {
                            store.listings(c,now) { XtreamClient().guide(requireNotNull(feed.account),c) }
                            val base=from-rules.offset(c)
                            data[c.id]=store.window(c,base-3600,base+10800)
                        } catch (e: XtreamError) { if (e.rateLimited) break }
                        publish("Updating…")
                    }
                    publish(when {
                        data.values.none { it.isEmpty() } -> ""
                        feed.hasGuide -> "Missing listings? Press Menu to download or map the guide."
                        else -> "Add an XMLTV address in the M3U playlist settings to see programme times."
                    })
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    if (generation == token) {
                        status = (failure as? XtreamError)?.message ?: "Guide unavailable. Saved listings kept."
                        grid.invalidate()
                    }
                }
            }
        }
    }

    private fun selected(c: XtreamChannel) = visible[c.id]?.firstOrNull {
        val raw = at - rules.offset(c)
        raw >= it.start && raw < it.end
    }

    private fun move(time: Long,follow: Boolean = false) {
        followNow = follow
        val now = epochNow()
        at = time.coerceIn(now-604800,now+259200)
        if (at < windowStart || at >= windowStart+7200) {
            windowStart = (at-900)/1800*1800
            refresh()
        } else grid.invalidate()
    }

    private fun options(c: XtreamChannel,p: XtreamProgramme?=selected(c)) {
        val now = epochNow()
        val actions = linkedMapOf<String,()->Unit>()
        if (p != null && c.canReplay(p,now)) actions["Replay programme"] = {
            if (c.canReplay(p,epochNow())) {
                startActivity(Intent(this,PreviewActivity::class.java)
                    .putExtra(PreviewActivity.EXTRA_TITLE,p.title).putExtra(PreviewActivity.EXTRA_SUBTITLE,"Catch-up · ${c.name}")
                    .putExtra("archive_id",c.id).putExtra("archive_days",c.archiveDays)
                    .putExtra("archive_from",p.start).putExtra("archive_end",p.end))
            } else refresh()
        }
        if (p != null && p.start + rules.offset(c) > now) actions["Toggle in-app reminder"] = {
            android.widget.Toast.makeText(this,ProgrammeReminders.toggle(this,p.shift(rules.offset(c)),c),android.widget.Toast.LENGTH_LONG).show()
        }
        actions["Watch ${c.name} live"] = { startActivity(liveIntent(stations,c)) }
        val saved=c.id in favouriteIds
        actions[LiveFavourites.label(saved)] = {
            load("Saving favourites…",{
                LiveFavourites.set(applicationContext,feed.scope,c,!saved)
            }) { ids ->
                favouriteIds=ids
                if (starred || intent.hasExtra("favourites")) {
                    if (!starred) intent.putExtra("favourites",ids.toTypedArray())
                    stations=stations.filter { it.id in ids }
                    if (stations.isEmpty()) return@load finish()
                    index=index.coerceIn(stations.indices)
                    logoPage=-1
                    refresh()
                }
                grid.invalidate()
                android.widget.Toast.makeText(this,if (saved) "Removed from Favourites" else "Added to Favourites",
                    android.widget.Toast.LENGTH_SHORT).show()
            }
        }
        actions["Full schedule  ·  ${c.name}"] = { schedule(c,at) }
        actions["Jump to channel or number"] = { jump() }
        actions["Search channels and programmes"] = {
            startActivity(liveSearch(if (intent.getBooleanExtra("playlist",false)) "M3U" else "Xtream",
                intent.getStringExtra("group"),groupName,intent.getStringArrayExtra("favourites"))
                .putExtra("starred",starred))
        }
        actions[if (showLogos) "Hide channel logos" else "Show channel logos"] = {
            val enabled = !showLogos
            guidePrefs.edit().putBoolean("logos",enabled).apply()
            pictures?.cancel(true)
            logoPage = -1
            if (enabled) updatePictures(stations.subList(start,minOf(start+7,stations.size)))
            grid.invalidate()
        }
        actions["Jump to now"] = { move(epochNow(),true) }
        actions["Previous day"] = { move(at-86400) }
        actions["Next day"] = { move(at+86400) }
        if (feed.hasGuide) actions["Download full XMLTV guide"] = { refresh(true) }
        actions["Choose guide listing"] = { mapping(c) }
        actions["Display time +30 min"] = { rules.shift(c,30); refresh() }
        actions["Display time −30 min"] = { rules.shift(c,-30); refresh() }
        actions["Reset guide and time"] = { rules.reset(c); refresh() }
        val values = actions.values.toList()
        AlertDialog.Builder(this).setTitle("${p?.title ?: c.name}   ·   ${rules.offset(c)/60} min")
            .setItems(actions.keys.toTypedArray()) { _,i -> values[i]() }
            .setOnKeyListener(RemoteGuard()).show()
    }

    private fun jump() {
        val field=EditText(this).apply { hint="Channel name or number"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("Find in $groupName").setView(field)
            .setPositiveButton("Find") { _,_ ->
                val text=field.text.toString().trim()
                if (searchText(text).isBlank()) return@setPositiveButton
                val current=stations
                load("Finding channels…", { stationMatches(current,text) }) { hits ->
                    val box=AlertDialog.Builder(this).setTitle(groupName)
                    if (hits.isEmpty()) box.setMessage("No matching channels in this list.")
                    else box.setItems(hits.map { listOfNotNull(it.number,it.name).joinToString("   ") }.toTypedArray()) { _,i ->
                        index=stations.indexOfFirst { it.id==hits[i].id }.coerceAtLeast(0)
                        refresh()
                    }
                    box.setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
                }
            }.setNegativeButton("Cancel",null).show()
    }

    private fun schedule(c: XtreamChannel,time: Long) {
        val zone=java.time.ZoneId.systemDefault()
        val day=java.time.Instant.ofEpochSecond(time).atZone(zone).toLocalDate()
        val from=day.atStartOfDay(zone).toEpochSecond()
        val to=day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val shift=rules.offset(c)
        load("Reading schedule…", {
            GuideStore(applicationContext,feed.scope).use { it.window(c,from-shift,to-shift) }
        }) { entries ->
            val now=epochNow()
            val rows=entries.map { p ->
                val tag=when {
                    now in (p.start+shift) until (p.end+shift) -> "On now  ·  "
                    c.canReplay(p,now) -> "Replay  ·  "
                    else -> ""
                }
                "$tag${clock.format(Date((p.start+shift)*1000))} – ${clock.format(Date((p.end+shift)*1000))}   ${p.title}"
            }
            val dialog=AlertDialog.Builder(this).setTitle("${c.name}   ·   $day").setOnKeyListener(RemoteGuard())
                .setNegativeButton("Back",null)
            if (rows.isEmpty()) dialog.setMessage("No saved listings for this day.")
            else dialog.setItems(rows.toTypedArray()) { _,i ->
                val p=entries[i]
                if (p.start+shift<=epochNow() && p.end+shift>epochNow()) move(epochNow(),true)
                else move(maxOf(p.start+shift,from))
                if (c.canReplay(p,epochNow()) || p.end+shift>epochNow()) options(c,p)
            }
            if (from>now-604800) dialog.setNeutralButton("Previous day") { _,_ -> schedule(c,from-1) }
            if (to<now+259200) dialog.setPositiveButton("Next day") { _,_ -> schedule(c,to) }
            val box=dialog.show()
            val position=entries.indexOfFirst { it.end+shift>time }
            if (position>=0) box.listView?.setSelection(position)
        }
    }

    private fun mapping(c: XtreamChannel) {
        val field = EditText(this).apply { setText(c.name); setSingleLine() }
        AlertDialog.Builder(this).setTitle("Find a guide listing").setView(field).setPositiveButton("Search") { _,_ ->
            val name = field.text.toString()
            load("Finding channels…",{ GuideStore(applicationContext,feed.scope).use { it.suggest(name) } }) { hits ->
                val dialog = AlertDialog.Builder(this).setTitle("Choose a listing for ${c.name}")
                if (hits.isEmpty()) dialog.setMessage("No matches. Download a guide or shorten the name.")
                else dialog.setItems(hits.map { "${it.second} · ${it.first}" }.toTypedArray()) { _,i ->
                    rules.setSource(c,hits[i].first)
                    refresh()
                }
                dialog.show()
            }
        }.setNegativeButton("Cancel",null).show()
    }

    private inner class Grid : View(this@TimelineActivity) {
        private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG)
        init {
            isFocusable = true
            setBackgroundColor(tv.background)
        }
        override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
            val c = stations.getOrNull(index) ?: return super.onKeyDown(keyCode,event)
            val p = selected(c)
            val shift = rules.offset(c)
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (keyCode==KeyEvent.KEYCODE_DPAD_UP && index==0) {
                        window.decorView.findViewWithTag<View>("nav:live")?.requestFocus() ?: focusNowPlaying()
                        return true
                    }
                    val old = start
                    index = (index + when(keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> -1
                        KeyEvent.KEYCODE_DPAD_DOWN -> 1
                        KeyEvent.KEYCODE_PAGE_UP -> -7
                        else -> 7
                    }).coerceIn(stations.indices)
                    if (start != old) refresh() else invalidate()
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> move(if (p == null) at+1800 else p.end+shift)
                KeyEvent.KEYCODE_DPAD_LEFT -> move(if (p == null) at-1800 else p.start+shift-1)
                KeyEvent.KEYCODE_MENU -> if (event.repeatCount==0) options(c)
                KeyEvent.KEYCODE_MEDIA_PLAY,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (event.repeatCount==0)
                    startActivity(liveIntent(stations,c))
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount==0) {
                    val now=epochNow()
                    if (followNow || (p!=null && now in (p.start+shift) until (p.end+shift))) startActivity(liveIntent(stations,c))
                    else options(c)
                }
                else -> return super.onKeyDown(keyCode,event)
            }
            return true
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0 || h <= 0) return
            val unit = minOf(w/1280f,h/720f)
            val x0 = w*.242f
            val right = w*.966f
            val day = (right-x0)/7200f
            fun x(t: Long) = x0 + (t-windowStart).toFloat()*day
            fun write(value: String, x: Float, y: Float, size: Float, color: Int, max: Float, bold: Boolean=false) {
                if (max <= 4f) return
                pen.color = color
                pen.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                pen.textSize = size*unit
                canvas.drawText(TextUtils.ellipsize(value,pen,max,TextUtils.TruncateAt.END).toString(),x,y,pen)
            }
            val active = stations.getOrNull(index)
            val p = active?.let { selected(it) }
            write("${date.format(Date(at*1000))}    /    $groupName",w*.034f,h*.078f,26f,tv.accent,w*.76f,true)
            write("${if (active == null) 0 else index+1} / ${stations.size}",w*.84f,h*.079f,19f,tv.muted,w*.12f)
            val subtitle = if (p == null) active?.name ?: "" else {
                val shift = rules.offset(active)
                "${active.name}    ·    ${clock.format(Date((p.start+shift)*1000))} – ${clock.format(Date((p.end+shift)*1000))}   ${p.title}" +
                    if (active.canReplay(p,epochNow())) "   ·   Replay" else ""
            }
            write(subtitle,w*.034f,h*.137f,23f,tv.text,w*.93f,true)
            for (i in 0..3) write(clock.format(Date((windowStart+1800*i)*1000)),x(windowStart+i*1800L),h*.202f,17f,tv.muted,w*.16f)
            stations.subList(start,minOf(start+7,stations.size)).forEachIndexed { j,c ->
                val y = h*(.225f + .088f*j)
                val focus = start+j == index
                val shift = rules.offset(c)
                val logo = if (showLogos) StationLogos.cached(c) else null
                if (logo!=null) {
                    val scale = minOf(w*.039f/logo.width,h*.060f/logo.height)
                    val cx = w*.052f
                    val cy = y+h*.04f
                    val dx = logo.width*scale/2
                    val dy = logo.height*scale/2
                    pen.isFilterBitmap=true
                    pen.color=android.graphics.Color.WHITE
                    canvas.drawBitmap(logo,null,android.graphics.RectF(cx-dx,cy-dy,cx+dx,cy+dy),pen)
                } else {
                    pen.color=StationBadge.color(c)
                    canvas.drawRoundRect(w*.033f,y+h*.014f,w*.071f,y+h*.066f,7*unit,7*unit,pen)
                    pen.textAlign=Paint.Align.CENTER
                    write(StationBadge.text(c),w*.052f,y+h*.048f,14f,tv.text,w*.035f,true)
                    pen.textAlign=Paint.Align.LEFT
                }
                val left = w*.079f
                write(if (c.id in favouriteIds) "★ ${c.name}" else c.name,left,y+h*.049f,18f,if (focus) tv.accent else tv.text,x0-left-w*.009f,focus)
                pen.color = if (focus) 0xff443356.toInt() else 0xff1a1622.toInt()
                canvas.drawRoundRect(x0,y,right,y+h*.08f,6f,6f,pen)
                val list = visible[c.id].orEmpty()
                if (list.none { it.end+shift > windowStart && it.start+shift < windowStart+7200 })
                    write("No listing",x0+10*unit,y+h*.049f,17f,tv.muted,w*.5f)
                for (item in list) {
                    val a = maxOf(x0,x(item.start+shift))
                    val b = minOf(right,x(item.end+shift))
                    if (b-a < 3*unit) continue
                    val chosen = focus && item == p
                    pen.color = if (chosen) tv.accent else 0xff30283f.toInt()
                    canvas.drawRoundRect(a,y,b-3*unit,y+h*.08f,6f,6f,pen)
                    if (item.start+shift<=epochNow() && item.end+shift>epochNow()) {
                        pen.color=if (chosen) 0xff624590.toInt() else tv.accent
                        val elapsed=x(epochNow()).coerceIn(a,b)
                        if (elapsed-a>4*unit) canvas.drawRect(a+3*unit,y+h*.074f,elapsed-1*unit,y+h*.078f,pen)
                    }
                    write(item.title,a+9*unit,y+h*.049f,17f,if (chosen) tv.background else tv.text,b-a-18*unit,chosen)
                }
            }
            val timeX = x(epochNow())
            if (timeX in x0..right) {
                pen.color = 0xffef927d.toInt()
                canvas.drawRect(timeX,h*.211f,timeX+2*unit,h*.838f,pen)
            }
            val age=if (guideAge>0L) "Guide saved ${date.format(Date(guideAge*1000))}" else "Saved listings"
            write(status.ifBlank { "← → Programmes      ↑ ↓ Channels      Select to watch or replay      Menu for schedule and search" },
                w*.034f,h*.901f,18f,tv.text,w*.93f)
            write("$age    ·    Play for live TV    ·    Menu for channel logos and guide settings",
                w*.034f,h*.947f,15f,tv.muted,w*.93f)
        }
    }
}
