package tv.onibi.app

import android.graphics.*
import android.graphics.drawable.Drawable
import kotlin.math.abs

/** Shaders are built once per screen size, with no bitmap or animation loop. */
internal class OnibiBackdrop:Drawable() {
    private val paint=Paint(Paint.DITHER_FLAG)
    private var shades=emptyList<Shader>()
    override fun onBoundsChange(b: Rect) {
        if (b.isEmpty) return
        val w=b.width().toFloat()
        val h=b.height().toFloat()
        fun glow(x:Float,y:Float,r:Float,color:Int)=RadialGradient(x*w,y*h,r*w,
            color,color and 0xffffff,Shader.TileMode.CLAMP)
        shades=listOf(LinearGradient(0f,0f,w,h,intArrayOf(0xff191321.toInt(),0xff100e19.toInt(),
            0xff100c14.toInt()),null,Shader.TileMode.CLAMP),
            glow(.03f,.04f,.67f,0x542f508b),glow(.83f,-.1f,.54f,0x64502662),
            glow(1.04f,.54f,.36f,0x456f3341),glow(.37f,1.35f,.69f,0x45332063))
    }
    override fun draw(canvas:Canvas) {
        for (layer in shades) {
            paint.shader=layer
            canvas.drawRect(bounds,paint)
        }
    }
    override fun setAlpha(value:Int) { paint.alpha=value; invalidateSelf() }
    override fun setColorFilter(value:ColorFilter?) { paint.colorFilter=value; invalidateSelf() }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.OPAQUE
}

/** Fit the mark without stretching it. Extend a flat surrounding color to all four edges. */
internal class BrandArt(private val image:Bitmap):Drawable() {
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val area=Rect(0,0,image.width,image.height)
    private val dest=RectF()
    private var fill=Color.TRANSPARENT
    init {
        if (image.config!=Bitmap.Config.HARDWARE && image.width>8 && image.height>8) {
            val w=image.width
            val h=image.height
            val corner=image.getPixel(1,1)
            fun similar(c:Int)=Color.alpha(c)<28 && Color.alpha(corner)<28 ||
                abs(Color.red(c)-Color.red(corner))+abs(Color.green(c)-Color.green(corner))+
                    abs(Color.blue(c)-Color.blue(corner))+abs(Color.alpha(c)-Color.alpha(corner))<55
            if (similar(image.getPixel(w-2,1)) && similar(image.getPixel(w-2,h-2)) && similar(image.getPixel(1,h-2))) {
                fill=corner
                // Sample at bounded resolution. Pad back out to retain fine strokes.
                val step=maxOf(1,maxOf(w,h)/64)
                val r=Rect(w,h,0,0)
                for (y in 0 until h step step) for (x in 0 until w step step) {
                    if (!similar(image.getPixel(x,y))) {
                        r.left=minOf(r.left,x); r.right=maxOf(r.right,x+1)
                        r.top=minOf(r.top,y); r.bottom=maxOf(r.bottom,y+1)
                    }
                }
                if (r.width()>w/6 && r.height()>h/15) {
                    r.inset(-step*2,-step*2)
                    if (r.intersect(area)) area.set(r)
                }
            }
        }
    }
    override fun onBoundsChange(b:Rect) {
        val scale=minOf(b.width().toFloat()/area.width(),b.height().toFloat()/area.height())
        val dx=area.width()*scale/2
        val dy=area.height()*scale/2
        dest.set(b.exactCenterX()-dx,b.exactCenterY()-dy,b.exactCenterX()+dx,b.exactCenterY()+dy)
    }
    override fun draw(c:Canvas) {
        if (Color.alpha(fill)>200) { paint.color=fill; c.drawRect(bounds,paint) }
        paint.alpha=255
        c.drawBitmap(image,area,dest,paint)
    }
    override fun setAlpha(value:Int) { paint.alpha=value }
    override fun setColorFilter(value:ColorFilter?) { paint.colorFilter=value }
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
