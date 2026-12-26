package tv.onibi.app

import android.content.SharedPreferences
import java.net.URI

/** Limits apply to title selection, never direct library browsing or live TV. */
internal data class SourceLimits(val minimum: Int,val maximum: Int,val seconds: Int) {
    fun meetsMinimum(height: Int?)=minimum==0 || (height!=null && height>=minimum)
    fun automatic(height: Int?)=meetsMinimum(height) && (maximum==0 || (height!=null && height<=maximum))
    // A page with no quality tag may still yield a known exact file after explicit inspection.
    fun visible(s: StreamChoice)=meetsMinimum(s.resolution) ||
        (s.resolution==null && (s.releasePage!=null || s.animePage!=null))
    companion object {
        val floors=listOf(0,480,720,1080,1440,2160)
        val durations=listOf(5,8,12,15,20,30)
        fun read(settings: SharedPreferences): SourceLimits {
            val max=settings.getInt("max_resolution",0).coerceAtLeast(0)
            val min=settings.getInt("min_resolution",1080).takeIf { it in floors } ?: 1080
            return SourceLimits(if (max==0) min else minOf(min,max),max,
                settings.getInt("scrape_seconds",12).coerceIn(5,30))
        }
    }
}

internal val Origin.isTorrentio: Boolean get() {
    if (index?.format==IndexFormat.TORRENTIO) return true
    val link=manifest ?: return false
    val host=runCatching { URI(link.manifest).host?.lowercase() }.getOrNull()
    return host=="torrentio.strem.fun" || link.name.startsWith("Torrentio",true)
}

internal fun defaultOrigins(items: List<Origin>): List<Origin> {
    val (torrentio,rest)=items.partition { it.isTorrentio }
    return torrentio+rest
}
