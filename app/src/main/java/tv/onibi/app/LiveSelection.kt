package tv.onibi.app

import android.content.Context
import java.text.Normalizer

/** One immutable snapshot per import. IDs are scoped to the provider, never shared across lists. */
internal data class LiveSelection(
    val included: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
    val code: Long = 1L
) {
    private enum class Rule { BLOCKED, OFF, ON, MIXED }
    private val groups=object : LinkedHashMap<String,Rule>(256,0.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Rule>?) = size>1024
    }

    private fun rule(label: String,id: String): Rule = groups.getOrPut(label) {
        val key=normalized(label)
        when {
            !allowed(key) -> Rule.BLOCKED
            !defaultOn(key) -> Rule.OFF
            mixed.containsMatchIn(key) -> Rule.MIXED
            else -> Rule.ON
        }
    }.let { rule ->
        when {
            rule==Rule.BLOCKED || id in excluded -> Rule.OFF
            id in included -> Rule.ON
            else -> rule
        }
    }

    fun groupEnabled(label: String,id: String=label) = rule(label,id)!=Rule.OFF

    fun accepts(group: String,name: String="",country: String="",language: String="",guide: String="",id: String=group): Boolean {
        when (rule(group,id)) {
            Rule.OFF,Rule.BLOCKED -> return false
            Rule.ON -> return true
            Rule.MIXED -> Unit
        }
        // In mixed sports/ultra-HD groups keep untagged stations as well as UK, US and Colombian ones.
        val countryKey=searchText(country)
        val lang=searchText(language)
        val station=searchText(name)
        val suffix=guide.substringAfterLast('.',"").lowercase()
        if (countryKey in colombia || colombian.containsMatchIn(station) || suffix=="co") return true
        if (countryKey !in unknown && countryKey !in domestic) return false
        if (lang !in unknown && !english.containsMatchIn(lang)) return false
        if (suffix in otherRegions || station.substringBefore(' ') in otherRegions) return false
        return !foreignLanguage.containsMatchIn(station)
    }

    fun save(c: Context,scope: String,items: List<XtreamGroup>,selected: Set<String>,reset: Boolean=false): Boolean {
        val add=if (reset) mutableSetOf<String>() else included.toMutableSet()
        val remove=if (reset) mutableSetOf<String>() else excluded.toMutableSet()
        for (group in items) {
            val id=group.id ?: continue
            add.remove(id)
            remove.remove(id)
            if (!available(group.name)) continue
            val default=defaultOn(normalized(group.name))
            if (id in selected && !default) add.add(id)
            if (id !in selected && default) remove.add(id)
        }
        if (add==included && remove==excluded) return false
        c.getSharedPreferences("guide_$scope",0).edit().putStringSet("include",add)
            .putStringSet("exclude",remove).putLong("revision",code+1).apply()
        return true
    }

    companion object {
        fun current(c: Context,scope: String): LiveSelection {
            val prefs=c.getSharedPreferences("guide_$scope",0)
            return LiveSelection(prefs.getStringSet("include",null).orEmpty().toSet(),
                prefs.getStringSet("exclude",null).orEmpty().toSet(),prefs.getLong("revision",1))
        }
        private fun normalized(label: String) =
            searchText(Normalizer.normalize(label,Normalizer.Form.NFKD)).removePrefix("strong ")
        private val asia=Regex("""\b(?:asia|asian|asiatic|asiatico|asiatica)\b""")
        private val onDemandPath=Regex("""(?i)/(?:movie|series|vod|movies|episodes?|tvseries|ondemand)/|[.](?:mkv|mp4|avi|wmv|m4v|mov|flv|mpg|mpeg|webm)$""")
        private val onDemandGroup=Regex("""\b(?:vod|video on demand|on demand|box sets)\b""")
        private val onDemandQuery=Regex("""(?i)(?:^|&)(?:type|stream_type)=(?:movie|series|vod)(?:&|$)""")
        private fun allowed(key: String) = !asia.containsMatchIn(key) && !onDemandGroup.containsMatchIn(key)
        fun available(label: String)=allowed(normalized(label))

        // Strong 8K live category prefixes. TS tennis, RX relax and CS Christmas are thematic.
        // HR also labels horse racing. UK labels one Ukraine group in the published lineup.
        private val otherRegions=("ie hr de at nl be it fr es pt ch pl gr cy se dk no fi is hu ro al ru il au nz bg ma cz sr bh mk si tr ku ir ag afr asia ca sg br su la bo cr jp tn ph ge az uz am ve hk vi id kr th cg kz lt ar "+
            "aus can irl nzl za rsa mx cl pe ec ua cn in pk eg ae bd sa vn tw my ng " +
            "canada canadian ireland irish australia australian france deutschland germany " +
            "spain espana italy italia turkey russia india pakistan mexico argentina chile brazil peru " +
            "ecuador portugal netherlands poland arabic japan africa europe latam latino").split(" ").toSet()
        private val exceptions=Regex("""^(?:la colombia|hr horse racing)\b""")
        private val additionalRegions=Regex("""^(?:uk ukraine|new zealand|south africa|latin america|middle east)\b""")
        private fun defaultOn(key: String): Boolean {
            if (exceptions.containsMatchIn(key)) return true
            return key.substringBefore(' ') !in otherRegions && !additionalRegions.containsMatchIn(key)
        }
        private val mixed=Regex("""^(?:[48] ?k|prime|peacock|24 7 english)\b""")
        private val domestic=setOf("us","usa","uk","gb","gbr","united states","united kingdom","england","scotland","wales")
        private val colombia=setOf("co","col","colombia","colombian")
        private val unknown=setOf("","na","none","und","null","unknown","0","n a")
        private val english=Regex("""\b(en|eng|english|ingles)\b""")
        private val colombian=Regex("""^(?:co|col)\b|\b(?:colombia|colombian|colombianos?|colombianas?|caracol television|rcn television|teleantioquia|telecaribe)\b""")
        private val foreignLanguage=Regex("""\b(?:spanish|espanol|deportes|latino|latina|french|francais|quebec|german|deutsch|italian|italiano|portuguese|portugues|russian|hindi|arabic|mandarin|turkish|polish|punjabi)\b""")

        fun liveItem(group: String,info: String,url: String): Boolean {
            val duration=info.substringAfter(':').trimStart().takeWhile { it.isDigit() || it=='-' || it=='.' }.toDoubleOrNull()
            if (duration!=null && duration>0) return false
            if (!available(group)) return false
            val uri=runCatching { OnibiHttp.parseUrl(url) }.getOrNull() ?: return false
            return !onDemandPath.containsMatchIn(uri.path.orEmpty()) && !onDemandQuery.containsMatchIn(uri.query.orEmpty())
        }
    }
}
