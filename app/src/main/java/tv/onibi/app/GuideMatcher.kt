package tv.onibi.app

/** Built once per XMLTV import. The playlist's IDs stay untouched. An automatic
 * match belongs to the new guide slot and never overrides a manual correction. */
internal class GuideMatcher {
    private data class Candidate(val station: String,val country: String,val raw: String)
    private data class Match(val feed: String,val weight: Int)
    private val exact=hashMapOf<String,MutableList<Candidate>>()
    private val names=hashMapOf<String,MutableList<Candidate>>()
    private val best=hashMapOf<String,Match>()
    private val keep=hashSetOf<String>()
    private val excluded=hashSetOf<String>()

    private fun region(code: String)=when(code.lowercase()) {
        "gb","uk" -> "uk"
        "us","usa" -> "us"
        "co","col","colombia" -> "co"
        else -> ""
    }
    private fun country(id: String,name: String): String {
        val suffix=id.substringAfterLast('.',"").lowercase()
        return region(suffix).ifEmpty {
            if (suffix.length==2 && suffix.all { it.isLetter() } && suffix !in setOf("hd","sd")) suffix
            else region(searchText(name).replace(quality,"").trim().removePrefix("la ").substringBefore(' '))
        }
    }

    fun station(id: String,name: String,guide: String,group: String="") {
        val record=Candidate(id,country(guide,name).ifEmpty { country("",group) },guide)
        if (guide.isNotBlank()) exact.getOrPut(guide.lowercase()) { mutableListOf() }.add(record)
        val key=label(name)
        if (key.length>=2 && key.any { it.isLetter() }) names.getOrPut(key) { mutableListOf() }.add(record)
    }

    fun feed(id: String,display: String): Boolean {
        if (id.isBlank()) return false
        val code=country(id,display)
        var found=false
        fun consider(c: Candidate,weight: Int) {
            if (weight<3 && c.country!="" && code!="" && c.country!=code) return
            found=true
            val prior=best[c.station]
            if (prior==null || prior.weight<weight) best[c.station]=Match(id,weight)
            else if (prior.weight==weight && prior.feed!=id) best[c.station]=Match("",weight)
        }
        exact[id.lowercase()]?.forEach { consider(it,if (it.raw==id) 5 else 4) }
        val raw=if (country(id,"").isNotEmpty()) id.substringBeforeLast('.') else id
        val byId=label(raw)
        val byName=label(display)
        for (key in setOf(byId,byName)) names[key]?.forEach {
            consider(it,if (code.isNotEmpty() && code==it.country) 2 else 1)
        }
        if (found) keep+=id else excluded+=id
        return found
    }

    fun accepts(id: String) = id in keep || id !in excluded && feed(id,"")
    fun save(write: (String,String)->Unit) {
        for ((station,match) in best) if (match.feed.isNotEmpty() && match.weight<5) write(station,match.feed)
    }

    private companion object {
        val prefix=Regex("""^(?:(?:la )?colombia|col|co|usa?|gb|uk)\s+""")
        val quality=Regex("""\b(?:sd|hd|fhd|uhd|hevc|h264|h265|raw|4k|8k|ultra hd|full hd|3840 *[x×] *2160(?: *[pi])?|(?:3840x)?(?:480|576|720|1080|2160|3840|4320) ?[pi]|50 ?fps|60 ?fps)\b""")
        // Preserve +1 time shifts, local editions and channel numbers.
        fun label(value: String)=searchText(value.replace("×","x").replace("+"," plus ").replace("&"," and "))
            .replace(quality,"").trim().replaceFirst(prefix,"").replace(" ","")
            .let { when (it) {
                "bbc1" -> "bbcone"
                "bbc2" -> "bbctwo"
                "itvone" -> "itv1"
                else -> it
            } }
    }
}
