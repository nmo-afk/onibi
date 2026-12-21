package tv.onibi.app

/** Evidence for a provider that speaks AniList, MAL or Kitsu without a TV mapping.
 * A matching title page or a provider's position in a list is never a file match. */
internal object AnimeEvidence {
    private val tag = Regex("""(?i)(?<![a-z0-9])(anilist|mal|myanimelist|kitsu)[ :#_-]+(\d{1,10})(?!\d)""")
    private val tv = Regex("""(?i)(?<![a-z0-9])(?:s\d{1,3}[. _-]*e\d+|\d{1,2}x\d+)(?!\d)""")
    private val year = Regex("""\b(?:19|20)\d{2}\b""")
    private val extra = Regex("""(?i)(?:^|[ ._-])(?:trailer|sample|extras?|ncop|nced|preview|specials?)(?:$|[ ._-])""")
    private val group = Regex("""\[[^\]\r\n]{1,90}\]""")
    private val extension = Regex("""(?i)\.(mkv|mp4|avi|webm|ts|mov|m4v|m3u8)$""")
    private val tags = Regex("""(?i)(?:[ ._-]+(?:\d{3,4}p|4k|av1|hevc|[xh]26[45]|dual[ ._-]?audio|english|dub(?:bed)?|sub(?:bed)?|aac|web[ ._-]?dl|bluray))+$""")
    private val numbered = Regex("""(?i)^(.*?)(?:\s+-\s*|[ ._-]+(?:ep(?:isode)?|e)[ ._#-]*|[ ._-]+#?)(\d{1,4})(?:v\d+)?$""")
    private val bare = Regex("""(?i)^0*(\d{1,4})(?:v\d+)?$""")
    private val range = Regex("""(?i)(?:^|[ ._#-])(\d{1,4})(?:\s*[-+&–]\s*\d{1,4}(?!\d|[pi])|\.\d+)(?:\b|$)""")

    fun tagged(parent: String,file: String) = tag.containsMatchIn(parent) || tag.containsMatchIn(file)

    private fun clean(raw: String) = raw.substringAfterLast('/').substringAfterLast('\\')
        .replace(extension,"").replace(group," ").trim().replace(tags,"").trim()
    private fun names(t: PlaybackTitle) = listOfNotNull(t.animeName,t.title,t.animeAlias)
        .map(::searchText).filter { it.isNotBlank() }.distinct()

    private fun named(t: PlaybackTitle, text: String): Boolean {
        val value = searchText(text)
        return names(t).any { value==it || (t.releaseYear!=null && value=="$it ${t.releaseYear}") }
    }

    fun match(t: PlaybackTitle, file: String, parent: String, byId: Boolean): Match {
        if (!t.animeOnly || t.anime==null || file.isBlank()) return Match.UNKNOWN
        val info = "$parent $file"
        if (tv.containsMatchIn(info) || extra.containsMatchIn(file)) return Match.WRONG_EPISODE
        val value = clean(file)
        // "Name 2021 - 02" may contain an edition year. "Name - 02-03" is a range.
        if (range.findAll(value).any { match ->
            val before = value.take(match.range.first)
            val digits = match.groupValues[1]
            !(digits.toIntOrNull()==t.releaseYear && named(t,before)) && !named(t,"$before $digits")
        }) return Match.WRONG_EPISODE
        var identified = false
        for (m in tag.findAll(info)) {
            val expected = when (m.groupValues[1].lowercase()) {
                "anilist" -> t.anime
                "kitsu" -> t.kitsuId
                else -> t.malId
            } ?: continue
            if (m.groupValues[2].toIntOrNull()!=expected) return Match.CONFLICT
            identified=true
        }
        val numberedFile = numbered.matchEntire(value)
        val n = (numberedFile?.groupValues?.get(2) ?: bare.matchEntire(value)?.groupValues?.get(1))?.toIntOrNull()
        val prefix = numberedFile?.groupValues?.get(1) ?: if (n==null) value else ""
        val series = if (prefix.isBlank()) clean(parent) else prefix
        val exact = named(t,series)
        // A numeric movie title is not an episode code.
        if (t.absolute!=null && n!=null && n!=t.absolute) return Match.WRONG_EPISODE
        if (t.absolute==null && n!=null && !named(t,value)) return Match.WRONG_EPISODE
        val years = year.findAll(searchText(if (t.absolute==null) value else series)).map { it.value.toInt() }
            .filter { y -> names(t).none { y.toString() in it.split(' ') } }.toSet()
        if (t.releaseYear!=null && years.any { it!=t.releaseYear }) return Match.CONFLICT
        if (t.released!=true || (t.absolute!=null && n!=t.absolute)) return Match.UNKNOWN
        if (t.absolute!=null && n==t.releaseYear && !identified) return Match.UNKNOWN
        val hasTitle = if (t.absolute==null) named(t,value) else exact
        if (!hasTitle && !(identified && prefix.isBlank() && t.absolute!=null)) return Match.UNKNOWN
        return if (byId || identified || (t.releaseYear!=null && t.releaseYear in years)) Match.CHECKED else Match.UNKNOWN
    }

    fun manifest(t: PlaybackTitle,choice: StreamChoice): Match {
        val safe = FileEvidence.provider(t,choice,true)
        if (safe.blocked || choice.pending) return safe
        val leaf = runCatching { java.net.URI(choice.url).path.substringAfterLast('/') }.getOrNull().orEmpty()
        val path = leaf.takeIf { extension.containsMatchIn(it) }
        val fromPath = path?.let { match(t,it,choice.label,true) }
        if (fromPath?.blocked==true) return fromPath
        val file = choice.fileName.ifBlank { path.orEmpty() }
        val evidence = match(t,file,choice.label,true)
        if (evidence.blocked) return evidence
        if (fromPath==Match.UNKNOWN && numbered.matches(clean(path))) return Match.UNKNOWN
        return evidence
    }

    // TorBox has no AniList query binding. Require an ID or title plus edition year
    // for a verified result and retain exact title-only suggestions for manual review.
    fun library(t: PlaybackTitle,parent: String,file: TorBoxFile): Match? {
        if (t.released!=true || TorBoxClient.chooseFile(listOf(file),null,null)==null) return null
        val evidence = match(t,file.name,parent,false)
        if (evidence.blocked) return null
        if (evidence==Match.CHECKED) return evidence
        val stem = clean(file.name)
        if (t.absolute==null) return Match.UNKNOWN.takeIf { named(t,stem) }
        val row = numbered.matchEntire(stem) ?: return null
        return Match.UNKNOWN.takeIf { row.groupValues[2].toIntOrNull()==t.absolute && named(t,row.groupValues[1]) }
    }
}
