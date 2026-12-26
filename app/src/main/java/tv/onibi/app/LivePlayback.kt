package tv.onibi.app

import android.content.Context
import android.content.Intent
import org.json.JSONObject

internal fun Context.xtream(): XtreamAccount? = OnibiSecrets(this).read(XtreamActivity.KEY)
    ?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }

/** The complete lineup stays in memory. Only a small fallback page crosses the activity boundary. */
internal object LiveLineups {
    private val lists = linkedMapOf<String,List<XtreamChannel>>()
    @Synchronized fun keep(stations: List<XtreamChannel>): String {
        val token = java.util.UUID.randomUUID().toString()
        if (lists.size>=2) lists.remove(lists.keys.first())
        lists[token] = stations.toList()
        return token
    }
    @Synchronized fun read(token: String?) = lists[token]
    @Synchronized fun forget(token: String) { lists.remove(token) }
}

internal fun Context.liveIntent(stations: List<XtreamChannel>, c: XtreamChannel): Intent {
    val start = stations.indexOfFirst { it.id == c.id }.coerceAtLeast(0) / 40 * 40
    val slice = stations.asSequence().drop(start).take(40).toList()
        .takeIf { list -> list.any { it.id == c.id } } ?: listOf(c)
    return Intent(this,PreviewActivity::class.java)
        .putExtra(PreviewActivity.EXTRA_TITLE,c.name)
        .putExtra(PreviewActivity.EXTRA_LIVE,true)
        .putExtra("playlist",c.id.startsWith("m3u_"))
        .putExtra("lineup",LiveLineups.keep(if (stations.any { it.id==c.id }) stations else slice))
        .putExtra("lineup_scope",if (c.id.startsWith("m3u_")) M3uProfile.current(this)?.scope else xtream()?.scope)
        .putExtra("tuned_id",c.id)
        .putExtra("channel_ids",slice.map { it.id }.toTypedArray())
        .putExtra("channel_labels",slice.map { it.name.take(100) }.toTypedArray())
        .putExtra("channel_guides",slice.map { it.guideId }.toTypedArray())
        .putExtra("channel_index",slice.indexOfFirst { it.id == c.id })
}

internal object ProgrammeReminders {
    private fun prefs(context: Context) = context.getSharedPreferences("event_reminders", Context.MODE_PRIVATE)
    fun toggle(context: Context, show: XtreamProgramme, channel: XtreamChannel): String {
        val key = opaque("${show.title}|${show.start}")
        val p = prefs(context)
        if (p.contains(key)) {
            p.edit().remove(key).apply()
            return "Reminder removed"
        }
        val data = JSONObject().put("start",show.start).put("end",show.end)
            .put("name",show.title.take(140)).put("channel",channel.name)
        p.edit().putString(key,data.toString()).apply()
        return "Onibi will remind you while you browse, from five minutes before the start."
    }
    fun showDue(context: Context) {
        val p = prefs(context)
        val now = epochNow()
        for ((key,value) in p.all) {
            val entry = runCatching { JSONObject(value.toString()) }.getOrNull() ?: continue
            if (entry.optLong("start") > now+300) continue
            p.edit().remove(key).apply()
            if (entry.optLong("end") > now) {
                android.widget.Toast.makeText(context,"${entry.optString("name")}   ·   ${entry.optString("channel")}",
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}
