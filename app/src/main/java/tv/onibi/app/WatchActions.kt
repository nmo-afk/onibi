package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast

internal class WatchDecisions(private val app: Context) {
    private val tv by lazy { app.getSharedPreferences("watch_actions_"+(TraktClient(app).connectionKey() ?: "local"),0) }
    private val anime by lazy { app.getSharedPreferences("watch_anime_"+(AniListClient(app).connectionKey() ?: "local"),0) }
    private fun store(m: MediaItem)=if (m.id.startsWith("anilist:") || m.anime!=null) anime else tv
    private fun key(m: MediaItem)=listOf(m.kind,m.anime ?: m.tmdbId ?: m.imdbId ?: m.id,m.season,m.episode,m.absolute).joinToString("/")
    operator fun get(m: MediaItem): Boolean? {
        val stamp=store(m).getLong(key(m),0)
        return if (stamp==0L || kotlin.math.abs(stamp)<(m.progressTime ?: 0)) null else stamp>0
    }
    fun set(m: MediaItem,done: Boolean) {
        store(m).edit().putLong(key(m),System.currentTimeMillis()*(if (done) 1 else -1)).apply()
    }
}

internal object WatchActions {
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
    private val TAG=R.id.onibi_watch_menu
    fun label(done: Boolean)=if (done) "Mark unwatched" else "Mark watched"
    fun menu(view: View?,key: KeyEvent): Boolean {
        if (key.keyCode!=KeyEvent.KEYCODE_MENU || view==null) return false
        var node=view
        while (node!=null) {
            val target=node.getTag(TAG) as? View
            if (target!=null) {
                if (key.action==KeyEvent.ACTION_DOWN && key.repeatCount==0) target.performLongClick()
                return true
            }
            node=node.parent as? View
        }
        return false
    }
    fun bind(host: Activity,shell: FrameLayout,m: MediaItem,done: Boolean) {
        if (m.released==false || m.animeStatus=="NOT_YET_RELEASED" ||
            (m.imdbId==null && m.tmdbId==null && !m.id.startsWith("anilist:") && m.anime==null)) {
            shell.setTag(TAG,null)
            shell.setOnLongClickListener(null)
            return
        }
        shell.setTag(TAG,shell)
        shell.setOnLongClickListener {
            val anime=m.anime ?: m.id.substringAfter("anilist:","").toIntOrNull()
            val option=label(done)
            AlertDialog.Builder(host).setTitle(m.title).setOnKeyListener(RemoteGuard())
                .setItems(if (host is MainActivity) arrayOf(option,"Open","Library") else arrayOf(option,"Open")) { _,index ->
                    if (index==2 && host is MainActivity) host.library()
                    else if (index==1) shell.performClick()
                    else confirm(host,m.title,done,anime!=null,m.kind==ItemKind.SHOW && m.absolute==null && m.animeFormat!="MOVIE") {
                        val app=host.applicationContext
                        val owner=TraktClient(app).connectionKey()
                        val profile=AnimeProgress(app)
                        val viewer=AniListClient(app).connectionKey()
                        execute(host,{
                            if (anime!=null) {
                                if (!profile.current()) throw ServiceError("Account changed.")
                                val film=m.animeFormat=="MOVIE"
                                val n=m.absolute ?: if (film) 1 else m.total
                                    ?.let { minOf(it,(m.unaired ?: 10001)-1) }
                                    ?: throw ServiceError("Open the episode list to choose a released episode.")
                                if (n !in 1..10000 || (!film && m.absolute==null && m.animeStatus!="FINISHED" && m.unaired==null))
                                    throw ServiceError("Open the episode list to check the last aired episode.")
                                val series=m.absolute==null && !film
                                val operation=if (!done) "watched" else if (series) "reset" else "unwatched"
                                if (series) profile.markSeries(anime,n,!done,m.title)
                                else profile.mark(anime,n,!done,m.title,film)
                                WatchDecisions(app).set(m,!done)
                                ShelfChanges.changed(true)
                                host.runOnUiThread { if (shell.isAttachedToWindow) CardMarks(host).draw(TvStyle(host),shell,m) }
                                if (viewer!=null) {
                                    AniListClient(app).syncEpisode(anime,n,viewer,operation)
                                    ShelfChanges.changed(true)
                                }
                            } else {
                                val show=m.kind==ItemKind.SHOW
                                val t=m.playbackTitle() ?: m.tmdbId?.let { id ->
                                    TmdbClient(app).title(id,null,show)?.imdbId?.let { m.copy(imdbId=it).playbackTitle() }
                                        ?: TraktClient(app).lookupTmdb(id,show)
                                } ?: throw ServiceError("Couldn’t verify the exact title.")
                                if (!TraktClient(app).allowed(t,show) || owner!=TraktClient(app).connectionKey()) throw ServiceError("Title or account changed.")
                                val localUpdate={
                                    WatchDecisions(app).set(m,!done)
                                    host.runOnUiThread { if (shell.isAttachedToWindow) CardMarks(host).draw(TvStyle(host),shell,m) }
                                }
                                if (show) {
                                    val catalogue=TvEpisodes(app,t,owner,m.tmdbId,m.backdropUrl,EpisodeDisplay(app))
                                    catalogue.open()
                                    val aired=catalogue.seasons.filter { it.number>0 }.flatMap { catalogue.read(it.number).episodes }
                                        .filter { it.released==true }
                                    if (aired.isEmpty()) throw ServiceError("No released episodes confirmed.")
                                    saveTv(app,t,owner,aired,!done,true,localUpdate)
                                } else saveTv(app,t,owner,listOf(t),!done,false,localUpdate)
                            }
                        }) {
                            if (shell.isAttachedToWindow) CardMarks(host).draw(TvStyle(host),shell,m)
                        }
                    }
                }.setNegativeButton("Cancel",null).show()
            true
        }
    }

    fun confirm(host: Activity,name: String,undo: Boolean,anime: Boolean,bulk: Boolean,apply: ()->Unit) {
        if (!undo && !bulk) return apply()
        val detail=when {
            anime && bulk && undo -> "Reset this series to zero watched episodes locally and on AniList?"
            anime && bulk -> "Mark all released episodes watched locally and on AniList?"
            anime -> "AniList uses one progress count. Only the latest episode can be undone individually."
            undo -> "This also removes matching watch history from your connected Trakt account."
            else -> "Apply this to released episodes only?"
        }
        AlertDialog.Builder(host).setTitle(label(undo)+" · "+name).setMessage(detail).setOnKeyListener(RemoteGuard())
            .setNegativeButton("Cancel",null).setPositiveButton("Confirm") { _,_ -> apply() }.show()
    }

    fun execute(host: Activity,work: ()->Unit,redraw: ()->Unit) {
        worker.execute {
            val failure=runCatching(work).exceptionOrNull()
            host.runOnUiThread {
                if (!host.isFinishing && !host.isDestroyed) {
                    redraw()
                    if (failure!=null) Toast.makeText(host,if (failure is ServiceError) failure.message
                        else "Couldn’t confirm the update. Check your list.",Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    fun saveTv(app: Context,title: PlaybackTitle,owner: String?,rows: List<PlaybackTitle>,done: Boolean,bulk: Boolean,updated: ()->Unit={}) {
        val client=TraktClient(app)
        if (client.connectionKey()!=owner || rows.isEmpty() || !client.allowed(title,bulk) ||
            rows.any { !it.forTrakt || it.released==false || it.imdbId!=title.imdbId })
            throw ServiceError("Cannot verify the account or episode.")
        val progress=LocalProgress(app,owner)
        if (bulk) progress.markAll(rows,done) else for (row in rows) progress.mark(row,done)
        updated()
        ShelfChanges.changed(false)
        if (owner==null) return
        if (bulk) for (season in rows.groupBy { it.season }.values) client.markSeason(title,season,done,owner)
        else if (!SyncQueue(app,owner).submit(if (done) "watched" else "unwatched",title))
            throw ServiceError("Saved locally. Check pending changes for Trakt.")
        if (bulk) ShelfChanges.changed(false)
    }
}
