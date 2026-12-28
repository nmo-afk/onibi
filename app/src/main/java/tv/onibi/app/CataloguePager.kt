package tv.onibi.app

/** Provider pages, filtered search pages and the 7 x 7 screen have different boundaries. */
internal data class CatalogueBatch(val items: List<MediaItem>,val more: Boolean,val source: String,
                                   val numbered: Boolean=false,val overflow: Boolean=false)
internal data class PosterPage(val index: Int,val items: List<MediaItem>,val more: Boolean,val source: String,
                              val retry: Boolean=false,val sparse: Boolean=false)

internal class CataloguePager(private val fetch: (Int)->CatalogueBatch) {
    private var next=1
    private var remaining=true
    private var source=""
    private val seen=hashSetOf<String>()
    private val buffer=ArrayDeque<MediaItem>()
    private val history=mutableListOf<PosterPage>()
    private val signatures=hashSetOf<List<String>>()

    // Load only after an explicit search, category entry or page turn. Cache the page
    // boundaries so a changing remote sort cannot shift a poster out from under Back.
    @Synchronized fun page(index: Int): PosterPage {
        require(index in 0..history.size)
        history.getOrNull(index)?.let { return it }
        var calls=0
        var retry=false
        while (remaining && buffer.size<SIZE && calls++<12) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val block=try { fetch(next) } catch (e: Exception) {
                if (e is InterruptedException || buffer.isEmpty()) throw e
                retry=true
                break
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val ids=block.items.map { it.id }
            if (!block.numbered && ids.isNotEmpty() && !signatures.add(ids)) {
                remaining=false
                break
            }
            next++
            source=block.source
            for (item in block.items) if (seen.add(item.id)) buffer.addLast(item)
            remaining=block.more
        }
        val rows=buffer.take(SIZE)
        if (retry || remaining && rows.size<SIZE) return PosterPage(index,rows,true,source,true,sparse=!retry)
        repeat(rows.size) { buffer.removeFirst() }
        if (rows.isEmpty() && !remaining && index>0) {
            val last=history.last().copy(more=false)
            history[history.lastIndex]=last
            return last
        }
        return PosterPage(index,rows,remaining || buffer.isNotEmpty(),source).also { history.add(it) }
    }

    companion object {
        const val COLUMNS=7
        const val SIZE=COLUMNS*COLUMNS
        fun local(items: List<MediaItem>)=CataloguePager { CatalogueBatch(items,false,"On your shelves") }
    }
}

/** Home rows stay lightweight. The final tile opens the same full catalogue as the service screens. */
internal fun MediaRow.withCatalogue(section: String,slot: String,label: String?): MediaRow {
    if (items.isEmpty() || items.first().kind !in setOf(ItemKind.SHOW,ItemKind.MOVIE,ItemKind.EPISODE)) return this
    val id=when {
        section.startsWith("anime-") -> when (slot) {
            HomeCollections.CALENDAR -> "calendar/airing"
            "Anime Trending" -> "chart/Trending"
            "Airing This Season" -> "chart/$slot"
            "Current" -> if (label=="Top Rated") "chart/Top Rated" else "chart/Current"
            "Rewatching","Next Up","Plan to Watch" -> "chart/$slot"
            else -> "shelf/$slot"
        }
        label=="Trending This Week" -> "chart/trending"
        label=="Popular Movies" || label=="Popular TV Shows" -> "chart/popular"
        slot.endsWith("Recommended") -> "trakt/recommended"
        slot.endsWith("Watchlist") -> "trakt/watchlist"
        slot=="In Progress" && section=="movies" -> "trakt/progress"
        slot in setOf("In Progress Episodes","In Progress","Next Episodes") && section=="tv" -> "trakt/$slot"
        slot=="Trending Recent" -> "trakt/trending"
        slot.startsWith("list:") -> "trakt/$slot"
        else -> "shelf/$slot"
    }
    val link=MediaItem(id,"View all",title,"Browse $title",ItemKind.CATEGORY,tags=listOf(slot))
    return copy(items=items+link)
}

/** TMDb only accepts pages 1..500 of one discover query, even when it reports
 * more. Preserve the original ordering up to that boundary, then keep the
 * provider/genre/etc. filter and narrow by year. The outer pager deduplicates
 * the overlap. Advance the cursor only after a successful response. */
internal class DiscoverPages(currentYear: Int=java.time.LocalDate.now().year) {
    private var year: Int?=null
    private val newest=currentYear+1
    private var page=1
    fun read(fetch: (Int,Int?)->CatalogueBatch): CatalogueBatch {
        val part=year
        val block=fetch(page,part)
        when {
            block.more -> page++
            part!=null -> { year=part-1; page=1 }
            block.overflow -> { year=newest; page=1 }
            else -> return block
        }
        return block.copy(more=year?.let { it>=1870 } ?: true,numbered=block.numbered || part!=null,
            source=if (part==null) block.source else "${block.source} · $part")
    }
}

/** Exhaust each supported year query before moving to the next. Never send a date range
 * that the shared metadata backend will silently discard. */
internal class DecadePages(first: Int,current: Int=java.time.LocalDate.now().year) {
    private val oldest=first
    private var year=minOf(first+9,current)
    private var page=1
    init { require(first in 1800..current) }
    fun read(fetch: (Int,Int)->CatalogueBatch): CatalogueBatch {
        val result=fetch(year,page)
        if (result.more) page++ else { year--; page=1 }
        return result.copy(more=year>=oldest,numbered=true)
    }
}

internal fun ConnectedShelfLoader.traktList(name: String,tv: Boolean,owner: String): CataloguePager {
    return CataloguePager { n ->
        if (owner!=trakt.connectionKey()) throw ServiceError("Trakt account changed.")
        if (tv && name in setOf("In Progress Episodes","In Progress","Next Episodes")) {
            val (items,partial)=tvCollection(name,owner)
            CatalogueBatch(items,false,if (partial) "Trakt · Some episode details unavailable" else "Trakt")
        } else if (name=="progress") {
            CatalogueBatch(trakt.movies(name).map(::media),false,"Trakt")
        } else {
            val (items,more,numbered)=trakt.listPage(name,tv,n,owner)
            CatalogueBatch(items.map(::media),more,"Trakt",numbered)
        }
    }
}

internal fun ConnectedShelfLoader.collection(section: String,category: MediaItem?,query: String?,
                                            local: List<MediaItem> = emptyList()): CataloguePager {
    val tv=section=="tv"
    val anime=section.startsWith("anime-")
    val kind=category?.id.orEmpty().substringBefore('/').substringBefore(':')
    val tag=if (kind=="chart") requireNotNull(category).id.substringAfter('/') else category?.title.orEmpty()
    val brand=if (kind=="provider" && category!=null) CatalogueBrands.provider(category) else CatalogueBrands.find(tag)
    val genre=if (kind=="genre" && category?.id?.startsWith("genre/")!=true) CatalogueBrands.genre(tag,tv) else null
    val metadata=metadataConnection
    val owner=connectionKey(section)
    if (kind=="trakt" && category?.id?.substringAfter('/') in setOf("In Progress Episodes","In Progress","Next Episodes","progress") && local.isNotEmpty())
        return CataloguePager.local(local)
    if (kind=="trakt") return traktList(requireNotNull(category).id.substringAfter('/'),tv,
        trakt.connectionKey() ?: return CataloguePager.local(local))
    if (kind=="related" && (anime || metadata==null || category?.tmdbId==null)) return CataloguePager.local(local)
    if (query==null && kind !in setOf("related","genre","tag","directory","chart","calendar","network","provider","decade","year","studio","sort","language","certificate"))
        return CataloguePager.local(local)
    if (query!=null && !anime && metadata==null) return CataloguePager.local(local)
    val decade=if (kind=="decade" && !anime && metadata!=null) DecadePages(tag.removeSuffix("s").toInt()) else null
    val discover=if (query==null && !anime && metadata!=null && (kind in setOf("provider","network","genre","language","certificate","sort")
        || category?.id=="chart/popular")) DiscoverPages() else null
    val startsAt=epochNow()
    return CataloguePager { n ->
        if (connectionKey(section)!=owner) throw ServiceError("The connection changed. Open this list again.")
        val result=try {
            when {
                anime && category?.id=="directory/studios" -> aniList.studios(n)
                anime && kind=="calendar" -> aniList.airing(n,startsAt,::media)
                anime -> aniList.browse(n,query,tag,kind=="genre",::media,category)
                decade!=null -> decade.read { year,page ->
                    tmdb.browse(tv,page,category=requireNotNull(category).copy(id="year/$year",title=year.toString()))
                }
                kind=="network" && (metadata==null || tmdb.usingBackend || brand?.network==null) -> {
                    val (items,more,numbered)=trakt.networkPage(tag,n)
                    CatalogueBatch(items.map(::media),more,"Trakt · $tag",numbered)
                }
                kind=="studio" || kind=="genre" && genre==null ||
                    (kind in setOf("certificate","language") && (tmdb.usingBackend || tv && kind=="certificate")) ||
                    metadata==null -> {
                    val (items,more,numbered)=trakt.filterPage(tv,requireNotNull(category),n)
                    CatalogueBatch(items.map(::media),more,"Trakt · $tag",numbered)
                }
                discover!=null -> discover.read { page,year ->
                    tmdb.browse(tv,page,category=category,provider=brand,genre=genre,discoverYear=year)
                }
                else -> tmdb.browse(tv,n,query,category,brand,genre)
            }
        } catch (e: Exception) {
            // A handful of recent shelf matches never establishes the end of an online category.
            if (e is InterruptedException || n!=1 || local.isEmpty() || query!=null ||
                kind !in setOf("related","sort") || metadata!=null) throw e
            CatalogueBatch(local,false,"Saved titles · catalogue unavailable")
        }
        if (connectionKey(section)!=owner) throw ServiceError("The connection changed. Open this list again.")
        result
    }
}
