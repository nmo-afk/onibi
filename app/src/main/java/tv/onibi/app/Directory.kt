package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Public catalogue directories are independent of the titles in the home previews.
 * Use the same US and GB markets as the built-in shortcuts. */
internal object Directory {
    private const val MAX_BYTES=4*1024*1024
    private val logo=Regex("/[a-zA-Z0-9_-]+[.](jpg|png|webp)")
    private val regions=listOf("US","GB")
    private fun brand(name: String,id: Int,region: String,icon: String): Brand? {
        if (id<=0 || region !in regions || name.isBlank() || name.length>160) return null
        return Brand(name.trim(),id,null,region,icon.takeIf(logo::matches).orEmpty())
    }

    fun bundled(context: Context,tv: Boolean)=CatalogueGroups.providers(context,tv,CatalogueBrands.providerTiles(bundledBrands(context,tv)))

    private fun bundledBrands(context: Context,tv: Boolean): List<Brand> {
        val format=if (tv) 't' else 'm'
        val rows=context.resources.openRawResource(R.raw.provider_directory).bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val fields=line.split('\t')
                if (fields.size!=5 || format !in fields[4]) return@mapNotNull null
                brand(fields[2],fields[1].toIntOrNull() ?: 0,fields[0],fields[3])
            }.toList()
        }
        return rows
    }

    fun parseProviders(data: JSONObject,context: Context?=null,tv: Boolean=true): List<MediaItem> {
        val array=data.getJSONArray("results")
        val brands=buildList {
            for (index in 0 until array.length()) {
                val row=array.optJSONObject(index) ?: continue
                val countries=row.optJSONObject("display_priorities") ?: continue
                for (region in regions) if (countries.optInt(region,-1)>=0) {
                    val name=row.opt("provider_name") as? String ?: continue
                    brand(name,row.optInt("provider_id"),region,row.optString("logo_path"))?.let(::add)
                }
            }
        }
        if (brands.isEmpty()) throw ServiceError("No regional providers available.")
        // Some plans only appear in per-title availability, even in a fresh directory.
        val raw=CatalogueBrands.providerTiles(brands+if (context!=null) bundledBrands(context,tv) else emptyList())
        return if (context!=null) CatalogueGroups.providers(context,tv,raw) else raw
    }

    fun bundledFilters(context: Context,tv: Boolean): Map<String,List<MediaItem>> {
        val raw=context.resources.openRawResource(R.raw.catalogue_filters).bufferedReader().use { it.readText() }
        val data=JSONObject(raw).getJSONObject(if (tv) "tv" else "movie")
        return mapOf("Genres" to filters(data.getJSONArray("genres").toString(),true),
            HomeCollections.RATINGS to filters(data.getJSONObject("ratings").toString(),false))
    }

    fun filters(body: String,genres: Boolean): List<MediaItem> {
        val data=if (genres) JSONArray(body) else JSONObject(body).getJSONArray("us")
        val prefix=if (genres) "genre" else "certificate"
        val slugPattern=Regex("[a-z0-9-]{1,100}")
        val values=(0 until data.length()).mapNotNull { n ->
            val row=data.optJSONObject(n) ?: return@mapNotNull null
            val label=(row.opt("name") as? String)?.trim()?.takeIf { it.length in 1..100 } ?: return@mapNotNull null
            val slug=(row.opt("slug") as? String)?.takeIf(slugPattern::matches) ?: return@mapNotNull null
            MediaItem("$prefix/$slug",label,if (genres) "Genre" else "US content rating",
                "Browse $label titles",ItemKind.CATEGORY,tags=listOf(slug))
        }.distinctBy { it.id }
        if (values.isEmpty()) throw ServiceError("No catalogue filters available.")
        return values
    }

    fun networkNames(data: JSONArray)=buildList {
        for (n in 0 until data.length()) {
            val value=data.opt(n)
            val name=when (value) {
                is String -> value
                is JSONObject -> value.opt("name") as? String
                else -> null
            }?.trim()?.takeIf { it.length in 1..160 } ?: continue
            add(name)
        }
    }

    /** Cache only complete public directories. A refresh failure leaves the last good list intact. */
    fun <T> cached(context: Context,key: String,parse: (String)->List<T>,load: ()->String): List<T> {
        val cache=PublicMediaCache(context.cacheDir)
        val raw=cache.read("directory-v1/$key",MAX_BYTES,1)
        if (raw!=null) runCatching { parse(String(raw,Charsets.UTF_8)) }.getOrNull()?.let { return it }
        val text=load()
        val result=parse(text)
        if (result.isNotEmpty()) cache.write("directory-v1/$key",text.toByteArray(),MAX_BYTES)
        return result
    }
}
