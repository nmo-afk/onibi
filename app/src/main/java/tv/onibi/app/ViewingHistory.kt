package tv.onibi.app

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

internal data class Watched(val id: Int, val name: String, val tags: Set<String>)

internal fun Intent.withDiscovery(item: MediaItem) = apply {
    item.subtitle.take(4).toIntOrNull()?.takeIf { it in 1900..2100 }?.let { putExtra("release_year", it) }
    putExtra("seed_id", item.tmdbId ?: 0)
    putExtra("seed_name", if (item.kind == ItemKind.EPISODE) item.subtitle.substringBefore("  ·") else item.title)
    putExtra("seed_tags", item.tags.take(12).toTypedArray())
    Artwork.address(item.backdropUrl)?.let { putExtra("series_backdrop",it.toString()) }
    Artwork.address(item.posterUrl)?.let { putExtra("loading_poster",it.toString()) }
    Artwork.address(item.logoUrl)?.let { putExtra("series_logo",it.toString()) }
}

internal fun Intent.carryDiscovery(from: Intent) = apply {
    if (from.hasExtra("release_year")) putExtra("release_year", from.getIntExtra("release_year", 0))
    if (from.getIntExtra("seed_id",0)>0) putExtra("seed_id", from.getIntExtra("seed_id", 0))
    putExtra("seed_name", from.getStringExtra("seed_name"))
    putExtra("seed_tags", from.getStringArrayExtra("seed_tags"))
    for (key in listOf("series_backdrop","loading_poster"))
        Artwork.address(from.getStringExtra(key))?.let { putExtra(key,it.toString()) }
}

internal class ViewingHistory(private val context: Context) {
    private val prefs = context.getSharedPreferences(TraktClient(context).connectionKey()?.let { "viewing_seeds_$it" } ?: "viewing_seeds", Context.MODE_PRIVATE)

    fun recent(series: Boolean): List<Watched> = runCatching {
        val entries = JSONArray(prefs.getString(series.toString(), "[]"))
        val anime=AnimeIdentities(context)
        (0 until entries.length()).map { i ->
            val obj = entries.getJSONObject(i)
            val tags = obj.getJSONArray("genres")
            Watched(obj.getInt("id"), obj.getString("name"), (0 until tags.length()).map(tags::getString).toSet())
        }.filterNot { anime.matches(null,it.id,series) || it.tags.any { tag -> tag.equals("anime",true) } }
    }.getOrDefault(emptyList())

    fun record(series: Boolean, request: Intent) {
        val id = request.getIntExtra("seed_id", 0)
        val name = request.getStringExtra("seed_name") ?: return
        val tags = request.getStringArrayExtra("seed_tags").orEmpty().toSet()
        if (id <= 0 || tags.isEmpty() || tags.any { it.equals("anime",true) }) return
        val entries = listOf(Watched(id, name, tags)) + recent(series).filterNot { it.id == id }.take(7)
        val data = JSONArray()
        entries.forEach { data.put(JSONObject().put("id", it.id).put("name", it.name).put("genres", JSONArray(it.tags))) }
        prefs.edit().putString(series.toString(), data.toString()).apply()
        ShelfChanges.changed(false)
    }
}

internal fun personalised(row: MediaRow, recent: List<Watched>, inProgress: Set<Int> = emptySet()): MediaRow {
    if (recent.isEmpty()) return row
    val seeds = recent.take(3)
    data class Pick(val item: MediaItem,val seed: Watched,val weight: Int)
    val ranked = row.items.mapNotNull { item ->
        val id = item.tmdbId ?: return@mapNotNull null
        if (id in inProgress || item.progressPercent != null || recent.any { it.id==id }) return@mapNotNull null
        val scores = seeds.mapIndexed { index,seed -> (4-index)*item.tags.count(seed.tags::contains) }
        val strongest = scores.indices.maxByOrNull { scores[it] } ?: return@mapNotNull null
        if (scores[strongest]==0) return@mapNotNull null
        Pick(item,seeds[strongest],scores.sum()+scores.count { it>0 })
    }.distinctBy { it.item.tmdbId }.sortedByDescending { it.weight }
    if (ranked.size<3) return row
    val groups = ranked.groupBy { it.seed }
    val cap = maxOf(3,(ranked.size+1)/2)
    val list = ranked.sortedBy { groups.getValue(it.seed).indexOf(it)>=cap }
    val headline = list.first().seed
    return row.copy(title = "Because you watched ${headline.name}", items=list.map { p ->
        val common = p.item.tags.filter { it in p.seed.tags }.take(2).joinToString(" · ")
        p.item.copy(reason="Because you watched ${p.seed.name}  ·  $common")
    })
}
