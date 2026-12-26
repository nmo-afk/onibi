package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Use the same stores as existing installs, whether the action came from the guide or the list. */
internal object LiveFavourites {
    private const val FAVOURITES = "xtream_favourites"
    fun clear(c: Context)=OnibiSecrets(c).write(FAVOURITES,null)
    fun read(c: Context): List<XtreamChannel> = runCatching {
        val saved = JSONArray(OnibiSecrets(c).read(FAVOURITES) ?: "[]")
        (0 until saved.length()).map { index ->
            val item = saved.getJSONObject(index)
            XtreamChannel(item.getString("id"), item.getString("name"), item.optString("number").ifBlank { null },
                item.optString("guide"),item.optInt("days"),item.optString("group"),
                item.optString("logo").takeIf { it.isNotEmpty() })
        }
    }.getOrDefault(emptyList())

    fun save(c: Context,channels: List<XtreamChannel>) {
        val saved = JSONArray()
        for (item in channels) {
            saved.put(JSONObject().put("id", item.id).put("name", item.name).put("number", item.number.orEmpty()).put("guide",item.guideId).put("days",item.archiveDays)
                .put("group",item.groupId).put("logo",item.logo.orEmpty()))
        }
        OnibiSecrets(c).write(FAVOURITES, saved.toString())
    }

    fun ids(c: Context,scope: String): Set<String> = if (scope.startsWith("m3u_"))
        c.getSharedPreferences("favourites_$scope",0).all.keys.toSet()
    else read(c).mapTo(hashSetOf()) { it.id }

    fun label(starred: Boolean)=if (starred) "Remove from favourites" else "Add to favourites"

    @Synchronized fun set(c: Context,scope: String,station: XtreamChannel,starred: Boolean): Set<String> {
        if (scope.startsWith("m3u_")) {
            val prefs=c.getSharedPreferences("favourites_$scope",0)
            if (starred) prefs.edit().putBoolean(station.id,true).apply() else prefs.edit().remove(station.id).apply()
        } else {
            if (c.xtream()?.scope!=scope) throw XtreamError("The connection changed. Reopen Live TV.")
            val items=read(c)
            if (starred && items.none { it.id==station.id }) save(c,items+station)
            if (!starred) save(c,items.filterNot { it.id==station.id })
        }
        return ids(c,scope)
    }
}
