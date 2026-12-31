package tv.onibi.app

import java.text.Normalizer
import java.util.Locale

/** Only display names and lookup hints change. Channel identity and stored names are untouched. */
internal object LiveDirectory {
    const val ALL_DAY="24/7"
    private val around=Regex("""(?i)(?<!\d)24\s*(?:[/|x×-]|\s)\s*7(?!\d)""")
    private val quality=Regex("""(?i)\b(?:[48]k|(?:full|ultra)\s*hd|[uf]?hd|sd|hevc|raw|h[.]?26[45]|(?:3840x)?(?:480|576|720|1080|2160|3840|4320)\s*[pi]|(?:24|25|30|50|60)\s*fps)\b""")
    private const val REGIONS="(?:la\\s+)?colombia|co|col|uk|gb|usa?|ca|es|au"
    private val region=Regex("""(?i)^($REGIONS)\s*(?:[|:·-]\s*|\s+)""")
    private val origin=Regex("""(?i)(?:\s*[\[(]($REGIONS)[\])]|[\s·|-]+(?-i:(UK|USA?|GB|AU)))$""")
    private val year=Regex("""\s*[\[(]((?:19|20)\d{2})[\])]\s*$""")
    private val emptyPair=Regex("""\[\s*[/|·-]?\s*]|\(\s*[/|·-]?\s*\)""")
    private val number=Regex("""(?i)^(?:ch(?:annel)?\s*)?#?\d{1,5}\s*(?:[|:·]|\s[-–])\s*""")
    private val episode=Regex("""(?i)[\s·|–-]+(?:s\d{1,3}(?:\s*e\d{1,4})?|season\s+\d{1,3}|(?:episode|ep)\s*\d+|[+]\d|en|eng|english|dubbed|subbed)$""")
    private val spaces=Regex("""\s+""")
    private val film=Regex("""\b(?:films?|movies?|cinema|cine|peliculas)\b""")
    private val series=Regex("""\b(?:series|tv|shows?|sitcoms?|episodes?)\b""")
    private val unsafe=Regex("""(?i)://|www\.|[?@=&]|[\u0000-\u001f]""")
    private val tmdbId=Regex("""(?i)^tmdb[:/](tv|movie)[:/]([1-9]\d{0,8})$""")

    fun continuous(value:String)=around.containsMatchIn(value)
    fun continuous(c:XtreamChannel)=continuous(c.name) || continuous(c.groupName.ifEmpty { c.groupId })
    fun prefix(group:String):String {
        if (continuous(group)) return ALL_DAY
        val name=if ('|' in group) group.substringBefore('|').trim() else ""
        return name.ifBlank { "Other" }.uppercase(Locale.ROOT)
    }

    // Only marked folders belong here. A station marker also contributes to All 24/7.
    class Index(private val names:Map<String?,XtreamGroup>) {
        private val roots=linkedMapOf<String,MutableMap<String,XtreamGroup>>()
        private val stations=ArrayList<XtreamChannel>()
        // Called once after indexing, on the database worker. Filtering keeps the same order.
        val nonstop:List<XtreamChannel> get()=sorted(stations)
        fun add(c:XtreamChannel) {
            val g=names[c.groupId] ?: XtreamGroup(c.groupId,c.groupName.ifBlank { c.groupId.ifBlank { "Other" } })
            val folder=prefix(g.name)
            if (folder==ALL_DAY || continuous(c)) stations.add(if (c.groupName==g.name) c else c.copy(groupName=g.name))
            roots.getOrPut(folder) { linkedMapOf() }[c.groupId]=g
        }
        fun folders()=roots.mapValues { (folder,groups) ->
            if (folder!=ALL_DAY) groups.values.sortedBy { it.name.lowercase() }
            else groups.values.map { g -> searchText(clean(g.name,"").text) to g }
                .sortedWith(compareBy<Pair<String,XtreamGroup>> { it.first }.thenBy { it.second.name.lowercase() })
                .map { it.second }
        }
    }

    fun landingHeight(height:Int,count:Int,cols:Int):Int {
        val rows=((count+cols-1)/cols).coerceAtLeast(1)
        return ((height-184-(rows-1)*12)/rows).coerceIn(32,128)
    }

    fun fresh(stamp:Long,hit:Boolean,now:Long)=stamp>0 && now-stamp in 0L until (if (hit) 604800L else 1800L)

    fun category(group:String)=group.substringAfter('|').trim().ifBlank { group }
    private data class Label(val text:String,val country:String?,val explicit:Boolean)
    private fun country(value:String?)=when(val code=value?.uppercase(Locale.ROOT)) {
        "UK" -> "GB"
        "USA" -> "US"
        "COL","COLOMBIA","LA COLOMBIA" -> "CO"
        else -> code
    }
    private fun String.tidy()=spaces.replace(this," ").trim(' ','·','-','–','|',':','/','•')
    private fun clean(raw:String,group:String):Label {
        // Compatibility normalization converts superscript RAW, HD and frame rates to normal letters.
        val ascii=Normalizer.normalize(raw,Normalizer.Form.NFKC)
        val groupRegion=region.find(group.trim())?.groupValues?.get(1)
        var value=around.replace(ascii," ").tidy()
        val prefix=region.find(value)?.takeUnless { year.matches(value.substring(it.range.last+1)) }
        value=prefix?.let { value.removeRange(it.range).tidy() } ?: value
        value=emptyPair.replace(quality.replace(value," ")," ").tidy()
        // Drop metadata-only segments at either end before taking the provider's title.
        val parts=value.split('|').map { it.tidy() }.filter(String::isNotBlank)
        value=parts.lastOrNull() ?: ""
        value=number.replaceFirst(value,"").tidy()
        var suffix:String?=null
        repeat(3) {
            val token=origin.find(value)
            if (token!=null && token.range.first>0) {
                suffix=token.groupValues.drop(1).first { it.isNotEmpty() }
                value=value.removeRange(token.range).tidy()
            }
            value=episode.replace(value,"").tidy()
        }
        return Label(value,country(suffix ?: prefix?.groupValues?.get(1) ?: groupRegion),suffix!=null)
    }

    fun title(raw:String,group:String="")=clean(raw,group).text.ifBlank { raw }
    fun sorted(rows:List<XtreamChannel>):List<XtreamChannel> = rows.map { c ->
        searchText(title(c.name,c.groupName).replace("+"," plus ")) to c
    }.sortedBy { it.first }.map { it.second }

    data class Candidate(val item:TmdbTitle,val tv:Boolean,val countries:Set<String> = emptySet(),val original:String?=null)
    data class Poster(val title:String,val year:String?,val tv:Boolean,val country:String?=null,
                      val explicitRegion:Boolean=false,val mixed:Boolean=false,val id:Int?=null) {
        fun match(items:List<TmdbTitle>)=select(items.map { Candidate(it,tv) })
        fun select(items:List<Candidate>):String? {
            val key=searchText(title)
            val same=items.filter { c ->
                (id==null || id==c.item.id) && (year==null || year==c.item.year) &&
                    (searchText(c.item.title)==key || c.original?.let(::searchText)==key)
            }.distinctBy { Triple(it.tv,it.item.id,it.item.year) }
            val primary=same.filter { it.tv==tv }
            // An unresolved series is never a reason to pick the film of the same name.
            val pool=if (primary.isEmpty() && mixed && id==null) same else primary
            val regional=if (country==null) emptyList() else pool.filter { country in it.countries }
            val matches=when {
                regional.isNotEmpty() && (pool.size>1 || explicitRegion) -> regional
                explicitRegion && pool.any { it.countries.isNotEmpty() } -> emptyList()
                else -> pool
            }
            return matches.singleOrNull()?.item?.posterUrl
        }
    }
    fun poster(c:XtreamChannel):Poster? {
        if (unsafe.containsMatchIn(c.name)) return null
        val label=clean(c.name,c.groupName)
        val stamp=year.find(label.text)?.groupValues?.get(1)
        val query=label.text.replace(year,"").tidy()
        if (query.length !in 2..120 || '/' in query || query.none { it.isLetterOrDigit() }) return null
        val kind=searchText(c.groupName)
        val identity=tmdbId.matchEntire(c.guideId)
        val tv=identity?.let { it.groupValues[1].equals("tv",true) } ?: !film.containsMatchIn(kind)
        return Poster(query,stamp,tv,label.country,label.explicit,tv && !series.containsMatchIn(kind),
            identity?.groupValues?.get(2)?.toIntOrNull())
    }
}
