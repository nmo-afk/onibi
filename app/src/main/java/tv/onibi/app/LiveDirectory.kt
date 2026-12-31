package tv.onibi.app

import java.util.Locale

/** Display grouping only. Station IDs, playlist order on disk and favourites remain intact. */
internal object LiveDirectory {
    const val ALL_DAY="24/7"
    private val around=Regex("""(?i)(?<!\d)24\s*(?:[/|x×-]|\s)\s*7(?!\d)""")
    private val quality=Regex("""(?i)\b(?:[48]k|(?:full|ultra)\s*hd|[uf]?hd|sd|hevc|raw|h[.]?26[45]|(?:3840x)?(?:480|576|720|1080|2160|3840|4320)\s*[pi]|[256]0\s*fps)\b""")
    private val region=Regex("""(?i)^(?:(?:la\s+)?colombia|co|col|uk|gb|usa?|ca|es|au)\s*(?:[|:·-]\s*|\s+)""")
    private val year=Regex("""\s*[\[(]((?:19|20)\d{2})[\])]\s*$""")
    fun continuous(value:String)=around.containsMatchIn(value)
    fun continuous(c:XtreamChannel)=continuous(c.name) || continuous(c.groupName.ifEmpty { c.groupId })
    fun prefix(group:String):String {
        if (continuous(group)) return ALL_DAY
        val name=if ('|' in group) group.substringBefore('|').trim() else ""
        return name.ifBlank { "Other" }.uppercase(Locale.ROOT)
    }
    // Station-only markers contribute to All 24/7, never to the folder index.
    class Index(private val names:Map<String?,XtreamGroup>) {
        private val roots=linkedMapOf<String,MutableMap<String,XtreamGroup>>()
        val nonstop=ArrayList<XtreamChannel>()
        fun add(c:XtreamChannel) {
            val g=names[c.groupId] ?: XtreamGroup(c.groupId,c.groupName.ifBlank { c.groupId.ifBlank { "Other" } })
            val folder=prefix(g.name)
            if (folder==ALL_DAY || continuous(c)) nonstop.add(c)
            roots.getOrPut(folder) { linkedMapOf() }[c.groupId]=g
        }
        fun folders()=roots.mapValues { it.value.values.sortedBy { g -> g.name.lowercase() } }
    }

    fun landingHeight(height:Int,count:Int,cols:Int):Int {
        val rows=((count+cols-1)/cols).coerceAtLeast(1)
        return ((height-184-(rows-1)*12)/rows).coerceIn(32,128)
    }

    fun category(group:String)=group.substringAfter('|').trim().ifBlank { group }
    fun title(raw:String,group:String=""):String {
        var label=around.replace(raw," ").trim()
        val prefix=group.substringBefore('|').trim()
        if ('|' in label) label=label.substringAfterLast('|').ifBlank { label }.trim()
        if (prefix.isNotEmpty() && label.startsWith("$prefix · ",true)) label=label.drop(prefix.length+3)
        label=quality.replace(label," ").trim(' ','·','-','|',':')
        return region.replaceFirst(label,"").replace(Regex("""\s+""")," ").trim(' ','·','-','|',':').ifBlank { raw }
    }
    fun sorted(rows:List<XtreamChannel>):List<XtreamChannel> = rows.map { c ->
        searchText(title(c.name,c.groupName).replace("+"," plus ")) to c
    }.sortedBy { it.first }.map { it.second }

    data class Poster(val title:String,val year:String?,val tv:Boolean) {
        fun match(items:List<TmdbTitle>):String? {
            val matches=items.filter { it.posterUrl!=null && searchText(it.title)==searchText(title) && (year==null || it.year==year) }
            return matches.singleOrNull()?.posterUrl
        }
    }
    fun poster(c:XtreamChannel):Poster? {
        val name=title(c.name,c.groupName)
        val stamp=year.find(name)?.groupValues?.get(1)
        val query=name.replace(year,"").trim()
        if (query.length !in 2..120 || query.any { it in "/@?=&" || it.isISOControl() } ||
            query.contains("://") || query.none { it.isLetterOrDigit() }) return null
        val tv=!Regex("""\b(?:films?|movies?|cinema|cine|peliculas)\b""").containsMatchIn(searchText(c.groupName))
        return Poster(query,stamp,tv)
    }
}
