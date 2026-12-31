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
        if (m.imdbId==null && m.tmdbId==null && m.animeId()==null) return
        shell.setTag(TAG,shell)
        shell.setOnLongClickListener {
            val options=linkedMapOf<String,()->Unit>()
            if (m.canMark()) options[label(done)]={ toggle(host,m,done) {
                if (shell.isAttachedToWindow) CardMarks(host).draw(TvStyle(host),shell,m)
            } }
            watchlist(host,m,options)
            options["Open"]={ shell.performClick() }
            if (host is MainActivity) options["Library"]={ host.library() }
            AlertDialog.Builder(host).setTitle(m.title).setOnKeyListener(RemoteGuard())
                .setItems(options.keys.toTypedArray()) { _,index -> options.values.elementAt(index)() }
                .setNegativeButton("Cancel",null).show()
            true
        }
    }

    fun watchlist(host: Activity,m: MediaItem,options: MutableMap<String,()->Unit>) {
        if (m.animeId()!=null) {
            options["Change AniList status"]={ openAnimeList(host,m) }
            return
        }
        options["Add to watchlist"]={ changeList(host,m,true) }
        options["Remove from watchlist"]={ changeList(host,m,false) }
    }

    fun chooseList(host: Activity,m: MediaItem) {
        val choices=linkedMapOf<String,()->Unit>()
        watchlist(host,m,choices)
        val t=m.playbackTitle()
        if (t!=null && m.animeId()==null && TraktClient(host).connected && TraktClient(host).allowed(t,m.kind==ItemKind.SHOW)) {
            val pins=WatchLater(host)
            val show=m.kind==ItemKind.SHOW
            val name=if (pins.contains(t,show)) "Remove from Watch later" else "Save to Watch later"
            choices[name]={ Toast.makeText(host,pins.toggle(t,show),Toast.LENGTH_SHORT).show() }
        }
        AlertDialog.Builder(host).setTitle(m.title).setOnKeyListener(RemoteGuard())
            .setItems(choices.keys.toTypedArray()) { _,i -> choices.values.elementAt(i)() }
            .setNegativeButton("Cancel",null).show()
    }

    fun resolve(app:Context,m:MediaItem,show:Boolean)=m.playbackTitle() ?: m.tmdbId?.let { id ->
        TmdbClient(app).title(id,null,show)?.imdbId?.let { m.copy(imdbId=it).playbackTitle() }
            ?: TraktClient(app).lookupTmdb(id,show)
    } ?: throw ServiceError("Couldn’t verify the exact title.")

    fun changeList(host: Activity,m: MediaItem,add: Boolean,changed:()->Unit={}) {
        val app=host.applicationContext
        val anime=m.animeId()
        val owner=if (anime!=null) AniListClient(app).connectionKey() else TraktClient(app).connectionKey()
        execute(host,{
            val service=if (anime!=null) {
                AniListClient(app).plan(anime,owner ?: throw ServiceError("Connect AniList to edit Planning."),add)
                "AniList Planning"
            } else {
                val show=m.kind!=ItemKind.MOVIE
                val client=TraktClient(app)
                val t=resolve(app,m,show)
                if (client.connectionKey()!=owner || !client.allowed(t,show)) throw ServiceError("Title or account changed.")
                if (owner==null) {
                    val local=WatchLater(app)
                    if (local.contains(t,show)!=add) local.toggle(t,show)
                    if (local.contains(t,show)!=add) throw ServiceError("Check space in Watch later.")
                    "Watch later on this device"
                } else {
                    if (!SyncQueue(app,owner).submit(if (add) "add" else "remove",t,show=show))
                        throw ServiceError("Check pending changes for Trakt.")
                    "Trakt watchlist"
                }
            }
            ShelfChanges.changed(anime!=null)
            host.runOnUiThread { Toast.makeText(host,(if (add) "Saved to " else "Removed from ")+service,Toast.LENGTH_SHORT).show() }
        },changed)
    }

    fun toggle(host: Activity,m: MediaItem,done: Boolean,refresh: ()->Unit) {
        if (!m.canMark()) return
        val anime=m.animeId()
        confirm(host,m.title,done,anime!=null,m.kind==ItemKind.SHOW && m.absolute==null && m.animeFormat!="MOVIE") {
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
                    host.runOnUiThread { refresh() }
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
                        host.runOnUiThread { refresh() }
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
                refresh()
            }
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

internal fun MediaItem.animeId()=anime ?: id.substringAfter("anilist:","").toIntOrNull()
internal fun MediaItem.canMark()=released!=false && animeStatus!="NOT_YET_RELEASED"
