package tv.onibi.app

/** Provider pages, filtered search pages and the 7 x 7 screen have different boundaries. */
internal data class CatalogueBatch(val items: List<MediaItem>,val more: Boolean,val source: String)
internal data class PosterPage(val index: Int,val items: List<MediaItem>,val more: Boolean,val source: String,
                              val retry: Boolean=false)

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
        while (remaining && buffer.size<SIZE && calls++<8) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val block=try { fetch(next) } catch (e: Exception) {
                if (e is InterruptedException || buffer.isEmpty()) throw e
                retry=true
                break
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val ids=block.items.map { it.id }
            if (ids.isNotEmpty() && !signatures.add(ids)) {
                remaining=false
                break
            }
            next++
            source=block.source
            for (item in block.items) if (seen.add(item.id)) buffer.addLast(item)
            remaining=block.more
        }
        val rows=buffer.take(SIZE)
        if (retry) return PosterPage(index,rows,true,source,true)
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

/** IMDb coordinates remain attached to Trakt rows. Neither logos nor posters change playback IDs. */
internal fun ConnectedShelfLoader.collection(section: String,category: MediaItem?,query: String?,
                                            local: List<MediaItem> = emptyList()): CataloguePager {
    val tv=section=="tv"
    val anime=section.startsWith("anime-")
    val tag=category?.title.orEmpty()
    val kind=category?.id.orEmpty().substringBefore('/').substringBefore(':')
    val brand=CatalogueBrands.find(tag)
    val genre=if (kind=="genre") CatalogueBrands.genre(tag,tv) else null
    val metadata=metadataConnection
    val owner=connectionKey(section)
    val network=kind=="network"
    if (query==null && kind !in setOf("genre","chart","network","provider","decade","sort","language","certificate"))
        return CataloguePager.local(local)
    if (!anime && (metadata==null && !network || (kind=="genre" && genre==null) ||
            (kind in setOf("certificate","language") && tmdb.usingBackend))) return CataloguePager.local(local)
    var useProvider=false
    var offline=false
    return CataloguePager { n ->
        if (connectionKey(section)!=owner) throw ServiceError("The connection changed. Open this list again.")
        val result=try {
            when {
                anime && (query!=null || kind=="genre" || kind=="chart") ->
                    aniList.browse(n,query,tag,kind=="genre",::media)
                anime -> CatalogueBatch(local,false,"On your shelves")
                network && !useProvider && (metadata==null || tmdb.usingBackend || brand?.network==null) -> {
                    try {
                        val response=trakt.networkPage(tag,n)
                        CatalogueBatch(response.first.map(::media),response.second,"Trakt · $tag")
                    } catch (e: NetworkUnavailable) {
                        if (n!=1 || brand==null || metadata==null) throw e
                        useProvider=true
                        tmdb.browse(tv,n,category=category,provider=brand,useProvider=true)
                    }
                }
                else -> tmdb.browse(tv,n,query,category,brand,genre,useProvider)
            }
        } catch (e: Exception) {
            if (e is InterruptedException || n!=1 || local.isEmpty() || query!=null) throw e
            offline=true
            CatalogueBatch(local,false,"Saved titles · catalogue unavailable")
        }
        if (connectionKey(section)!=owner) throw ServiceError("The connection changed. Open this list again.")
        if (!offline && n==1 && !result.more && result.items.isEmpty() && local.isNotEmpty() && query==null)
            CatalogueBatch(local,false,"On your shelves") else result
    }
}
