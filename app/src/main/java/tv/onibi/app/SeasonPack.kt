package tv.onibi.app

/** The primary key is a scoped library or catalogue fingerprint. An optional second
 * fingerprint links a verified torrent to the same pack when it is listed by a scraper. */
internal data class SeasonPack(val key: String, val torrent: String? = null) {
    fun encode() = listOfNotNull(key,torrent).joinToString("|")

    companion object {
        fun decode(value: String?): SeasonPack? {
            if (value.isNullOrBlank()) return null
            return SeasonPack(value.substringBefore('|'),value.substringAfter('|',"").ifBlank { null })
        }
    }
}

// Preserve the library fingerprint used by earlier manually pinned packs.
internal fun TorBoxItem.packFingerprint(): String? {
    if (kind!=CloudKind.TORRENT || files.size<2 || files.map { it.id }.toSet().size!=files.size) return null
    return opaque(key + "|" + name + "|" + files.sortedBy { it.id }
        .joinToString("|") { "${it.id}:${it.bytes}:${it.name}" })
}

/** Learn only from an actual series pack. Two encodes, a trailer or another season
 * beside a single episode are insufficient. Every future episode is matched afresh. */
internal fun TorBoxItem.containsSeason(t: PlaybackTitle): Boolean {
    if (!t.animeEpisode || kind!=CloudKind.TORRENT || files.size<2) return false
    val entry = AnimeSources.entry(t)
    if (entry!=null && entry.absolute!=null && files.any { AnimeEvidence.library(entry,name,it)==Match.CHECKED })
        return files.any { AnimeEvidence.anotherEpisode(entry,name,it) }
    if (!t.series) return false
    val season = t.lookupSeason ?: t.season
    val episode = t.lookupEpisode ?: t.episode
    var current = false
    var other = false
    for (file in files) {
        val (s,e) = FileEvidence.episodeCode(file.name) ?: continue
        if (s!=season || e<=0 || TorBoxClient.chooseFile(listOf(file),null,null)==null) continue
        if (e==episode) current=true else other=true
        if (current && other) return true
    }
    return false
}

internal val StreamChoice.verified: Boolean get() = match==Match.CHECKED || match==Match.PACK
