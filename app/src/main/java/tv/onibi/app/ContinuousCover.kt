package tv.onibi.app

import android.graphics.*
import android.graphics.drawable.Drawable
import java.util.Locale

/** Offline typesetting for a station. Never put an unrelated film or stock image behind a title. */
internal class ContinuousCover(title:String,id:String):Drawable() {
    private val seed=("$title/$id").hashCode().let { it xor (it ushr 16) }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create("sans-serif-black",Typeface.BOLD)
        textAlign=Paint.Align.CENTER
        color=Color.WHITE
    }
    private val number=volume.find(title)?.groupValues?.get(1)?.takeIf {
        LiveDirectory.poster(XtreamChannel(id,title,null))==null
    }
    private val words=searchText(if (number!=null) title.replace(volume,"") else title)
        .removePrefix("the ").removePrefix("oneplay ").split(' ').filter { it.isNotBlank() }
    private val lettering=when {
        words.isEmpty() -> "24/7"
        words.size==1 -> words.first().take(3)
        else -> words.take(3).joinToString("") { it.take(1) }
    }.uppercase(Locale.ROOT)
    private val hue=Math.floorMod(seed*109,360).toFloat()
    private val offset=.15f+(seed ushr 8 and 255)/380f
    var logo=false
        set(value) { field=value; invalidateSelf() }

    override fun onBoundsChange(b:Rect) {
        if (b.isEmpty) return
        fun tone(shift:Float,s:Float,v:Float)=Color.HSVToColor(floatArrayOf((hue+shift)%360,s,v))
        paint.shader=LinearGradient(b.left.toFloat(),b.top.toFloat(),b.right.toFloat(),b.bottom.toFloat(),
            intArrayOf(tone(60f,.82f,.92f),tone(0f,.78f,.58f),0xff101125.toInt()),
            floatArrayOf(0f,.51f,1f),Shader.TileMode.CLAMP)
    }
    override fun draw(c:Canvas) {
        val b=bounds
        if (b.isEmpty) return
        val w=b.width().toFloat()
        val h=b.height().toFloat()
        val x=b.exactCenterX()
        c.drawRect(b,paint)
        c.save()
        c.clipRect(b)
        ink.style=Paint.Style.STROKE
        val pin=b.left+w*offset
        for (i in 0..6) {
            ink.color=if (i==4) 0x30070427 else 0x20ffffff
            ink.strokeWidth=w*(if (i==4) .14f else .012f)
            c.drawCircle(pin,b.top+h*.22f,w*(.20f+.095f*i),ink)
        }
        ink.style=Paint.Style.FILL
        ink.color=Color.WHITE
        if (!logo) {
            ink.textSize=w*.39f
            ink.textSize*=minOf(1f,w*.82f/ink.measureText(lettering).coerceAtLeast(1f))
            c.drawText(lettering,x,b.top+h*.42f-(ink.ascent()+ink.descent())/2,ink)
        }
        if (number!=null) {
            ink.textSize=w*.12f
            c.drawText("Nº $number",x,b.top+h*.11f,ink)
        }
        c.restore()
    }
    override fun setAlpha(value:Int) { paint.alpha=value; invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.OPAQUE
    companion object {
        private val volume=Regex("""(?i)(?<=\s)(\d{1,2})$""")
    }
}
