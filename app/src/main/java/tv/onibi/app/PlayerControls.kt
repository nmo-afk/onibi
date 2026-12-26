package tv.onibi.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.graphics.PathParser
import java.util.Locale

/** Transport glyphs are in a 24-unit viewport. Only the focused button gets a filled background. */
internal enum class PlayerAction(val label: String,fill: String="",stroke: String="") {
    PLAY("Play","M6 3.9 Q6 2.8 7.2 3.45 L20 11.2 Q21.2 12 20 12.8 L7.2 20.55 Q6 21.2 6 20.1 Z"),
    PAUSE("Pause","M5 4 H10 V20 H5 Z M14 4 H19 V20 H14 Z"),
    STOP("Stop","M6 4 H18 Q20 4 20 6 V18 Q20 20 18 20 H6 Q4 20 4 18 V6 Q4 4 6 4"),
    NEXT("Next Episode","M4 4 L16 12 L4 20 Z M16.5 4 H20 V20 H16.5 Z"),
    RESTART("Restart","M20 4 L8 12 L20 20 Z M4 4 H7.5 V20 H4 Z"),
    REPLAY("Replay","M10 7 L15 5 L10 1 Z M10 9 L16 12 L10 15 Z",
        "M12 5 C1 4 1 21 12 21 C20 21 23 13 19 8"),
    BACKWARD("Rewind","M4 6 L10 1 V11 Z","M6 6 C20 1 24 16 16 20 C13 22 8 22 5 18"),
    FORWARD("Fast forward","M20 6 L14 1 V11 Z","M18 6 C4 1 0 16 8 20 C11 22 16 22 19 18"),
    SOUND("Audio","M2 9 H6 L12 4 V20 L6 15 H2 Z",
        "M15 9 Q18 12 15 15 M18 5 Q25 12 18 19"),
    TEXT("Subtitles","M3 4 H21 Q23 4 23 6 V16 Q23 18 21 18 H12 L6 22 V18 H3 Q1 18 1 16 V6 Q1 4 3 4 "+
        "M4 9 V11 H8 V9 Z M10 9 V11 H20 V9 Z M4 13 V15 H14 V13 Z M16 13 V15 H20 V13 Z"),
    SPEED("Speed", "M10 14 L17 7 L13.5 16 Q10 18 10 14",
        "M3.6 18 C-2 4 15 -2 21 9 Q23 13 20.4 18 H3.6 M6 12 H7 M9 7 L9.5 8"),
    SOURCE("Source",stroke="M3 7 H17 M15 4 L18 7 L15 10 M21 17 H7 M9 14 L6 17 L9 20"),
    INFO("Info","M11 10 H13 V18 H11 Z M11 6 H13 V8 H11 Z",
        "M12 2.7 A9.3 9.3 0 1 1 11.99 2.7 Z"),
    MORE("More"),
    CHANNELS("Channels",stroke="M3 5 H4 M8 5 H21 M3 12 H4 M8 12 H21 M3 19 H4 M8 19 H21"),
    PREVIOUS("Previous","M4 4 H7.5 V20 H4 Z M20 4 L8 12 L20 20 Z");

    private val filled: Path?=if (fill.isEmpty()) null else PathParser.createPathFromPathData(fill)?.apply {
        fillType=Path.FillType.EVEN_ODD
    }
    private val outline: Path?=if (stroke.isEmpty()) null else PathParser.createPathFromPathData(stroke)
    fun draw(canvas: Canvas,paint: Paint,step: Int) {
        paint.style=Paint.Style.FILL
        filled?.let { canvas.drawPath(it,paint) }
        if (this==MORE) for (x in 5..19 step 7) canvas.drawCircle(x.toFloat(),12f,2f,paint)
        outline?.let {
            paint.style=Paint.Style.STROKE
            paint.strokeWidth=2f
            canvas.drawPath(it,paint)
        }
        if (this==BACKWARD || this==FORWARD) {
            paint.style=Paint.Style.FILL
            paint.textSize=8.5f
            canvas.drawText(step.toString(),12f,16.5f,paint)
        }
    }
}

internal class PlayerButton(private val tv: TvStyle,initial: PlayerAction,private val seconds: Int):
    ImageButton(tv.context,null,0) {
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=Paint.Align.CENTER
        typeface=Typeface.DEFAULT_BOLD
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
    }
    var action=initial
        set(value) {
            if (field==value) return
            field=value
            describe()
            invalidate()
        }
    private var language=""
    val title get()=when (action) {
        PlayerAction.FORWARD,PlayerAction.BACKWARD -> "${action.label} $seconds seconds"
        else -> action.label
    }
    private fun describe() { contentDescription=if (language.isEmpty()) title else "$title  $language" }
    fun track(tag: String?) {
        val code=tag.orEmpty().substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        val label=if (code.length in 2..3 && code!="und" && code.all { it in 'a'..'z' })
            code.uppercase(Locale.ROOT) else ""
        if (language==label) return
        language=label
        describe()
        invalidate()
    }

    init {
        background=null
        stateListAnimator=null
        defaultFocusHighlightEnabled=false
        isFocusable=true
        isFocusableInTouchMode=true
        setPadding(0,0,0,0)
        describe()
    }
    override fun onDraw(canvas: Canvas) {
        val d=minOf(height,width).toFloat()
        if (d<=0) return
        val cx=width/2f
        val cy=height/2f
        val focused=isFocused
        ink.style=Paint.Style.FILL
        ink.clearShadowLayer()
        if (focused) {
            ink.color=tv.accent
            canvas.drawCircle(cx,cy,d*.48f,ink)
        } else ink.setShadowLayer(d*.048f,0f,d*.018f,0xb0000000.toInt())
        ink.color=if (focused) tv.background else Color.WHITE
        val scale=d*(if (language.isEmpty()) .59f else .5f)/24f
        canvas.save()
        canvas.translate(cx,cy-if (language.isEmpty()) 0f else d*.085f)
        canvas.scale(scale,scale)
        canvas.translate(-12f,-12f)
        action.draw(canvas,ink,seconds)
        canvas.restore()
        if (language.isNotEmpty()) {
            ink.style=Paint.Style.FILL
            ink.textSize=d*.19f
            canvas.drawText(language,cx,cy+d*.29f,ink)
        }
    }
}

/** Two edge-aligned groups without a focusable spacer between them. */
internal class TransportRow(context: Context): LinearLayout(context) {
    var firstTool=0
    init {
        orientation=HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
        visibility=GONE
    }
    override fun onMeasure(widthMeasureSpec: Int,heightMeasureSpec: Int) {
        if (childCount>0) {
            val available=MeasureSpec.getSize(widthMeasureSpec)
            val slot=minOf((resources.displayMetrics.density*59).toInt(),available/childCount)
            for (i in 0 until childCount) {
                val p=getChildAt(i).layoutParams as LayoutParams
                p.width=slot
                p.marginStart=if (i==firstTool) available-slot*childCount else 0
            }
        }
        super.onMeasure(widthMeasureSpec,heightMeasureSpec)
    }
}

/** Slim time rail with separate elapsed, loaded and remaining portions. */
internal class PlaybackTimeline(tv: TvStyle): View(tv.context) {
    private val density=resources.displayMetrics.density
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap=Paint.Cap.ROUND
        strokeWidth=density*3f
    }
    private val accent=tv.accent
    private var played=0f
    private var loaded=0f
    fun update(now: Long,buffered: Long,duration: Long) {
        if (duration<=0) return
        played=now.toFloat()/duration
        loaded=buffered.coerceIn(now,duration).toFloat()/duration
        invalidate()
    }
    override fun onDraw(canvas: Canvas) {
        val mid=height/2f
        val pad=4*density
        val span=(width-2*pad).coerceAtLeast(0f)
        fun line(amount: Float,color: Int) {
            fill.color=color
            canvas.drawLine(pad,mid,pad+amount*span,mid,fill)
        }
        line(1f,0x50ffffff)
        line(loaded,0x94ffffff.toInt())
        line(played,accent)
        canvas.drawCircle(pad+played*span,mid,pad,fill)
    }
}
