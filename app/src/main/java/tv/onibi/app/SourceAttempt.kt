package tv.onibi.app

import android.content.Context
import java.security.MessageDigest
import java.util.Base64

internal val StreamChoice.needsCloud: Boolean
    get() = url==null && jelly==null && document==null && saved==null && easynews==null && animePage==null

internal val StreamChoice.torBoxStream: Boolean
    get() {
        if (needsCloud) return true
        val link = url ?: return false
        val host = runCatching { java.net.URI(link).host?.trimEnd('.')?.lowercase() }.getOrNull() ?: return false
        return host=="torbox.app" || host.endsWith(".torbox.app")
    }

internal val StreamChoice.identity: String
    get() = animePage?.identity ?: easynews?.identity ?: releasePage?.identity ?: saved?.identity ?: jelly?.let { "jelly:${it.scope}:${it.id}" } ?: document ?: libraryFile?.let { "cloud:$owner:${cloudKind.wire}:${it.first}:${it.second}" }
        ?: url ?: (packIdentity + when {
            fileIndex != null -> "#$fileIndex"
            fileName.isNotBlank() -> "#${fileName.lowercase()}"
            else -> ""
        })

internal val StreamChoice.packIdentity: String
    get() = magnet.orEmpty().substringBefore('&').lowercase()

// Preserve existing remembered pack and file keys. Normalize only while merging search results.
internal val StreamChoice.resultKey: String
    get() {
        if (url!=null || magnet==null) return identity
        val hash = IndexResults.btih(magnet) ?: return identity
        return "magnet:?xt=urn:btih:$hash"+identity.removePrefix(packIdentity)
    }

internal fun StreamChoice.betterThan(other: StreamChoice,order: List<String>): Boolean {
    fun strength(offer: StreamChoice) = when {
        offer.pending -> -1
        offer.match==Match.PACK -> 3
        offer.match==Match.CHECKED -> 2
        else -> 0
    }
    fun rank(key: String) = order.indexOf(key).takeIf { it>=0 } ?: Int.MAX_VALUE
    return if (strength(this)==strength(other)) rank(providerId)<rank(other.providerId)
        else strength(this)>strength(other)
}

// Fallback may switch only between direct, verified HTTPS videos. Treat rotating
// signatures on the same path as one attempt. These identifiers stay in memory.
internal val StreamChoice.directAttemptKey: String?
    get() {
        if (url==null || torBoxStream || !verified || pending || releasePage!=null || animePage!=null ||
            saved!=null || libraryFile!=null || document!=null || jelly!=null || easynews!=null) return null
        val address = runCatching { java.net.URI(url).normalize() }.getOrNull() ?: return null
        if (!address.scheme.equals("https",true) || address.userInfo!=null) return null
        val host = address.host?.lowercase()?.trimEnd('.') ?: return null
        return host + ":" + (address.port.takeIf { it>0 } ?: 443) + address.rawPath.orEmpty().ifBlank { "/" }
    }

internal class SourceAttempt(fallback: Boolean, limit: Int=4) {
    private val maximum = if (fallback) limit.coerceIn(2,4) else 1
    private val tried = mutableSetOf<String>()
    private val direct = mutableSetOf<String>()
    val count get() = tried.size
    val canAdvance get() = count<maximum && (count==0 || direct.isNotEmpty())

    fun available(choice: StreamChoice, connected: Boolean) =
        !choice.theatrical && !choice.pending && choice.releasePage==null && choice.animePage==null && choice.verified &&
            (!choice.needsCloud || connected) && choice.resultKey !in tried

    fun canFollow(choice: StreamChoice) = canAdvance && direct.isNotEmpty() &&
        choice.directAttemptKey?.let { it !in direct }==true && choice.resultKey !in tried

    fun next(choices: List<StreamChoice>, connected: Boolean): StreamChoice? {
        if (!canAdvance) return null
        val candidate = choices.firstOrNull {
            available(it,connected) && (count==0 || canFollow(it))
        } ?: return null
        tried.add(candidate.resultKey)
        candidate.directAttemptKey?.let { direct.add(it) }
        return candidate
    }
}

// Persist only opaque fingerprints, never signed links, magnet strings or credentials.
internal class SourceMemory(context: Context) {
    private val prefs = context.getSharedPreferences("source_history_" + (TraktClient(context).connectionKey() ?: "local"), Context.MODE_PRIVATE)
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    fun fingerprint(choice: StreamChoice) = digest(choice.providerId + "|" + choice.identity)

    private fun packKey(title: PlaybackTitle) = digest("season|${title.imdbId}|${title.season}" + title.mapping?.let { "|$it" }.orEmpty())
    private val settings = context.getSharedPreferences("onibi_settings", Context.MODE_PRIVATE)
    private fun learnedKey(t: PlaybackTitle) = digest("working|${packKey(t)}|" +
        if (t.anime==null) "" else "${t.anime}|$viewer")

    fun pinned(title: PlaybackTitle) = SeasonPack.decode(prefs.getString(packKey(title),null))
    fun preference(title: PlaybackTitle): SeasonPack? {
        if (title.animeOnly && title.anime!=null && title.absolute!=null)
            return if (settings.getBoolean("remember_season_pack",true))
                SeasonPack.decode(prefs.getString(nativeKey(title.anime),null)) else null
        if (!title.series) return null
        pinned(title)?.let { return it }
        if (!settings.getBoolean("remember_season_pack",true)) return null
        return SeasonPack.decode(prefs.getString(learnedKey(title),null))
    }
    private fun nativeKey(id: Int) = "ani-pack/"+digest("anilist-pack|$viewer|$id")
    fun rememberAnimePack(id: Int,pack: SeasonPack) {
        if (id<=0 || !settings.getBoolean("remember_season_pack",true)) return
        val key = nativeKey(id)
        val edit = prefs.edit()
        if (!prefs.contains(key)) {
            val packs = prefs.all.keys.filter { it.startsWith("ani-pack/") }
            if (packs.size>=60) edit.remove(packs.first())
        }
        edit.putString(key,pack.encode()).apply()
    }
    fun pack(title: PlaybackTitle) = preference(title)?.key
    fun savePack(title: PlaybackTitle, value: String?, torrent: String?=null) {
        if (!title.series) return
        val pack = value?.let { SeasonPack(it,torrent) }
        prefs.edit().remove(learnedKey(title)).putString(packKey(title),pack?.encode()).apply()
    }
    fun cloudPack(owner: String, fingerprint: String) = digest("cloud|$owner|$fingerprint")
    fun torrentPack(owner: String?, choice: StreamChoice): String? {
        if (owner==null || choice.url!=null || choice.magnet==null) return null
        val hash = IndexResults.btih(choice.magnet) ?: return null
        return digest("torrent|$owner|$hash")
    }
    fun preferVerified(offer: StreamChoice, preferred: SeasonPack?, owner: String?): StreamChoice {
        if (preferred==null || offer.match!=Match.CHECKED || offer.pending) return offer
        val matches = preferred.key==packHash(offer) ||
            (preferred.torrent!=null && preferred.torrent==torrentPack(owner,offer))
        return if (matches) offer.copy(match=Match.PACK) else offer
    }
    fun packHash(choice: StreamChoice): String? {
        if (choice.url!=null || choice.match==Match.UNKNOWN || choice.match.blocked) return null
        if (choice.magnet!=null) return digest(choice.packIdentity)
        if (choice.owner==null || choice.cloudPack==null || choice.cloudKind!=CloudKind.TORRENT) return null
        return cloudPack(choice.owner,choice.cloudPack)
    }

    private fun key(title: PlaybackTitle) = digest(title.providerId + title.mapping?.let { "|$it" }.orEmpty())
    fun preferred(title: PlaybackTitle) = prefs.getString(key(title), null)
    private val viewer by lazy { AniListClient(context.applicationContext).connectionKey() ?: "local" }
    private fun providerKey(t: PlaybackTitle) = digest("provider|${t.imdbId}|${t.season}|${t.mapping}|" +
        if (t.anime==null) "" else "${t.anime}|$viewer")
    fun preferredProvider(t: PlaybackTitle): String? = prefs.getString(providerKey(t),null)
    fun remember(title: PlaybackTitle, fingerprint: String,provider: String?=null,working: SeasonPack?=null) {
        val updates = mutableMapOf(key(title) to fingerprint)
        if (working!=null && title.series && settings.getBoolean("remember_season_pack",true) && pinned(title)==null) {
            val previous = preference(title)?.takeIf { it.key==working.key }
            updates[learnedKey(title)] = working.copy(torrent=working.torrent ?: previous?.torrent).encode()
        }
        if (!provider.isNullOrBlank()) updates[providerKey(title)] = provider
        val edit = prefs.edit()
        // Keep this season's manual choice when trimming per-episode history.
        val keys = prefs.all.keys - updates.keys - packKey(title)
        keys.asSequence().take((keys.size+updates.size-200).coerceAtLeast(0)).forEach { edit.remove(it) }
        updates.forEach { (key,value) -> edit.putString(key,value) }
        edit.apply()
    }
}

internal fun completedProviders(order: List<String>,finished: Set<String>): Set<String> =
    order.takeWhile { it in finished }.toSet()

internal fun isHls(url: String, hint: String?): Boolean {
    val path = url.substringBefore('?').substringBefore('#')
    return path.endsWith(".m3u8", true) ||
        hint?.substringBefore(';')?.trim()?.lowercase() in setOf("application/x-mpegurl", "application/vnd.apple.mpegurl", "hls", "m3u8")
}

internal fun shouldSwitch(allowed: Boolean, rendered: Boolean, issue: PlaybackIssue) =
    allowed && !rendered && !issue.transient

// Local records and the AniList writer must agree when leaving during anime credits.
internal fun playbackComplete(position: Long,duration: Long,animeEpisode: Boolean=false) =
    duration>0 && position.toDouble()/duration >= (if (animeEpisode) 0.90 else 0.95)

internal fun resumePoint(position: Long, duration: Long): Float? {
    if (duration <= 0 || position < 0) return null
    val percent = 100f * position / duration
    return if (position >= 10_000L && percent < 95f) percent else 0f
}

// File names are suggestions only. They cannot establish the IMDb identity of an edition.
internal fun libraryMatches(
    title: PlaybackTitle, items: List<TorBoxItem>, limit: Int,
    compatible: (StreamChoice) -> Boolean = { true },
    prepare: (StreamChoice) -> StreamChoice? = { it }
): List<StreamChoice> {
    val name = searchText(Edition.name(title))
    val aliases = if (title.anime!=null && (title.mapping!=null || title.animeOnly))
        listOfNotNull(title.animeName,title.animeAlias).map(::searchText).filter { it.isNotBlank() && it!=name }
        else emptyList()
    fun relevant(clean: String) = (name.isNotBlank() && " $name " in " $clean ") ||
        (title.imdbId.isNotBlank() && " ${title.imdbId} " in " $clean ")
    val seriesCode = Regex("""(?i)\b(s\d+e\d+|\d+x\d+)\b""")
    val anime = AnimeSources.entry(title)
    val matches = items.asSequence().flatMap { item ->
        val parent = searchText(item.name)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val pack by lazy { if (title.animeEpisode) item.packFingerprint() else null }
        val seasonFiles by lazy { pack!=null && item.containsSeason(title) }
        item.files.asSequence().mapNotNull { file ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val clean = searchText(file.name)
            val aliasOnly = !relevant(clean) && !relevant(parent)
            if (aliasOnly && aliases.none { " $it " in " $clean " || " $it " in " $parent " } &&
                !(anime!=null && AnimeEvidence.tagged(item.name,file.name))) return@mapNotNull null
            if (!title.series && seriesCode.containsMatchIn(clean)) return@mapNotNull null
            val match = FileEvidence.match(title,item.name,file) ?: return@mapNotNull null
            val trusted = !aliasOnly || title.animeOnly ||
                (anime!=null && AnimeEvidence.library(anime,item.name,file)==Match.CHECKED)
            val pixels = StreamSources.pixels(file.name) ?: StreamSources.pixels(item.name)
            if (limit > 0 && (pixels ?: 0) > limit) return@mapNotNull null
            StreamChoice("Library", file.name.take(130), pixels, null, null, libraryFile = item.id to file.id, match = if (trusted) match else Match.UNKNOWN,
                audioLanguages=if (title.anime!=null) AnimeAudio.packAudio(item.name,file.name) else emptySet(),
                fileName=file.name,bytes=file.bytes.takeIf { it>0 },fileIndex=file.sourceIndex,cloudKind=item.kind,
                cloudPack=if (trusted) pack else null,seasonFiles=trusted && seasonFiles)
        }
    }
    // Scan the whole snapshot. A matching pack near the end must not be lost
    // because the provider listed lower-quality files or uncertain editions first.
    val order = compareBy<Pair<Boolean,StreamChoice>> { !it.first }
        .thenComparator { a,b -> TorBoxFirst.fileOrder.compare(a.second,b.second) }
    val best = java.util.PriorityQueue(order.reversed())
    for (file in matches) {
        val offer = prepare(file) ?: continue
        best.add(compatible(offer) to offer)
        if (best.size > 120) best.poll()
    }
    return best.sortedWith(order).map { it.second }
}
