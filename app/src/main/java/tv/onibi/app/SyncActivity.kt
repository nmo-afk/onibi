package tv.onibi.app

import android.content.Context
import android.os.Bundle
import org.json.JSONObject

internal data class Pending(val id: String,val raw: String) {
    private val data = JSONObject(raw)
    val title = data.getJSONObject("title").decodeTitle()
    val action = data.getString("action")
    val at = data.getLong("at")
    val show = data.optBoolean("show")
    val percent = data.optDouble("percent",0.0)
    val label = "${Edition.label(title)}${if (title.series) "  S${title.season} E${title.episode}" else ""} · $action" +
        if (action=="pause") " ${percent.toInt()}%" else ""
}

/** One durable intent per title and action family. No scheduled polls or retries. */
internal class SyncQueue(private val context: Context,private val key: String) {
    private val client = TraktClient(context)
    private val prefs = context.getSharedPreferences("pending_$key",Context.MODE_PRIVATE)
    fun entries() = prefs.all.mapNotNull { (id,value) -> runCatching { Pending(id,value as String) }.getOrNull() }.sortedByDescending { it.at }

    fun submit(action: String,title: PlaybackTitle,percent: Double=0.0,show: Boolean=false): Boolean {
        val pending = synchronized(lock) {
            if (!client.allowed(title,show) || client.connectionKey()!=key || !AnimeBinding.permits(context,title)) return false
            val family = if (action in listOf("add","remove")) "list" else "playback"
            val id = "$family/${title.providerId}"
            if (!prefs.contains(id) && prefs.all.size >= 120) throw ServiceError("Review pending Trakt changes in Settings. Your position is saved locally.")
            val raw = JSONObject().put("title",title.encodeTitle()).put("action",action).put("show",show)
                .put("percent",percent).put("at",System.currentTimeMillis()).put("revision",java.util.UUID.randomUUID().toString()).toString()
            if (!prefs.edit().putString(id,raw).commit()) throw ServiceError("Unable to save the pending Trakt change.")
            Pending(id,raw)
        }
        return runCatching { send(pending,false) }.getOrDefault(false)
    }

    fun discard(item: Pending) = synchronized(lock) {
        if (prefs.getString(item.id,null)==item.raw) prefs.edit().remove(item.id).apply()
    }

    fun send(item: Pending,retry: Boolean=true): Boolean = synchronized(sender) {
        if (!client.allowed(item.title,item.show) || client.connectionKey()!=key || prefs.getString(item.id,null)!=item.raw || !AnimeBinding.permits(context,item.title))
            throw ServiceError("This update is out of date. Review your saved changes.")
        val t = item.title
        if (retry && item.action=="unwatched")
            throw ServiceError("Reopen this title to confirm removing its history.")
        val superseded = retry && item.action in listOf("pause","stop") &&
            LocalProgress(context,key).latest(t.series).any { it.providerId==t.providerId && (it.updatedAt ?: 0L)>item.at+2_000 }
        if (!superseded && !(retry && client.reconciled(t,item.action,item.at,key))) {
            if (item.action == "pause" || (item.action == "stop" && !retry)) client.scrobble(item.action,t,item.percent,key)
            else client.change(item.action,t,item.at,key,item.show)
        }
        discard(item)
        ShelfChanges.changed(false)
        true
    }
    companion object {
        private val lock = Any()
        private val sender = Any()
    }
}

internal class SyncActivity : ServiceScreen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val t = intent.getStringExtra("media")?.let { runCatching { JSONObject(it).decodeTitle() }.getOrNull() }
        val key = TraktClient(this).connectionKey()
        if (t==null || key==null || !AnimeBinding.permits(this,t)) display() else {
            val watch = intent.getStringExtra("change")=="watched"
            val show = intent.getBooleanExtra("show",false)
            fun change(action: String) {
                load("Saving to Trakt…",{
                    if (action=="watched") LocalProgress(applicationContext,key).save(t,100,100)
                    SyncQueue(applicationContext,key).submit(action,t,show=show)
                }) { sent ->
                    if (sent) {
                        android.widget.Toast.makeText(this,"Saved to Trakt",android.widget.Toast.LENGTH_SHORT).show()
                        finish()
                    } else display()
                }
            }
            screen(Edition.label(t),if (t.series) t.subtitle else "Trakt") {
                if (watch && !show) action("Confirm watched") { change("watched") }
                else {
                    action("Add to watchlist") { change("add") }
                    action("Remove from watchlist") { change("remove") }
                }
                action("Cancel") { finish() }
            }
        }
    }
    private fun display() {
        val key = TraktClient(this).connectionKey()
        val queue = key?.let { SyncQueue(this,it) }
        val entries = queue?.entries().orEmpty()
        screen("Pending Trakt changes",when {
            key==null -> "Connect Trakt to send viewing updates."
            entries.isEmpty() -> "There are no pending changes."
            else -> "${entries.size} saved changes · Retry checks for newer playback first. Disconnecting removes unsent changes."
        }) {
            if (key!=null) action("Review anime in recent Trakt history") {
                load("Checking the last 100 Trakt plays…",{ TraktClient(applicationContext).reviewAnime(key) }) { rows ->
                    val note="Matches known anime IDs or tags. These plays could be from any app. History is unchanged."
                    android.app.AlertDialog.Builder(this@SyncActivity).setTitle("Recent Trakt history")
                        .setMessage(note+"\n\n"+if (rows.isEmpty()) "No matches found in the last 100 plays." else rows.joinToString("\n"))
                        .setPositiveButton("Close",null).show()
                }
            }
            if (queue != null) for (item in entries) {
                action(item.label,item.id) {
                    android.app.AlertDialog.Builder(this@SyncActivity).setTitle(item.label)
                        .setMessage(java.util.Date(item.at).toString())
                        .setPositiveButton("Retry") { _,_ -> load("Checking Trakt…",{ queue.send(item) }) { display() } }
                        .setNeutralButton("Discard") { _,_ -> queue.discard(item); display() }
                        .setNegativeButton("Cancel",null).show()
                }
            }
            action("Back") { finish() }
        }
    }
}
