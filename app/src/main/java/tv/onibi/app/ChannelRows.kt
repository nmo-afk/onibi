package tv.onibi.app

import android.content.Context
import android.graphics.Rect
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal data class NowNext(val current: XtreamProgramme?,val next: XtreamProgramme?) {
    fun label() = listOfNotNull(current?.let { "Now  ·  ${it.title}" },next?.let { "Next  ·  ${it.title}" }).joinToString("\n")
}

internal fun GuideStore.nowNext(c: XtreamChannel,now: Long): NowNext {
    val shift=rules.offset(c)
    val raw=now-shift
    val shows=window(c,raw,raw+21600)
    val current=shows.firstOrNull { it.start<=raw && it.end>raw }
    return NowNext(current?.shift(shift),shows.firstOrNull { it.start>raw && it.start>=(current?.end ?: raw) }?.shift(shift))
}

internal object StationBadge {
    private val fills=intArrayOf(0xff274965.toInt(),0xff5d3963.toInt(),0xff23535a.toInt(),
        0xff603848.toInt(),0xff484370.toInt(),0xff405038.toInt())
    fun color(c: XtreamChannel) = fills[Math.floorMod(c.id.hashCode(),fills.size)]
    fun text(c: XtreamChannel): String {
        val words = searchText(c.name).split(' ').filter { it.isNotEmpty() }
        return (if (words.size>1) words.take(2).joinToString("") { it.take(1) }
            else words.firstOrNull()?.take(3)).orEmpty().uppercase().ifBlank { "TV" }
    }
}

internal class ChannelRow(context: Context,private val tv: TvStyle,val station: XtreamChannel,
                          private val favourite: Boolean): LinearLayout(context) {
    private val badge=tv.label(StationBadge.text(station),15,tv.text,true)
    private val logo=ImageView(context)
    private val info=tv.label("",14,tv.muted)
    private val title=listOfNotNull(if (favourite) "★" else null,station.number?.take(8),station.name).joinToString("   ")
    init {
        orientation=HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        setPadding(tv.dp(13),tv.dp(9),tv.dp(13),tv.dp(9))
        val tile=android.widget.FrameLayout(context)
        badge.gravity=Gravity.CENTER
        tile.background=tv.shape(StationBadge.color(station),8)
        tile.addView(badge,android.widget.FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
        logo.scaleType=ImageView.ScaleType.FIT_CENTER
        tile.addView(logo,android.widget.FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
        addView(tile,LayoutParams(tv.dp(61),tv.dp(44)).apply { marginEnd=tv.dp(15) })
        val labels=tv.column()
        labels.addView(tv.label(title,17,tv.text,true).apply {
            maxLines=1
            ellipsize=TextUtils.TruncateAt.END
        })
        info.maxLines=1
        info.ellipsize=TextUtils.TruncateAt.END
        labels.addView(info,LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply { topMargin=tv.dp(4) })
        addView(labels,LayoutParams(0,WRAP_CONTENT,1f))
        if (station.archiveDays>0) addView(tv.label("Replay  ${station.archiveDays}d",13,tv.accent,true),
            LayoutParams(WRAP_CONTENT,WRAP_CONTENT).apply { marginStart=tv.dp(12) })
        background=tv.shape(tv.panel,11)
        foreground=android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused),tv.shape(android.graphics.Color.TRANSPARENT,11,0xffffd476.toInt(),3))
        }
        setOnFocusChangeListener { _,focused ->
            background=tv.shape(if (focused) 0xff453657.toInt() else tv.panel,11)
        }
        bind(null)
    }
    fun bind(data: NowNext?) {
        info.text=data?.label()?.replace("\n","     ·     ")?.takeIf { it.isNotBlank() } ?: "Live TV  ·  No saved listing"
        contentDescription="$title. ${info.text}"
    }
    fun picture(enabled: Boolean) {
        val image=if (enabled) StationLogos.cached(station) else null
        badge.visibility=if (image==null) View.VISIBLE else View.INVISIBLE
        logo.setImageBitmap(image)
    }
}

/** One page of labels comes from SQLite. Images are optional and only requested for visible rows. */
internal class ChannelRows(private val scroll: ScrollView,private val rows: List<ChannelRow>,
                           private val scope: String,private val origin: String) {
    private val app=scroll.context.applicationContext
    private val pool=Executors.newSingleThreadExecutor()
    private var pending: Future<*>?=null
    private var generation=0
    private var active=false
    private var logos=false
    private var paused=false
    private val visible=Rect()
    private val loadPictures=Runnable {
        if (!active || !logos || paused) return@Runnable
        val page=rows.filter { it.station.logo!=null && it.getLocalVisibleRect(visible) }
        val token=generation
        pending?.cancel(true)
        pending=pool.submit {
            for (row in page) {
                if (Thread.currentThread().isInterrupted) break
                try {
                    if (StationLogos.load(app,scope,row.station,origin)) scroll.post {
                        if (active && token==generation) row.picture(true)
                    }
                } catch (_: ProviderPause) {
                    scroll.post { paused=true }
                    break
                } catch (_: InterruptedException) { break }
                catch (_: Exception) { /* Keep the initials. */ }
            }
        }
    }
    private val refresh=object: Runnable {
        override fun run() {
            if (!active) return
            val token=generation
            pool.execute {
                val data=runCatching {
                    GuideStore(app,scope).use { store ->
                        val now=epochNow()
                        rows.map {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            store.nowNext(it.station,now)
                        }
                    }
                }.getOrNull() ?: return@execute
                scroll.post {
                    if (active && token==generation) rows.forEachIndexed { i,row -> row.bind(data[i]) }
                }
            }
            scroll.postDelayed(this,60_000)
        }
    }
    private fun schedulePictures() {
        scroll.removeCallbacks(loadPictures)
        if (logos && active && !paused) scroll.postDelayed(loadPictures,250)
    }
    fun start() {
        if (active) return
        active=true
        logos=app.getSharedPreferences("guide_$scope",Context.MODE_PRIVATE).getBoolean("logos",true)
        rows.forEach { it.picture(logos) }
        scroll.setOnScrollChangeListener { _,_,_,_,_ -> schedulePictures() }
        scroll.post(refresh)
        schedulePictures()
    }
    fun stop() {
        active=false
        generation++
        pending?.cancel(true)
        scroll.setOnScrollChangeListener(null as View.OnScrollChangeListener?)
        scroll.removeCallbacks(refresh)
        scroll.removeCallbacks(loadPictures)
    }
    fun close() {
        stop()
        pool.shutdownNow()
    }
}
