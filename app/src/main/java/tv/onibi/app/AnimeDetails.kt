package tv.onibi.app

import org.json.JSONObject

/** Enrichment only. Never use the external order for source matching, availability,
 * tracking or navigation. Keys must match the AniList entry and episode number. */
internal object AnimeDetails {
    private data class Batch(val descriptions: Map<Int,String>,val images: Map<Int,String>,val names: Map<Int,String>)
    private val cache by lazy { android.util.LruCache<String,Pair<Long,Batch>>(6) }
    private val tags=Regex("""<[^>]{1,160}>|\[url=[^]]{1,300}]|\[/url]""")
    fun enrich(guide: AnimeGuide): AnimeGuide {
        if (!guide.refreshed || guide.film || guide.last<=0) return guide
        val id=guide.entry.id
        val key="$id/${guide.entry.malId}/${guide.last}"
        val now=epochNow()
        val batch=cache.get(key)?.takeIf { now-it.first in 0L..21600L }?.second ?: run {
            val keyParam=guide.entry.malId?.takeIf { it>0 }?.let { "mal_id=$it" } ?: "anilist_id=$id"
            val response=OnibiHttp.request("https://api.ani.zip/mappings?$keyParam",
                followRedirects=false,indexSearch=true)
            if (response.code!=200) return guide
            val data=read(guide,JSONObject(response.body))
            Batch(data.plots,data.pictures,data.names).also { cache.put(key,now to it) }
        }
        return guide.copy(plots=batch.descriptions+guide.plots,pictures=batch.images+guide.pictures,names=batch.names+guide.names)
    }
    fun read(guide: AnimeGuide,json: JSONObject): AnimeGuide {
        val links=json.optJSONObject("mappings") ?: return guide
        val id=guide.entry.id
        if (id<=0 || links.optInt("anilist_id")!=id ||
            guide.entry.malId?.let { links.optInt("mal_id")!=it }==true) return guide
        val rows=json.optJSONObject("episodes") ?: return guide
        val plots=guide.plots.toMutableMap()
        val images=guide.pictures.toMutableMap()
        val names=guide.names.toMutableMap()
        for (key in rows.keys()) {
            val n=key.toIntOrNull()?.takeIf { it in 1..guide.last && "$it"==key } ?: continue
            val row=rows.optJSONObject(key) ?: continue
            if (row.optInt("episode")!=n || row.optInt("seasonNumber",1)==0) continue
            if (links.optLong("thetvdb_id")>0 && row.optLong("tvdbShowId")>0 &&
                links.optLong("thetvdb_id")!=row.optLong("tvdbShowId")) continue
            val title=(row.optJSONObject("title")?.opt("en") as? String)?.cleanLabel(160)
            if (!title.isNullOrBlank()) names.putIfAbsent(n,title)
            val plot=(row.opt("overview") as? String)?.takeIf { it.isNotBlank() } ?: row.opt("summary") as? String
            if (!plot.isNullOrBlank()) plots.putIfAbsent(n,plot.replace(tags,"").cleanLabel(500))
            animeStill(row.opt("image") as? String)?.let { images.putIfAbsent(n,it.toString()) }
        }
        return guide.copy(plots=plots,pictures=images,names=names)
    }
}
