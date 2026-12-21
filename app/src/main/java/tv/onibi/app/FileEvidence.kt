package tv.onibi.app

/** Only consider a file's own episode number. A matching pack name alone is insufficient. */
internal object FileEvidence {
    private val code = Regex("""(?i)(?<![a-z0-9])(?:s0*(\d{1,3})[. _-]*e0*(\d{1,4})|0*(\d{1,2})x0*(\d{1,4}))(?!\d)""")
    private val range = Regex("""(?i)(?:s\d+[. _-]*e\d+|\d+x\d+)(?:[. _-]*e\d+|\s*[-+&]\s*\d{1,4}(?!\d|[pi]))""")
    private val absolute = Regex("""(?i)(?:\s[-–]\s*|\b(?:ep(?:isode|isodio)?|e)[. _-]*|(?<![a-z0-9])#\s*)0*(\d{1,4})(?:v\d+)?(?=$|[\s\[()._+-])""")
    private val extra = Regex("""^\s*[-+&]\s*(?:ep?|s)?\d+""",RegexOption.IGNORE_CASE)

    // Use a leaf filename. A folder or the pack title cannot prove there is a second episode.
    fun episodeCode(path: String): Pair<Int,Int>? {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val groups = code.find(name)?.groupValues ?: return null
        if (multiple(name)) return null
        return groups[1].ifEmpty { groups[3] }.toInt() to groups[2].ifEmpty { groups[4] }.toInt()
    }

    fun multiple(text: String): Boolean = range.containsMatchIn(text) ||
        code.findAll(text).map { m ->
            val g=m.groupValues
            g[1].ifEmpty { g[3] }.toInt() to g[2].ifEmpty { g[4] }.toInt()
        }.distinct().take(2).count()>1

    private val versioned = Regex("""(?i)^0*(\d{1,4})(?:v\d+)?$""")
    private val tag = Regex("""\[[^\]\r\n]{1,100}\]""")
    private val extension = Regex("""(?i)\.(mkv|mp4|avi|webm|ts|mov|m4v)$""")
    private val seriesSeason = Regex("""(?i)\b(?:s|season[. _-]*)0*(\d{1,3})\b""")
    private val precedingNumber = Regex("""(?:^|\s)\d{1,4}\s*$""")
    private val decimal = Regex("""^\.\d""")
    private val resolutions = setOf(480,720,1080,2160,4320)

    private fun number(t: PlaybackTitle,file: String): Int? {
        val name = file.substringAfterLast('/').substringAfterLast('\\').take(512)
        val hits = absolute.findAll(name).take(2).toList()
        if (hits.size>1) return null
        val hit = hits.firstOrNull()
        val parsed = if (hit!=null) {
            val suffix = name.substring(hit.range.last+1)
            if (precedingNumber.containsMatchIn(name.substring(0,hit.range.first)) &&
                !name.substring(0,hit.range.first).trimEnd().endsWith(t.releaseYear?.toString() ?: "#"))
                return null
            if (extra.containsMatchIn(suffix) || decimal.containsMatchIn(suffix)) return null
            hit.groupValues[1].toInt()
        } else {
            // Bare numbering is meaningful only in the context of the selected series or its named pack.
            val stem = name.replace(extension,"").replace(tag," ").trim()
            val title = searchText(Edition.name(t))
            val simple = searchText(stem)
            val digits = when {
                versioned.matches(stem) -> stem
                title.isNotBlank() && simple.startsWith("$title ") -> simple.removePrefix("$title ")
                    .removePrefix("${t.releaseYear} ")
                else -> return null
            }
            if (Regex("""\d[.+&–-]\d""").containsMatchIn(stem)) return null
            versioned.matchEntire(digits)?.groupValues?.get(1)?.toInt() ?: return null
        }
        return parsed.takeIf { it>0 && it !in 1900..2099 && it !in resolutions }
    }

    fun absoluteMatch(t: PlaybackTitle,file: String) = t.series && t.anime!=null && t.mapping!=null &&
        t.absolute!=null && !code.containsMatchIn(file) && number(t,file)==t.absolute

    fun evidence(t: PlaybackTitle,description: String,file: String,strict: Boolean,saved: Boolean=false): Match {
        if (t.anime!=null && AnimeEvidence.conflict(t,"$description $file")) return Match.CONFLICT
        val fileMatch = Edition.evaluate(t,file,strict=true)
        if (fileMatch.blocked) return fileMatch
        if (t.absolute!=null && t.series && !code.containsMatchIn(file)) {
            val n = number(t,file)
            if (n!=null && n!=t.absolute) return Match.WRONG_EPISODE
            if (absoluteMatch(t,file)) {
                // Check edition separately. Never let a remembered season pack stand in for an absolute match.
                val result = Edition.evaluate(t,description,strict=true)
                if (result.blocked) return result
                if (multiple(description) || code.containsMatchIn(description)) return Match.UNKNOWN
                // An AniList sequel can restart at 1 while the canonical show has reached another season.
                val seasons = seriesSeason.findAll(description).map { it.groupValues[1].toInt() }.toSet()
                if (seasons.any { it!=t.season && it!=t.lookupSeason }) return Match.CONFLICT
                if (t.season==0 || (t.season!=1 && (t.absolute ?: 0)<=99 && t.season !in seasons) ||
                    (t.season==1 && t.episode!=t.absolute && t.lookupEpisode!=t.absolute))
                    return Match.UNKNOWN
                val identity = t.copy(title=Edition.name(t),season=null,episode=null,lookupSeason=null,lookupEpisode=null)
                return if (Edition.evaluate(identity,description,strict=true)==Match.CHECKED) Match.CHECKED else Match.UNKNOWN
            }
        }
        val match = Edition.evaluate(t,description,strict,saved)
        if (match.blocked) return match
        if (multiple(description)) return Match.UNKNOWN
        if (t.series && file.isNotBlank() && !code.containsMatchIn(file)) return Match.UNKNOWN
        return match
    }

    fun provider(t: PlaybackTitle,choice: StreamChoice,strict: Boolean,saved: Boolean=false): Match {
        val name = choice.fileName.ifBlank { choice.label }
        if (t.animeOnly) {
            // Without a canonical season only the requested AniList number can be checked.
            val file = runCatching { java.net.URI(choice.url).path.substringAfterLast('/') }.getOrNull()
            for (part in listOfNotNull(choice.fileName,choice.label,file)) {
                if (code.containsMatchIn(part) || multiple(part)) return Match.WRONG_EPISODE
                if (absolute.containsMatchIn(part) && number(t,part)!=t.absolute &&
                    AnimeEvidence.match(t,part,"",true)!=Match.CHECKED) return Match.WRONG_EPISODE
            }
            return Match.UNKNOWN
        }
        val result = evidence(t,"${choice.fileName} ${choice.label}",name,strict,saved)
        if (result.blocked || choice.url==null) return result
        // A path can veto a misleading label. Never show or store the address as edition evidence.
        val path = runCatching { java.net.URI(choice.url).path }.getOrNull().orEmpty()
        val file = path.substringAfterLast('/')
        val playlist = file.endsWith(".m3u8",true)
        if (!playlist && !extension.containsMatchIn(file)) return result
        val check = Edition.evaluate(t,file,true)
        if (check.blocked) return check
        if (t.absolute!=null && !code.containsMatchIn(file) && absolute.containsMatchIn(file) &&
            number(t,file)?.let { it!=t.absolute }==true) return Match.WRONG_EPISODE
        if (playlist) return if (multiple(file)) Match.UNKNOWN else result
        if (multiple(file) || TorBoxClient.chooseFile(listOf(TorBoxFile(0,file,0)),null,null)==null) return Match.UNKNOWN
        return result
    }

    fun match(t: PlaybackTitle,pack: String,file: TorBoxFile): Match? {
        if (t.animeOnly) return AnimeEvidence.library(t,pack,file)
        if (t.anime!=null) {
            if (AnimeEvidence.conflict(t,"$pack ${file.name}")) return null
            val entry=AnimeSources.entry(t)
            if (entry!=null && AnimeEvidence.library(entry,pack,file)==Match.CHECKED) return Match.CHECKED
        }
        if (TorBoxClient.chooseFile(listOf(file),null,null)==null) return null
        val name = file.name.substringAfterLast('/').substringAfterLast('\\')
        if (t.series && !absoluteMatch(t,name) &&
            TorBoxClient.chooseFile(listOf(file.copy(name=name)),t.lookupSeason ?: t.season,t.lookupEpisode ?: t.episode)==null) {
            // Libraries can use TMDb numbering instead of the provider's order. Require a choice.
            if (t.anime==null || t.mapping==null || t.absolute==null) return null
            val alternate = listOfNotNull(t.copy(lookupSeason=null,lookupEpisode=null),libraryOrder(t,true))
                .firstOrNull { order ->
                    TorBoxClient.chooseFile(listOf(file.copy(name=name)),order.season,order.episode)!=null &&
                        !evidence(order,"$pack ${file.name}",name,true).blocked
                }
            return alternate?.let { Match.UNKNOWN }
        }
        return evidence(t,"$pack ${file.name}",name,true).takeUnless { it.blocked }
    }
}
