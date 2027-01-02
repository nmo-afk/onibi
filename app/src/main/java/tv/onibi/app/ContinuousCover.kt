package tv.onibi.app

import android.content.res.Resources
import android.graphics.*
import android.graphics.drawable.Drawable

/** Twelve original illustrations share one decoded sheet per open Live TV grid.
 * The artwork is present from the first frame, even on a cold, offline start. */
internal class ContinuousCover(private val sheet:Bitmap, title:String, group:String):Drawable() {
    private val seed=searchText(title).hashCode()
    private val cell=theme(title,group)
    private val source=Rect()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=Color.WHITE
        typeface=Typeface.create("sans-serif-black",Typeface.BOLD)
        textAlign=Paint.Align.CENTER
        setShadowLayer(5f,0f,2f,0xdd000000.toInt())
    }
    private val badge=when (cell) {
        1 -> date.find(title)?.value
        2 -> number.find(title)?.value?.let { "Vol. $it" }
        0 -> decade.find(title)?.value
        else -> null
    }

    init {
        val palette=Math.floorMod(seed,6)
        val matrix=ColorMatrix().apply {
            when(palette) {
                1 -> setScale(.78f,.93f,1.19f,1f)
                2 -> setScale(1.13f,.90f,.74f,1f)
                3 -> setScale(.93f,1.08f,.91f,1f)
                4 -> setSaturation(.74f)
                5 -> setScale(1.1f,.78f,1.18f,1f)
            }
        }
        paint.colorFilter=ColorMatrixColorFilter(matrix)
    }

    override fun onBoundsChange(b:Rect) {
        if (b.isEmpty) return
        val w=sheet.width/4
        val h=sheet.height/3
        val x=cell%4*w
        val y=cell/4*h
        val scale=minOf((w-4f)/b.width(),(h-4f)/b.height())
        val sw=(scale*b.width()).toInt().coerceAtLeast(1)
        val sh=(scale*b.height()).toInt().coerceAtLeast(1)
        val top=y+(h-sh)*2/5
        source.set(x+(w-sw)/2,top,x+(w-sw)/2+sw,top+sh)
        label.textSize=b.width()*.23f
    }
    override fun draw(canvas:Canvas) {
        val b=bounds
        canvas.save()
        if (seed and 1!=0) canvas.scale(-1f,1f,b.exactCenterX(),b.exactCenterY())
        canvas.drawBitmap(sheet,source,b,paint)
        canvas.restore()
        badge?.let { canvas.drawText(it,b.exactCenterX(),b.top+b.height()*.62f,label) }
    }
    override fun setAlpha(value:Int) { paint.alpha=value; label.alpha=value; invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
    companion object {
        private val date=Regex("""\b(?:19|20)\d\d\b""")
        private val number=Regex("""\d{1,2}$""")
        private val decade=Regex("""(?i)\b(?:19|20)?\d0s\b""")
        fun decode(resources:Resources):Bitmap=BitmapFactory.decodeResource(resources,R.raw.continuous_covers,
            BitmapFactory.Options().apply { inScaled=false; inPreferredConfig=Bitmap.Config.RGB_565 })
        fun theme(title:String,group:String):Int {
            fun choose(s:String)=when {
                listOf("christmas","xmas","holiday","navidad").any(s::contains) -> 6
                decade.containsMatchIn(s) || "retro" in s -> 0
                "box office" in s || "premiere" in s -> 1
                "all time best" in s || "award" in s || "oscar" in s -> 2
                "anime" in s || "manga" in s -> 4
                listOf("kids","cartoon","songs","nursery","cocomelon","children","toddler").any(s::contains) -> 5
                listOf("horror","scary","haunted","halloween","terror","thriller").any(s::contains) -> 7
                listOf("stand up","comedy","music","concert","karaoke").any(s::contains) -> 3
                listOf("action","adventure","martial arts","war movies").any(s::contains) -> 8
                listOf("wrestling","aew","wwe","boxing","ufc","sport").any(s::contains) -> 9
                listOf("movie","cinema","film","cine ").any(s::contains) -> 10
                else -> null
            }
            val key=searchText(title)
            return choose(key) ?: choose(searchText(group)) ?: listOf(1,2,10,11)[Math.floorMod(key.hashCode(),4)]
        }
    }
}
