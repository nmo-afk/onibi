package tv.onibi.app

import android.content.Context

/**
 * Public directory snapshot. Each row stores its display name and every nonempty
 * route in this family. The network eligibility test applies to the entire group.
 * Watch-provider IDs stay paired with their country. A dash denotes an empty
 * provider listing so a cached directory cannot add it straight back.
 */
internal object CatalogueGroups {
    private data class Row(val name:String,val routes:List<String>)
    private val cache=mutableMapOf<Char,List<Row>>()
    @Synchronized private fun rows(app:Context,type:Char)=cache.getOrPut(type) {
        app.resources.openRawResource(R.raw.catalogue_groups).bufferedReader().useLines { lines ->
            lines.filter { it.firstOrNull()==type }.map {
                val fields=it.split('\t')
                Row(fields[1],fields[2].split(' '))
            }.toList()
        }
    }

    fun networks(app:Context,items:List<MediaItem>):List<MediaItem> {
        val byId=items.associateBy { it.id.substringAfterLast('/') }
        val cards=rows(app,'n').mapNotNull { row ->
            val entries=row.routes.mapNotNull { byId[it] }
            val first=entries.firstOrNull() ?: return@mapNotNull null
            first.copy(title=row.name,description="Browse shows from "+row.name,
                logoUrl=entries.firstNotNullOfOrNull { it.logoUrl },catalogueRoutes=entries.map { it.id })
        }
        return ordered(cards)
    }

    private fun ordered(cards:List<MediaItem>):List<MediaItem> {
        val priority=listOf("Netflix","Amazon","Disney","HBO","Apple TV","Paramount+","Hulu","Peacock","BBC",
            "ITV","Channel 4","5","NOW","Sky Go","ABC","NBC","CBS","FOX","Discovery","PBS","AMC","Crunchyroll",
            "BritBox","Starz","FX","The CW","Sky Atlantic","Showtime","History")
        return cards.sortedWith(compareBy<MediaItem>{priority.indexOf(it.title).takeIf { n->n>=0 } ?: Int.MAX_VALUE}
            .thenBy { it.title.lowercase() })
    }

    fun providers(app:Context,tv:Boolean,items:List<MediaItem>):List<MediaItem> {
        val source=items.mapNotNull { CatalogueBrands.provider(it) }
        val byId=source.flatMap { b -> b.providerIds.map { b.region+"/"+it to b } }.toMap()
        val used=hashSetOf<String>()
        val cards=rows(app,if (tv) 't' else 'm').mapNotNull { row ->
            val keys=row.routes.flatMap { path ->
                path.substringAfter('/').split('|').map { path.substringBefore('/')+"/"+it }
            }
            used.addAll(keys)
            if (row.name=="-") return@mapNotNull null
            val routes=row.routes.map { "provider/$it" }
            val icon=keys.firstNotNullOfOrNull { byId[it]?.image }
            MediaItem(routes.first(),row.name,"Streaming service","Browse ${row.name} · Data from JustWatch",
                ItemKind.CATEGORY,logoUrl=icon,catalogueRoutes=routes)
        }.toMutableList()
        // Do not lose new regional listings between directory audits.
        for (brand in source) {
            val fresh=brand.providerIds.filter { used.add(brand.region+"/"+it) }
            if (fresh.isEmpty()) continue
            val title=brand.name.substringBefore(" · ").replace(addOn,"").trim()
            val id="provider/"+brand.region+"/"+fresh.joinToString("|")
            val at=cards.indexOfFirst { it.title.equals(title,true) || it.catalogueRoutes.any { path ->
                path.substringAfterLast('/').split('|').any { it.toInt() in fresh }
            } }
            if (at<0) cards.add(brand.copy(name=title,provider=fresh.first(),otherIds=fresh.drop(1)).tile(false).copy(catalogueRoutes=listOf(id)))
            else cards[at]=cards[at].let { it.copy(catalogueRoutes=it.catalogueRoutes+id) }
        }
        return ordered(cards)
    }
    private val addOn=Regex("""\s+(?:amazon|apple tv|roku premium) channel$""",RegexOption.IGNORE_CASE)
}

/** Round robin across member catalogues. An unsuccessful fetch never advances
 * that member's cursor. CataloguePager owns identity deduplication and history. */
internal class FamilyPages(private val tile:MediaItem,dates:()->Boolean) {
    private val members=ArrayDeque(tile.catalogueRoutes.map { id ->
        val member=tile.copy(id=id,catalogueRoutes=emptyList())
        val brand=if (id.startsWith("network/")) NetworkDirectory.brand(member) else CatalogueBrands.provider(member)
        requireNotNull(brand) to DiscoverPages(dates=dates)
    })
    fun read(fetch:(Brand,Int,DiscoverWindow)->CatalogueBatch):CatalogueBatch {
        val (brand,cursor)=members.first()
        val result=cursor.read { n,window -> fetch(brand,n,window) }
        val member=members.removeFirst()
        if (result.more) members.addLast(member)
        val source=if (brand.network==null) "JustWatch via TMDb" else "TMDb"
        return result.copy(more=members.isNotEmpty(),numbered=true,source=source+" · "+tile.title)
    }
}
