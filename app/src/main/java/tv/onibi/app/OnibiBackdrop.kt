package tv.onibi.app

import android.graphics.*
import android.graphics.drawable.Drawable
import kotlin.math.abs

/** Four low-contrast curves in the original aubergine. No bitmap or render loop. */
internal class OnibiBackdrop:Drawable() {
    private val paint=Paint(Paint.DITHER_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val waves=mutableListOf<Pair<Path,Shader>>()
    override fun onBoundsChange(b:Rect) {
        waves.clear()
        if(b.isEmpty) return
        val w=b.width().toFloat()
        val h=b.height().toFloat()
        fun wave(start:Float,y1:Float,y2:Float,end:Float,shade:Int) {
            val line=Path().apply {
                moveTo(0f,start*h)
                cubicTo(.32f*w,y1*h,.65f*w,y2*h,w,end*h)
                lineTo(w,h); lineTo(0f,h); close()
                offset(b.left.toFloat(),b.top.toFloat())
            }
            waves.add(line to LinearGradient(0f,b.top+minOf(start,end)*h,0f,b.bottom.toFloat(),
                shade,shade and 0xffffff,Shader.TileMode.CLAMP))
        }
        wave(.23f,.68f,-.18f,.12f,0x681c1527)
        wave(.34f,.79f,-.05f,.31f,0x461e1628)
        wave(.81f,.32f,.95f,.47f,0x701b1425)
        wave(.64f,.36f,1.13f,.73f,0x5821172d)
    }
    override fun draw(canvas:Canvas) {
        paint.shader=null
        paint.color=0xff100d16.toInt()
        canvas.drawRect(bounds,paint)
        for ((path,shade) in waves) {
            paint.shader=shade
            canvas.drawPath(path,paint)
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
