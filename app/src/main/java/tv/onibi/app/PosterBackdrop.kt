package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.min

/** Fit the portrait on the right. A tiny, filtered copy fills the empty space behind it. */
internal class PosterBackdrop(private val cover: Bitmap) : Drawable() {
    private val wash = Bitmap.createScaledBitmap(cover, 12, 18, true)
    private val soft = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 125 }
    private val sharp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = Rect()

    override fun onBoundsChange(bounds: Rect) {
        val scale = min(bounds.height() * .91f / cover.height, bounds.width() * .49f / cover.width)
        val halfW = (cover.width * scale / 2).toInt()
        val halfH = (cover.height * scale / 2).toInt()
        val center = bounds.left + (bounds.width() * .72f).toInt()
        val y = bounds.centerY()
        destination.set(center - halfW, y - halfH, center + halfW, y + halfH)
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(16, 13, 22))
        canvas.drawBitmap(wash, null, bounds, soft)
        canvas.drawBitmap(cover, null, destination, sharp)
    }

    override fun setAlpha(alpha: Int) { sharp.alpha = alpha; soft.alpha = alpha / 2 }
    override fun setColorFilter(colorFilter: ColorFilter?) { sharp.colorFilter = colorFilter }
    @Deprecated("Android no longer uses this hint")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
