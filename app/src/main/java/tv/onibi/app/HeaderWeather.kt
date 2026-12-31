package tv.onibi.app

import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

internal fun weatherText(url: String, limit: Int): String {
    val response=OnibiHttp.request(url,followRedirects=false)
    require(response.code==200 && response.body.length<=limit)
    return response.body
}

/** Keep the header width and the navigation focus stable as readings arrive. */
internal class HeaderWeather(private val style: TvStyle): LinearLayout(style.context) {
    private val weather=Weather.get(context)
    private val conditions=TextView(context)
    private val credit=TextView(context)
    private val changed=Runnable { display() }
    private var listening=false

    init {
        tag="header:time"
        orientation=VERTICAL
        gravity=Gravity.END or Gravity.CENTER_VERTICAL
        val compact=resources.configuration.screenWidthDp<800
        fun line(view:TextView,size:Float,color:Int) {
            view.setSingleLine()
            view.includeFontPadding=false
            view.gravity=Gravity.END or Gravity.CENTER_VERTICAL
            view.setTextColor(color)
            view.setTextSize(TypedValue.COMPLEX_UNIT_DIP,size)
            addView(view,style.wrap())
        }
        fun clock(pattern:String)=TextClock(context).apply {
            format12Hour=pattern
            format24Hour=pattern
        }
        line(clock("HH:mm"),17f,style.text)
        line(clock(if (compact) "EEE, d MMM yyyy" else "EEEE, d MMMM yyyy"),11f,style.muted)
        line(conditions,11f,style.text)
        conditions.compoundDrawablePadding=style.dp(4)
        credit.text="Weather: Open-Meteo.com"
        line(credit,8f,style.muted)
        display()
    }

    private fun display() {
        val current=weather.current(System.currentTimeMillis())
        conditions.visibility=if (current==null) GONE else VISIBLE
        credit.visibility=conditions.visibility
        if (current==null) return
        conditions.text=current.text
        val icon=WeatherIcon(current,style.accent).apply { setBounds(0,0,style.dp(13),style.dp(13)) }
        conditions.setCompoundDrawables(icon,null,null,null)
    }

    override fun onVisibilityAggregated(isVisible:Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (listening==isVisible) return
        listening=isVisible
        if (isVisible) weather.start(changed) else weather.stop(changed)
    }

    override fun onDetachedFromWindow() {
        weather.stop(changed)
        listening=false
        super.onDetachedFromWindow()
    }
}

internal fun TvStyle.addWeather(row:LinearLayout) {
    val width=if (context.resources.configuration.screenWidthDp<800) 148 else 192
    row.addView(HeaderWeather(this),LinearLayout.LayoutParams(dp(width),-1).apply { marginStart=dp(6) })
}
