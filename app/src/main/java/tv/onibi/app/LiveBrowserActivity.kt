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
    row.addView(tv.label("ONIBI",21,tv.text,true).apply { letterSpacing=.14f },
        tv.wrap().apply { marginStart=tv.dp(7); marginEnd=tv.dp(18) })
    val options=tv.row()
    fun nav(label:String,tag:String,run:()->Unit) {
        val b=tv.control(label,selected=tag=="live").apply {
            this.tag="nav:$tag"
            isFocusable=true
            setPadding(tv.dp(12),0,tv.dp(12),0)
            setOnClickListener { run() }
        }
        options.addView(b,tv.wrap().apply { marginEnd=tv.dp(7) })
    }
    fun main(section:String) {
        startActivity(Intent(this,MainActivity::class.java).putExtra("from_live",section)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    for (section in DemoCatalog.sections) nav(section.label.substringBefore(" ·"),section.id) { main(section.id) }
    nav("Live TV","live",home)
    nav("Search","search") { startActivity(liveSearch(if (playlist) "M3U" else "Xtream")) }
    nav("More","more") { main("more") }
    nav("Settings","settings") { startActivity(Intent(this,SettingsActivity::class.java)) }
    row.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(options) },
        LinearLayout.LayoutParams(0,-2,1f))
    if (resources.configuration.screenWidthDp>=900) row.addView(TextClock(this).apply {
        setTextColor(tv.muted); textSize=16f
    },tv.wrap())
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
    private val images=Executors.newFixedThreadPool(2)
    private var imageGeneration=0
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
                val around=ArrayList<XtreamChannel>()
                val roots=linkedMapOf<String,MutableMap<String,XtreamGroup>>()
                store.eachEnabledChannel { c ->
                    val g=names[c.groupId] ?: XtreamGroup(c.groupId,c.groupName.ifBlank { c.groupId.ifBlank { "Other" } })
                    val nonstop=LiveDirectory.continuous(c)
                    if (nonstop) around+=c
                    val prefix=if (nonstop) LiveDirectory.ALL_DAY else LiveDirectory.prefix(g.name)
                    roots.getOrPut(prefix) { linkedMapOf() }[c.groupId]=g
                }
                roots.mapValues { it.value.values.sortedBy { g -> g.name.lowercase() } } to around
            }
        }) { (groups,nonstop) ->
            dirty=false
            directory=groups
            continuous=nonstop
            if (group?.let { it !in groups.keys }==true) { group=null; category=null }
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
            val list=continuous.filter { category=="*" || it.groupId==category }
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
        imageGeneration++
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
        root.addView(tools,LinearLayout.LayoutParams(-1,-2).apply { marginStart=tv.dp(32); marginEnd=tv.dp(32) })
        root.addView(tv.label(group ?: "Live TV",19,tv.text,true),tv.wrap().apply { leftMargin=tv.dp(32); topMargin=tv.dp(12) })
        val items=tiles()
        grid=null
        if (items.isEmpty()) {
            root.addView(tv.label("No channels here yet. Check enabled categories in Options.",16,tv.muted),
                tv.wrap().apply { marginStart=tv.dp(32); topMargin=tv.dp(24) })
            setContentView(root)
            search.requestFocus()
            return
        }
        val posters=category!=null
        val width=resources.configuration.screenWidthDp-64
        val paint=tv.label("",17,tv.text,true).paint
        val longest=if (posters) 0f else items.maxOf { paint.measureText(it.name) } / resources.displayMetrics.density
        val cols=if (posters) 6 else if (longest>width*.46f) 1 else if (longest>width*.31f) 2 else if (longest>width*.22f) 3 else 4
        val cardWidth=(width-12*(cols-1))/cols
        val cardHeight=if (posters) cardWidth*3/2 else maxOf(if (group==null) 118 else 80,
            (kotlin.math.ceil(longest/(cardWidth-28).coerceAtLeast(1)).toInt()+1)*23+20)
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
                    v.layoutParams=AbsListView.LayoutParams(-1,-2)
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
                    tile.c?.let { poster(v,it) }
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
                        if (event.action==KeyEvent.ACTION_DOWN) search.requestFocus()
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
        wall.requestFocusFromTouch()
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
    private fun poster(card:FrameLayout,c:XtreamChannel) {
        val query=LiveDirectory.poster(c) ?: return
        val cache=getSharedPreferences("continuous_posters",0)
        val key=opaque(query.toString())
        fun draw(url:String) {
            if (Artwork.address(url)!=null) card.addView(TmdbArtworkView(this,Artwork(Artwork.address(url),null)),0,
                FrameLayout.LayoutParams(-1,-1))
        }
        val stamp=cache.getLong("time/$key",0L)
        val cached=cache.getString(key,null)
        if (epochNow()-stamp in 0L..(if (cached==null) 86400L else 604800L)) {
            cached?.let(::draw)
            return
        }
        val current=imageGeneration
        card.postDelayed({
            if (current!=imageGeneration || !card.isShown || images.isShutdown) return@postDelayed
            images.submit {
                if (!card.isAttachedToWindow || !metadata.connected) return@submit
                val url=runCatching {
                    query.match(metadata.search(query.title,query.tv)) ?: query.match(metadata.search(query.title,!query.tv))
                }.getOrElse { return@submit }
                cache.edit().putString(key,url).putLong("time/$key",epochNow()).apply()
                if (url!=null) runOnUiThread { if (current==imageGeneration && card.isAttachedToWindow) draw(url) }
            }
        },350)
    }
    @Deprecated("Use the standard Back action")
    override fun onBackPressed() {
        when {
            category!=null -> { category=null; show() }
            group!=null -> home()
            else -> finish()
        }
    }
}
