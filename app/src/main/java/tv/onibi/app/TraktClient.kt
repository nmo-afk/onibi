package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class TraktEntry(
    val title: PlaybackTitle,
    val isShow: Boolean,
    val summary: String,
    val tmdbId: Int? = null,
    val network: String? = null,
    val genres: List<String> = emptyList(),
    val language: String? = null,
    val certificate: String? = null,
    val rating: Double? = null,
    val poster: String? = null
)

internal fun traktFilter(category: MediaItem): String {
    val label=category.title
    val slug=category.tags.firstOrNull()?.takeIf {
        category.id.substringAfter('/')==it && it.matches(Regex("[a-z0-9-]{1,100}"))
    }
    return when (category.id.substringBefore('/').substringBefore(':')) {
        "language" -> {
            val language=java.util.Locale.getISOLanguages().firstOrNull {
                java.util.Locale(it).getDisplayLanguage(java.util.Locale.ENGLISH).equals(label,true)
            } ?: throw ServiceError("Unknown original language.")
            // Some Android versions enumerate legacy ISO aliases first. The
            // catalogue APIs accept the current codes for these same languages.
            val code=when (language) {
                "ji" -> "yi"
                "iw" -> "he"
                "in" -> "id"
                else -> language
            }
            "languages=$code"
        }
        "certificate" -> "certifications="+OnibiHttp.encode(slug ?: label.lowercase())
        "genre" -> "genres="+OnibiHttp.encode(slug ?: searchText(label).replace(" ","-"))
        "studio" -> {
            require(category.id.substringAfter('/').toIntOrNull()?.let { it>0 }==true)
            val slug=category.tags.firstOrNull()?.takeIf { it.matches(Regex("[a-z0-9-]+")) }
                ?: searchText(label).replace(" ","-")
            require(slug.isNotBlank())
            "studios="+OnibiHttp.encode(slug)
        }
        "year" -> "years="+label.toInt()
        "decade" -> label.removeSuffix("s").toInt().let { "years=$it-${it+9}" }
        else -> throw ServiceError("This filter requires a metadata connection.")
    }
}

internal data class TraktTitlePage(val items: List<TraktEntry>,val more: Boolean,val numbered: Boolean)

internal class NetworkUnavailable : ServiceError("Network catalogue unavailable.")

internal class TraktClient(context: Context,private val publicRequest: ((String)->OnibiHttp.Response)?=null) {

    private fun catalogueRequest(path: String): OnibiHttp.Response {
        publicRequest?.let { return it(path) }
        val owner=connectionKey()
        if (owner!=null) return try { response(path,expected=owner,optional=true) }
            catch (_: TraktEndpointUnavailable) { throw NetworkUnavailable() }
        val id=config()?.id ?: BuildConfig.TRAKT_CLIENT_ID.takeIf { it.isNotBlank() } ?: throw NetworkUnavailable()
        if (android.os.SystemClock.elapsedRealtime()<waitUntil) throw ServiceError("Trakt requested a pause. Try again later.")
        val result=OnibiHttp.request("https://api.trakt.tv/$path","GET",
            mapOf("trakt-api-key" to id,"trakt-api-version" to "2","User-Agent" to userAgent))
        if (result.code==429) waitUntil=android.os.SystemClock.elapsedRealtime()+
            (result.retryAfterSeconds ?: 60L).coerceAtLeast(1L)*1000
        if (result.code in listOf(401,403,404,405,501)) throw NetworkUnavailable()
        checkTraktResponse(result,TraktOperation.DATA)
        return result
    }

    private fun pageOf(reply: OnibiHttp.Response,page: Int,list: String,show: Boolean,limit: Int=CataloguePager.SIZE): TraktTitlePage {
        if (reply.pageNumber!=null && reply.pageNumber!=page) throw ServiceError("Trakt returned the wrong page.")
        val records=JSONArray(reply.body)
        val size=reply.pageLimit?.takeIf { it>0 } ?: limit
        val more=reply.pageCount?.let { page<it } ?: reply.itemCount?.let { page.toLong()*size<it }
            ?: (records.length()>=size)
        return TraktTitlePage(titleRows(records,list,show),more,reply.pageNumber==page && (reply.pageCount!=null || reply.itemCount!=null))
    }

    fun filterPage(show: Boolean,category: MediaItem,page: Int): TraktTitlePage {
        val filter=traktFilter(category)
        val kind=if (show) "shows" else "movies"
        val result=pageOf(catalogueRequest("$kind/watched/all?$filter&extended=full,images&page=$page&limit=49"),page,"filter",show)
        // Trakt's languages filter also includes secondary spoken languages.
        if (!filter.startsWith("languages=")) return result
        val code=filter.substringAfter('=')
        return result.copy(items=result.items.filter { it.language==code })
    }

    fun studios(imdb: String,show: Boolean): List<MediaItem> {
        require(imdb.matches(Regex("tt[0-9]{6,12}")))
        val kind=if (show) "shows" else "movies"
        val records=JSONArray(catalogueRequest("$kind/$imdb/studios").body)
        return (0 until records.length()).mapNotNull { index ->
            val studio=records.optJSONObject(index) ?: return@mapNotNull null
            val id=studio.optJSONObject("ids")?.optInt("trakt") ?: studio.optInt("id")
            val label=(studio.opt("name") as? String)?.trim().orEmpty()
            if (id<=0 || label.isEmpty()) return@mapNotNull null
            MediaItem("studio/$id",label,"Studio","Browse $kind from $label",ItemKind.CATEGORY,
                tags=listOfNotNull(studio.optJSONObject("ids")?.opt("slug") as? String))
        }.distinctBy { it.id }
    }

    fun filterDirectory(tv: Boolean,genres: Boolean): List<MediaItem> {
        val type=if (tv) "shows" else "movies"
        val path=(if (genres) "genres/" else "certifications/")+type
        if (publicRequest!=null) return Directory.filters(catalogueRequest(path).body,genres)
        return Directory.cached(app,"trakt/$path",{ Directory.filters(it,genres) }) { catalogueRequest(path).body }
    }

    fun networkEntries()=traktPages("networks",::catalogueRequest,NetworkDirectory::parsePage)

    fun networkDirectory(): List<String> {
        fun read()=traktPages("networks",::catalogueRequest,Directory::networkNames)
        if (publicRequest!=null) return read()
        return Directory.cached(app,"trakt/networks",{ Directory.networkNames(JSONArray(it)) }) {
            JSONArray(read()).toString()
        }
    }

    fun networkPage(name: String,page: Int,country: String?=null): TraktTitlePage {
        fun key(value: String)=searchText(CatalogueBrands.find(value)?.name ?: value)
        // Trakt silently ignores network_ids and returns an unfiltered popularity list.
        // The all-time chart accepts the network's display name, including spaces.
        if (name.isBlank() || name.length>160) throw NetworkUnavailable()
        val network=when (name) {
            "ITV1" -> "ITV"
            "Prime Video" -> "Amazon"
            else -> name
        }
        val reply=catalogueRequest("shows/watched/all?networks=${OnibiHttp.encode(network)}&extended=full,images&page=$page&limit=49")
        if (reply.pageNumber!=null && reply.pageNumber!=page) throw NetworkUnavailable()
        val batch=pageOf(reply,page,"network",true)
        // Unknown names can silently return the global all-time chart. Check the
        // actual IDs before accepting an unusually large response as filtered.
        if (page==1 && (reply.itemCount ?: 0)>=30_000 && batch.items.isNotEmpty()) {
            val control=pageOf(catalogueRequest("shows/watched/all?extended=full,images&page=1&limit=49"),1,"network",true)
            if (batch.items.map { it.title.imdbId to it.tmdbId }==control.items.map { it.title.imdbId to it.tmdbId })
                throw NetworkUnavailable()
        }
        val target=key(name)
        val matches=batch.items.filter {
            val returned=it.network.orEmpty()
            val label=if (country.isNullOrBlank()) returned else returned.removeSuffix(" ($country)")
            key(label)==target
        }
        if (page==1 && matches.isEmpty() && !batch.more && batch.items.isNotEmpty()) throw NetworkUnavailable()
        return batch.copy(items=matches)
    }

    private val app = context.applicationContext
    private val secrets = OnibiSecrets(context)
    private val userAgent = "Onibi/${BuildConfig.VERSION_NAME}"
    private data class Config(val id: String, val redirect: String)
    private class Session(val access: String, val refresh: String, val connection: String)

    val connected: Boolean get() = session() != null && config() != null

    fun connectionKey(): String? = session()?.connection

    fun start(id: String, redirect: String): DeviceGrant {
        val clientId = id.trim()
        val callback = redirect.trim()
        if (!clientId.matches(Regex("[A-Za-z0-9_-]{16,128}")) ||
            callback.isBlank() || callback.length > 400
        ) throw ServiceError("Enter your registered Trakt client ID and redirect URI.")
        val request = JSONObject().put("client_id", clientId)
        val response = oauth("device/code", request)
        checkTraktResponse(response, TraktOperation.REQUEST_CODE)
        val result = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ServiceError("Trakt returned an invalid authorisation response.")
        val code = result.opt("user_code") as? String
        val device = result.opt("device_code") as? String
        val uri = runCatching { OnibiHttp.parseUrl(result.optString("verification_url")) }.getOrNull()
        if (code.isNullOrBlank() || device.isNullOrBlank() || uri == null || uri.scheme != "https" ||
            uri.port !in listOf(-1, 443) ||
            uri.host.lowercase() !in listOf("trakt.tv", "www.trakt.tv", "auth.trakt.tv", "app.trakt.tv")
        ) throw ServiceError("Trakt returned an invalid authorisation response.")
        synchronized(refreshLock) {
            forgetSession()
            secrets.write(CONFIG, JSONObject().put("id", clientId).put("redirect", callback).toString())
        }
        return DeviceGrant(
            code, uri.toString(), device, result.optInt("interval", 5).coerceAtLeast(1),
            expiresInSeconds = result.optInt("expires_in").takeIf { it > 0 }
        )
    }

    fun complete(grant: DeviceGrant): Boolean {
        val client = config() ?: throw ServiceError("Start a new Trakt authorisation.")
        val response = oauth("device/token", JSONObject().put("code", grant.deviceCode).put("client_id", client.id))
        if (!checkTraktResponse(response, TraktOperation.POLL_CODE)) return false
        synchronized(refreshLock) {
            if (config() != client) throw ServiceError("Start a new Trakt authorisation.")
            save(response.body)
        }
        return true
    }

    private fun forgetSession() {
        val previous = connectionKey()
        secrets.write(SESSION, null)
        if (previous != null) {
            LocalProgress.detach(app,previous)
            for (prefix in listOf("watch_later_", "source_history_", "file_progress_"))
                app.getSharedPreferences(prefix + previous,Context.MODE_PRIVATE).edit().clear().apply()
            app.getSharedPreferences("pending_$previous",Context.MODE_PRIVATE).edit().clear().apply()
            app.getSharedPreferences("rows_$previous",Context.MODE_PRIVATE).edit().clear().apply()
            app.getSharedPreferences("viewing_seeds_$previous",Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
    fun disconnect() = synchronized(refreshLock) { forgetSession() }

    fun userLists(): List<Pair<Long,String>> {
        val owner=connectionKey() ?: return emptyList()
        return traktPages("users/me/lists",{ url -> response(url,expected=owner) }) { array ->
            (0 until array.length()).mapNotNull { i ->
                val row = array.optJSONObject(i) ?: return@mapNotNull null
                val id = row.optJSONObject("ids")?.optLong("trakt")?.takeIf { it>0 } ?: return@mapNotNull null
                id to row.optString("name","My list").take(100)
            }
        }
    }

    /** Exact TMDb ID recovery only. Never infer the edition from a free-text result. */
    fun lookupTmdb(id: Int, tv: Boolean): PlaybackTitle? {
        val account = connectionKey() ?: return null
        if (id<=0 || !connected) return null
        val type = if (tv) "show" else "movie"
        val rows = JSONArray(get("search/tmdb/$id?type=$type",expected=account))
        if (rows.length()>50 || account!=connectionKey()) return null
        return (0 until rows.length()).mapNotNull { i ->
            val hit = rows.optJSONObject(i)?.takeIf { it.optString("type")==type } ?: return@mapNotNull null
            val item = hit.optJSONObject(type) ?: return@mapNotNull null
            val ids = item.optJSONObject("ids")?.takeIf { it.optInt("tmdb")==id } ?: return@mapNotNull null
            val imdb = ids.optString("imdb").takeIf { it.matches(Regex("tt[0-9]{6,12}")) } ?: return@mapNotNull null
            val name = (item.opt("title") as? String)?.cleanLabel()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val year = item.optInt("year").takeIf { it in 1880..2200 }
            PlaybackTitle(name,year?.toString().orEmpty(),imdb,releaseYear=year,tmdbId=id)
        }.distinctBy { it.imdbId to it.releaseYear }.singleOrNull()
    }

    fun movies(list: String): List<TraktEntry> = titles(list, false)
    fun shows(list: String): List<TraktEntry> = titles(list, true)

    private fun titlePath(list: String,show: Boolean): String {
        val kind = if (show) "shows" else "movies"
        return when (list) {
            "trending" -> "$kind/trending?limit=20&extended=full"
            "box_office" -> "movies/boxoffice?extended=full"
            "watchlist" -> "sync/watchlist/$kind?limit=30&extended=full"
            "recommended" -> "recommendations/$kind?limit=24&extended=full"
            "progress" -> "sync/playback/${if (show) "episodes" else "movies"}?extended=full"
            "history" -> "sync/history/${if (show) "episodes" else "movies"}?limit=35&extended=full"
            else -> {
                val number = list.takeIf { it.startsWith("list:") }?.substringAfter(':')?.toLongOrNull()?.takeIf { it>0 }
                    ?: throw ServiceError("Unknown Trakt list.")
                "users/me/lists/$number/items/$kind?limit=30&extended=full"
            }
        }
    }

    fun listPage(list: String,show: Boolean,page: Int,owner: String): TraktTitlePage =
        accountPage(list,show,page) { path -> response(path,expected=owner) }

    internal fun accountPage(list: String,show: Boolean,page: Int,fetch: (String)->OnibiHttp.Response): TraktTitlePage {
        val path=titlePath(list,show).substringBefore('?')
        // Recommendations can be returned as a limit-only list without page headers.
        // Request the larger batch once and let the wall split it into groups of 49.
        val size=if (list=="recommended") 100 else CataloguePager.SIZE
        val result=fetch("$path?extended=full,images&limit=$size&page=$page")
        return pageOf(result,page,list,show,size)
    }

    private fun titles(list: String, show: Boolean): List<TraktEntry> {
        val path=titlePath(list,show)
        if (list=="progress") {
            val owner=connectionKey() ?: throw ServiceError("Reconnect Trakt.")
            return traktPages(path,{ url -> response(url,expected=owner) }) { records ->
                titleRows(records,list,show).filter { it.title.progressPercent!=null && it.title.released!=false }
            }.sortedByDescending { it.title.updatedAt }.distinctBy { it.title.providerId }
        }
        return titleRows(JSONArray(get(path)),list,show).distinctBy { it.title.providerId }
    }

    private fun titleRows(records: JSONArray,list: String,show: Boolean): List<TraktEntry> {
        val separate=if (list in setOf("history","progress","recommended")) AnimeIdentities(app) else null
        return (0 until records.length()).mapNotNull { index ->
            val entry = records.optJSONObject(index) ?: return@mapNotNull null
            val media = entry.optJSONObject(if (show) "show" else "movie") ?: entry
            if (separate?.matches(media,show)==true) return@mapNotNull null
            val series = if (show) entry.optJSONObject("episode") else null
            val ids = media.optJSONObject("ids")
            val tmdb = ids?.optInt("tmdb", 0)?.takeIf { it > 0 }
            val imdb = ids?.optString("imdb")?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) }.orEmpty()
            // A public title can be opened and enriched by TMDb ID alone. Playback
            // and account feeds still require an independently resolved IMDb ID.
            if (imdb.isEmpty() && (tmdb==null || list !in setOf("filter","network") || series!=null)) return@mapNotNull null
            val showTitle = media.optString("title").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val episode = series?.optInt("number", -1)?.takeIf { it > 0 }
            val season = series?.optInt("season", -1)?.takeIf { it >= 0 }
            val playableEpisode = season != null && episode != null
            val summary = (series ?: media).optString("overview")
            val year = media.optInt("year", -1).takeIf { it > 0 }?.toString().orEmpty()
            val progress = entry.optDouble("progress").takeIf { it.isFinite() && it > 0.0 && it < 100.0 }
            val title = if (playableEpisode) {
                PlaybackTitle(series?.optString("title").orEmpty().ifBlank { "Episode $episode" },
                    "$showTitle  ·  S$season E$episode", imdb, season, episode, progress, year.toIntOrNull())
            } else PlaybackTitle(showTitle, year, imdb, progressPercent = progress, releaseYear = year.toIntOrNull())
            if (show && !playableEpisode && list in setOf("history","progress")) return@mapNotNull null
            val stamp = instantMillis(entry.optString(if (list=="history") "watched_at" else "paused_at"))
            TraktEntry(title.copy(tmdbId=tmdb,updatedAt=stamp,released=series?.let { aired(it.optString("first_aired")) }
                ?: if (progress != null || list=="history") true else null), show && !playableEpisode, summary, tmdb,
                (media.opt("network") as? String)?.takeIf { it.isNotBlank() },
                media.optJSONArray("genres")?.let { values ->
                    (0 until minOf(20,values.length())).mapNotNull { i ->
                        (values.opt(i) as? String)?.takeIf { it.isNotBlank() }?.take(50)
                            ?.split('-')?.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
                    }
                }.orEmpty(),
                (media.opt("language") as? String)?.takeIf { it.matches(Regex("[a-z]{2,3}")) },
                (media.opt("certification") as? String)?.trim()?.takeIf { it.length in 1..20 },
                media.optDouble("rating").takeIf { it>0 && it<=10 },
                media.optJSONObject("images")?.optJSONArray("poster")?.optString(0)?.let {
                    val url=if (it.startsWith("image.tmdb.org/")) "https://$it" else it
                    Artwork.address(url)?.toString()
                })
        }
    }

    fun onWatchlist(title:PlaybackTitle,show:Boolean,owner:String):Boolean {
        val kind=if (show) "show" else "movie"
        return traktPages("sync/watchlist/"+kind+"s",{ response(it,expected=owner) }) { rows ->
            (0 until rows.length()).mapNotNull { index ->
                rows.optJSONObject(index)?.optJSONObject(kind)?.optJSONObject("ids")?.let { ids ->
                    ids.optString("imdb")==title.imdbId || (title.tmdbId!=null && title.tmdbId==ids.optInt("tmdb"))
                }
            }
        }.any { it }
    }

    fun finishedTitle(title:PlaybackTitle,show:Boolean,owner:String):Boolean? {
        if (!show) return JSONArray(get("sync/history/movies/${title.imdbId}?limit=1",expected=owner)).length()>0
        val progress=JSONObject(get("shows/${title.imdbId}/progress/watched?specials=false",expected=owner))
        val aired=progress.optInt("aired")
        return if(aired>0) progress.getInt("completed")>=aired else null
    }

    fun watchedIds(tv:Boolean):Set<Int> {
        val owner=connectionKey() ?: return emptySet()
        val kind=if (tv) "show" else "movie"
        val data=JSONArray(get("sync/watched/$kind"+"s",expected=owner))
        if (owner!=connectionKey()) return emptySet()
        return buildSet {
            for (i in 0 until data.length()) {
                val row=data.optJSONObject(i) ?: continue
                if (row.optInt("plays",1)>0) row.optJSONObject(kind)?.optJSONObject("ids")?.optInt("tmdb")?.takeIf { it>0 }?.let(::add)
            }
        }
    }

    fun allowed(title: PlaybackTitle,show: Boolean=false)=title.forTrakt &&
        !AnimeIdentities(app).matches(title.imdbId,title.tmdbId,show || title.series)

    // Explicit read-only review. No item IDs, removal controls or queued changes.
    fun reviewAnime(owner: String): List<String> {
        val activities=JSONArray(get("sync/history?extended=full&page=1&limit=100",expected=owner))
        if (connectionKey()!=owner) throw ServiceError("Trakt account changed.")
        return AnimeIdentities(app).review(activities)
    }

    fun pausedEpisodes(owner: String) = traktPages("sync/playback/episodes?extended=full",
        { url -> response(url,expected=owner) }) { page ->
        parseTvPage(page,TvFeed.PAUSED).mapNotNull { it.next }
    }.let { rows ->
        val anime=AnimeIdentities(app)
        rows.filterNot { anime.matches(it.imdbId,it.tmdbId,true) }
    }.sortedByDescending { it.progressTime }.distinctBy { it.id }

    fun tvProgress(owner: String): TraktTvProgress {
        val anime=AnimeIdentities(app)
        fun List<TraktSeriesProgress>.regular()=filterNot { anime.matches(it.show.imdbId,it.show.tmdbId,true) }
        fun read(path: String, kind: TvFeed) = traktPages(path,
            { url -> response(url,expected=owner,optional=true) }) { parseTvPage(it,kind).regular() }
        val watched = try {
            read("sync/progress/watched?hide_completed=true&extended=full",TvFeed.WATCHED)
        } catch (_: TraktEndpointUnavailable) {
            // Older servers can return a single unpaged watched snapshot.
            parseTvPage(JSONArray(get("sync/watched/shows?extended=full",expected=owner)),TvFeed.LEGACY).regular()
        }
        val next = try {
            read("sync/progress/up_next?extended=full",TvFeed.UP_NEXT)
        } catch (_: TraktEndpointUnavailable) {
            return TraktTvProgress.from(watched,emptyList(),partial=watched.any { it.next==null })
        } catch (e: ServiceError) {
            // A partial refresh can update series without throwing away known episode cards.
            if (owner!=connectionKey() || watched.isEmpty()) throw e
            return TraktTvProgress.from(watched,emptyList(),partial=true)
        }
        return TraktTvProgress.from(watched,next)
    }

    fun episodeHistory(show: PlaybackTitle,owner: String): SeriesHistory {
        require(show.imdbId.matches(Regex("tt[0-9]{6,12}")))
        return SeriesHistory.parse(JSONObject(get("shows/${show.imdbId}/progress/watched?specials=true",expected=owner)))
    }

    fun seasons(show: PlaybackTitle): List<Int> = seasonDetails(show).map { it.number }

    fun seasonDetails(show: PlaybackTitle,expected: String?=null): List<SeasonDetails> {
        val items=JSONArray(get("shows/${show.imdbId}/seasons?extended=full",expected=expected))
        return (0 until items.length()).mapNotNull { index ->
            val data=items.optJSONObject(index) ?: return@mapNotNull null
            val number=data.optInt("number",-1).takeIf { it>=0 } ?: return@mapNotNull null
            SeasonDetails(number,(data.opt("first_aired") as? String)?.take(4)?.takeIf { it.toIntOrNull()!=null },
                data.optInt("episode_count").takeIf { it>0 },(data.opt("overview") as? String)?.take(240))
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    fun episodes(show: PlaybackTitle, season: Int,expected: String?=null): List<PlaybackTitle> {
        val items = JSONArray(get("shows/${show.imdbId}/seasons/$season?extended=full",expected=expected))
        return (0 until items.length()).mapNotNull { index ->
            val info = items.optJSONObject(index) ?: return@mapNotNull null
            val episode = info.optInt("number", -1)
            if (episode<=0 || info.optInt("season",season)!=season) return@mapNotNull null
            PlaybackTitle(info.optString("title").ifBlank { "Episode $episode" },
                "${show.title}  ·  S$season E$episode", show.imdbId, season, episode, releaseYear = show.releaseYear,
                tmdbId=show.tmdbId,released=aired(info.optString("first_aired")),
                airDate=episodeDate(info.optString("first_aired")),
                overview=(info.opt("overview") as? String)?.take(420),
                episodeTmdbId=info.optJSONObject("ids")?.optInt("tmdb")?.takeIf { it>0 })
        }
    }

    fun markSeason(title: PlaybackTitle,episodes: List<PlaybackTitle>,watched: Boolean,key: String) {
        require(allowed(title,true) && episodes.isNotEmpty() && episodes.all {
            it.forTrakt && it.imdbId==title.imdbId && it.series && it.season==episodes.first().season && it.released==true
        })
        val season=JSONObject().put("number",episodes.first().season).put("episodes",
            JSONArray(episodes.map { JSONObject().put("number",it.episode) }))
        val show=JSONObject().put("ids",JSONObject().put("imdb",title.imdbId)).put("seasons",JSONArray().put(season))
        val endpoint=if (watched) "sync/history" else "sync/history/remove"
        val result=JSONObject(get(endpoint,JSONObject().put("shows",JSONArray().put(show)).toString(),key))
        val missed=result.optJSONObject("not_found")
        if (listOf("shows","seasons","episodes").any { (missed?.optJSONArray(it)?.length() ?: 0)>0 } ||
            !result.has(if (watched) "added" else "deleted")) throw ServiceError("Trakt did not confirm the season.")
    }

    fun change(action: String,title: PlaybackTitle,at: Long,key: String,show: Boolean=false) {
        if (!allowed(title,show)) throw ServiceError("Anime progress belongs to AniList.")
        val watched = action in setOf("watched","unwatched","stop")
        val endpoint = when(action) {
            "watched", "stop" -> "history"
            "unwatched" -> "history/remove"
            "add" -> "watchlist"
            "remove" -> "watchlist/remove"
            else -> throw ServiceError("Unknown Trakt action.")
        }
        val item = JSONObject().put("ids",JSONObject().put("imdb",title.imdbId))
        val kind = if (title.series || show) "shows" else "movies"
        val stamp = java.time.Instant.ofEpochMilli(at).toString()
        if (title.series && watched) {
            val ep = JSONObject().put("number",title.episode)
            if (action!="unwatched") ep.put("watched_at",stamp)
            val season = JSONObject().put("number",title.season).put("episodes",JSONArray().put(ep))
            item.put("seasons",JSONArray().put(season))
        } else if (watched && action!="unwatched") item.put("watched_at",stamp)
        val result = JSONObject(get("sync/$endpoint",JSONObject().put(kind,JSONArray().put(item)).toString(),key))
        if (watched && !result.has(if (action=="unwatched") "deleted" else "added"))
            throw ServiceError("Trakt did not confirm the history update.")
        val missed = result.optJSONObject("not_found")
        if (listOf("shows","movies","episodes","seasons").any { (missed?.optJSONArray(it)?.length() ?: 0)>0 })
            throw ServiceError("Trakt couldn’t match this title. Review it before trying again.")
    }

    fun reconciled(title: PlaybackTitle,action: String,at: Long,key: String): Boolean {
        if (!allowed(title)) throw ServiceError("Anime progress belongs to AniList.")
        if (action in listOf("add","remove")) return false
        val type = if (title.series) "shows" else "movies"
        val records = JSONArray(get("sync/history/$type/${title.imdbId}?limit=100",expected=key))
        val seen = (0 until records.length()).any { i ->
            val row = records.optJSONObject(i) ?: return@any false
            val episode = row.optJSONObject("episode")
            val match = !title.series || (episode?.optInt("season") == title.season && episode?.optInt("number") == title.episode)
            match && (instantMillis(row.optString("watched_at")) ?: 0L) >= at-2000L
        }
        if (seen) return true
        if (records.length() >= 100 && (instantMillis(records.getJSONObject(99).optString("watched_at")) ?: Long.MAX_VALUE) > at)
            throw ServiceError("History is incomplete. Review this item in Trakt before discarding it.")
        if (action != "pause") return false
        val media = if (title.series) "episodes" else "movies"
        val progress = JSONArray(get("sync/playback/$media?limit=100",expected=key))
        return (0 until progress.length()).any { i ->
            val row = progress.getJSONObject(i)
            val ep = row.optJSONObject("episode")
            row.optJSONObject(if (title.series) "show" else "movie")?.optJSONObject("ids")?.optString("imdb") == title.imdbId &&
                (!title.series || (ep?.optInt("season")==title.season && ep?.optInt("number")==title.episode)) &&
                (instantMillis(row.optString("paused_at")) ?: 0L) >= at-2000L
        }
    }

    fun scrobble(action: String, title: PlaybackTitle, percent: Double, key: String? = connectionKey()) {
        if (!allowed(title)) throw ServiceError("Anime progress belongs to AniList.")
        if (key == null || action !in setOf("start", "pause", "stop") || !percent.isFinite()) throw ServiceError("Invalid Trakt playback update.")
        val ids = JSONObject().put("ids", JSONObject().put("imdb", title.imdbId))
        val payload = JSONObject().put("progress", percent.coerceIn(0.0, 100.0))
        if (title.series) {
            payload.put("show", ids).put("episode", JSONObject().put("season", title.season).put("number", title.episode))
        } else payload.put("movie", ids)
        get("scrobble/$action", payload.toString(),key)
    }

    private fun get(path: String, body: String? = null, expected: String? = null) =
        response(path,body,expected).body

    private fun response(path: String, body: String? = null, expected: String? = null,
                         optional: Boolean=false): OnibiHttp.Response {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val client = config() ?: throw ServiceError("Configure a Trakt app in Settings.")
        val session = session() ?: throw ServiceError("Authorise Trakt in Settings first.")
        if (expected != null && session.connection != expected) throw ServiceError("Trakt account changed.")
        if (android.os.SystemClock.elapsedRealtime() < waitUntil) throw ServiceError("Trakt requested a pause. Try again later.")
        fun request(token: String) = OnibiHttp.request(
            "https://api.trakt.tv/$path", if (body == null) "GET" else "POST",
            mapOf("Authorization" to "Bearer $token", "trakt-api-key" to client.id,
                "trakt-api-version" to "2", "User-Agent" to userAgent),
            body
        )
        var result = request(session.access)
        if (result.code == 401 && !result.cloudflareChallenge && !result.isWebPage()) {
            result = request(refresh(client, session).access)
        }
        if (result.code == 429) waitUntil = android.os.SystemClock.elapsedRealtime() +
            (result.retryAfterSeconds?.toLong() ?: 60L).coerceAtLeast(1L)*1000
        if (optional && result.code in listOf(404,405,501) && !result.cloudflareChallenge && !result.isWebPage())
            throw TraktEndpointUnavailable()
        checkTraktResponse(result, TraktOperation.DATA)
        if (expected!=null && expected!=connectionKey()) throw ServiceError("Trakt account changed.")
        return result
    }

    private fun refresh(config: Config, prior: Session): Session = synchronized(refreshLock) {
        val current = session() ?: throw ServiceError("Reconnect your Trakt account.")
        if (current.connection != prior.connection) throw ServiceError("Your Trakt connection changed. Retry the request.")
        if (current.access != prior.access) return@synchronized current
        val payload = JSONObject().put("client_id", config.id).put("refresh_token", current.refresh)
            .put("redirect_uri", config.redirect).put("grant_type", "refresh_token")
        val result = oauth("token", payload)
        checkTraktResponse(result, TraktOperation.REFRESH)
        save(result.body, current.connection)
    }

    private fun save(body: String, connection: String = UUID.randomUUID().toString()): Session {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val access = (json?.opt("access_token") as? String)?.takeIf { it.isNotBlank() }
        val refresh = (json?.opt("refresh_token") as? String)?.takeIf { it.isNotBlank() }
        if (access == null || refresh == null) throw ServiceError("Trakt didn’t return account tokens.")
        secrets.write(SESSION, JSONObject().put("access", access).put("refresh", refresh)
            .put("connection", connection).toString())
        return Session(access, refresh, connection)
    }

    private fun config(): Config? = read(CONFIG)?.let { Config(it.getString("id"), it.getString("redirect")) }

    private fun session(): Session? = read(SESSION)?.let {
        Session(it.getString("access"), it.getString("refresh"), it.getString("connection"))
    }

    private fun read(key: String): JSONObject? =
        secrets.read(key)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun oauth(path: String, body: JSONObject) =
        OnibiHttp.request(
            "https://auth.trakt.tv/oauth/$path", "POST", mapOf("User-Agent" to userAgent), body.toString()
        )

    companion object {
        private const val CONFIG = "trakt_client"
        private const val SESSION = "trakt_session"
        @Volatile private var waitUntil = 0L
        private val refreshLock = Any()
    }
}

internal enum class TraktOperation { REQUEST_CODE, POLL_CODE, REFRESH, DATA }

/** A false response indicates an unapproved device code. Every other failure is explicit. */
internal fun checkTraktResponse(response: OnibiHttp.Response, operation: TraktOperation): Boolean {
    val code = response.code
    val webPage = response.isWebPage()
    val startOfBody = response.body.take(2_048)
    val intermediaryBlocked = webPage && code in listOf(403, 502, 503) &&
        listOf("cloudflare ray id", "attention required! | cloudflare",
            "cf-chl-", "/cdn-cgi/challenge-platform").any {
            startOfBody.contains(it, ignoreCase = true)
        }
    if (response.cloudflareChallenge || intermediaryBlocked) {
        throw ServiceError("Cloudflare blocked this Trakt connection (HTTP $code). Try again later.")
    }
    if (code == 429) {
        val wait = response.retryAfterSeconds?.takeIf { it in 1..3_600 }
        val retry = if (wait == null) "Try again shortly." else "Try again in $wait seconds."
        throw ServiceError("Trakt is limiting requests (HTTP 429). $retry")
    }
    if (code == 403) {
        val message = if (webPage) "Trakt’s network denied this connection (HTTP 403). Try again later."
            else "Trakt denied this app’s API access (HTTP 403). Check the client ID and app approval."
        throw ServiceError(message)
    }
    if (code in 500..599) throw ServiceError("Trakt is temporarily unavailable (HTTP $code). Try again later.")
    if (webPage) throw ServiceError("Trakt returned an unexpected web page (HTTP $code). Try again later.")
    if (code in 200..299) return true

    val message = when (operation) {
        TraktOperation.REQUEST_CODE -> if (code in listOf(400, 401, 422)) {
            "Trakt didn’t accept this app registration (HTTP $code). Check the Trakt client ID."
        } else {
            "Trakt could not issue a device code (HTTP $code)."
        }
        TraktOperation.POLL_CODE -> when (code) {
            400 -> return false
            404 -> "This Trakt device code is invalid. Get a new code."
            409 -> "This Trakt device code was already used. Get a new code."
            410 -> "This Trakt device code expired. Get a new code."
            418 -> "Trakt authorisation was declined. Get a new code."
            else -> "Trakt could not check the device code (HTTP $code)."
        }
        TraktOperation.REFRESH -> if (code in listOf(400, 401)) {
            "Trakt could not refresh your sign-in (HTTP $code). Reconnect your account."
        } else {
            "Trakt could not refresh your sign-in (HTTP $code). Try again later."
        }
        TraktOperation.DATA -> if (code == 401) {
            "Trakt could not verify your sign-in (HTTP 401). Reconnect your account."
        } else {
            "Trakt couldn’t complete the request (HTTP $code)."
        }
    }
    throw ServiceError(message)
}

private fun OnibiHttp.Response.isWebPage(): Boolean =
    contentType?.substringBefore(';')?.trim().equals("text/html", ignoreCase = true) ||
        body.trimStart().startsWith("<")
