package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executors

internal val aniStatuses=linkedMapOf(
    "CURRENT" to "Current", "PLANNING" to "Planning", "COMPLETED" to "Completed",
    "REPEATING" to "Rewatching", "PAUSED" to "On Hold", "DROPPED" to "Dropped"
)

internal data class ListEntry(val id:Int,val status:String,val progress:Int)

/** The list editor only writes status. Progress changes go through AnimeTracking. */
internal class AniListEditor(private val owner:String,private val call:(String)->JSONObject) {
    fun read(id:Int):ListEntry? {
        require(id>0)
        val data=call("query { Viewer { id } Media(id:$id,type:ANIME) { id mediaListEntry { id status progress } } }")
        val media=data.optJSONObject("Media")
        if (data.optJSONObject("Viewer")?.optInt("id")?.toString()!=owner || media?.optInt("id")!=id ||
            !media.has("mediaListEntry")) throw ServiceError("Cannot verify this AniList entry.")
        if (media.isNull("mediaListEntry")) return null
        val row=media.getJSONObject("mediaListEntry")
        return ListEntry(row.getInt("id"),row.getString("status"),row.getInt("progress")).also {
            require(it.id>0 && it.status in aniStatuses)
        }
    }
    fun save(id:Int,previous:ListEntry?,status:String?):ListEntry? {
        require(status==null || status in aniStatuses)
        if (read(id)!=previous) throw ServiceError("Your AniList entry changed. Reopen it to refresh.")
        if (status==previous?.status) return previous
        if (status==null) {
            val key=requireNotNull(previous).id
            if (!call("mutation { DeleteMediaListEntry(id:$key) { deleted } }")
                    .getJSONObject("DeleteMediaListEntry").getBoolean("deleted")) throw ServiceError("Couldn’t remove this entry.")
            return null
        }
        val row=call("mutation { SaveMediaListEntry(mediaId:$id,status:$status) { id mediaId status progress } }")
            .getJSONObject("SaveMediaListEntry")
        if (row.getInt("mediaId")!=id || row.getString("status")!=status) throw ServiceError("Check your AniList entry.")
        return ListEntry(row.getInt("id"),status,row.getInt("progress"))
    }
}

internal fun editAnimeList(host:Activity,m:MediaItem,owner:String,entry:ListEntry?,changed:()->Unit) {
    val id=m.animeId() ?: return
    val options=aniStatuses.values.toMutableList()
    if (entry!=null) options.add("Remove from list")
    fun save(status:String?) {
        WatchActions.execute(host,{
            AniListClient(host.applicationContext).editor(owner).save(id,entry,status)
            ShelfChanges.changed(true)
        },changed)
    }
    AlertDialog.Builder(host).setTitle("AniList · "+m.title).setOnKeyListener(RemoteGuard())
        .setSingleChoiceItems(options.toTypedArray(),aniStatuses.keys.indexOf(entry?.status)) { dialog,index ->
            dialog.dismiss()
            val status=aniStatuses.keys.elementAtOrNull(index)
            if (status!=null) save(status)
            else AlertDialog.Builder(host).setTitle("Remove from AniList?")
                .setMessage("This deletes this AniList entry, including its progress, score and notes.")
                .setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_ -> save(null) }.show()
        }.setNegativeButton("Cancel",null).show()
}

internal fun openAnimeList(host:Activity,m:MediaItem) {
    val client=AniListClient(host.applicationContext)
    val owner=client.connectionKey()
    if (owner==null) {
        Toast.makeText(host,"Connect AniList in Settings.",Toast.LENGTH_SHORT).show()
        return
    }
    WatchActions.execute(host,{
        val entry=client.editor(owner).read(requireNotNull(m.animeId()))
        host.runOnUiThread {
            if (host.hasWindowFocus() && !host.isDestroyed && !host.isFinishing) editAnimeList(host,m,owner,entry) {}
        }
    }) {}
}

internal class TitleListControl(private val host:Activity,private val button:TextView,
                               private val watched:(Boolean)->Unit) {
    companion object { private val worker=Executors.newFixedThreadPool(2) }
    private val app=host.applicationContext
    @Volatile private var generation=0
    private var click:()->Unit={}
    fun select()=click()
    fun detach() { generation++ }
    fun refresh(m:MediaItem) {
        val ticket=++generation
        val id=m.animeId()
        button.text=if (id==null) "Checking watchlist…" else "Checking AniList…"
        click={}
        fun show(label:String,action:()->Unit) {
            host.runOnUiThread {
                if (ticket==generation && !host.isDestroyed && button.isAttachedToWindow) {
                    button.text=label
                    click=action
                }
            }
        }
        worker.execute {
            if (ticket!=generation) return@execute
            runCatching {
                if (id!=null) {
                    val client=AniListClient(app)
                    val owner=client.connectionKey()
                    if(owner==null) show("Connect AniList") {
                        host.startActivity(android.content.Intent(host,AniListActivity::class.java))
                    } else {
                        val entry=client.editor(owner).read(id)
                        val label=aniStatuses[entry?.status] ?: "Not listed"
                        show("AniList · $label  ▾") { editAnimeList(host,m,owner,entry) { refresh(m) } }
                        if (entry!=null) host.runOnUiThread {
                            if (generation==ticket && button.isAttachedToWindow)
                                watched(entry.status=="COMPLETED" || (m.total!=null && m.total>0 && entry.progress>=m.total))
                        }
                    }
                } else {
                    val client=TraktClient(app)
                    val owner=client.connectionKey()
                    val show=m.kind!=ItemKind.MOVIE
                    val title=WatchActions.resolve(app,m,show)
                    if (!client.allowed(title,show)) throw ServiceError("Title not available for Trakt.")
                    val onList=if (owner!=null) client.onWatchlist(title,show,owner) else WatchLater(app).contains(title,show)
                    val target=if(owner==null) "Watch later" else "Trakt watchlist"
                    show((if (onList) "Remove from " else "Add to ")+target) {
                        if (owner!=TraktClient(app).connectionKey()) refresh(m) else {
                            generation++
                            click={}
                            button.text=if (onList) "Removing…" else "Adding…"
                            WatchActions.changeList(host,m,!onList) { refresh(m) }
                        }
                    }
                    if (owner!=null && ticket==generation) {
                        val state=runCatching { client.finishedTitle(title,show,owner) }.getOrNull()
                        if (state!=null) host.runOnUiThread {
                            if (generation==ticket && button.isAttachedToWindow) watched(state)
                        }
                    }
                }
            }.onFailure { show(if (id!=null) "Retry AniList" else "Retry watchlist") { refresh(m) } }
        }
    }
}
