package tv.onibi.app

import java.text.Normalizer

internal enum class Match(val label: String) {
    CHECKED("Edition matched"), PACK("Saved pack"), UNKNOWN("Check edition"), PROVIDER("Provider match"),
    CONFLICT("Different edition"), WRONG_EPISODE("Wrong episode");

    val blocked get() = this == CONFLICT || this == WRONG_EPISODE
    val auto get() = !blocked && this != UNKNOWN
}

internal object Edition {
    private data class Version(val year: Int, val name: String, val tags: Regex, val rival: String)
    private val versions = mapOf(
        "tt11379026" to Version(2021, "Ghosts US", Regex("""\b(us|usa|u s|american|cbs)\b"""), "tt8594324"),
        "tt8594324" to Version(2019, "Ghosts UK", Regex("""\b(uk|u k|gb|british|bbc)\b"""), "tt11379026"),
        "tt0417299" to Version(2005, "Avatar · Animated", Regex("""\b(animated|animation|cartoon|nickelodeon|nicktoons)\b"""), "tt9018736"),
        "tt9018736" to Version(2024, "Avatar · Live action", Regex("""\b(live ?action)\b"""), "tt0417299")
    )
    private val code = Regex("""(?i)(?<![a-z0-9])(?:s(\d{1,3})[. _-]*e(\d{1,4})|(\d{1,2})x(\d{1,4}))(?!\d)""")
    private val range = Regex("""(?i)(?:s\d{1,3}[. _-]*e\d{1,4}|\d{1,2}x\d{1,3})(?:[. _-]*e\d{1,4}|\s*[-+]\s*\d{1,3}(?!\d))""")
    private val yearPattern = Regex("""\b(19[0-9]{2}|20[0-9]{2})\b""")
    private val number = Regex("""\btt[0-9]{6,12}\b""")
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("[^\\p{L}\\p{N}]+")
    private fun clean(text: String) = Normalizer.normalize(text.take(900), Normalizer.Form.NFD)
        .lowercase().replace(marks, "").replace(spaces, " ").trim()

    fun ambiguous(title: PlaybackTitle) = title.imdbId in versions
    fun name(title: PlaybackTitle) = if (title.series) title.subtitle.substringBefore("  ·") else title.title
    fun label(title: PlaybackTitle): String = versions[title.imdbId]?.let { "${it.name} (${it.year})" }
        ?: listOfNotNull(name(title), title.releaseYear?.toString()).joinToString(" · ")

    fun evaluate(title: PlaybackTitle, description: String, strict: Boolean = false, saved: Boolean = false): Match {
        val text = clean(description)
        val version = versions[title.imdbId]
        val ids = number.findAll(text).map { it.value }.toSet()
        val id = ids.singleOrNull()
        if (ids.any { it != title.imdbId }) return Match.CONFLICT
        val episodes = code.findAll(description).map {
            val values = it.groupValues
            values[1].ifEmpty { values[3] }.toInt() to values[2].ifEmpty { values[4] }.toInt()
        }.toSet()
        if (episodes.isNotEmpty() && (!title.series || ((title.lookupSeason ?: title.season) to (title.lookupEpisode ?: title.episode)) !in episodes)) return Match.WRONG_EPISODE
        val release = version?.year ?: title.releaseYear
        val expected = when (title.imdbId) {
            "tt11379026", "tt8594324" -> "ghosts"
            "tt0417299", "tt9018736" -> "avatar the last airbender"
            else -> clean(name(title))
        }
        val titleMatch = expected.isNotBlank() && " $expected " in " $text "
        val afterTitle = if (titleMatch) (" $text ").substringAfter(" $expected ").trim() else ""
        val editionToken = afterTitle.substringBefore(' ')
        val years = yearPattern.findAll(text).map { it.value.toInt() }.toSet()
        val namedYear = if (titleMatch) yearPattern.find(afterTitle)?.takeIf {
            it.range.first == 0
        }?.value?.toInt() else null
        if (release!=null && titleMatch) {
            // Inspect each occurrence. A provider's correct label can precede a different file edition.
            val named = Regex("(?:^| )"+Regex.escape(expected)+" (19[0-9]{2}|20[0-9]{2})(?= |$)")
            if (named.findAll(text).any { it.groupValues[1].toInt()!=release }) return Match.CONFLICT
        }
        if (version != null) {
            val rival = versions.getValue(version.rival)
            if (rival.tags.containsMatchIn(text) || rival.year in years) return Match.CONFLICT
        }
        if (episodes.size > 1 || range.containsMatchIn(description)) return Match.UNKNOWN
        if (version!=null && years.isNotEmpty() && version.year !in years) return Match.UNKNOWN
        val tagged = version?.tags?.find(afterTitle)?.range?.first == 0
        val identified = id == title.imdbId || (titleMatch &&
            ((release != null && release == namedYear) || tagged))
        if (titleMatch && editionToken in setOf("uk", "us", "au", "australia", "canada", "france", "germany") &&
            version != null && !tagged) return Match.CONFLICT
        if (saved && title.series && episodes.isNotEmpty()) return Match.PACK
        if (identified && (!title.series || episodes.size == 1)) return Match.CHECKED
        if (strict || version != null || episodes.size > 1 || (release != null && years.isNotEmpty() && release !in years)) {
            return Match.UNKNOWN
        }
        return Match.PROVIDER
    }
}
