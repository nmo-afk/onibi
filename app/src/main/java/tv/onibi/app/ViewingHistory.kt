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
}

internal fun Intent.carryDiscovery(from: Intent) = apply {
    if (from.hasExtra("release_year")) putExtra("release_year", from.getIntExtra("release_year", 0))
    putExtra("seed_id", from.getIntExtra("seed_id", 0))
    putExtra("seed_name", from.getStringExtra("seed_name"))
    putExtra("seed_tags", from.getStringArrayExtra("seed_tags"))
}

internal class ViewingHistory(context: Context) {
    private val prefs = context.getSharedPreferences("viewing_seeds", Context.MODE_PRIVATE)

    fun recent(series: Boolean): List<Watched> = runCatching {
        val entries = JSONArray(prefs.getString(series.toString(), "[]"))
        (0 until entries.length()).map { i ->
            val obj = entries.getJSONObject(i)
            val tags = obj.getJSONArray("genres")
            Watched(obj.getInt("id"), obj.getString("name"), (0 until tags.length()).map(tags::getString).toSet())
        }
    }.getOrDefault(emptyList())

    fun record(series: Boolean, request: Intent) {
        val id = request.getIntExtra("seed_id", 0)
        val name = request.getStringExtra("seed_name") ?: return
        val tags = request.getStringArrayExtra("seed_tags").orEmpty().toSet()
        if (id <= 0 || tags.isEmpty()) return
        val entries = listOf(Watched(id, name, tags)) + recent(series).filterNot { it.id == id }.take(7)
        val data = JSONArray()
        entries.forEach { data.put(JSONObject().put("id", it.id).put("name", it.name).put("genres", JSONArray(it.tags))) }
        prefs.edit().putString(series.toString(), data.toString()).apply()
    }
}

internal fun personalised(row: MediaRow, recent: List<Watched>): MediaRow {
    val seed = recent.firstOrNull() ?: return row
    val ranked = row.items.filter { item ->
        item.tmdbId != null && recent.none { it.id == item.tmdbId } && item.tags.any(seed.tags::contains)
    }.sortedByDescending { item ->
        recent.mapIndexed { index, seen -> (recent.size - index) * item.tags.count(seen.tags::contains) }.sum()
    }
    return if (ranked.size < 3) row else row.copy(title = "Because you watched ${seed.name}", items = ranked)
}
