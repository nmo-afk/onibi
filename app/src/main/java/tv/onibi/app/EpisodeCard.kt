package tv.onibi.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.net.URI

internal class EpisodeDisplay(context: Context) {
    private val prefs=context.getSharedPreferences("onibi_settings",Context.MODE_PRIVATE)
    val artwork=prefs.getBoolean("episodes_art",true)
    val synopsis=prefs.getBoolean("episodes_description",true)
    val hideSpoilers=prefs.getBoolean("episodes_spoilers",false)
    val markers=prefs.getBoolean("episodes_markers",true)
    val bar=prefs.getBoolean("episodes_bar",true)
    val autoFocus=prefs.getBoolean("episodes_position",true)
    val followSeason=prefs.getBoolean("episodes_preview",true)
    val showSpecials=prefs.getBoolean("episodes_specials",true)
    val railWidth=prefs.getInt("episodes_rail",154).coerceIn(120,190)
    val height=prefs.getInt("episodes_height",112).coerceIn(80,146)
    val lines=if (height>=134) 4 else if (height>=108) 3 else 1
    companion object {
        val flags=linkedMapOf(
            "episodes_position" to ("Open at my current episode" to true),
            "episodes_preview" to ("Preview a season when highlighted" to true),
            "episodes_art" to ("Show thumbnails" to true),
            "episodes_description" to ("Show synopses" to true),
            "episodes_spoilers" to ("Hide unwatched titles, pictures and plots" to false),
            "episodes_markers" to ("Show status icons" to true),
            "episodes_bar" to ("Show resume bars" to true),
            "episodes_specials" to ("Include TV specials" to true)
        )
    }
}

/** Date-only TMDb values must not shift a day when the device is west of UTC. */
internal fun episodeDate(value: String?): java.time.LocalDate? {
    if (value.isNullOrBlank()) return null
    return instantMillis(value)?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate() }
        ?: runCatching { java.time.LocalDate.parse(value) }.getOrNull()
}

internal fun java.time.LocalDate.airLabel(): String =
    format(java.time.format.DateTimeFormatter.ofPattern("MMM d, uuuu",java.util.Locale.getDefault()))

/** UI data only. The source picker always receives the original catalogue entry. */
internal data class EpisodeLine(
    val key: String,val number: Int,val name: String,val season: Int?=null,
    val plot: String?=null,val still: String?=null,val fallback: String?=null,
    val percent: Double?=null,val watched: Boolean=false,val upcoming: Boolean=false,
    val current: Boolean=false,val resumeMs: Long=0L,val airDate: java.time.LocalDate?=null
) {
    val progress=percent?.takeIf { it.isFinite() && it>0 && it<95 }?.toInt()?.coerceAtLeast(1)
    val code=if (season==null) "Episode $number" else "S$season  E$number"
    val state get() = when {
        upcoming -> airDate?.airLabel() ?: "Upcoming"
        progress!=null -> "Resume  $progress%"
        resumeMs>0 -> "Resume  ${playbackTime(resumeMs)}"
        watched -> "Watched"
        current -> "Up next"
        else -> ""
    }
    fun concealed(settings: EpisodeDisplay)=settings.hideSpoilers && !watched
}

/** Only public images. Anime streaming metadata may contain a separate CDN thumbnail.
 * Keep it out of the general artwork allowlist and never accept a playback URL. */
internal fun animeStill(raw: String?): URI? {
    Artwork.address(raw)?.let { return it }
    if (raw==null || raw.length !in 12..512) return null
    val uri=runCatching { URI(raw) }.getOrNull() ?: return null
    if (uri.host=="artworks.thetvdb.com") return uri.takeIf {
        it.scheme=="https" && it.port in listOf(-1,443) && it.rawUserInfo==null &&
            it.rawFragment==null && it.rawQuery==null && it.rawPath==it.normalize().rawPath &&
            Regex("""/banners/(?:episodes|v4/episode)/[A-Za-z0-9_./-]+\.(?:jpg|jpeg|png|webp)""").matches(it.rawPath)
    }
    return uri.takeIf {
        it.scheme=="https" && it.host in setOf("img1.ak.crunchyroll.com","img1.crunchyroll.com","imgsrv.crunchyroll.com") &&
            it.port in listOf(-1,443) && it.rawUserInfo==null && it.rawQuery==null && it.rawFragment==null &&
            it.rawPath==it.normalize().rawPath && imagePath.matches(it.rawPath.orEmpty())
    }
}
private val imagePath=Regex("""/(?:i/spire|cdn|poster|thumbnail)/[A-Za-z0-9_./-]+\.(?:jpg|jpeg|webp|png)""",RegexOption.IGNORE_CASE)

/** Draw the same status at any display density, even over an unavailable image. */
internal class EpisodeMarker(context: Context): View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
    }
    private val arc=RectF(5f,5f,27f,27f)
    private val check=Path().apply { moveTo(9f,16f); lineTo(14f,21f); lineTo(23f,11f) }
    private val play=Path().apply { moveTo(13f,10f); lineTo(22f,16f); lineTo(13f,22f); close() }
    var entry: EpisodeLine?=null
        set(value) { field=value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val row=entry ?: return
        canvas.save()
        canvas.scale(width/32f,height/32f)
        paint.style=Paint.Style.FILL
        paint.color=0xee120e1b.toInt()
        canvas.drawCircle(16f,16f,15.5f,paint)
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=2.5f
        paint.color=0xffe5d5ff.toInt()
        when {
            row.upcoming -> {
                canvas.drawCircle(16f,16f,10f,paint)
                canvas.drawLine(16f,10f,16f,16f,paint)
                canvas.drawLine(16f,16f,20f,18f,paint)
            }
            row.progress!=null -> {
                paint.color=0xff554761.toInt()
                canvas.drawOval(arc,paint)
                paint.color=0xffffd476.toInt()
                canvas.drawArc(arc,-90f,row.progress*3.6f,false,paint)
            }
            row.watched -> {
                paint.color=0xff99efcf.toInt()
                canvas.drawPath(check,paint)
            }
            else -> { paint.style=Paint.Style.FILL; canvas.drawPath(play,paint) }
        }
        canvas.restore()
    }
}

/** Recycled by the TV season lists, provider files and the AniList browser. */
internal class EpisodeCard(context: Context,private val tv: TvStyle,private val options: EpisodeDisplay):
    LinearLayout(context) {
    private val picture=FrameLayout(context)
    private val artLayer=FrameLayout(context)
    private val index=tv.label("",22,tv.muted,true).apply { gravity=Gravity.CENTER }
    private val marker=EpisodeMarker(context)
    private val progressBar=View(context).apply { setBackgroundColor(0xffffd476.toInt()) }
    private val textArea=tv.column()
    private val heading=tv.label("",if (options.height<100) 16 else 18,tv.text,true)
    private val meta=tv.label("",13,tv.accent,true)
    private val plot=tv.label("",14,tv.muted)
    private val imageHeight=options.height-16
    private val imageWidth=minOf(imageHeight*16/9,resources.configuration.screenWidthDp/4)
    private var lastImage: Artwork?=null

    init {
        orientation=HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        layoutParams=AbsListView.LayoutParams(-1,tv.dp(options.height))
        setPadding(tv.dp(9),tv.dp(8),tv.dp(14),tv.dp(8))
        background=StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected),tv.shape(0xff372d47.toInt(),12,0xffffd476.toInt(),3))
            addState(intArrayOf(android.R.attr.state_pressed),tv.shape(tv.panel,12,tv.accent,2))
            addState(intArrayOf(),tv.shape(0xff211b2d.toInt(),12))
        }
        tv.outlineClip(picture,8)
        picture.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff4b3c63.toInt(),0xff181124.toInt())).apply { cornerRadius=tv.dp(8).toFloat() }
        if (options.artwork) {
            picture.addView(index,FrameLayout.LayoutParams(-1,-1))
            picture.addView(artLayer,FrameLayout.LayoutParams(-1,-1))
            addView(picture,LayoutParams(tv.dp(imageWidth),tv.dp(imageHeight)).apply { marginEnd=tv.dp(15) })
            picture.addView(marker,FrameLayout.LayoutParams(tv.dp(30),tv.dp(30),Gravity.TOP or Gravity.END).apply {
                topMargin=tv.dp(5); marginEnd=tv.dp(5)
            })
            picture.addView(progressBar,FrameLayout.LayoutParams(0,tv.dp(4),Gravity.BOTTOM or Gravity.START))
        } else if (options.markers) addView(marker,LayoutParams(tv.dp(30),tv.dp(30)).apply { marginEnd=tv.dp(10) })
        for (label in listOf(meta,heading,plot)) {
            label.maxLines=if (label===plot) options.lines else 1
            label.ellipsize=TextUtils.TruncateAt.END
            textArea.addView(label,LayoutParams(-1,-2).apply {
                if (label!==meta) topMargin=tv.dp(if (options.height<100) 1 else 3)
            })
        }
        addView(textArea,LayoutParams(0,-2,1f))
        if (!options.artwork && options.bar) textArea.addView(progressBar,LayoutParams(0,tv.dp(3)).apply { topMargin=tv.dp(3) })
    }

    fun bind(line: EpisodeLine) {
        val concealed=line.concealed(options)
        val name=if (concealed) "Episode ${line.number}" else line.name.ifBlank { "Episode ${line.number}" }
        val desc=line.plot?.takeIf { !concealed && options.synopsis && it.isNotBlank() }
        heading.text=name
        plot.text=desc
        plot.visibility=if (desc!=null) VISIBLE else GONE
        meta.text=listOf(line.code,line.state).filter { it.isNotBlank() }.joinToString("   ·   ")
        meta.setTextColor(when {
            line.upcoming -> tv.muted
            line.progress!=null || line.resumeMs>0 -> 0xffffd476.toInt()
            line.watched -> 0xff99efcf.toInt()
            else -> tv.accent
        })
        alpha=if (line.upcoming) .70f else 1f
        if (options.artwork) {
            index.text="E${line.number}"
            val still=when {
                concealed -> null
                line.season==null -> animeStill(line.still)
                else -> Artwork.address(line.still)
            }
            val art=Artwork(still,if (concealed) null else Artwork.address(line.fallback))
            if (lastImage!=art) {
                artLayer.removeAllViews()
                if (art.choices.isNotEmpty()) artLayer.addView(TmdbArtworkView(context,art),FrameLayout.LayoutParams(-1,-1))
                lastImage=art
            }
        }
        marker.entry=line
        marker.visibility=if (options.markers && line.state.isNotBlank()) VISIBLE else GONE
        if (options.bar && line.progress!=null && !line.upcoming) {
            progressBar.visibility=VISIBLE
            val trackWidth=if (options.artwork) imageWidth else minOf(320,resources.configuration.screenWidthDp/3)
            progressBar.layoutParams=progressBar.layoutParams.apply {
                this.width=tv.dp(trackWidth)*line.progress/100
            }
        } else progressBar.visibility=GONE
        tag=line.key
        contentDescription=listOfNotNull(line.code,name,line.state,desc).filter { it.isNotBlank() }.joinToString(", ")
    }
}
