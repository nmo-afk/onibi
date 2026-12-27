package tv.onibi.app

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar

/** Match release tags, without treating a transport-stream extension as a quality tag. */
internal object Theatrical {
    private val tag=Regex("""(?i)(?<![a-z0-9])(?:(?:hd|hq|s|h|clean)[ ._-]?)?(?:cam(?:[ ._-]?(?:rip|print|recorded|vid|hd))?|ts(?:rip)?|tc(?:rip)?|tele[ ._-]?(?:sync|cine)|dvd[ ._-]?scr(?:eener)?|screener|workprint|pre[ ._-]?dvd)(?![a-z0-9])""")
    private val transport=Regex("""(?i)\.ts(?=$|[?\s])""")
    fun reject(file: String,label: String): Boolean {
        fun matches(s: String)=tag.containsMatchIn(transport.replace(s,""))
        return matches(file) || matches(label)
    }
}
internal val StreamChoice.theatrical get()=Theatrical.reject(fileName,label)

/** The panel is reused between batches. It never owns or starts a source request. */
internal class PreparingVideo(host: Activity,title: String,caption: String,stage: String) : FrameLayout(host) {
    private val tv=TvStyle(host)
    private val status=tv.label(stage,15,0xffeeeafa.toInt())
    init {
        tag="autoplay_progress"
        setBackgroundColor(0xff100e18.toInt())
        val art=Artwork.address(host.intent.getStringExtra("series_backdrop"))
        val poster=Artwork.address(host.intent.getStringExtra("loading_poster"))
        if (art!=null || poster!=null)
            addView(TmdbArtworkView(host,Artwork(art ?: poster,poster,poster),ArtRole.SPOTLIGHT),-1,-1)
        val panel=LinearLayout(host).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.BOTTOM
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x16090810,0x40090810,0xe5090810.toInt(),0xfa090810.toInt()))
            setPadding(tv.dp(58),0,tv.dp(58),tv.dp(52))
            addView(tv.label(title,31,android.graphics.Color.WHITE,true).apply { maxLines=2 })
            if (caption.isNotBlank()) addView(tv.label(caption,16,tv.muted).apply { maxLines=1 })
            addView(ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate=true
                indeterminateTintList=android.content.res.ColorStateList.valueOf(tv.accent)
            },LinearLayout.LayoutParams(-1,tv.dp(9)).apply { topMargin=tv.dp(20); bottomMargin=tv.dp(9) })
            addView(status)
        }
        addView(panel,-1,-1)
    }
    fun stage(value: String) { status.text=value }
}
