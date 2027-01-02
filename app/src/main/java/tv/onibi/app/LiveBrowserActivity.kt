package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.view.*
import android.widget.*
import java.util.concurrent.Executors

internal fun Activity.liveHeader(tv:TvStyle,playlist:Boolean,home:()->Unit):LinearLayout {
    val row=tv.row().apply { setPadding(tv.dp(26),0,tv.dp(26),0) }
    row.addView(ImageView(this).apply { setImageResource(R.drawable.onibi_icon) },
        LinearLayout.LayoutParams(tv.dp(32),tv.dp(32)))
    row.addView(tv.wordmark(21),tv.wrap().apply { marginStart=tv.dp(7); marginEnd=tv.dp(18) })
    val options=tv.row()
    fun main(section:String) {
        startActivity(Intent(this,MainActivity::class.java).putExtra("from_live",section)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    tv.addSections(options,sectionControls(this,tv,"live") { section,_ ->
        when (section) {
            "live" -> home()
            "more" -> AlertDialog.Builder(this).setTitle("More").setOnKeyListener(RemoteGuard())
                .setItems(arrayOf("Search","Settings","Browse options")) { _,which ->
                    when (which) {
                        0 -> startActivity(liveSearch(if (playlist) "M3U" else "Xtream"))
                        1 -> startActivity(Intent(this,SettingsActivity::class.java))
                        else -> main("more")
                    }
                }.show()
            else -> main(section)
        }
    })
    row.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(options) },
        LinearLayout.LayoutParams(0,-2,1f))
    tv.addWeather(row)
    return row
}

internal class LiveBrowserActivity:ServiceScreen() {
    private lateinit var feed:LiveFeed
    private val playlist get()=intent.getBooleanExtra("playlist",false)
    private var group:String?=null
    private var category:String?=null
    private var prefixPosition=0
    private var categoryPosition=0
    private var posterPosition=0
    private var directory=emptyMap<String,List<XtreamGroup>>()
    private var continuous=emptyList<XtreamChannel>()
    private var grid:GridView?=null
    private val illustrations by lazy { ContinuousCover.decode(resources) }
    private var sharedLogos=emptySet<String>()
    private val images=Executors.newFixedThreadPool(2)
    private val pending=mutableMapOf<String,MutableList<WaitingCard>>()
    @Volatile private var imageGeneration=0
    private val metadata by lazy { TmdbClient(applicationContext) }
    private var dirty=false
    private val refresh:(String)->Unit={ scope ->
        if (scope==feed.scope && !isFinishing && !isDestroyed) {
            dirty=true
            if (hasWindowFocus() && group==null) read()
        }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        feed=LiveFeed.open(this,intent) ?: return finish()
        for (name in listOf("continuous_posters","continuous_posters_v2")) {
            val legacy=getSharedPreferences(name,0)
            if (legacy.all.isNotEmpty()) legacy.edit().clear().apply()
        }
        group=savedInstanceState?.getString("prefix")
        category=savedInstanceState?.getString("category")
        prefixPosition=savedInstanceState?.getInt("root") ?: 0
        categoryPosition=savedInstanceState?.getInt("sub") ?: 0
        posterPosition=savedInstanceState?.getInt("poster") ?: 0
        LiveRefresh.observe(refresh)
        LiveRefresh.check(this)
        show()
        read()
    }
    override fun onSaveInstanceState(out:Bundle) {
        remember()
        out.putString("prefix",group)
        out.putString("category",category)
        out.putInt("root",prefixPosition)
        out.putInt("sub",categoryPosition)
        out.putInt("poster",posterPosition)
        super.onSaveInstanceState(out)
    }
    override fun onRestart() {
        super.onRestart()
        if (LiveFeed.open(this,intent)?.scope!=feed.scope) return finish()
        if (dirty || group==null) read()
    }
    override fun onDestroy() {
        LiveRefresh.remove(refresh)
        imageGeneration++
        pending.clear()
        images.shutdownNow()
        super.onDestroy()
    }
    private fun read() {
        remember()
        val app=applicationContext
        load("Opening Live TV…",{
            GuideStore(app,feed.scope).use { store ->
                val account=feed.account
                if (account!=null && store.stamp("channels:")==0L)
                    runCatching { store.refreshChannels(account,XtreamGroup(null,"All channels")) { app.xtream()?.scope==feed.scope } }
                val names=store.savedGroups().associateBy { it.id }
                val index=LiveDirectory.Index(names)
                store.eachEnabledChannel(index::add)
                val channels=index.nonstop
                val shared=LiveDirectory.sharedArtwork(channels)
                Triple(index.folders(),channels,shared)
            }
        }) { (groups,nonstop,shared) ->
            sharedLogos=shared
            dirty=false
            directory=groups
            continuous=nonstop
            if (group?.let { it !in groups && !(it==LiveDirectory.ALL_DAY && nonstop.isNotEmpty()) }==true) {
                group=null; category=null
            }
            if (category!=null && category!="*" && groups[LiveDirectory.ALL_DAY].orEmpty().none { it.id==category }) category=null
            show()
        }
    }
    private fun remember() {
        val at=grid?.selectedItemPosition?.takeIf { it>=0 } ?: return
        when {
            category!=null -> posterPosition=at
            group!=null -> categoryPosition=at
            else -> prefixPosition=at
        }
    }
    private fun home() {
        group=null
        category=null
        if (dirty) { grid=null; read() }
        show()
    }
    private fun options() {
        val actions=linkedMapOf<String,()->Unit>(
            "Manage categories" to {
                load("Reading categories…",{
                    GuideStore(applicationContext,feed.scope).use { it.savedGroups() }
                }) { list -> categoryDialog(feed.scope,list) { LiveRefresh.refreshCategories(this,feed.scope) } }
            },
            "Guide, channel lists and connection settings" to {
                startActivity(Intent(this,if (playlist) LivePlaylistActivity::class.java else XtreamActivity::class.java))
            },
            "Refresh channels and guide" to { LiveRefresh.refreshCategories(this,feed.scope) },
            LiveRefresh.label(this) to { LiveRefresh.options(this) { read() } },
            "Connections and backup" to { startActivity(Intent(this,LivePlaylistActivity::class.java)) }
        )
        if (M3uProfile.current(this)!=null && xtream()!=null) actions[if (playlist) "Switch to Xtream" else "Switch to M3U"]={
            getSharedPreferences("onibi_preview",0).edit().putBoolean("live_playlist",!playlist).apply()
            startActivity(Intent(this,LiveBrowserActivity::class.java).putExtra("playlist",!playlist))
            finish()
        }
        AlertDialog.Builder(this).setTitle("Live TV options").setOnKeyListener(RemoteGuard())
            .setItems(actions.keys.toTypedArray()) { _,i -> actions.values.elementAt(i)() }
            .setNegativeButton("Back",null).show()
    }
    private fun guide(g:XtreamGroup?=null,starred:Boolean=false) {
        remember()
        startActivity(Intent(this,TimelineActivity::class.java).putExtra("playlist",playlist)
            .putExtra("group",g?.id).putExtra("starred",starred).putExtra("ordinary",!starred)
            .putExtra("group_name",g?.name ?: if (starred) "Favourites" else "All channels"))
    }

    private data class Tile(val name:String,val c:XtreamChannel?=null,val open:()->Unit)
    private fun tiles():List<Tile> {
        val key=group
        val cats=key?.let { directory[it] }.orEmpty()
        if (key==null) return buildList {
            add(Tile("Favourites") { guide(starred=true) })
            add(Tile("All Channels") { guide() })
            for (prefix in listOf(LiveDirectory.ALL_DAY)+directory.keys.filter { it!=LiveDirectory.ALL_DAY }.sorted()) {
                add(Tile(prefix) { remember(); group=prefix; categoryPosition=0; show() })
            }
        }
        if (category!=null) {
            val list=if (category=="*") continuous else continuous.filter { it.groupId==category }
            return list.map { c -> Tile(LiveDirectory.title(c.name,c.groupName),c) {
                remember()
                startActivity(liveIntent(list,c))
            } }
        }
        return buildList {
            if (key==LiveDirectory.ALL_DAY && continuous.isNotEmpty())
                add(Tile("All 24/7 channels") { remember(); category="*"; posterPosition=0; show() })
            for (g in cats) add(Tile(if (key==LiveDirectory.ALL_DAY) g.name else LiveDirectory.category(g.name)) {
                if (key==LiveDirectory.ALL_DAY) { remember(); category=g.id; posterPosition=0; show() }
                else guide(g)
            })
        }
    }
    private fun show() {
        val headerTag=(currentFocus?.tag as? String)?.takeIf { it.startsWith("nav:") }
            ?: if(grid==null && intent.getBooleanExtra("header",false)) "nav:live" else null
        intent.removeExtra("header")
        imageGeneration++
        pending.clear()
        val root=tv.column().apply { background=OnibiBackdrop() }
        root.addView(liveHeader(tv,playlist,::home),LinearLayout.LayoutParams(-1,tv.dp(64)))
        val tools=tv.row()
        val search=tv.control("⌕    Search channels, programmes or teams",primary=true).apply {
            gravity=Gravity.CENTER_VERTICAL
            textSize=17f
            isFocusable=true
            setOnClickListener { startActivity(liveSearch(if (playlist) "M3U" else "Xtream")) }
        }
        tools.addView(search,LinearLayout.LayoutParams(0,tv.dp(48),1f))
        tools.addView(tv.control("Options").apply { isFocusable=true; setOnClickListener { options() } },
            tv.wrap().apply { marginStart=tv.dp(12); height=tv.dp(48) })
        if (group==null) root.addView(tools,LinearLayout.LayoutParams(-1,-2).apply { marginStart=tv.dp(32); marginEnd=tv.dp(32) })
        root.addView(tv.label(group ?: "Live TV",19,tv.text,true),tv.wrap().apply { leftMargin=tv.dp(32); topMargin=tv.dp(12) })
        val items=tiles()
        grid=null
        if (items.isEmpty()) {
            root.addView(tv.label("No channels here yet. Check enabled categories in Options.",16,tv.muted),
                tv.wrap().apply { marginStart=tv.dp(32); topMargin=tv.dp(24) })
            setContentView(root)
            if (group==null) search.requestFocus() else root.findViewWithTag<View>("nav:live")?.requestFocus()
            return
        }
        val posters=category!=null
        val width=resources.configuration.screenWidthDp-64
        val paint=tv.label("",17,tv.text,true).paint
        val longest=if (posters) 0f else items.maxOf { paint.measureText(it.name) } / resources.displayMetrics.density
        val cols=if (group==null) 4 else if (posters) 6 else if (longest>width*.46f) 1 else if (longest>width*.31f) 2 else if (longest>width*.22f) 3 else 4
        val cardWidth=(width-12*(cols-1))/cols
        val screenHeight=resources.configuration.screenHeightDp-(if (NowPlaying.summary!=null) 54 else 0)
        val cardHeight=when {
            group==null -> LiveDirectory.landingHeight(screenHeight,items.size,cols)
            posters -> minOf(cardWidth*3/2,(screenHeight-150)/2)
            else -> maxOf(80,
            (kotlin.math.ceil(longest/(cardWidth-28).coerceAtLeast(1)).toInt()+1)*23+20)
        }
        val wall=GridView(this).apply {
            numColumns=cols
            verticalSpacing=tv.dp(12)
            horizontalSpacing=tv.dp(12)
            stretchMode=GridView.STRETCH_COLUMN_WIDTH
            setSelector(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            adapter=object:BaseAdapter() {
                override fun getCount()=items.size
                override fun getItem(position:Int)=items[position]
                override fun getItemId(position:Int)=position.toLong()
                override fun getView(position:Int,convert:View?,parent:ViewGroup):View {
                    val tile=items[position]
                    val v=tv.artwork(tile.name)
                    v.layoutParams=AbsListView.LayoutParams(-1,tv.dp(cardHeight))
                    v.minimumHeight=tv.dp(cardHeight)
                    v.contentDescription=tile.c?.name ?: tile.name
                    v.isDuplicateParentStateEnabled=false
                    tv.outlineClip(v,14)
                    v.foreground=android.graphics.drawable.StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_selected),tv.shape(0,14,tv.focusColor,4))
                        addState(intArrayOf(),tv.shape(0,14,tv.border))
                    }
                    val theme=if (group==null) LiveBadge.forName(tile.name) else null
                    if (theme!=null) v.addView(LiveBadge(this@LiveBrowserActivity,theme),FrameLayout.LayoutParams(-1,tv.dp(cardHeight)))
                    val title=tv.label(tile.name,if (posters) 13 else 17,tv.text,true).apply {
                        gravity=Gravity.CENTER
                        setPadding(tv.dp(10),tv.dp(8),tv.dp(10),tv.dp(8))
                        if (posters || theme!=null) setBackgroundColor(0xcd0a0b17.toInt())
                        setSingleLine(false)
                    }
                    tile.c?.let {
                        v.background=ContinuousCover(illustrations,tile.name,it.groupName)
                        v.outlineProvider=object:ViewOutlineProvider() {
                            override fun getOutline(view:View,outline:Outline) {
                                outline.setRoundRect(0,0,view.width,view.height,tv.dp(14).toFloat())
                            }
                        }
                        poster(v,it)
                    }
                    val align=if (posters || theme!=null) Gravity.BOTTOM else Gravity.CENTER
                    v.addView(title,FrameLayout.LayoutParams(-1,-2,align))
                    return v
                }
            }
            setOnItemClickListener { _,_,p,_ -> items[p].open() }
            setOnItemLongClickListener { _,_,p,_ -> favourite(items[p].c); true }
            setOnKeyListener { _,key,event ->
                when {
                    key==KeyEvent.KEYCODE_MENU -> {
                        if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) favourite(items.getOrNull(selectedItemPosition)?.c)
                        true
                    }
                    key==KeyEvent.KEYCODE_DPAD_UP && selectedItemPosition<cols -> {
                        if (event.action==KeyEvent.ACTION_DOWN) {
                            if (group==null) search.requestFocus() else root.findViewWithTag<View>("nav:live")?.requestFocus()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        grid=wall
        root.addView(wall,LinearLayout.LayoutParams(-1,0,1f).apply {
            marginStart=tv.dp(32); marginEnd=tv.dp(32); topMargin=tv.dp(10); bottomMargin=tv.dp(14)
        })
        setContentView(root)
        val pos=when { posters -> posterPosition; group!=null -> categoryPosition; else -> prefixPosition }
        if(headerTag!=null) root.findViewWithTag<View>(headerTag)?.requestFocus() else wall.requestFocusFromTouch()
        wall.setSelection(pos.coerceIn(items.indices))
    }
    private fun favourite(c:XtreamChannel?) {
        if (c==null) return options()
        val starred=c.id in LiveFavourites.ids(this,feed.scope)
        AlertDialog.Builder(this).setTitle(c.name).setOnKeyListener(RemoteGuard())
            .setItems(arrayOf(LiveFavourites.label(starred))) { _,_ ->
                load("Saving…",{ LiveFavourites.set(applicationContext,feed.scope,c,!starred) }) {
                    Toast.makeText(this,if (c.id in it) "Added to favourites" else "Removed from favourites",Toast.LENGTH_SHORT).show()
                }
            }.show()
    }
    private data class WaitingCard(val view:java.lang.ref.WeakReference<FrameLayout>,val channel:XtreamChannel)

    private fun stationArtwork(card:FrameLayout,c:XtreamChannel,current:Int) {
        if (!viewsNeedArtwork(current) || !::feed.isInitialized || !card.isAttachedToWindow ||
            (c.logo.isNullOrBlank() && c.guideLogo.isNullOrBlank())) return
        // A repeated provider badge (or a flag) must not cover the illustration.
        val channel=c.copy(logo=c.logo?.takeUnless(sharedLogos::contains),
            guideLogo=c.guideLogo?.takeUnless(sharedLogos::contains))
        if (channel.logo.isNullOrBlank() && channel.guideLogo.isNullOrBlank()) return
        val app=applicationContext
        val source=feed
        fun applyImage(image:Bitmap) {
            if (!viewsNeedArtwork(current) || !card.isAttachedToWindow || image.height<=image.width) return
            card.addView(ImageView(this).apply {
                setImageBitmap(image)
                scaleType=ImageView.ScaleType.CENTER_CROP
            },0,FrameLayout.LayoutParams(-1,-1))
        }
        StationLogos.cached(channel)?.let { applyImage(it); return }
        images.submit {
            if (!viewsNeedArtwork(current)) return@submit
            val image=runCatching {
                StationLogos.load(app,source.scope,channel,source.imageOrigin)
                StationLogos.cached(channel)
            }.getOrNull()
            if (image!=null) runOnUiThread { applyImage(image) }
        }
    }

    private fun poster(card:FrameLayout,c:XtreamChannel) {
        val query=LiveDirectory.poster(c)
        val current=imageGeneration
        if (query==null) {
            card.post { stationArtwork(card,c,current) }
            return
        }
        val cache=getSharedPreferences("continuous_posters_v3",0)
        val key=opaque(query.toString())
        fun store(urls:List<String>) {
            cache.edit().putString(key,urls.takeIf { it.isNotEmpty() }?.joinToString("\n"))
                .putLong("time/$key",epochNow()).apply()
        }
        fun draw(target:FrameLayout,channel:XtreamChannel,urls:List<String>,expanded:Boolean=false) {
            if (!viewsNeedArtwork(current) || !target.isAttachedToWindow) return
            val address=Artwork.address(urls.firstOrNull()) ?: return stationArtwork(target,channel,current)
            val art=TmdbArtworkView(this,Artwork(address,null))
            art.unavailable={
                if (viewsNeedArtwork(current) && target.isAttachedToWindow) {
                    target.removeView(art)
                    if (expanded) {
                        val rest=urls.drop(1)
                        store(rest)
                        draw(target,channel,rest,true)
                    } else images.submit {
                        if (!viewsNeedArtwork(current)) return@submit
                        val more=runCatching { metadata.channelArtwork(query,urls.first()) }.getOrDefault(emptyList())
                        val remaining=(more+urls.drop(1)).distinct().take(4)
                        store(remaining)
                        runOnUiThread { draw(target,channel,remaining,true) }
                    }
                }
            }
            target.addView(art,0,FrameLayout.LayoutParams(-1,-1))
        }
        card.postDelayed({
            if (!viewsNeedArtwork(current) || !card.isShown) return@postDelayed
            val stamp=cache.getLong("time/$key",0L)
            val cached=cache.getString(key,null)
            if (LiveDirectory.fresh(stamp,cached!=null,epochNow())) {
                draw(card,c,cached?.lines().orEmpty())
                return@postDelayed
            }
            val views=pending.getOrPut(key) { mutableListOf() }
            views.add(WaitingCard(java.lang.ref.WeakReference(card),c))
            if (views.size>1) return@postDelayed
            images.submit {
                val urls=runCatching {
                    if (!viewsNeedArtwork(current) || !metadata.connected) return@runCatching null
                    metadata.channelArtwork(query).also(::store)
                }.getOrNull()
                runOnUiThread {
                    if (pending[key]!==views) return@runOnUiThread
                    pending.remove(key)
                    if (current==imageGeneration) views.forEach { ref ->
                        ref.view.get()?.let { draw(it,ref.channel,urls.orEmpty()) }
                    }
                }
            }
        },if (cache.contains(key)) 0L else 140L)
    }
    private fun viewsNeedArtwork(current:Int)=current==imageGeneration && !images.isShutdown
    @Deprecated("Use the standard Back action")
    override fun onBackPressed() {
        when {
            category!=null -> { category=null; show() }
            group!=null -> home()
            else -> finish()
        }
    }
}
