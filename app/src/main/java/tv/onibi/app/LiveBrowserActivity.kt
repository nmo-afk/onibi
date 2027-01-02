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
        for (name in listOf("continuous_posters","continuous_posters_v2","continuous_posters_v3")) {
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
                        v.background=ContinuousCover(tile.name,it.id)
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
    private val chosen by lazy { getSharedPreferences("station_covers",0) }
    private fun choiceKey(c:XtreamChannel)=opaque(listOf(feed.scope,c.id,LiveDirectory.title(c.name,c.groupName)).joinToString("\u0000"))

    private fun chooseArtwork(c:XtreamChannel) {
        val input=EditText(this).apply {
            setSingleLine()
            hint="Movie or series title"
            setText(LiveDirectory.poster(c)?.title.orEmpty())
            selectAll()
        }
        val current=imageGeneration
        AlertDialog.Builder(this).setTitle("Find artwork").setView(input)
            .setNegativeButton("Cancel",null).setPositiveButton("Search") { _,_ ->
                val text=input.text.toString().trim()
                if (!LiveDirectory.safeTitle(text)) {
                    Toast.makeText(this,"Enter a movie or series title.",Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                load("Looking for artwork…",{ metadata.coverChoices(text) }) { items ->
                    if (!viewsNeedArtwork(current)) return@load
                    if (items.isEmpty()) {
                        Toast.makeText(this,"No posters found. Try another title.",Toast.LENGTH_SHORT).show()
                        return@load
                    }
                    AlertDialog.Builder(this).setTitle("Choose artwork").setOnKeyListener(RemoteGuard())
                        .setItems(items.map { it.first }.toTypedArray()) { _,position ->
                            if (viewsNeedArtwork(current)) {
                                chosen.edit().putString(choiceKey(c),items[position].second).apply()
                                remember()
                                show()
                            }
                        }.setNegativeButton("Cancel",null).show()
                }
            }.show()
    }
    private fun favourite(c:XtreamChannel?) {
        if (c==null) return options()
        val starred=c.id in LiveFavourites.ids(this,feed.scope)
        val actions=linkedMapOf<String,()->Unit>(LiveFavourites.label(starred) to {
            load("Saving…",{ LiveFavourites.set(applicationContext,feed.scope,c,!starred) }) {
                Toast.makeText(this,if (c.id in it) "Added to favourites" else "Removed from favourites",Toast.LENGTH_SHORT).show()
            }
        })
        actions["Choose artwork"]={ chooseArtwork(c) }
        if (chosen.contains(choiceKey(c))) actions["Restore automatic artwork"]={
            chosen.edit().remove(choiceKey(c)).apply()
            remember()
            show()
        }
        val status=artworkState.get(c.id)
        val title=if (status==null) c.name else c.name+"\n"+status
        AlertDialog.Builder(this).setTitle(title).setOnKeyListener(RemoteGuard())
            .setItems(actions.keys.toTypedArray()) { _,index -> actions.values.elementAt(index)() }.show()
    }
    private data class WaitingCard(val view:java.lang.ref.WeakReference<FrameLayout>,val channel:XtreamChannel)
    private val artworkState=android.util.LruCache<String,String>(2048)

    private fun stationArtwork(card:FrameLayout,c:XtreamChannel,current:Int,reason:String) {
        if (!viewsNeedArtwork(current) || !::feed.isInitialized || !card.isAttachedToWindow) return
        val channel=c.copy(logo=c.logo?.takeUnless(sharedLogos::contains),
            guideLogo=c.guideLogo?.takeUnless(sharedLogos::contains))
        val cover=card.background as? ContinuousCover ?: return
        val app=applicationContext
        val source=feed
        fun accept(image:Bitmap?) {
            if (!viewsNeedArtwork(current) || !card.isAttachedToWindow) return
            if (image!=null) {
                val portrait=image.height>image.width*1.15
                cover.logo=!portrait
                card.addView(ImageView(this).apply {
                    setImageBitmap(image)
                    scaleType=if (portrait) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                    if (!portrait) padLogo(this,card)
                },0,FrameLayout.LayoutParams(-1,-1))
                artworkState.put(c.id,"$reason · Station artwork")
                return
            }
            val badge=ChannelLabels.brand(LiveDirectory.title(c.name,c.groupName))
            val uri=Artwork.address(badge)
            if (uri!=null) {
                val logo=TmdbArtworkView(this,Artwork(uri,null),ArtRole.LOGO,onLoaded={ shown ->
                    cover.logo=shown
                    if (shown) artworkState.put(c.id,"$reason · Service logo")
                }).apply {
                    scaleType=ImageView.ScaleType.FIT_CENTER
                    padLogo(this,card)
                    unavailable={ artworkState.put(c.id,"$reason · Logo unavailable") }
                }
                card.addView(logo,0,FrameLayout.LayoutParams(-1,-1))
            }
        }
        val hasLogo=!channel.logo.isNullOrBlank() || !channel.guideLogo.isNullOrBlank()
        val rejected=!hasLogo && (!c.logo.isNullOrBlank() || !c.guideLogo.isNullOrBlank())
        artworkState.put(c.id,if (rejected) "$reason · Shared logo" else reason)
        if (!hasLogo) return accept(null)
        StationLogos.cached(channel)?.let { return accept(it) }
        images.submit {
            if (!viewsNeedArtwork(current)) return@submit
            val image=runCatching {
                StationLogos.load(app,source.scope,channel,source.imageOrigin)
                StationLogos.cached(channel)
            }.getOrNull()
            runOnUiThread {
                if (image==null) artworkState.put(c.id,"$reason · Logo unavailable")
                accept(image)
            }
        }
    }
    private fun padLogo(logo:ImageView,card:View) {
        val side=card.width/10
        logo.setPadding(side,card.height/6,side,card.height/3)
    }

    private fun alternate(card:FrameLayout,c:XtreamChannel,current:Int,reason:String,original:LiveDirectory.Poster?) {
        if (!viewsNeedArtwork(current) || !card.isAttachedToWindow || !::feed.isInitialized) return
        // Never override an explicit ID with a guess. A current programme is useful for
        // a rotating schedule. It must come from this station, never a neighbouring card.
        if (original?.id!=null ||
            !c.logo.isNullOrBlank() && c.logo !in sharedLogos || !c.guideLogo.isNullOrBlank() && c.guideLogo !in sharedLogos)
            return stationArtwork(card,c,current,reason)
        val app=applicationContext
        val scope=feed.scope
        images.submit {
            if (!viewsNeedArtwork(current)) return@submit
            val now=epochNow()
            val item=runCatching {
                GuideStore(app,scope).use { it.window(c,now,now+1) }
                    .singleOrNull { it.start<=now && it.end>now }
            }.getOrNull()
            val hint=item?.let { LiveDirectory.programme(c,it.title,original) }
            runOnUiThread {
                if (!viewsNeedArtwork(current) || !card.isAttachedToWindow) return@runOnUiThread
                if (hint!=null && hint!=original && item.end>epochNow()) {
                    poster(card,c,hint,true)
                } else stationArtwork(card,c,current,reason)
            }
        }
    }

    private fun poster(card:FrameLayout,c:XtreamChannel,query:LiveDirectory.Poster?=LiveDirectory.poster(c),
                       scheduled:Boolean=false) {
        val current=imageGeneration
        artworkState.put(c.id,"Pending")
        if (!scheduled && ::feed.isInitialized) {
            val selected=Artwork.address(chosen.getString(choiceKey(c),null))
            if (selected!=null) {
                val image=TmdbArtworkView(this,Artwork(selected,null),onLoaded={ loaded ->
                    if (loaded) artworkState.put(c.id,"Chosen poster")
                })
                image.unavailable={
                    if (viewsNeedArtwork(current) && card.isAttachedToWindow) {
                        card.removeView(image)
                        stationArtwork(card,c,current,"Chosen poster unavailable")
                    }
                }
                card.addView(image,0,FrameLayout.LayoutParams(-1,-1))
                return
            }
        }
        if (query==null) {
            card.post { alternate(card,c,current,"No title lookup",null) }
            return
        }
        val cache=getSharedPreferences("continuous_posters_v4",0)
        val key=opaque(query.toString())
        fun store(urls:List<String>,result:String) {
            // Empty transport responses and broken URLs must not pin a failed download.
            cache.edit().putString(key,urls.takeIf { it.isNotEmpty() }?.joinToString("\n"))
                .putString("match/$key",result)
                .putLong("time/$key",if (result=="Download failed") 0L else epochNow()).apply()
        }
        fun draw(target:FrameLayout,channel:XtreamChannel,urls:List<String>,result:String,expanded:Boolean=false) {
            if (!viewsNeedArtwork(current) || !target.isAttachedToWindow) return
            val address=Artwork.address(urls.firstOrNull())
            if (address==null) {
                if (scheduled) stationArtwork(target,channel,current,"Programme · $result")
                else alternate(target,channel,current,result,query)
                return
            }
            val art=TmdbArtworkView(this,Artwork(address,null),onLoaded={ loaded ->
                if (loaded) artworkState.put(channel.id,if (scheduled) "Programme · $result" else result)
            })
            art.unavailable={
                if (viewsNeedArtwork(current) && target.isAttachedToWindow) {
                    target.removeView(art)
                    fun retry(more:List<String>) {
                        val remaining=(more+urls.drop(1)).distinct().take(4)
                        val state=if (remaining.isEmpty()) "Download failed" else result
                        store(remaining,state)
                        draw(target,channel,remaining,state,true)
                    }
                    if (expanded) retry(emptyList())
                    else images.submit {
                        if (!viewsNeedArtwork(current)) return@submit
                        val more=runCatching { metadata.channelArtwork(query,urls.first()) }.getOrDefault(emptyList())
                        runOnUiThread { if (viewsNeedArtwork(current)) retry(more) }
                    }
                }
            }
            target.addView(art,0,FrameLayout.LayoutParams(-1,-1))
        }
        // Merge only metadata work, never the per-channel guide, logo or stream selection.
        card.postDelayed({
            if (!viewsNeedArtwork(current) || !card.isShown) return@postDelayed
            val stamp=cache.getLong("time/$key",0L)
            val cached=cache.getString(key,null)
            if (LiveDirectory.fresh(stamp,cached!=null,epochNow()) && (cached!=null || epochNow()-stamp<120)) {
                draw(card,c,cached?.lines().orEmpty(),cache.getString("match/$key",null) ?: "Cached")
                return@postDelayed
            }
            val requestKey="$key/$scheduled"
            val views=pending.getOrPut(requestKey) { mutableListOf() }
            views.add(WaitingCard(java.lang.ref.WeakReference(card),c))
            if (views.size>1) return@postDelayed
            images.submit {
                if (!viewsNeedArtwork(current)) return@submit
                var result="Metadata unavailable"
                val urls=runCatching {
                    if (!metadata.connected) return@runCatching null
                    metadata.channelArtwork(query) { result=it }.also {
                        if (it.isEmpty() && '/' in result) result="Missing image · $result"
                        store(it,result)
                    }
                }.getOrNull()
                runOnUiThread {
                    if (pending[requestKey]!==views) return@runOnUiThread
                    pending.remove(requestKey)
                    if (current==imageGeneration) views.forEach { ref ->
                        ref.view.get()?.let { draw(it,ref.channel,urls.orEmpty(),result) }
                    }
                }
            }
        },if (scheduled || cache.contains(key)) 0L else 140L)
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
