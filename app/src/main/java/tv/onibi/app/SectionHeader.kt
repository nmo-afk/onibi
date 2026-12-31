package tv.onibi.app

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.*
import android.widget.*

/** The version always belongs to the installed APK, including builds produced by Actions. */
internal fun TvStyle.wordmark(size:Int=23)=column().apply {
    gravity=Gravity.CENTER_HORIZONTAL
    addView(label("ONIBI",size,text,true).apply { letterSpacing=.17f })
    addView(label(BuildConfig.VERSION_NAME,9,muted).apply { tag="installed:version"; setSingleLine() })
}

private class SectionIcon(private val key:String):Drawable() {
    val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE; strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND; strokeWidth=1.8f
    }
    private val line=Path()
    override fun draw(c:Canvas) {
        c.save()
        c.translate(bounds.left.toFloat(),bounds.top.toFloat())
        c.scale(bounds.width()/24f,bounds.height()/24f)
        val p=pen
        when(key) {
            "tv" -> {
                c.drawRoundRect(2f,4f,22f,17f,2.5f,2.5f,p)
                c.drawLine(8f,20f,16f,20f,p)
                c.drawLine(12f,17f,12f,20f,p)
            }
            "movies" -> {
                c.drawRoundRect(2f,4f,22f,20f,2f,2f,p)
                c.drawLine(2f,9f,22f,9f,p)
                for (x in 4..16 step 6) c.drawLine(x.toFloat(),9f,x+3f,4f,p)
                c.drawLine(9f,13f,15f,13f,p)
            }
            "live" -> {
                c.drawCircle(12f,12f,2f,p)
                for(r in listOf(6f,10f)) for (a in listOf(-45f,135f))
                    c.drawArc(12-r,12-r,12+r,12+r,a,90f,false,p)
            }
            "more" -> {
                c.drawCircle(12f,12f,3f,p)
                c.drawCircle(12f,12f,7.4f,p)
                p.strokeWidth=3.3f
                repeat(8) { c.drawLine(12f,3f,12f,2f,p); c.rotate(45f,12f,12f) }
                p.strokeWidth=1.8f
            }
            else -> { // A four-point sparkle and a smaller glint.
                line.reset()
                line.moveTo(10f,3f)
                line.quadTo(11f,12f,19f,13f); line.quadTo(11f,14f,10f,22f)
                line.quadTo(9f,14f,1.5f,13f); line.quadTo(9f,12f,10f,3f)
                c.drawPath(line,p)
                c.drawLine(19f,2f,19f,8f,p); c.drawLine(16f,5f,22f,5f,p)
            }
        }
        c.restore()
    }
    override fun setAlpha(alpha:Int) { pen.alpha=alpha }
    override fun setColorFilter(filter:ColorFilter?) { pen.colorFilter=filter }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}

internal fun sectionControls(host:Activity,tv:TvStyle,active:String,select:(String,Boolean)->Unit):List<TextView> {
    val sections=DemoCatalog.sections.associate { it.id to it.label.substringBefore(" ·") }+
        linkedMapOf("live" to "Live TV","more" to "More")
    val buttons=sections.map { (key,name) ->
        val icon=SectionIcon(key).apply { setBounds(0,0,tv.dp(26),tv.dp(26));pen.color=if(key==active) tv.accent else tv.text }
        tv.control("",key==active).apply {
            id=View.generateViewId()
            tag="nav:$key"
            contentDescription=name
            isFocusable=true
            isFocusableInTouchMode=true
            minWidth=tv.dp(54); minHeight=tv.dp(44)
            setPadding(tv.dp(14),0,tv.dp(14),0)
            setSingleLine()
            setCompoundDrawables(icon,null,null,null)
            val activate=Runnable {
                if (isAttachedToWindow && isFocused && host.hasWindowFocus() && !host.isDestroyed && !host.isFinishing)
                    select(key,true)
            }
            setOnFocusChangeListener { _,focused ->
                removeCallbacks(activate)
                val expand=focused && key!="more"
                text=if (expand) name else ""
                compoundDrawablePadding=if (expand) tv.dp(9) else 0
                icon.pen.color=when { focused -> tv.background; key==active -> tv.accent; else -> tv.text }
                icon.invalidateSelf()
                if (expand && key!=active) postDelayed(activate,170)
            }
            setOnClickListener { removeCallbacks(activate); select(key,false) }
        }
    }
    val live=buttons[buttons.lastIndex-1]
    val gear=buttons.last()
    var armed:Long?=null
    live.setOnKeyListener { _,key,e ->
        if (key!=KeyEvent.KEYCODE_DPAD_RIGHT) {
            armed=null
            false
        } else {
            if (e.action==KeyEvent.ACTION_DOWN && e.repeatCount==0) {
                val previous=armed
                if (previous!=null && e.eventTime-previous in 1..900) {
                    armed=null
                    gear.requestFocus()
                } else armed=e.eventTime
            }
            true
        }
    }
    buttons.forEachIndexed { i,b ->
        b.nextFocusLeftId=buttons[(i-1).coerceAtLeast(0)].id
        b.nextFocusRightId=buttons[(i+1).coerceAtMost(buttons.lastIndex)].id
    }
    return buttons
}

internal fun TvStyle.addSections(row:LinearLayout,buttons:List<TextView>) {
    buttons.forEachIndexed { index,b ->
        row.addView(b,wrap().apply { marginStart=dp(if(index==buttons.lastIndex) 28 else 8) })
    }
}
