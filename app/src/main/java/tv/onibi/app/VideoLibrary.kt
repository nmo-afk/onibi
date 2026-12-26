package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

internal data class ProviderVideo(val id:String, val name:String, val series:Boolean, val extension:String,
    val year:Int?=null, val imdb:String?=null, val tmdb:Int?=null, val season:Int?=null, val episode:Int?=null, val seriesName:String?=null) {
    // Presentation only. Do not include these fields in provider identity or offer deduplication.
    var still: String?=null
    var overview: String?=null
    val label get() = listOfNotNull(name,year?.toString(),season?.let { "S$it E$episode" }).joinToString(" · ")
    fun url(account:XtreamAccount) = account.videoUrl(if (series) "series" else "movie", id, extension)
}

/** Check the series envelope. Episode-level external IDs can belong to the episode itself. */
internal object XtreamEdition {
    fun details(parent: ProviderVideo, data: JSONObject?): ProviderVideo? {
        if (data==null) return parent
        val id = data.optString("series_id").takeIf { it.matches(Regex("[0-9]{1,20}")) }
        val imdb = listOf("imdb_id","imdb").mapNotNull { key ->
            data.optString(key).takeIf { it.matches(Regex("tt[0-9]{6,12}")) }
        }.distinct()
        val tmdb = listOf("tmdb_id","tmdb").mapNotNull { key ->
            data.optString(key).toIntOrNull()?.takeIf { it>0 }
        }.distinct()
        val year = listOf("year","releaseDate","release_date").mapNotNull { key ->
            data.optString(key).take(4).toIntOrNull()?.takeIf { it in 1900..2099 }
        }.distinct()
        if (id!=null && id!=parent.id || imdb.size>1 || tmdb.size>1 || year.size>1) return null
        if (parent.imdb!=null && imdb.isNotEmpty() && parent.imdb!=imdb.first() ||
            parent.tmdb!=null && tmdb.isNotEmpty() && parent.tmdb!=tmdb.first() ||
            parent.year!=null && year.isNotEmpty() && parent.year!=year.first()) return null
        return parent.copy(name=(data.opt("name") as? String)?.take(180)?.takeIf { it.isNotBlank() } ?: parent.name,
            imdb=parent.imdb ?: imdb.singleOrNull(),tmdb=parent.tmdb ?: tmdb.singleOrNull(),year=parent.year ?: year.singleOrNull())
    }

    fun fingerprint(scope: String,p: ProviderVideo): String = opaque(
        "xtream|$scope|${p.id}|${p.series}|${p.imdb}|${p.tmdb}|${p.year}|${p.name}")

    fun offer(t: PlaybackTitle,scope: String,parent: ProviderVideo,item: ProviderVideo): StreamChoice {
        val match = providerMatch(t,parent,item)
        val resolution = StreamSources.pixels(item.name+" "+parent.name)
        return StreamChoice("Xtream",item.label,resolution,null,null,SourceRegistry.XTREAM,
            video=item,match=match,owner=scope,hls=item.extension.equals("m3u8",true),
            catalogPack=if (t.series && match==Match.CHECKED) fingerprint(scope,parent) else null)
    }
}

internal class ProviderCatalog(private val context: Context, private val account: XtreamAccount) {
    private val idPattern = Regex("[0-9]{1,20}")
    private val format = Regex("[a-zA-Z0-9]{1,8}")
    private val yearPattern = Regex("""\b(?:19|20)\d\d\b""")
    private val scope = account.scope

    fun update(series: Boolean): Int {
        val kind = if (series) "series" else "movie"
        val action = if (series) "get_series" else "get_vod_streams"
        val categories = mutableMapOf<String,String>()
        ProviderData.rows(account.apiUrl(if (series) "get_series_categories" else "get_vod_categories")) { row ->
            categories[row["category_id"].orEmpty()] = row["category_name"].orEmpty().take(100)
        }
        return GuideStore(context,scope).use { store ->
            store.transaction { db ->
                db.delete("catalog","owner=? AND kind=?", arrayOf(scope,kind))
                var count = 0
                db.compileStatement("INSERT OR REPLACE INTO catalog VALUES(?,?,?,?,?,?,?,?,?)").use { stmt ->
                    ProviderData.rows(account.apiUrl(action)) { row ->
                        val id = row[if (series) "series_id" else "stream_id"]?.takeIf { it.matches(idPattern) } ?: return@rows
                        val name = row["name"]?.take(180)?.takeIf { it.isNotBlank() } ?: return@rows
                        val ext = row["container_extension"].orEmpty()
                        if (!series && !ext.matches(format)) return@rows
                        val year = yearPattern.find(row["year"].orEmpty()+" "+row["releaseDate"].orEmpty()+" "+name)?.value.orEmpty()
                        val imdb = (row["imdb_id"] ?: row["imdb"]).orEmpty().takeIf { it.matches(Regex("tt[0-9]{6,12}")) }.orEmpty()
                        val tmdb = (row["tmdb_id"] ?: row["tmdb"])?.toIntOrNull()?.takeIf { it>0 }?.toString().orEmpty()
                        val group = categories[row["category_id"].orEmpty()].orEmpty().ifBlank { "Other" }
                        if (++count > 100000) throw XtreamError("Catalogue too large. Saved data kept.")
                        listOf(scope,kind,id,name,year,ext,imdb,tmdb,group).forEachIndexed { i, v -> stmt.bindString(i+1,v) }
                        stmt.executeInsert()
                    }
                }
                if (count == 0) throw XtreamError("No compatible titles supplied. Saved data kept.")
                store.mark(db,"catalog:$kind")
                count
            }
        }
    }
    fun categories(series: Boolean) = GuideStore(context,scope).use { store ->
        store.readableDatabase.rawQuery("SELECT DISTINCT category FROM catalog WHERE owner=? AND kind=? ORDER BY category COLLATE NOCASE",
            arrayOf(scope,if (series) "series" else "movie")).use { c -> buildList {
            while (c.moveToNext()) add(c.getString(0))
        } }
    }
    fun query(series: Boolean, group: String?=null, offset:Int=0, search:String="", target: PlaybackTitle?=null): List<ProviderVideo> {
        val args = mutableListOf(scope,if (series) "series" else "movie")
        var filter = ""
        if (group != null) {
            filter += " AND category=?"
            args.add(group)
        }
        if (target != null) {
            val raw = Edition.name(target).trim().substringBefore(" (")
            filter += " AND (imdb=? OR (tmdb<>'' AND tmdb=?) OR instr(lower(name),lower(?))>0)"
            args.addAll(listOf(target.imdbId,target.tmdbId?.toString().orEmpty(),raw))
        } else if (search.isNotBlank()) {
            filter += " AND instr(lower(name),lower(?))>0"
            args.add(search)
        }
        return GuideStore(context,scope).use { store ->
            store.readableDatabase.rawQuery("SELECT id,name,ext,year,imdb,tmdb FROM catalog WHERE owner=? AND kind=?$filter ORDER BY name COLLATE NOCASE LIMIT 201 OFFSET ?",
                (args + offset.toString()).toTypedArray()).use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val v = ProviderVideo(c.getString(0),c.getString(1),series,c.getString(2),c.getInt(3).takeIf { it>0 },
                            c.getString(4).ifBlank { null },c.getInt(5).takeIf { it>0 })
                        if (target != null) {
                            if (v.imdb!=null && v.imdb!=target.imdbId) continue
                            if (v.tmdb!=null && target.tmdbId!=null && v.tmdb!=target.tmdbId) continue
                            if (v.year!=null && target.releaseYear!=null && v.year!=target.releaseYear) continue
                            val name = Sports.normalize(v.name.replace(yearPattern,""))
                            if (v.imdb!=target.imdbId && (v.tmdb==null || v.tmdb!=target.tmdbId) &&
                                name!=Sports.normalize(Edition.name(target))) continue
                            if (Edition.evaluate(target,v.label,true).blocked) continue
                        }
                        add(v)
                    }
                }
            }
        }
    }
    fun episodes(show: ProviderVideo,display: Boolean=false): List<ProviderVideo> {
        val result = ProviderData.request(account.apiUrl("get_series_info","series_id" to show.id))
        if (result.code !in 200..299) throw XtreamError("This series is unavailable.")
        val payload = JSONObject(result.body)
        val parent = XtreamEdition.details(show,payload.optJSONObject("info"))
            ?: throw CatalogueConflict()
        val root = payload.opt("episodes")
        val resultList = mutableListOf<ProviderVideo>()
        fun collect(array: JSONArray, fallback: Int?) {
            for (i in 0 until array.length()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val row = array.optJSONObject(i) ?: continue
                if (row.has("series_id") && row.optString("series_id").matches(idPattern) &&
                    row.optString("series_id")!=show.id) continue
                val season = row.optInt("season",fallback ?: -1)
                if (fallback!=null && season!=fallback) continue
                val episode = row.optInt("episode_num",-1)
                val id = row.optString("id")
                val ext = row.optString("container_extension")
                if (season<0 || episode<=0 || !id.matches(idPattern) || !ext.matches(format)) continue
                resultList += ProviderVideo(id,(row.opt("title") as? String)?.take(200)?.ifBlank { parent.name } ?: parent.name,
                    true,ext,parent.year,parent.imdb,parent.tmdb,season,episode,seriesName=parent.name).also { v ->
                        if (display) row.optJSONObject("info")?.let { details ->
                            v.still=Artwork.address(details.opt("movie_image") as? String)?.toString()
                            v.overview=(details.opt("plot") as? String)?.cleanLabel(420)
                        }
                    }
            }
        }
        when (root) {
            is JSONObject -> for (key in root.keys()) root.optJSONArray(key)?.let { collect(it,key.toIntOrNull()) }
            is JSONArray -> {
                collect(root,null)
                for (i in 0 until root.length()) root.optJSONArray(i)?.let { collect(it,null) }
            }
        }
        val repeated = resultList.groupBy { it.id }.filterValues { entries ->
            entries.map { it.season to it.episode }.distinct().size>1
        }.keys
        return resultList.filterNot { it.id in repeated }.distinct().sortedWith(compareBy({it.season},{it.episode}))
    }
}

/** This browser also exposes unmatched provider titles without attributing them to a Trakt identity. */
internal class VideoLibrary : ServiceScreen() {
    private lateinit var account: XtreamAccount
    private val catalog by lazy { ProviderCatalog(applicationContext,account) }
    private var series = false
    private var group: String? = null
    private var term = ""
    private var offset = 0
    private var depth = 0
    private var titles = emptyList<ProviderVideo>()
    private var groups = emptyList<String>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = xtream() ?: return finish()
        series = intent.getBooleanExtra("series",false)
        group = intent.getStringExtra("category")
        term = intent.getStringExtra("query").orEmpty()
        home()
        if (group!=null || term.isNotBlank()) {
            val id = intent.getStringExtra("select")
            load("Opening saved titles…",{ catalog.query(series,group,0,term) }) {
                titles = it
                render()
                it.firstOrNull { v -> v.id==id }?.let { v -> choose(v) }
            }
        }
    }
    private fun home() {
        depth = 0
        screen("Provider library","Only download the catalogues you want. Videos open when you select them.") {
            for (shows in listOf(false,true)) {
                val name = if (shows) "series" else "movies"
                action("Browse $name") { series = shows; categories() }
                action("Download or update $name") {
                    load("Saving titles…",{ catalog.update(shows) }) { count -> message("$count titles saved.") }
                }
            }
        }
    }
    private fun categories() {
        load("Opening categories…",{ catalog.categories(series) }) { items ->
            groups = items
            showGroups(0)
        }
    }
    private fun showGroups(page:Int) {
        depth = 1
        group = null
        screen(if (series) "Series" else "Movies","Saved provider categories") {
            if (groups.isEmpty()) note("Download this catalogue first.")
            val search = field("Search this catalogue")
            action("Find titles") {
                term = search.text.toString().trim()
                list(0)
            }
            groups.drop(page*32).take(32).forEach { name ->
                action(name) { term=""; group=name; list(0) }
            }
            if ((page+1)*32<groups.size) action("More categories") { showGroups(page+1) }
            if (page>0) action("Previous categories") { showGroups(page-1) }
            action("Provider library") { home() }
        }
    }
    private fun list(begin:Int) {
        load("Opening saved titles…",{ catalog.query(series,group,begin,term) }) {
            offset = begin
            titles = it
            render()
        }
    }
    private fun render() {
        browser?.close()
        browser=null
        files=emptyMap()
        depth=2
        screen(group ?: "Search results","Provider files play without automatic Trakt matching.") {
            if (titles.isEmpty()) note("No matching titles.")
            for (v in titles.take(36)) action(v.label,v.id) { choose(v) }
            if (titles.size>36) action("More titles") { list(offset+36) }
            if (offset>0) action("Previous titles") { list(offset-36) }
            action("Categories") { showGroups(0) }
        }
    }
    private fun choose(v: ProviderVideo) {
        if (series) load("Loading episodes…",{ catalog.episodes(v,display=true) }) { episodePage(v,it) }
        else confirm(v)
    }
    private var browser: SeasonBrowser?=null
    private var files=emptyMap<Int,List<ProviderVideo>>()
    private var fileOwner: String?=null
    private fun fileKey(v: ProviderVideo)="provider/${account.scope}/${v.series}/${v.id}"

    private fun episodePage(show: ProviderVideo,items: List<ProviderVideo>) {
        if (xtream()?.scope!=account.scope) return finish()
        depth=3
        val display=EpisodeDisplay(this)
        files=items.groupBy { requireNotNull(it.season) }
        fileOwner=TraktClient(this).connectionKey()
        val seasons=orderedSeasons(files.map { SeasonDetails(it.key,count=it.value.size) },display.showSpecials)
        if (seasons.isEmpty()) {
            screen(show.name,"No playable episodes with season and episode numbers.") { action("Back") { render() } }
            return
        }
        val ui=SeasonBrowser(this,tv,show.name,seasons,display,::showFiles,{ row ->
            if (xtream()?.scope!=account.scope || TraktClient(this).connectionKey()!=fileOwner) finish()
            else files[row.season]?.firstOrNull { it.id==row.key }?.let(::confirm)
        },back={ render() })
        browser=ui
        val progress=FileProgress(this,fileOwner)
        val current=if (!display.autoFocus) null else items.firstOrNull { progress.read(opaque(fileKey(it)))>0 }
        ui.display(current?.season ?: seasons.first().number,current?.id)
    }

    private fun showFiles(n: Int) {
        val progress=FileProgress(this,fileOwner)
        val rows=files[n].orEmpty().map { item ->
            val id=opaque(fileKey(item))
            val mark=progress.mark(id)
            EpisodeLine(item.id,requireNotNull(item.episode),item.name,n,item.overview,item.still,
                percent=mark.takeIf { it in 1..94 }?.toDouble(),watched=mark==100,resumeMs=progress.read(id))
        }
        val anchor=rows.firstOrNull { it.resumeMs>0 } ?: rows.firstOrNull { !it.watched }
        browser?.present(n,rows.map { if (it===anchor) it.copy(current=true) else it })
    }

    override fun onResume() {
        super.onResume()
        val ui=browser ?: return
        if (xtream()?.scope!=account.scope || TraktClient(this).connectionKey()!=fileOwner) return finish()
        showFiles(ui.season)
    }

    override fun onDestroy() {
        browser?.close()
        super.onDestroy()
    }

    private fun confirm(v:ProviderVideo) {
        AlertDialog.Builder(this).setTitle(v.label).setMessage("Play this provider file without updating Trakt?")
            .setPositiveButton("Play") { _,_ -> startActivity(playbackIntent(v.name,"Provider library",v.url(account))
                .putExtra("provider_scope",account.scope)
                .putExtra("provider_episode",v.series && v.episode!=null).resumeFile(this,fileKey(v))) }
            .setNegativeButton("Cancel",null).show()
    }
    override fun onStop() {
        cancelRequest()
        super.onStop()
    }
    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        if (cancelRequest()) { message(""); return }
        when(depth) {
            3 -> if (browser?.backToRail()!=true) render()
            2 -> showGroups(0)
            1 -> home()
            else -> finish()
        }
    }
}
