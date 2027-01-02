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
        return merge(app,'n',cards)
    }

    // Eligibility belongs to the whole family. Evaluate the measured snapshot
    // locally instead of sending thousands of requests from a Fire Stick.
    internal data class Family(val title:String,val members:List<String>)
    private val families=mutableMapOf<Char,List<Family>>()
    @Synchronized internal fun families(app:Context,type:Char)=families.getOrPut(type) {
        app.resources.openRawResource(R.raw.tv_families).bufferedReader().useLines { lines ->
            lines.filter { it.firstOrNull()==type }.mapNotNull { line ->
                val f=line.split('\t')
                val qualifies=f[2].toInt()>=100 && (type=='t' || (f[3].toInt()>=15 && f[4].toInt()>=40))
                if (qualifies) Family(f[1],f.drop(5)) else null
            }.toList()
        }
    }

    private fun merge(app:Context,type:Char,cards:List<MediaItem>): List<MediaItem> {
        val members=cards.associateBy { it.title }
        return families(app,type).mapNotNull { group ->
            val entries=group.members.mapNotNull(members::get)
            val lead=entries.firstOrNull() ?: return@mapNotNull null
            // Interleave members before regional variants on the first page.
            val routes=buildList {
                for (i in 0 until entries.maxOf { it.catalogueRoutes.size })
                    for (entry in entries) entry.catalogueRoutes.getOrNull(i)?.let(::add)
            }.distinct()
            val source=if (type=='n') "Networks" else "TV providers · US & UK · JustWatch"
            lead.copy(title=group.title,description="$source  ·  "+entries.take(4).joinToString(" · ") { it.title }+
                if (entries.size>4) "  +${entries.size-4}" else "",catalogueRoutes=routes,
                logoUrl=if (lead.title==group.title) lead.logoUrl else CatalogueBrands.find(group.title)?.image)
        }.sortedBy { it.title.lowercase() }
    }

    // Exact searches expose the original listing as well as its merged family.
    private fun key(s:String)=searchText(s.replace("+"," plus ").replace("&"," and ")).replace(" ","")
    private data class Alias(val type:Char,val row:Row)
    private var index:Map<String,List<Alias>>?=null
    @Synchronized private fun aliases(app:Context):Map<String,List<Alias>> {
        index?.let { return it }
        val all=mutableMapOf<String,MutableList<Alias>>()
        for (type in "nt") {
            val targets=mutableMapOf<String,Alias>()
            for (row in rows(app,type).filter { it.name!="-" }) {
                val alias=Alias(type,row)
                all.getOrPut(key(row.name)) { mutableListOf() }.add(alias)
                for (id in row.routes) {
                    if(type=='n') targets[id]=alias
                    else id.substringAfter('/').split('|').forEach { targets[id.take(3)+it]=alias }
                }
            }
            val resource=if (type=='n') R.raw.network_directory else R.raw.provider_directory
            app.resources.openRawResource(resource).bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val f=line.split('\t')
                    val target=targets[if(type=='n') f[1] else f[0]+"/"+f[1]] ?: return@forEach
                    val name=key(if(type=='n') f[3] else f[2])
                    all.getOrPut(name) { mutableListOf() }.add(target)
                }
            }
        }
        for ((alias,name) in listOf("Max" to "HBO","HBO Max" to "HBO","Prime Video" to "Amazon",
            "Amazon Prime Video" to "Amazon","Prime" to "Amazon","FX" to "FXNow","FOX" to "FOX One")) {
            val targets=all[key(name)].orEmpty().toList()
            all.getOrPut(key(alias)) { mutableListOf() }.addAll(targets)
        }
        return all.mapValues { it.value.distinct() }.also { index=it }
    }

    fun search(app:Context,text:String):List<MediaItem> {
        val term=key(text)
        if (term.isEmpty()) return emptyList()
        val hits=aliases(app)[term].orEmpty()
        return buildList {
            for (type in "nt") {
                val matches=hits.filter { it.type==type }.map { it.row }
                val names=matches.map { it.name }.toSet()
                val parents=families(app,type).filter { key(it.title)==term || it.members.any(names::contains) }
                val cards=if (parents.isEmpty()) emptyList() else if (type=='n') NetworkDirectory.load(app) else Directory.bundled(app,true)
                addAll(cards.filter { card -> parents.any { it.title==card.title } })
                for (m in matches) {
                    val network=type=='n'
                    val prefix=if(network) "network/tmdb/" else "provider/"
                    val routes=m.routes.map { prefix+it }
                    if(cards.any { it.catalogueRoutes==routes }) continue
                    val label=if (parents.any { it.title==m.name }) m.name+" only" else m.name
                    add(MediaItem(routes.first(),label,if(network) "Network" else "TV provider",
                        if(network) "Shows from ${m.name}" else "US & UK listings · JustWatch",
                        ItemKind.CATEGORY,network=if(network) m.name else null,catalogueRoutes=routes))
                }
            }
        }.distinctBy { it.catalogueRoutes }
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
        return if (tv) merge(app,'t',cards) else ordered(cards)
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

internal fun MediaItem.directoryLabel() =
    (if (id.startsWith("network/")) "Network" else "TV provider") + "  ·  " + title
