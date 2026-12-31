package tv.onibi.app

import android.content.Context
import android.graphics.*
import android.view.View

/** Vector backgrounds remain sharp at any wall width, including on Fire OS without flag emoji. */
internal class LiveBadge(context:Context,private val theme:String):View(context) {
    companion object {
        fun forName(name:String)=when (name) {
            "GB","GBR","UK","UNITED KINGDOM" -> "UK"
            "US","USA","UNITED STATES" -> "US"
            "CO","COL","LA COLOMBIA","COLOMBIA" -> "CO"
            "ES","ESP","SPAIN" -> "ES"
            "4K","UHD","8K" -> "UHD"
            "Favourites" -> "★"
            "All Channels" -> "▦"
            "24/7" -> "∞"
            else -> null
        }
    }
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas:Canvas) {
        val w=width.toFloat()
        val h=height.toFloat()
        val red=0xffc52945.toInt()
        val blue=0xff173270.toInt()
        val gold=0xfff6c349.toInt()
        fun stripe(y1:Float,y2:Float,color:Int) {
            paint.color=color
            canvas.drawRect(0f,y1*h,w,y2*h,paint)
        }
        when(theme) {
            "UK" -> {
                canvas.drawColor(blue)
                for (color in listOf(Color.WHITE,red)) {
                    paint.color=color
                    paint.strokeWidth=h*(if (color==red) .065f else .16f)
                    canvas.drawLine(0f,0f,w,h,paint)
                    canvas.drawLine(w,0f,0f,h,paint)
                }
                for (color in listOf(Color.WHITE,red)) {
                    paint.color=color
                    paint.strokeWidth=h*(if (color==red) .18f else .3f)
                    canvas.drawLine(0f,h*.5f,w,h*.5f,paint)
                    canvas.drawLine(w*.5f,0f,w*.5f,h,paint)
                }
            }
            "US" -> {
                canvas.drawColor(Color.WHITE)
                for (n in 0..12 step 2) stripe(n/13f,(n+1)/13f,red)
                paint.color=blue
                canvas.drawRect(0f,0f,w*.42f,h*7/13,paint)
                paint.color=Color.WHITE
                for (r in 0..8) for (x in 0 until 6-r%2)
                    canvas.drawCircle(w*(x+.5f+(r%2)*.5f)*.07f,h*(r+1)*.053f,h*.014f,paint)
            }
            "CO" -> { canvas.drawColor(gold); stripe(.5f,.75f,blue); stripe(.75f,1f,red) }
            "ES" -> { canvas.drawColor(red); stripe(.25f,.75f,gold) }
            else -> {
                paint.color=gold
                paint.textAlign=Paint.Align.CENTER
                paint.typeface=Typeface.DEFAULT_BOLD
                paint.textSize=h*(if (theme=="UHD") .40f else .60f)
                canvas.drawText(theme,w*.50f,h*.52f,paint)
            }
        }
    }
}
