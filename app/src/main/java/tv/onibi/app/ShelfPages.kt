package tv.onibi.app

/** Keep the home preview and its order, then append unseen catalogue entries
 * on Right. The last tile is still reachable immediately with Left from item 1. */
internal class ShelfPages(
    private val initial: MediaRow,
    val owner: String,
    val link: MediaItem,
    private val pager: CataloguePager
) {
    private val footer=initial.items.lastOrNull()?.takeIf { it==link }
    private val seed=initial.items.dropLast(if (footer==null) 0 else 1).map { it.id }
    private val ids=seed.toMutableSet()
    private val extra=mutableListOf<MediaItem>()
    var next=0
        private set
    var more=true
        private set
    var loading=false

    fun matches(row: MediaRow,key: String?)=key==owner && row.title==initial.title &&
        row.items.size==initial.items.size && row.items.indices.all { row.items[it].id==initial.items[it].id }

    fun display(row: MediaRow): MediaRow {
        if (extra.isEmpty()) return row
        return row.copy(items=buildList {
            addAll(row.items.subList(0,seed.size))
            addAll(extra)
            if (footer!=null) add(footer)
        })
    }

    // Called on the metadata worker. Retry and cancellation keep the same pager.
    fun read(index: Int): PosterPage {
        var result=pager.page(index)
        // A home preview (e.g. the studio directory) can cover whole opening pages.
        // The seed is immutable. All appended IDs are already known to this pager.
        while (result.more && !result.retry && result.items.all { it.id in seed }) {
            result=pager.page(result.index+1)
        }
        return result
    }

    // Called on the UI thread only after verifying that the shelf and viewer still match.
    fun append(page: PosterPage): String? {
        val before=extra.size
        for (item in page.items) if (ids.add(item.id)) extra.add(item)
        next=if (page.retry) page.index else page.index+1
        more=page.more
        return extra.getOrNull(before)?.id
    }

    companion object {
        fun link(row: MediaRow,slot: String): MediaItem? {
            if (slot==HomeCollections.STUDIOS) return MediaItem("directory/studios","Studios","","",ItemKind.CATEGORY)
            val last=row.items.lastOrNull() ?: return null
            if (last.kind!=ItemKind.CATEGORY || last.title!="View all") return null
            if (last.id=="chart/Plan to Watch" || last.id.startsWith("shelf/") || last.id in setOf("trakt/In Progress Episodes","trakt/In Progress",
                    "trakt/Next Episodes","trakt/progress")) return null
            return last
        }
    }
}
