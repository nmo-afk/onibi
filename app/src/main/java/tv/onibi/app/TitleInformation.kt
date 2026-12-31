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

/** Lazy information panel shared by series and films. Each poster uses its own title identity. */
internal class TitleInformation(private val host: Activity,private val tv: TvStyle,
                                private var item: MediaItem,private val film: Boolean=false) {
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
        picture.addView(TmdbArtworkView(host,Artwork.spotlight(m),ArtRole.SPOTLIGHT),FrameLayout.LayoutParams(-1,-1))
        marks.draw(tv,banner,m)
        watch.visibility=if (m.canMark()) View.VISIBLE else View.GONE
    }
    private fun metadata(m:MediaItem)=listOfNotNull(m.year?.toString(),m.subtitle,m.network,m.animeFormat,
        m.total?.let { "$it episodes" },m.language,m.certificate,m.rating?.let { String.format(Locale.ROOT,"★ %.1f",it) },
        m.tags.joinToString(" · ")).distinct().filter(String::isNotBlank).joinToString("   ·   ")
    private fun action(b:TextView,key:String,click:()->Unit) {
        b.tag="detail:$key"
        b.isFocusable=true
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
        banner.addView(picture,FrameLayout.LayoutParams(-1,-1))
        banner.addView(tv.label(item.title,if (film) 30 else 21,tv.text,true).apply {
            setBackgroundColor(0x99070b16.toInt())
            setPadding(tv.dp(15),tv.dp(10),tv.dp(15),tv.dp(10))
        },FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        column.addView(banner,LinearLayout.LayoutParams(-1,tv.dp(if (film) 230 else 124)))
        column.addView(meta,space(9))
        if (film) {
            action(tv.control(if (item.progressPercent!=null) "Resume" else "Play",primary=true),"play") { play(false) }
            action(tv.control("Choose Source"),"manual") { play(true) }
        }
        action(tv.control("Add / Remove from Watchlist"),"watchlist") { WatchActions.chooseList(host,item) }
        action(watch,"watched") {
            WatchActions.toggle(host,item,done) {
                if (scroll.isAttachedToWindow) {
                    val fresh=CardMarks(host)
                    done=fresh.state(item)?.watched==true
                    watch.text=WatchActions.label(done)
                    fresh.draw(tv,banner,item)
                }
            }
        }
        column.addView(actions,space(12))
        column.addView(synopsis,space(12))
        column.addView(related,space(16))
        paint()
        scroll.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewDetachedFromWindow(v:View) { job?.cancel(true); waiting=null }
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
            related.removeAllViews()
            val title=tv.label("Related titles",20,tv.text,true)
            val plot=tv.label("",14,tv.muted).apply { maxLines=3; ellipsize=android.text.TextUtils.TruncateAt.END }
            val row=tv.row()
            related.addView(title)
            related.addView(plot,space(4))
            related.addView(HorizontalScrollView(host).apply { addView(row); isHorizontalScrollBarEnabled=false },space(8))
            fun turn(label:String,n:Int) {
                row.addView(tv.control(label).apply {
                    isFocusable=true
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
                shell.addView(TmdbArtworkView(host,Artwork.forItem(m,false)),FrameLayout.LayoutParams(-1,-1))
                shell.setOnClickListener { host.openTitlePage(m) }
                marks.draw(tv,shell,m)
                shell.setOnFocusChangeListener { _,active ->
                    if (active) {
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
    fun mount(rail:View,width:Int) {
        val side=tv.column()
        side.addView(button,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=tv.dp(8) })
        side.addView(rail,LinearLayout.LayoutParams(-1,0,1f))
        body.addView(side,LinearLayout.LayoutParams(tv.dp(width),-1).apply { marginEnd=tv.dp(14) })
        body.addView(episodes,LinearLayout.LayoutParams(0,-1,1f))
        button.setOnClickListener {
            episodes.visibility=View.GONE
            val info=page ?: TitleInformation(host,tv,media()).also {
                page=it
                body.addView(it.scroll,LinearLayout.LayoutParams(0,-1,1f))
            }
            info.scroll.visibility=View.VISIBLE
            info.enter()
        }
        button.setOnKeyListener { _,key,event ->
            when (key) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) button.performClick()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action==KeyEvent.ACTION_DOWN) { hide(); rail.requestFocus() }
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
    fun hide() {
        page?.scroll?.visibility=View.GONE
        episodes.visibility=View.VISIBLE
    }
    fun back():Boolean {
        if (!visible) return false
        hide()
        button.requestFocus()
        return true
    }
}
