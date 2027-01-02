package tv.onibi.app

import android.content.Context
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

internal data class SeasonDetails(val number: Int,val year: String?=null,val count: Int?=null,
    val overview: String?=null,val poster: String?=null) {
    val label get() = listOfNotNull(if (number==0) "Specials" else "Season $number",year,
        count?.let { if (it==1) "1 episode" else "$it episodes" }).joinToString("  ·  ")
}

internal val catalogueGenres = mapOf(
            28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime",
            99 to "Documentary", 18 to "Drama", 10751 to "Family", 14 to "Fantasy", 36 to "History",
            27 to "Horror", 10402 to "Music", 9648 to "Mystery", 10749 to "Romance", 878 to "Science Fiction",
            53 to "Thriller", 10759 to "Action & Adventure", 10762 to "Kids", 10764 to "Reality",
            10765 to "Sci-Fi & Fantasy", 37 to "Western", 10763 to "News", 10766 to "Soap",
            10767 to "Talk", 10768 to "War & Politics", 10752 to "War", 10770 to "TV Movie"
        )

internal data class TmdbTitle(
    val id: Int,
    val title: String,
    val overview: String,
    val year: String,
    val rating: Double?,
    val imdbId: String?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val genres: List<String> = emptyList(),
    val logoUrl: String? = null,
    val released: Boolean? = null,
    val language: String? = null,
    val network: String? = null
)

internal class TmdbClient(
    private val readToken: () -> String?,
    private val writeToken: (String?) -> Unit,
    private val request: (url: String, headers: Map<String, String>) -> OnibiHttp.Response = { url, headers ->
        OnibiHttp.request(url, headers = headers, followRedirects = headers.containsKey("Authorization"))
    },
    backendUrl: String = "",
    private val cache: PublicMediaCache? = null
) {
    constructor(context: Context) : this(OnibiSecrets(context), PublicMediaCache(context.cacheDir))

    private constructor(secrets: OnibiSecrets, disk: PublicMediaCache) : this(
        { secrets.read(TOKEN_KEY) },
        { token -> secrets.write(TOKEN_KEY, token) },
        backendUrl = BuildConfig.TMDB_BACKEND_URL, cache = disk
    )

    private val backend = backendEndpoint(backendUrl)
    private val backendKey = backend?.let { "backend:${keyFor(it)}" }

    private val savedToken: Boolean get() = currentToken() != null
    val usingBackend: Boolean get() = backend != null && !savedToken
    val connected: Boolean get() = backend != null || savedToken

    fun connectionKey(): String? = currentToken()?.let(::keyFor) ?: backendKey

    fun connect(token: String) {
        val candidate = token.trim()
        if (candidate.isEmpty() || candidate.length > 4096 || candidate.any { it !in '!'..'~' }) {
            throw ServiceError("Enter a valid TMDB API Read Access Token.")
        }
        val images = fetchImageConfiguration(candidate)
        val oldKey = connectionKey()
        val newKey = keyFor(candidate)
        if (Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
        writeToken(candidate)
        synchronized(cacheLock) {
            if (oldKey != null && oldKey != newKey) titles.keys.removeAll { it.connection == oldKey }
        }
        synchronized(imageLock) { imageConfiguration = newKey to images }
    }

    fun verify() {
        val token = currentToken()
        if (token == null) {
            if (backend == null) throw ServiceError("Connect TMDB first.")
            val movie = get(null, "/movie/550")
            if (movie == null || movie.optInt("id") != 550 || text(movie, "title") == null) {
                throw ServiceError("The TMDB metadata backend returned unexpected movie data.")
            }
            return
        }
        val images = fetchImageConfiguration(token)
        synchronized(imageLock) {
            if (currentToken() == token) imageConfiguration = keyFor(token) to images
        }
    }

    fun disconnect() {
        val key = currentToken()?.let(::keyFor) ?: return
        writeToken(null)
        synchronized(cacheLock) { titles.keys.removeAll { it.connection == key } }
        synchronized(imageLock) {
            if (imageConfiguration?.first == key) imageConfiguration = null
        }
    }

    fun title(tmdbId: Int?, imdbId: String?, isTv: Boolean, includeImages: Boolean = false, refresh: Boolean = false): TmdbTitle? {
        val id = tmdbId?.takeIf { it > 0 }
        val imdb = imdbId?.takeIf(IMDB_ID::matches)
        if (id == null && imdb == null) return null
        val token = currentToken()
        val connection = token?.let(::keyFor) ?: backendKey ?: return null
        val lookup = Lookup(connection, id, imdb, isTv, includeImages)
        if (!refresh) synchronized(cacheLock) {
            val cached = titles[lookup]
            if (cached != null) {
                if (System.nanoTime() - cached.fetchedAt < CACHE_DURATION) return cached.value
                titles.remove(lookup)
            }
        }
        val type = if (isTv) "tv" else "movie"
        val direct = id?.let { details(token, type, it, includeImages) }
        val directImdb = direct?.let(::imdbIdFor)
        val item = if (direct != null && (imdb == null || directImdb == null || directImdb == imdb)) {
            direct
        } else {
            if (token == null) return null
            val matchedId = imdb?.let { find(token, type, it) } ?: return null
            if (matchedId == id) return null
            details(token, type, matchedId, includeImages) ?: return null
        }
        val result = parseTitle(item, images(token, connection), isTv) ?: return null
        if (imdb != null && result.imdbId != null && result.imdbId != imdb) return null
        if (currentToken() != token) return null
        synchronized(cacheLock) {
            val cached = CachedTitle(result, System.nanoTime())
            titles[lookup] = cached
            titles[lookup.copy(tmdbId = result.id, imdbId = result.imdbId ?: imdb)] = cached
            pruneTitles()
        }
        return result
    }

    /** A list response includes images for every title. No per-card requests on first paint. */
    fun discovery(isTv: Boolean, trending: Boolean): List<TmdbTitle> {
        val token = currentToken()
        val connection = token?.let(::keyFor) ?: backendKey ?: return emptyList()
        val type = if (isTv) "tv" else "movie"
        val result = if (trending) get(token, "/trending/$type/week")
            else get(token, "/discover/$type", "sort_by=popularity.desc&page=1")
        val records = result?.optJSONArray("results")
            ?: throw ServiceError("TMDb returned an incomplete catalogue.")
        val titles = parseDiscovery(records, images(token, connection), isTv)
        if (currentToken() != token) return emptyList()
        if (titles.isEmpty()) throw ServiceError("No matching titles were returned.")
        if (token == null && cache != null) {
            cache.write(cacheKey(isTv, trending), records.toString().toByteArray(), MAX_LIST_BYTES)
        }
        return titles
    }

    private fun cacheKey(tv: Boolean, trending: Boolean) = "$backendKey/list/$tv/$trending"

    fun cachedDiscovery(isTv: Boolean, trending: Boolean): List<TmdbTitle> {
        if (!usingBackend) return emptyList()
        val bytes = cache?.read(cacheKey(isTv, trending), MAX_LIST_BYTES, 1) ?: return emptyList()
        return runCatching { parseDiscovery(JSONArray(String(bytes, Charsets.UTF_8)), BACKEND_IMAGES, isTv) }
            .getOrDefault(emptyList())
    }

    private fun parseDiscovery(records: JSONArray, sizes: Images, isTv: Boolean): List<TmdbTitle> {
        val type = if (isTv) "tv" else "movie"
        return objects(records).asSequence()
            .filter { !it.optBoolean("adult") && it.optString("media_type", type) == type }
            .mapNotNull { parseTitle(it, sizes, isTv) }
            .distinctBy(TmdbTitle::id).toList()
    }

    fun seasons(id: Int): List<Int> = seasonDetails(id).map { it.number }

    fun seasonDetails(id: Int): List<SeasonDetails> {
        require(id > 0)
        val data = get(currentToken(), "/tv/$id")
        if (data?.optInt("id") != id) throw ServiceError("Unable to match the selected series.")
        return data.optJSONArray("seasons")?.let { records ->
            objects(records).mapNotNull { season ->
                val number=season.optInt("season_number",-1).takeIf { it>=0 } ?: return@mapNotNull null
                SeasonDetails(number,text(season,"air_date")?.take(4)?.takeIf(YEAR::matches),
                    season.optInt("episode_count").takeIf { it>0 },text(season,"overview")?.take(240),
                    imageUrl("w185",text(season,"poster_path")))
            }.distinctBy { it.number }.sortedBy { if (it.number==0) Int.MAX_VALUE else it.number }
        }.orEmpty()
    }

    fun episodes(id: Int, show: PlaybackTitle, season: Int, uniqueOnly: Boolean=false): List<PlaybackTitle> {
        require(id > 0 && season >= 0)
        val data = get(currentToken(), "/tv/$id/season/$season")
        if (data?.optInt("season_number", -1) != season) throw ServiceError("Unable to match this season.")
        return data.optJSONArray("episodes")?.let { records ->
            objects(records).mapNotNull { item ->
                val number = item.optInt("episode_number", -1)
                if (item.optInt("season_number", -1) != season || number <= 0 ||
                    item.optInt("show_id", id) != id) return@mapNotNull null
                PlaybackTitle(text(item, "name") ?: "Episode $number",
                    "${show.title}  ·  S$season E$number", show.imdbId, season, number,
                    releaseYear=show.releaseYear,tmdbId=id,released=aired(item.optString("air_date")),
                    airDate=episodeDate(text(item,"air_date")),
                    overview=text(item,"overview")?.take(420),still=imageUrl("w300",text(item,"still_path")),
                    episodeTmdbId=item.optInt("id").takeIf { it>0 })
            }.let { rows ->
                if (uniqueOnly) rows.groupBy { it.providerId }.values.mapNotNull { it.singleOrNull() }
                else rows.distinctBy(PlaybackTitle::providerId)
            }
        }.orEmpty()
    }

    // Legacy custom endpoints can return both media types in the same search.
    // Keep only the active query and share it between its two result tabs.
    private val mixedPages=linkedMapOf<Int,JSONObject>()
    private var lastQuery=""
    private var expires=0L
    private fun mixedPage(query: String,page: Int,params: String): JSONObject? = synchronized(mixedPages) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val now=System.nanoTime()
        if (query!=lastQuery || now>=expires) {
            mixedPages.clear()
            lastQuery=query
            expires=now+TimeUnit.MINUTES.toNanos(2)
        }
        mixedPages[page] ?: get(null,"/search/multi",params)?.also { data ->
            if (data.optInt("page",page)==page && data.optJSONArray("results")!=null) {
                if (mixedPages.size>=12) mixedPages.remove(mixedPages.keys.first())
                mixedPages[page]=data
            }
        }
    }

    // Old proxies silently ignore unknown filters. Probe once per session and retry
    // transient failures later. Never trust an unfiltered chart as a network.
    @Volatile private var catalogueVersion=0
    @Volatile private var checkAgain=0L
    @Synchronized fun supportsFilters(): Boolean {
        if (savedToken) return true
        if (backend==null) return false
        if (catalogueVersion>=1) return true
        if (System.currentTimeMillis()<checkAgain) return false
        catalogueVersion=try { get(null,"/onibi/catalogue")?.optInt("version") ?: 0 }
        catch (e: java.io.IOException) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            0
        }
        checkAgain=System.currentTimeMillis()+300_000
        return catalogueVersion>=1
    }

    fun providerDirectory(context: Context,tv: Boolean): List<MediaItem> {
        val token=currentToken()
        if (token==null && !supportsFilters()) return Directory.bundled(context,tv)
        val kind=if (tv) "tv" else "movie"
        return Directory.cached(context,"providers/$kind",{ Directory.parseProviders(JSONObject(it),context,tv) }) {
            val result=get(token,"/watch/providers/$kind") ?: throw ServiceError("No provider directory.")
            if (token!=currentToken()) throw InterruptedException()
            result.toString()
        }
    }

    fun browse(tv: Boolean,page: Int,query: String?=null,category: MediaItem?=null,
               provider: Brand?=null,genre: Int?=null,discoverYear: Int?=null,
               window: DiscoverWindow=DiscoverWindow(discoverYear)): CatalogueBatch {
        require(page in 1..500)
        val token=currentToken()
        val connection=token?.let(::keyFor) ?: backendKey ?: throw ServiceError("Connect TMDb first.")
        val type=if (tv) "tv" else "movie"
        val params=mutableListOf("page=$page")
        var source="TMDb"
        var language: String?=null
        val path=if (query!=null) {
            require(query.isNotBlank() && query.length<=200)
            params+="query="+OnibiHttp.encode(query.trim())
            if (supportsFilters()) "/search/$type" else "/search/multi"
        } else if (category?.id?.startsWith("related/")==true && category.tmdbId!=null) {
            "/$type/${category.tmdbId}/recommendations"
        } else if (category?.id=="chart/trending") {
            "/trending/$type/week"
        } else {
            val item=requireNotNull(category)
            val field=item.id.substringBefore("/")
            var sort="popularity.desc"
            when {
                genre!=null -> params+="with_genres=$genre"
                field=="network" && tv && provider?.network!=null && supportsFilters() ->
                    params+="with_networks=${provider.network}"
                field=="provider" && provider!=null -> {
                    params+="with_watch_providers="+OnibiHttp.encode(provider.providerIds.joinToString("|"))
                    params+="watch_region=${provider.region}"
                    source="JustWatch via TMDb · ${provider.name} · ${provider.region}"
                }
                field=="year" || field=="decade" -> require(window.year!=null || item.title.toIntOrNull()!=null)
                field=="chart" && item.id=="chart/popular" -> Unit
                field=="sort" -> sort=when(item.id) {
                    "sort/year" -> if (tv) "first_air_date.desc" else "primary_release_date.desc"
                    "sort/rating" -> "vote_average.desc"
                    else -> if (tv) "name.asc" else "title.asc"
                }
                field=="language" && supportsFilters() -> {
                    language=traktFilter(item).substringAfter('=')
                    params+="with_original_language=$language"
                }
                field=="certificate" && token!=null -> {
                    params+="certification_country=US"
                    params+="certification="+OnibiHttp.encode(item.title)
                }
                else -> throw ServiceError("This collection uses your saved shelves.")
            }
            val year=window.year ?: item.title.toIntOrNull()?.takeIf { field=="year" }
            if (year!=null) {
                require(year in 1800..2200)
                if (window.start!=null && window.end!=null) {
                    require(supportsFilters() && window.start.year==year && window.end.year==year)
                    val date=if (tv) "first_air_date" else "primary_release_date"
                    params+="$date.gte=${window.start}"
                    params+="$date.lte=${window.end}"
                } else params+=if (tv) "first_air_date_year=$year" else "primary_release_year=$year"
            }
            window.minRuntime?.let { params+="with_runtime.gte=$it" }
            window.maxRuntime?.let { params+="with_runtime.lte=$it" }
            if (window.reverse) sort=if (sort.endsWith(".desc")) sort.removeSuffix(".desc")+".asc"
                else sort.removeSuffix(".asc")+".desc"
            params+="sort_by=$sort"
            "/discover/$type"
        }
        val encoded=params.joinToString("&")
        val body=(if (path=="/search/multi") mixedPage(requireNotNull(query),page,encoded) else get(token,path,encoded))
            ?: throw ServiceError("Catalogue unavailable.")
        if (body.optInt("page",page)!=page) throw ServiceError("The catalogue returned the wrong page.")
        val data=body.optJSONArray("results") ?: throw ServiceError("Incomplete results.")
        val list=parseDiscovery(data,images(token,connection),tv)
            .filter { language==null || it.language==language }.map { discoveryItem(it,tv) }
        if (token!=currentToken()) throw InterruptedException()
        val total=body.optInt("total_pages",if (data.length()>=20) page+1 else page)
        return CatalogueBatch(list,page<minOf(500,total),source,numbered=body.has("page") && body.has("total_pages"),
            overflow=page==500 && total>500 && path.startsWith("/discover/"),
            oversized=total>500 && path.startsWith("/discover/"))
    }

    /** A manual choice is local to one feed, including when two channels have the same name. */
    fun coverChoices(title:String):List<Pair<String,String>> {
        require(LiveDirectory.safeTitle(title))
        val token=currentToken()
        val key=token?.let(::keyFor) ?: backendKey ?: throw ServiceError("Metadata unavailable")
        val sizes=images(token,key)
        val data=get(token,"/search/multi","query="+OnibiHttp.encode(title))
            ?.optJSONArray("results") ?: return emptyList()
        return objects(data,20).filterNot { it.optBoolean("adult") }.mapNotNull { row ->
            val type=row.optString("media_type")
            if (type=="person") {
                val name=text(row,"name") ?: return@mapNotNull null
                val profile=imageUrl("w342",text(row,"profile_path")) ?: return@mapNotNull null
                val role=text(row,"known_for_department") ?: "Person"
                return@mapNotNull "$name  ·  $role  ·  #${row.optInt("id")}" to profile
            }
            if (type!="movie" && type!="tv") return@mapNotNull null
            val tv=type=="tv"
            val item=parseTitle(row,sizes,tv) ?: return@mapNotNull null
            val poster=item.posterUrl ?: return@mapNotNull null
            val country=row.optJSONArray("origin_country")?.optString(0).orEmpty()
            listOf(item.title,if (tv) "TV" else "Movie",item.year,country,"#${item.id}")
                .filter { it.isNotBlank() }.joinToString("  ·  ") to poster
        }.distinctBy { it.second }.also { if (token!=currentToken()) throw InterruptedException() }
    }

    fun channelPoster(hint:LiveDirectory.Poster):String? = channelArtwork(hint).firstOrNull()

    /** Only public title text goes to search. Load extra images for a resolved
     * identity on demand, never once per card during a normal scroll. */
    fun channelArtwork(hint:LiveDirectory.Poster,failed:String?=null,
                       report:(String)->Unit={}):List<String> {
        val token=currentToken()
        val key=token?.let(::keyFor) ?: backendKey ?: throw ServiceError("Metadata unavailable")
        val sizes=images(token,key)
        fun searchTitle(value:String):List<JSONObject> {
            val data=get(token,"/search/multi","query="+OnibiHttp.encode(value))
            val rows=data?.optJSONArray("results") ?: throw ServiceError("Invalid channel metadata")
            return objects(rows,20).filterNot { it.optBoolean("adult") }
        }
        fun candidate(row:JSONObject,type:String):LiveDirectory.Candidate? {
            if (type!="tv" && type!="movie" || row.optBoolean("adult")) return null
            val tv=type=="tv"
            val item=parseTitle(row,sizes,tv) ?: return null
            val countries=row.optJSONArray("origin_country")
            return LiveDirectory.Candidate(item,tv,if (countries==null) emptySet() else
                (0 until countries.length()).map { countries.optString(it) }.toSet(),
                text(row,if (tv) "original_name" else "original_title"))
        }
        var rows=searchTitle(hint.title)
        val alternate=hint.title.replace(Regex("""(?i)\s+and\s+""")," & ")
        if (rows.isEmpty() && hint.id==null && alternate!=hint.title) rows=searchTitle(alternate)
        fun person():List<String> {
            val department=if (hint.director) "Directing" else "Acting"
            val profiles=rows.filter { row ->
                row.optString("media_type")=="person" && row.optString("known_for_department")==department &&
                    LiveDirectory.nameKey(row.optString("name"))==LiveDirectory.nameKey(hint.title) &&
                    (hint.profile==null || row.optInt("id")==hint.profile)
            }.distinctBy { it.optInt("id") }
            val selected=profiles.singleOrNull()
            if (selected==null) {
                report(if (profiles.size>1) "ambiguous" else if (hint.profile!=null) "profile-mismatch" else "unmatched")
                return emptyList()
            }
            if (token!=currentToken()) throw InterruptedException()
            report("person/"+selected.optInt("id"))
            return listOfNotNull(imageUrl("w342",text(selected,"profile_path"))).filterNot { it==failed }
        }
        if (hint.profile!=null) return person()
        val candidates=rows.mapNotNull { candidate(it,it.optString("media_type")) }
        var match=hint.resolve(candidates)
        var info:JSONObject?=null
        if (match==null && hint.id!=null) {
            val type=if (hint.tv) "tv" else "movie"
            info=details(token,type,hint.id,true)
            match=info?.let { candidate(it,type) }?.let { hint.resolve(listOf(it)) }
        }
        // A seed like Dr. No identifies the Bond collection. The seed's own
        // poster would be misleading for a different film on the same feed.
        if (hint.franchise!=null || (match==null && hint.collection && hint.year==null && !hint.explicitRegion)) {
            fun canonical(name:String)=LiveDirectory.nameKey(name).removePrefix("the ").removeSuffix(" collection")
            val wanted=canonical(hint.franchise ?: hint.title)
            val movies=candidates.filter { !it.tv && canonical(it.item.title)==canonical(hint.title) }
                .distinctBy { it.item.id }
            for (movie in movies.take(2)) {
                val record=details(token,"movie",movie.item.id,true) ?: continue
                if (record.optBoolean("adult")) continue
                val series=record.optJSONObject("belongs_to_collection") ?: continue
                if (canonical(series.optString("name"))!=wanted) continue
                if (token!=currentToken()) throw InterruptedException()
                val covers=listOfNotNull(imageUrl(sizes.posterSize,text(series,"poster_path")),
                    imageUrl(sizes.backdropSize,text(series,"backdrop_path"))).filterNot { it==failed }
                if (covers.isNotEmpty()) {
                    report("collection/"+series.optInt("id"))
                    return covers
                }
            }
            // A TV-only channel or a feed for a single movie can share the
            // collection's name. Only fall through on an exact identity.
            if (hint.franchise!=null && canonical(hint.title)!=wanted) {
                report("collection-mismatch")
                return emptyList()
            }
        }
        if (match==null) {
            if (hint.year!=null || hint.id!=null || hint.explicitRegion) {
                report(if (hint.id!=null) "id-mismatch" else "edition-mismatch")
                return emptyList()
            }
            if (hint.collection || candidates.any {
                    LiveDirectory.nameKey(it.item.title)==LiveDirectory.nameKey(hint.title) }) {
                report(if (candidates.size>1) "ambiguous" else "unmatched")
                return emptyList()
            }
            // Unknown single-word programmes must never become a namesake's headshot.
            if (' ' !in hint.title) { report("unmatched"); return emptyList() }
            return person()
        }
        report((if (match.tv) "tv/" else "movie/")+match.item.id)
        val item=match.item
        if (info==null && (hint.collection || item.posterUrl==null || failed!=null)) {
            info=try {
                details(token,if(match.tv) "tv" else "movie",item.id,true)
                    ?.takeUnless { it.optBoolean("adult") }
            } catch (e:ServiceError) {
                if(item.posterUrl==null && item.backdropUrl==null) throw e
                null
            }
        }
        if (token!=currentToken()) throw InterruptedException()
        val series=info?.optJSONObject("belongs_to_collection")
        val posters=info?.optJSONObject("images")?.optJSONArray("posters")
        return buildList {
            if (hint.collection && series!=null) imageUrl(sizes.posterSize,text(series,"poster_path"))?.let(::add)
            item.posterUrl?.let(::add)
            if (posters!=null) objects(posters,50).filter { it.optString("iso_639_1") in listOf("en","es","","null") }
                .mapNotNull { imageUrl(sizes.posterSize,text(it,"file_path")) }.take(3).forEach { add(it) }
            if (series!=null) imageUrl(sizes.posterSize,text(series,"poster_path"))?.let(::add)
            item.backdropUrl?.let(::add)
        }.distinct().filterNot { it==failed }
    }

    fun search(query: String, isTv: Boolean): List<TmdbTitle> {
        val text = query.trim()
        if (text.isEmpty()) return emptyList()
        if (text.length > 200) throw ServiceError("Enter a shorter TMDB search.")
        val token = currentToken()
        val connection = token?.let(::keyFor) ?: backendKey ?: return emptyList()
        val type = if (isTv) "tv" else "movie"
        val queryParameter = "query=${OnibiHttp.encode(text)}"
        val response = if (token == null) {
            get(null, "/search/multi", queryParameter)
        } else {
            get(token, "/search/$type", "$queryParameter&include_adult=false")
        }
        val results = response?.optJSONArray("results") ?: return emptyList()
        if (results.length() == 0) return emptyList()
        val candidates = if (token == null) {
            objects(results).filter { it.optString("media_type") == type && !it.optBoolean("adult") }.take(20)
        } else {
            objects(results, 20)
        }
        val images = images(token, connection)
        return candidates.mapNotNull { parseTitle(it, images, isTv) }
            .takeIf { currentToken() == token }.orEmpty()
    }

    private fun details(token: String?, type: String, id: Int, includeImages: Boolean): JSONObject? {
        // Ask for logos only when opening a title, on the existing ID lookup.
        val ids = "append_to_response=external_ids"
        val query = if (includeImages) "$ids%2Cimages" else ids
        return get(token, "/$type/$id", query, allowMissing = true, fallbackQuery = ids.takeIf { includeImages })
            ?.takeIf { it.optInt("id") == id }
    }

    private fun find(token: String, type: String, imdb: String): Int? {
        val results = get(token, "/find/$imdb", "external_source=imdb_id", allowMissing = true)
            ?.optJSONArray("${type}_results") ?: return null
        return objects(results).mapNotNull { it.optInt("id").takeIf { id -> id > 0 } }
            .distinct().singleOrNull()
    }

    private fun get(
        token: String?, path: String, query: String = "", allowMissing: Boolean = false,
        fallbackQuery: String? = null
    ): JSONObject? {
        val response = if (token == null) {
            val endpoint = backend ?: return null
            val parameters = query.takeIf { it.isNotEmpty() }?.let { "&$it" }.orEmpty()
            request("$endpoint?path=${OnibiHttp.encode(path)}$parameters", emptyMap())
        } else {
            val parameters = query.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            request("$API_BASE$path$parameters", mapOf("Authorization" to "Bearer $token"))
        }
        // A backend may reject the optional images expansion. Keep the original ID lookup usable.
        if (fallbackQuery != null && response.code in listOf(400, 413, 422) && !Thread.currentThread().isInterrupted) {
            return get(token, path, fallbackQuery, allowMissing)
        }
        when (response.code) {
            in 200..299 -> Unit
            404 -> if (allowMissing) return null else throw ServiceError("TMDB could not find this resource.")
            429 -> throw ServiceError("TMDB is limiting requests. Try again shortly.")
            else -> when {
                token == null && response.code == 503 ->
                    throw ServiceError("Onibi metadata is unavailable. Retry later or use a TMDb token on this device.")
                token == null -> throw ServiceError("The TMDB metadata backend is unavailable (HTTP ${response.code}).")
                response.code in listOf(401, 403) ->
                    throw ServiceError("TMDB rejected the read token. Check it or connect again.")
                else -> throw ServiceError("TMDB could not complete the request.")
            }
        }
        return runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ServiceError("TMDB returned unexpected data.")
    }

    private fun fetchImageConfiguration(token: String): Images {
        val data = get(token, "/configuration")?.optJSONObject("images")
            ?: throw ServiceError("TMDB did not return its image configuration.")
        if (text(data, "secure_base_url") != IMAGE_BASE) {
            throw ServiceError("TMDB did not return its secure image host.")
        }
        return Images(
            chooseSize(data.optJSONArray("poster_sizes"), listOf("w342", "w500", "w185")),
            chooseSize(data.optJSONArray("backdrop_sizes"), listOf("w780", "w1280", "w300"))
        )
    }

    private fun images(token: String?, connection: String): Images {
        if (token == null) return BACKEND_IMAGES
        return synchronized(imageLock) {
            imageConfiguration?.takeIf { it.first == connection }?.second ?: fetchImageConfiguration(token).also {
                imageConfiguration = connection to it
            }
        }
    }

    private fun currentToken(): String? = readToken()?.takeIf { it.isNotBlank() }

    private data class Images(val posterSize: String?, val backdropSize: String?)
    private data class Lookup(
        val connection: String, val tmdbId: Int?, val imdbId: String?, val isTv: Boolean, val images: Boolean
    )
    private data class CachedTitle(val value: TmdbTitle, val fetchedAt: Long)

    private companion object {
        const val TOKEN_KEY = "tmdb_read_token"
        const val API_BASE = "https://api.themoviedb.org/3"
        const val IMAGE_BASE = "https://image.tmdb.org/t/p/"
        val BACKEND_IMAGES = Images("w342", "w780")
        const val MAX_LIST_BYTES = 256 * 1024
        const val CACHE_LIMIT = 64
        val CACHE_DURATION: Long = TimeUnit.MINUTES.toNanos(15)
        val IMDB_ID = Regex("tt[0-9]{6,12}")
        val IMAGE_FILE = Regex("/[A-Za-z0-9_-]{1,150}\\.(jpg|jpeg|png|webp)", RegexOption.IGNORE_CASE)
        val YEAR = Regex("[0-9]{4}")
        val cacheLock = Any()
        val imageLock = Any()
        val titles = LinkedHashMap<Lookup, CachedTitle>(32, 0.75f, true)
        var imageConfiguration: Pair<String, Images>? = null

        fun backendEndpoint(value: String): String? {
            val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.port !in listOf(-1, 443) ||
                uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
                uri.rawPath !in listOf("", "/", "/api/tmdb")
            ) return null
            return "https://$host/api/tmdb"
        }

        fun keyFor(token: String): String = MessageDigest.getInstance("SHA-256")
            .digest(token.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        fun pruneTitles() {
            val iterator = titles.entries.iterator()
            while (titles.size > CACHE_LIMIT && iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }

        fun parseTitle(item: JSONObject, images: Images, isTv: Boolean): TmdbTitle? {
            val id = item.optInt("id").takeIf { it > 0 } ?: return null
            val title = if (isTv) text(item, "name") ?: text(item, "original_name")
                else text(item, "title") ?: text(item, "original_title")
            val date = text(item, if (isTv) "first_air_date" else "release_date")
            return TmdbTitle(
                id,
                title ?: return null,
                text(item, "overview").orEmpty(),
                date?.take(4)?.takeIf(YEAR::matches).orEmpty(),
                item.optDouble("vote_average").takeIf { it in 0.0..10.0 && item.optInt("vote_count", -1) != 0 },
                imdbIdFor(item),
                imageUrl(images.posterSize, text(item, "poster_path")),
                imageUrl(images.backdropSize, text(item, "backdrop_path")),
                item.optJSONArray("genres")?.let { objects(it).mapNotNull { genre -> text(genre, "name") }.distinct() }
                    ?: item.optJSONArray("genre_ids")?.let { ids ->
                        (0 until ids.length()).mapNotNull { catalogueGenres[ids.optInt(it)] }.distinct()
                    }.orEmpty(),
                logoUrl(item),if (isTv) null else date?.let(::aired),
                text(item,"original_language")?.takeIf { it.matches(Regex("[a-z]{2,3}")) },
                item.optJSONArray("networks")?.optJSONObject(0)?.let { text(it,"name") }
            )
        }

        fun logoUrl(item: JSONObject): String? {
            val logos = item.optJSONObject("images")?.optJSONArray("logos") ?: return null
            val original = text(item, "original_language")
            return objects(logos, 100).mapNotNull { logo ->
                val lang = text(logo, "iso_639_1") ?: return@mapNotNull null
                if (lang != "en" && lang != original) return@mapNotNull null
                val path = text(logo, "file_path")?.takeIf { it.endsWith(".png", ignoreCase = true) }
                    ?: return@mapNotNull null
                val url = imageUrl("w500", path) ?: return@mapNotNull null
                val ratio = logo.optDouble("aspect_ratio", 3.0)
                if (ratio !in 1.1..10.0) return@mapNotNull null
                val score = (if (lang == "en") 100 else 0) + (if (ratio in 2.3..6.5) 10 else 0) +
                    logo.optDouble("vote_average", 0.0).coerceIn(0.0, 10.0) +
                    logo.optInt("vote_count", 0).coerceIn(0, 8)
                url to score
            }.maxByOrNull { it.second }?.first
        }

        fun imdbIdFor(item: JSONObject): String? {
            val external = item.optJSONObject("external_ids")?.let { text(it, "imdb_id") }
            return (external ?: text(item, "imdb_id"))?.takeIf(IMDB_ID::matches)
        }

        fun text(item: JSONObject, key: String): String? =
            (item.opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

        fun imageUrl(size: String?, path: String?): String? =
            if (size != null && path != null && IMAGE_FILE.matches(path)) "$IMAGE_BASE$size$path" else null

        fun chooseSize(sizes: JSONArray?, preferred: List<String>): String? =
            preferred.firstOrNull { size -> sizes != null && (0 until sizes.length()).any { sizes.opt(it) == size } }

        fun objects(items: JSONArray, limit: Int = items.length()): List<JSONObject> =
            (0 until minOf(limit, items.length())).mapNotNull(items::optJSONObject)
    }
}
