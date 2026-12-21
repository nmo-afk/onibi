package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle

/** A failed catalogue lookup never turns into a name-only autoplay request. */
internal class TitleRecoveryActivity : ServiceScreen() {
    private val tmdb by lazy { TmdbClient(applicationContext) }
    private val trakt by lazy { TraktClient(applicationContext) }
    private val original by lazy { intent.getIntExtra("tmdb",0).takeIf { it>0 } }
    private val year by lazy { intent.getIntExtra("year",0).takeIf { it>0 } }
    private val name by lazy { intent.getStringExtra("name").orEmpty() }
    private val isShow by lazy { intent.getBooleanExtra("tv",false) }
    private var choosing = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        home()
    }

    private fun home() {
        choosing = false
        screen("Find the right title",listOfNotNull(name,year?.toString(),if (isShow) "TV" else "Movie").joinToString("  ·  ")) {
            note("This listing has no usable IMDb ID. Confirm the correct edition before choosing a source.")
            original?.let { id ->
                if (tmdb.connected) action("Retry title lookup") { resolve(id) }
                if (trakt.connected) action("Match the same TMDb ID using Trakt") { resolve(id,true) }
            }
            if (tmdb.connected) {
                val query = field("Title or alternate spelling",name)
                action("Search for other editions") {
                    val text = query.text.toString().trim()
                    if (text.isEmpty()) return@action message("Enter the movie or series name.")
                    load("Looking for titles…",{ tmdb.search(text,isShow) }) { hits ->
                        if (hits.isEmpty()) message("No matching titles. Try a shorter title or open a library.")
                        else editions(hits)
                    }
                }
            }
            action("TMDb connection") { startActivity(Intent(this@TitleRecoveryActivity,TmdbActivity::class.java)) }
            action("Open my TorBox library") { startActivity(Intent(this@TitleRecoveryActivity,TorBoxActivity::class.java)) }
            action("Browse provider library") { startActivity(Intent(this@TitleRecoveryActivity,VideoLibrary::class.java)) }
            action("Browse files and folders") { startActivity(Intent(this@TitleRecoveryActivity,LocalFilesActivity::class.java)) }
            action("Back") { finish() }
        }
    }

    private fun editions(hits: List<TmdbTitle>) {
        choosing = true
        screen("Choose an edition","Check the year and description. A new edition has its own history.") {
            for (item in hits.distinctBy { it.id }.sortedBy { it.year.toIntOrNull()!=year }) {
                action("${item.title}   ·   ${item.year}   ·   TMDb ${item.id}") { resolve(item.id) }
                if (item.overview.isNotBlank()) note(item.overview.take(140))
            }
            action("Change search") { home() }
        }
    }

    private fun resolve(id: Int,viaTrakt: Boolean=false) {
        val connection = if (viaTrakt) trakt.connectionKey() else tmdb.connectionKey()
        load("Checking this edition…",{
            if (viaTrakt) trakt.lookupTmdb(id,isShow) else tmdb.title(id,null,isShow,refresh=true)?.let { item ->
                item.imdbId?.let { imdb -> PlaybackTitle(item.title,item.year,imdb,
                    releaseYear=item.year.toIntOrNull(),tmdbId=item.id,released=item.released) }
            }
        }) { chosen ->
            if (connection==null || connection!=(if (viaTrakt) trakt.connectionKey() else tmdb.connectionKey()))
                return@load message("Connection changed. Reopen this title.")
            if (chosen==null || chosen.tmdbId!=id || chosen.released==false) {
                if (!viaTrakt && trakt.connected && chosen==null) {
                    android.app.AlertDialog.Builder(this).setTitle("No verified IMDb ID")
                        .setMessage("Look up this exact TMDb ID using your Trakt account?")
                        .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                        .setPositiveButton("Look up") { _,_ -> resolve(id,true) }.show()
                } else message(if (chosen?.released==false) "This title is upcoming." else "No unique ID. Choose a different edition or browse your library.")
                return@load
            }
            val label = if (isShow) "Browse episodes" else "Choose a source"
            val warning = if (original!=null && original!=id || year!=null && chosen.releaseYear!=null && year!=chosen.releaseYear)
                "\nThis edition differs from the original listing." else ""
            android.app.AlertDialog.Builder(this).setTitle(Edition.label(chosen))
                .setMessage("TMDb $id   ·   ${chosen.imdbId}$warning")
                .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null)
                .setPositiveButton(label) { _,_ ->
                    if (connection!=(if (viaTrakt) trakt.connectionKey() else tmdb.connectionKey())) {
                        message("Connection changed. Reopen this title.")
                    } else startActivity(if (isShow) TraktActivity.showIntent(this,chosen,id)
                        else TitleSourcesActivity.intent(this,chosen,manual=true))
                }.show()
        }
    }

    override fun onRestart() { super.onRestart(); if (!choosing) home() }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        if (cancelRequest()) return
        if (choosing) home() else finish()
    }

    companion object {
        fun request(context: Context,item: MediaItem) = Intent(context,TitleRecoveryActivity::class.java)
            .putExtra("name",if (item.kind==ItemKind.EPISODE) item.subtitle.substringBefore("  ·").ifBlank { item.title } else item.title)
            .putExtra("year",item.year ?: 0).putExtra("tv",item.kind!=ItemKind.MOVIE)
            .putExtra("tmdb",item.tmdbId ?: 0)
    }
}
