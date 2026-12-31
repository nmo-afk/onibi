package tv.onibi.app

/** Provider pages, filtered search pages and the 7 x 7 screen have different boundaries. */
internal data class CatalogueBatch(val items: List<MediaItem>,val more: Boolean,val source: String,
                                   val numbered: Boolean=false,val overflow: Boolean=false,
                                   val oversized: Boolean=false)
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
            "Rewatching","Next Up","Plan to Watch","On Hold" -> "chart/$slot"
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

/** A discover query is capped at 500 service pages. Split only overflowing
 * partitions and keep all the selection's other filters on every child. */
internal data class DiscoverWindow(val year: Int?=null,
    val start: java.time.LocalDate?=null,val end: java.time.LocalDate?=null,
    val minRuntime: Int?=null,val maxRuntime: Int?=null,val reverse: Boolean=false) {

    fun split(dates: Boolean): List<DiscoverWindow> {
        val y=year ?: return emptyList()
        if (minRuntime==null && dates) {
            val from=start ?: java.time.LocalDate.of(y,1,1)
            val to=end ?: java.time.LocalDate.of(y,12,31)
            if (from<to) {
                val mid=from.plusDays((to.toEpochDay()-from.toEpochDay())/2)
                return listOf(copy(start=from,end=mid),copy(start=mid.plusDays(1),end=to))
            }
        }
        // Older shared backends understand runtime but silently discard date ranges.
        // Include zero (unknown runtime) and keep the last interval open-ended.
        if (minRuntime==null) return listOf(copy(minRuntime=0,maxRuntime=0),
            copy(minRuntime=1,maxRuntime=29),copy(minRuntime=30,maxRuntime=89),copy(minRuntime=90))
        val high=maxRuntime ?: 1440
        if (minRuntime>=high) return emptyList()
        val mid=(minRuntime+high)/2
        return listOf(copy(maxRuntime=mid),copy(minRuntime=mid+1))
    }
}

internal class DiscoverPages(private val currentYear: Int=java.time.LocalDate.now().year,
                             years: IntProgression?=null,private val dates: ()->Boolean={ false }) {
    private val pending=ArrayDeque<DiscoverWindow>()
    private var page=1
    private var limited=false
    init {
        if (years==null) pending.add(DiscoverWindow())
        else for (year in years) pending.add(DiscoverWindow(year))
    }

    fun read(fetch: (Int,DiscoverWindow)->CatalogueBatch): CatalogueBatch {
        val part=pending.first()
        val result=fetch(page,part)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        // Don't scan ten thousand titles and then repeat nearly all of them for a
        // year known to be too big. The poster pager removes first-page overlap.
        val split=if (part.year!=null && !part.reverse &&
            (result.overflow || (page==1 && result.oversized))) part.split(dates()) else emptyList()
        if (result.more && split.isEmpty()) page++
        else {
            pending.removeFirst()
            page=1
            when {
                split.isNotEmpty() -> split.asReversed().forEach { pending.addFirst(it) }
                result.overflow && part.year==null ->
                    for (year in currentYear+1 downTo 1870) pending.add(DiscoverWindow(year))
                result.overflow && !part.reverse -> pending.addFirst(part.copy(reverse=true))
                result.overflow -> limited=true
            }
        }
        val label=if (limited) " · Source limit reached" else part.year?.let { " · $it" }.orEmpty()
        return result.copy(more=pending.isNotEmpty(),numbered=result.numbered || part.year!=null,source=result.source+label)
    }

    companion object {
        fun decade(first: Int,current: Int=java.time.LocalDate.now().year,dates: ()->Boolean={ false }): DiscoverPages {
            require(first in 1800..current)
            return DiscoverPages(current,minOf(first+9,current) downTo first,dates)
        }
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
    val brand=when {
        kind=="network" && category!=null -> NetworkDirectory.brand(category)
        kind=="provider" && category!=null -> CatalogueBrands.provider(category)
        else -> CatalogueBrands.find(tag)
    }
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
    // These checks can perform I/O. Resolve them on the page worker and keep the
    // same routing decision for the whole life of this pager.
    val filtered by lazy { metadata!=null && tmdb.supportsFilters() }
    val discover=when {
        query!=null || anime || metadata==null -> null
        kind=="decade" -> DiscoverPages.decade(tag.removeSuffix("s").toInt()) { filtered }
        kind=="year" -> DiscoverPages(years=tag.toInt()..tag.toInt()) { filtered }
        kind in setOf("provider","network","genre","language","certificate","sort") ||
            category?.id=="chart/popular" -> DiscoverPages { filtered }
        else -> null
    }
    val family=category?.takeIf { discover!=null && it.catalogueRoutes.size>1 }?.let {
        FamilyPages(it) { filtered }
    }
    val startsAt=epochNow()
    return CataloguePager { n ->
        if (connectionKey(section)!=owner) throw ServiceError("The connection changed. Open this list again.")
        val result=try {
            when {
                anime && category?.id=="directory/studios" -> aniList.studios(n)
                anime && kind=="calendar" -> aniList.airing(n,startsAt,::media)
                anime -> aniList.browse(n,query,tag,kind=="genre",::media,category)
                family!=null && filtered -> family.read { route,page,window ->
                    tmdb.browse(tv,page,category=category,provider=route,window=window)
                }
                kind=="network" && (brand?.network==null || !filtered) -> {
                    val name=category?.network ?: tag
                    val (items,more,numbered)=trakt.networkPage(name,n,brand?.region)
                    CatalogueBatch(items.map(::media),more,"Trakt · $name (by name)",numbered)
                }
                kind=="studio" || kind=="genre" && genre==null ||
                    (kind=="certificate" && (tmdb.usingBackend || tv)) ||
                    (kind=="language" && !filtered) || metadata==null -> {
                    val (items,more,numbered)=trakt.filterPage(tv,requireNotNull(category),n)
                    CatalogueBatch(items.map(::media),more,"Trakt · $tag",numbered)
                }
                discover!=null -> discover.read { page,window ->
                    tmdb.browse(tv,page,category=category,provider=brand,genre=genre,window=window)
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
