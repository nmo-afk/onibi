package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The directory is keyed by TMDb network ID. A network is never a watch-provider ID. */
internal object NetworkDirectory {
    private const val KEY="network-ids-v1"
    private const val MAX_BYTES=4*1024*1024
    private val spaces=Regex("\\s+")
    private val refreshing=AtomicBoolean()
    @Volatile private var current: List<MediaItem>?=null

    internal data class Entry(val trakt: Int,val tmdb: Int,val country: String,val name: String) {
        fun line()="$trakt\t$tmdb\t$country\t$name"
    }

    internal fun parsePage(data: JSONArray): List<Entry> = (0 until data.length()).map { index ->
        val row=data.getJSONObject(index)
        val ids=row.getJSONObject("ids")
        val tmdb=ids.getInt("tmdb")
        val trakt=ids.getInt("trakt")
        require(tmdb>0 && trakt>0)
        val name=(row.opt("name") as? String).orEmpty().trim().replace(spaces," ")
            .ifBlank { "Network #$tmdb" }
        require(name.length<=160)
        val country=(row.opt("country") as? String).orEmpty().uppercase().takeIf { it.length==2 }.orEmpty()
        Entry(trakt,tmdb,country,name)
    }

    private fun read(text: String): List<Entry> = text.lineSequence().filter { it.isNotBlank() }.map {
        val fields=it.split('\t',limit=4)
        Entry(fields[0].toInt(),fields[1].toInt(),fields[2],fields[3])
    }.toList()

    internal fun tiles(entries: List<Entry>): List<MediaItem> {
        val pinned=CatalogueBrands.pinnedNetworks
        val priority=pinned.mapIndexed { index,brand -> brand.network to index }.toMap()
        val known=pinned.associateBy { it.network }
        val sorted=entries.distinctBy { it.tmdb }.sortedWith(compareBy<Entry> { priority[it.tmdb] ?: Int.MAX_VALUE }
            .thenBy { it.name.lowercase() }.thenBy { it.country }.thenBy { it.tmdb })
        fun label(e: Entry)=known[e.tmdb]?.name ?: e.name
        val counts=sorted.groupingBy { label(it).lowercase() }.eachCount()
        val used=hashSetOf<String>()
        return sorted.map { e ->
            val brand=known[e.tmdb]
            val name=label(e)
            val suffix=if (brand==null && counts.getValue(name.lowercase())>1)
                " · "+e.country.ifBlank { "#"+e.tmdb } else ""
            var title=name+suffix
            if (!used.add(title.lowercase())) {
                title+=" #"+e.tmdb
                used.add(title.lowercase())
            }
            MediaItem("network/tmdb/${e.tmdb}",title,"Network","Browse shows from $title",
                ItemKind.CATEGORY,network=e.name,logoUrl=brand?.image,tags=listOf(e.country))
        }
    }

    fun brand(item: MediaItem): Brand? {
        if (!item.id.startsWith("network/tmdb/")) return CatalogueBrands.find(item.title)
        val id=item.id.substringAfterLast('/').toIntOrNull()?.takeIf { it>0 } ?: return null
        return Brand(item.network ?: item.title,0,id,item.tags.firstOrNull().orEmpty(),"")
    }

    private fun bundled(context: Context)=context.resources.openRawResource(R.raw.network_directory)
        .bufferedReader().use { read(it.readText()) }

    fun load(context: Context): List<MediaItem> {
        current?.let { return it }
        return synchronized(this) {
            current ?: run {
                val saved=PublicMediaCache(context.cacheDir).read(KEY,MAX_BYTES,90)
                val live=saved?.let { runCatching { read(String(it,Charsets.UTF_8)) }.getOrNull() }.orEmpty()
                CatalogueGroups.networks(context,tiles(live+bundled(context))).also { current=it }
            }
        }
    }

    /** Keep dozens of Trakt requests outside the home refresh deadline. Only a complete
     * snapshot may replace the cache. The next shelf refresh picks up the new list. */
    fun refresh(context: Context,trakt: TraktClient) {
        val prefs=context.getSharedPreferences("onibi_directories",Context.MODE_PRIVATE)
        val now=System.currentTimeMillis()
        if (now<prefs.getLong(KEY,0L) || !refreshing.compareAndSet(false,true)) return
        prefs.edit().putLong(KEY,now+TimeUnit.HOURS.toMillis(6)).apply()
        kotlin.concurrent.thread(isDaemon=true,name="Onibi network directory") {
            try {
                val records=trakt.networkEntries()
                if (records.isEmpty()) return@thread
                val bytes=records.joinToString("\n") { it.line() }.toByteArray()
                if (bytes.size>MAX_BYTES) return@thread
                val combined=CatalogueGroups.networks(context,tiles(records+bundled(context)))
                PublicMediaCache(context.cacheDir).write(KEY,bytes,MAX_BYTES)
                synchronized(this) { current=combined }
                prefs.edit().putLong(KEY,now+TimeUnit.DAYS.toMillis(7)).apply()
            } catch (_: Exception) {
                // Offline, cancelled and rate-limited refreshes keep the last complete snapshot.
            } finally {
                refreshing.set(false)
            }
        }
    }
}
