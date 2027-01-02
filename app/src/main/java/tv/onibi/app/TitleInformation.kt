package tv.onibi.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.*
import java.util.Locale
import java.util.concurrent.Executors

// Only the two private detail activities accept this extra. It carries metadata, never sources.
@Suppress("DEPRECATION")
internal fun Activity.catalogueTitle()=intent.getSerializableExtra("onibi_title") as? MediaItem
internal fun MediaItem.isCatalogueTitle()=kind in setOf(ItemKind.SHOW,ItemKind.MOVIE) &&
    (animeId()!=null || tmdbId!=null || playbackTitle()!=null)
internal fun MediaItem.aniTitle()=AnimeTitle(requireNotNull(animeId()),title,description,subtitle,posterUrl,
    backdropUrl,tags,total,next,unaired,romaji,malId,year,airingAt,animeFormat,animeStatus,studios,progressTime,rating)

internal fun Activity.openTitlePage(m: MediaItem) {
    val target=when {
        m.kind==ItemKind.MOVIE || m.animeFormat=="MOVIE" -> Intent(this,MovieActivity::class.java)
        m.animeId()!=null -> AnimeMappingActivity.request(this,m.aniTitle()).apply {
            m.absolute?.let { putExtra("requested_episode",it) }
        }
        else -> m.playbackTitle()?.let { TraktActivity.showIntent(this,it,m.tmdbId) }
            ?: Intent(this,TraktActivity::class.java).putExtra("tmdb_id",m.tmdbId ?: 0)
    }
    val info=m.copy(tags=ArrayList(m.tags),studios=HashMap(m.studios),catalogueRoutes=emptyList())
    startActivity(target.withDiscovery(m).putExtra("onibi_title",info))
}

class MovieActivity: BrowsingActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seed=catalogueTitle() ?: return finish()
        val tv=TvStyle(this)
        val page=TitleInformation(this,tv,seed,true)
        setContentView(page.scroll.apply {
            background=OnibiBackdrop()
            setPadding(tv.dp(44),tv.dp(24),tv.dp(44),tv.dp(24))
        })
        page.enter()
    }
}

internal fun titleMetadata(m:MediaItem):String {
    val tags=m.tags.map { it.trim() }.filter(String::isNotBlank)
    val pieces=listOfNotNull(m.year?.toString())+
        m.subtitle.split('·').map { it.trim() }.filterNot { part -> tags.any { it.equals(part,true) } }+
        listOfNotNull(m.network,m.animeFormat,m.total?.let { "$it episodes" },m.language,m.certificate,
            m.rating?.let { String.format(Locale.ROOT,"★ %.1f",it) })+tags
    return pieces.filter(String::isNotBlank).distinctBy { it.lowercase(Locale.ROOT) }.joinToString("   ·   ")
}

/** Lazy information panel shared by series and films. Each poster uses its own title identity. */
internal class TitleInformation(private val host: Activity,private val tv: TvStyle,
                                private var item: MediaItem,private val film: Boolean=false,
                                private val rail:View?=null) {
    private companion object { val worker=Executors.newFixedThreadPool(2) }
    private val app=host.applicationContext
    private val column=tv.column()
    val scroll=ScrollView(host).apply { isFillViewport=true; addView(column) }
    private val meta=tv.label("",15,tv.accent,true)
    private val synopsis=tv.label("",16,tv.text)
    private val actions=tv.row()
    private val related=tv.column()
    private val marks=CardMarks(host)
    private val banner=tv.artwork(item.id)
    private val picture=FrameLayout(host)
    private var done=marks.state(item)?.watched==true
    private val watch=tv.control(WatchActions.label(done))
    private val listButton=tv.control("Watchlist")
    private val lists=TitleListControl(host,listButton) { state ->
        if (WatchDecisions(app)[item]==null) {
            done=state
            watch.text=WatchActions.label(done)
        }
    }
    private var previous:View?=null
    private var relatedFirst:View?=null
    private val api=ConnectedShelfLoader(app)
    private var resolved=false
    private var waiting:Boolean?=null
    private var job: java.util.concurrent.Future<*>?=null
    private fun space(n:Int)=LinearLayout.LayoutParams(-1,-2).apply { topMargin=tv.dp(n) }
    private fun paint() {
        val m=item
        meta.text=metadata(m)
        synopsis.text=m.description
        picture.removeAllViews()
        // Keep the source aspect ratio and position faces away from the title.
        picture.addView(TmdbArtworkView(host,Artwork.spotlight(m),ArtRole.SPOTLIGHT).apply {
            scaleType=ImageView.ScaleType.FIT_END
        },FrameLayout.LayoutParams(-1,-1))
        picture.addView(View(host).apply {
            background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(tv.panel,tv.panel,0xb0201a2d.toInt(),0x00201a2d))
        },FrameLayout.LayoutParams(-1,-1))
        marks.draw(tv,banner,m)
        watch.visibility=if (m.canMark()) View.VISIBLE else View.GONE
    }
    private fun metadata(m:MediaItem)=titleMetadata(m)
    private fun anchorRelated() {
        scroll.post {
            if (!related.hasFocus() || !scroll.isAttachedToWindow) return@post
            val h=scroll.height-scroll.paddingTop-scroll.paddingBottom
            val bottom=related.bottom
            column.setPadding(0,0,0,(h+banner.bottom-bottom).coerceAtLeast(0))
            scroll.post { if (related.hasFocus()) scroll.scrollTo(0,maxOf(banner.bottom,bottom-h)) }
        }
    }
    private fun relatedKeys(v:View,first:Boolean) {
        v.setOnKeyListener { _,code,event ->
            when {
                code==KeyEvent.KEYCODE_DPAD_UP -> {
                    if(event.action==KeyEvent.ACTION_DOWN) (previous ?: actions.getChildAt(0)).requestFocus()
                    true
                }
                first && code==KeyEvent.KEYCODE_DPAD_LEFT && rail!=null -> {
                    if(event.action==KeyEvent.ACTION_DOWN) rail.requestFocus()
                    true
                }
                else -> false
            }
        }
    }
    private fun action(b:TextView,key:String,click:()->Unit) {
        b.tag="detail:$key"
        b.isFocusable=true
        b.setSingleLine()
        b.ellipsize=android.text.TextUtils.TruncateAt.END
        b.setPadding(tv.dp(11),0,tv.dp(11),0)
        b.setOnFocusChangeListener { _,focused ->
            if (focused) {
                previous=b
                column.setPadding(0,0,0,0)
                scroll.scrollTo(0,0)
                scroll.post { if (b.hasFocus()) scroll.scrollTo(0,0) }
            }
        }
        b.setOnKeyListener { _,code,event ->
            when {
                code==KeyEvent.KEYCODE_DPAD_UP -> {
                    if(event.action==KeyEvent.ACTION_DOWN) scroll.scrollTo(0,0)
                    true
                }
                code==KeyEvent.KEYCODE_DPAD_LEFT && actions.getChildAt(0)===b && rail!=null -> {
                    if(event.action==KeyEvent.ACTION_DOWN) rail.requestFocus()
                    true
                }
                code==KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if(event.action==KeyEvent.ACTION_DOWN) {
                        val bottom=scroll.scrollY+scroll.height-scroll.paddingTop-scroll.paddingBottom
                        if (synopsis.bottom>bottom+tv.dp(10)) scroll.scrollBy(0,minOf(scroll.height/2,synopsis.bottom-bottom))
                        else relatedFirst?.requestFocus()
                    }
                    true
                }
                else -> false
            }
        }
        b.setOnClickListener { click() }
        actions.addView(b,tv.wrap().apply { marginEnd=tv.dp(9) })
    }
    private fun play(manual:Boolean) {
        val m=item
        val t=m.playbackTitle()
        when {
            m.animeId()!=null -> host.startActivity(AnimeMappingActivity.request(host,m.aniTitle())
                .putExtra("film_start",true).putExtra("film_manual",manual))
            t!=null -> host.startActivity(TitleSourcesActivity.intent(host,t,manual).withDiscovery(m))
            !resolved -> {
                waiting=manual
                Toast.makeText(host,"Checking the film edition…",Toast.LENGTH_SHORT).show()
            }
            else -> host.startActivity(TitleRecoveryActivity.request(host,m))
        }
    }
    init {
        tv.outlineClip(banner,14)
        banner.setBackgroundColor(tv.panel)
        banner.addView(picture,FrameLayout.LayoutParams(-1,-1))
        banner.addView(tv.label(item.title,if (film) 30 else 21,tv.text,true).apply {
            maxLines=3
            ellipsize=android.text.TextUtils.TruncateAt.END
            maxWidth=tv.dp((host.resources.configuration.screenWidthDp*(if(film) .48f else .40f)).toInt())
            setPadding(tv.dp(15),tv.dp(10),tv.dp(15),tv.dp(10))
        },FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL or Gravity.START))
        column.addView(banner,LinearLayout.LayoutParams(-1,tv.dp(if (film) 230 else 124)))
        column.addView(meta,space(9))
        if (film) {
            action(tv.control(if (item.progressPercent!=null) "Resume" else "Play",primary=true),"play") { play(false) }
            action(tv.control("Choose Source"),"manual") { play(true) }
        }
        action(listButton,"watchlist") { lists.select() }
        action(watch,"watched") {
            WatchActions.toggle(host,item,done) {
                if (scroll.isAttachedToWindow) {
                    val fresh=CardMarks(host)
                    done=fresh.state(item)?.watched==true
                    watch.text=WatchActions.label(done)
                    fresh.draw(tv,banner,item)
                    lists.refresh(item)
                }
            }
        }
        column.addView(actions,space(12))
        column.addView(synopsis,space(12))
        column.addView(related,space(16))
        paint()
        scroll.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewDetachedFromWindow(v:View) { job?.cancel(true); waiting=null; lists.detach() }
            override fun onViewAttachedToWindow(v:View) { resolve() }
        })
    }
    fun enter() { actions.getChildAt(0).requestFocusFromTouch() }
    private fun resolve() {
        val seed=item
        job=worker.submit {
            val id=seed.animeId()
            val result=runCatching {
                if (id==null) api.enrich(seed,true)
                else if (film) api.media(api.aniList.guide(id,api.aniList.connectionKey()).entry)
                else seed
            }.getOrDefault(seed)
            if (Thread.currentThread().isInterrupted) return@submit
            host.runOnUiThread {
                if (!scroll.isAttachedToWindow || host.isFinishing) return@runOnUiThread
                item=result
                done=CardMarks(host).state(result)?.watched==true
                watch.text=WatchActions.label(done)
                resolved=true
                lists.refresh(result)
                if (result!=seed) paint()
                waiting?.let { waiting=null; if (host.hasWindowFocus()) play(it) }
            }
            val pager=when {
                id!=null -> CataloguePager { CatalogueBatch(api.aniList.related(id).map(api::media),false,"AniList") }
                result.tmdbId!=null -> CataloguePager { p ->
                    api.tmdb.browse(!film,p,category=result.copy(id="related/"+result.id,kind=ItemKind.CATEGORY))
                }
                else -> return@submit
            }
            load(pager,0,false)
        }
    }
    private fun relatedPoster(shell:FrameLayout,m:MediaItem) {
        val supplied=Artwork.forItem(m,false)
        val art=TmdbArtworkView(host,supplied)
        shell.addView(art,FrameLayout.LayoutParams(-1,-1))
        // Resolve only a visible, missing card by its own ID. Never reuse the parent artwork.
        var tried=false
        fun recover() {
            if (tried || host.isFinishing || !shell.isShown || !shell.isAttachedToWindow) return
            tried=true
            worker.submit {
                val other=runCatching {
                    val id=m.animeId()
                    val full=if (id==null) api.enrich(m,true)
                        else api.media(api.aniList.guide(id,api.aniList.connectionKey()).entry)
                    Artwork.forItem(full,false).choices.filterNot { it in supplied.choices }
                }.getOrNull().orEmpty()
                if (other.isNotEmpty()) host.runOnUiThread {
                    if (shell.isAttachedToWindow && art.parent===shell && !host.isFinishing) {
                        val index=shell.indexOfChild(art)
                        shell.removeView(art)
                        shell.addView(TmdbArtworkView(host,Artwork(other.first(),other.getOrNull(1))),
                            index,FrameLayout.LayoutParams(-1,-1))
                    }
                }
            }
        }
        art.unavailable={ recover() }
        if (supplied.first==null || Artwork.address(m.posterUrl)==null) {
            val listener=android.view.ViewTreeObserver.OnScrollChangedListener {
                if (!tried && shell.getGlobalVisibleRect(android.graphics.Rect())) recover()
            }
            shell.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v:View) {
                    v.viewTreeObserver.addOnScrollChangedListener(listener)
                    v.post { listener.onScrollChanged() }
                }
                override fun onViewDetachedFromWindow(v:View) {
                    v.viewTreeObserver.removeOnScrollChangedListener(listener)
                }
            })
        }
    }

    private fun load(pager:CataloguePager,index:Int,focus:Boolean) {
        val page=runCatching { pager.page(index) }.getOrNull()
        host.runOnUiThread {
            if (!scroll.isAttachedToWindow || host.isFinishing) return@runOnUiThread
            if (page==null) {
                if (focus) Toast.makeText(host,"Unable to load more titles.",Toast.LENGTH_SHORT).show()
                return@runOnUiThread
            }
            val titles=page.items.filter { it.id!=item.id && it.isCatalogueTitle() }
            if (titles.isEmpty()) return@runOnUiThread
            relatedFirst=null
            related.removeAllViews()
            val title=tv.label("Related titles",20,tv.text,true).apply { setSingleLine(); ellipsize=android.text.TextUtils.TruncateAt.END }
            val plot=tv.label("",14,tv.muted).apply { maxLines=3; ellipsize=android.text.TextUtils.TruncateAt.END }
            val row=tv.row()
            related.addView(title)
            related.addView(plot,space(4))
            related.addView(HorizontalScrollView(host).apply { addView(row); isHorizontalScrollBarEnabled=false },space(8))
            fun turn(label:String,n:Int) {
                row.addView(tv.control(label).apply {
                    isFocusable=true
                    relatedKeys(this,row.childCount==0)
                    setOnFocusChangeListener { _,focused -> if(focused) anchorRelated() }
                    setOnClickListener { job=worker.submit { load(pager,n,true) } }
                },tv.wrap().apply { marginEnd=tv.dp(10) })
            }
            if (index>0) turn("Previous",index-1)
            titles.forEach { m ->
                val shell=tv.artwork(m.id)
                shell.tag="related/"+m.id
                shell.isFocusable=true
                shell.contentDescription=m.title
                tv.outlineClip(shell,10)
                tv.focusOutline(shell,10)
                shell.addView(tv.label(m.title,13,tv.text,true).apply { gravity=Gravity.CENTER },FrameLayout.LayoutParams(-1,-1))
                relatedPoster(shell,m)
                shell.setOnClickListener { host.openTitlePage(m) }
                marks.draw(tv,shell,m)
                if (relatedFirst==null) relatedFirst=shell
                relatedKeys(shell,row.childCount==0)
                shell.setOnFocusChangeListener { _,active ->
                    if (active) {
                        anchorRelated()
                        title.text=m.title
                        plot.text=listOf(metadata(m),m.description).filter(String::isNotBlank).joinToString("\n")
                    }
                }
                row.addView(shell,LinearLayout.LayoutParams(tv.dp(106),tv.dp(159)).apply { marginEnd=tv.dp(10) })
            }
            if (page.more) turn("More",index+1)
            if (focus) row.getChildAt(if (index>0) 1 else 0)?.requestFocus()
        }
    }
}

/** Keep the episode list mounted so returning from Information preserves selection and offset. */
internal class InformationRail(private val host: Activity,private val tv: TvStyle,
    private val body: LinearLayout,private val episodes:View,private val media:()->MediaItem) {
    val button=tv.control("Information").apply { isFocusable=true; tag="series:information" }
    private var page: TitleInformation?=null
    val visible get()=page?.scroll?.visibility==View.VISIBLE
    private var leave:()->Unit={}
    private var update:(Boolean)->Unit={}
    // A list fills the column. A standalone anime season is just one row.
    fun mount(rail:View,width:Int,singleSeason:Boolean=false,changed:(Boolean)->Unit={}) {
        update=changed
        val side=tv.column()
        side.addView(button,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=tv.dp(8) })
        side.addView(rail,if (singleSeason) LinearLayout.LayoutParams(-1,tv.dp(51))
            else LinearLayout.LayoutParams(-1,0,1f))
        body.addView(side,LinearLayout.LayoutParams(tv.dp(width),-1).apply { marginEnd=tv.dp(14) })
        body.addView(episodes,LinearLayout.LayoutParams(0,-1,1f))
        fun show():TitleInformation {
            if(visible) return requireNotNull(page)
            val info=page ?: TitleInformation(host,tv,media(),rail=button).also {
                page=it
                body.addView(it.scroll,LinearLayout.LayoutParams(0,-1,1f))
            }
            episodes.visibility=View.GONE
            info.scroll.visibility=View.VISIBLE
            update(true)
            return info
        }
        leave={ rail.requestFocusFromTouch() }
        button.setOnFocusChangeListener { _,focused ->
            if(focused) show().scroll.scrollTo(0,0)
            button.background=when {
                focused -> tv.shape(tv.focusColor,12)
                visible -> tv.shape(0xff302440.toInt(),12,tv.accent)
                else -> tv.shape(tv.panel,12)
            }
        }
        button.setOnClickListener { show().enter() }
        button.setOnKeyListener { _,key,event ->
            when (key) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) button.performClick()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action==KeyEvent.ACTION_DOWN) leave()
                    true
                }
                else -> false
            }
        }
        val prior=rail.onFocusChangeListener
        rail.setOnFocusChangeListener { v,f ->
            if (f) hide()
            prior?.onFocusChange(v,f)
        }
    }
    private var openedOnInfo=false
    fun startOnInformation() {
        // The root can still be in touch mode while setContentView is laying out.
        button.post {
            if (!button.isAttachedToWindow) return@post
            openedOnInfo=true
            button.requestFocusFromTouch()
        }
    }
    fun hide() {
        openedOnInfo=false
        if (!visible) return
        episodes.visibility=View.VISIBLE
        page?.scroll?.visibility=View.GONE
        button.background=tv.shape(tv.panel,12)
        update(false)
    }
    fun back():Boolean {
        if (!visible) return false
        if (button.hasFocus() && openedOnInfo) return false
        if (button.hasFocus()) leave() else button.requestFocus()
        return true
    }
}
