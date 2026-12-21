package tv.onibi.app

import android.content.Context
import java.security.MessageDigest
import java.util.Base64

internal val StreamChoice.needsCloud: Boolean
    get() = url==null && video==null && jelly==null && document==null && playlist==null && saved==null && easynews==null && animePage==null

internal val StreamChoice.torBoxStream: Boolean
    get() {
        if (needsCloud) return true
        val link = url ?: return false
        val host = runCatching { java.net.URI(link).host?.trimEnd('.')?.lowercase() }.getOrNull() ?: return false
        return host=="torbox.app" || host.endsWith(".torbox.app")
    }

internal val StreamChoice.identity: String
    get() = animePage?.identity ?: easynews?.identity ?: releasePage?.identity ?: saved?.identity ?: playlist?.let { "m3u:${it.revision}:${it.id}" } ?: jelly?.let { "jelly:${it.scope}:${it.id}" } ?: document ?: video?.let { "xtream:$owner:${it.series}:${it.id}" } ?: libraryFile?.let { "cloud:$owner:${cloudKind.wire}:${it.first}:${it.second}" }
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

internal class SourceAttempt(private val fallback: Boolean) {
    private val tried = mutableSetOf<String>()
    val canAdvance get() = tried.size < if (fallback) 4 else 1

    fun available(choice: StreamChoice, connected: Boolean) =
        !choice.pending && choice.releasePage==null && choice.animePage==null && choice.match.auto && (choice.url != null || choice.video!=null || choice.jelly!=null || choice.document!=null || choice.playlist!=null || choice.saved!=null || choice.easynews!=null || connected) && choice.identity !in tried

    fun next(choices: List<StreamChoice>, connected: Boolean): StreamChoice? {
        if (!canAdvance) return null
        return choices.firstOrNull { available(it, connected) }?.also { tried.add(it.identity) }
    }
}

// Persist only opaque fingerprints, never signed links, magnet strings or credentials.
internal class SourceMemory(context: Context) {
    private val prefs = context.getSharedPreferences("source_history_" + (TraktClient(context).connectionKey() ?: "local"), Context.MODE_PRIVATE)
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    fun fingerprint(choice: StreamChoice) = digest(choice.providerId + "|" + choice.identity)

    private fun packKey(title: PlaybackTitle) = digest("season|${title.imdbId}|${title.season}" + title.mapping?.let { "|$it" }.orEmpty())
    fun pack(title: PlaybackTitle) = prefs.getString(packKey(title), null)
    fun savePack(title: PlaybackTitle, value: String?) {
        if (title.series) prefs.edit().putString(packKey(title), value).apply()
    }
    fun packHash(choice: StreamChoice): String? {
        if (choice.url!=null || choice.match==Match.UNKNOWN || choice.match.blocked) return null
        if (choice.video!=null && choice.owner!=null) return choice.catalogPack
        if (choice.magnet!=null) return digest(choice.packIdentity)
        if (choice.owner==null || choice.cloudPack==null || choice.cloudKind!=CloudKind.TORRENT) return null
        return digest("cloud|${choice.owner}|${choice.cloudPack}")
    }

    private fun key(title: PlaybackTitle) = digest(title.providerId + title.mapping?.let { "|$it" }.orEmpty())
    fun preferred(title: PlaybackTitle) = prefs.getString(key(title), null)
    private val viewer by lazy { AniListClient(context.applicationContext).connectionKey() ?: "local" }
    private fun providerKey(t: PlaybackTitle) = digest("provider|${t.imdbId}|${t.season}|${t.mapping}|" +
        if (t.anime==null) "" else "${t.anime}|$viewer")
    fun preferredProvider(t: PlaybackTitle): String? = prefs.getString(providerKey(t),null)
    fun remember(title: PlaybackTitle, fingerprint: String,provider: String?=null) {
        val updates = mutableMapOf(key(title) to fingerprint)
        if (!provider.isNullOrBlank()) updates[providerKey(title)] = provider
        val edit = prefs.edit()
        val keys = prefs.all.keys - updates.keys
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

internal fun resumePoint(position: Long, duration: Long): Float? {
    if (duration <= 0 || position < 0) return null
    val percent = 100f * position / duration
    return if (position >= 10_000L && percent < 95f) percent else 0f
}

// File names are suggestions only. They cannot establish the IMDb identity of an edition.
internal fun libraryMatches(
    title: PlaybackTitle, items: List<TorBoxItem>, limit: Int,
    prepare: (StreamChoice) -> StreamChoice? = { it }
): List<StreamChoice> {
    val name = searchText(Edition.name(title))
    val aliases = if (title.anime!=null && title.mapping!=null)
        listOfNotNull(title.animeName,title.animeAlias).map(::searchText).filter { it.isNotBlank() && it!=name }
        else emptyList()
    fun relevant(clean: String) = (name.isNotBlank() && " $name " in " $clean ") ||
        (title.imdbId.isNotBlank() && " ${title.imdbId} " in " $clean ")
    val seriesCode = Regex("""(?i)\b(s\d+e\d+|\d+x\d+)\b""")
    val matches = items.asSequence().flatMap { item ->
        val parent = searchText(item.name)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val pack by lazy {
            if (!title.series || item.files.size<2 || item.kind!=CloudKind.TORRENT) null
            else opaque(item.key + "|" + item.name + "|" + item.files.sortedBy { it.id }
                .joinToString("|") { "${it.id}:${it.bytes}:${it.name}" })
        }
        item.files.asSequence().mapNotNull { file ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val clean = searchText(file.name)
            val aliasOnly = !relevant(clean) && !relevant(parent)
            if (aliasOnly && aliases.none { " $it " in " $clean " || " $it " in " $parent " }) return@mapNotNull null
            if (!title.series && seriesCode.containsMatchIn(clean)) return@mapNotNull null
            val match = FileEvidence.match(title,item.name,file) ?: return@mapNotNull null
            val pixels = StreamSources.pixels(file.name) ?: StreamSources.pixels(item.name)
            if (limit > 0 && (pixels ?: 0) > limit) return@mapNotNull null
            StreamChoice("Library", file.name.take(130), pixels, null, null, libraryFile = item.id to file.id, match = if (aliasOnly) Match.UNKNOWN else match,
                fileName=file.name,bytes=file.bytes.takeIf { it>0 },fileIndex=file.sourceIndex,cloudKind=item.kind,cloudPack=if (aliasOnly) null else pack)
        }
    }
    // Scan the whole snapshot. A matching pack near the end must not be lost
    // because the provider listed lower-quality files or uncertain editions first.
    val best = java.util.PriorityQueue(TorBoxFirst.fileOrder.reversed())
    for (file in matches) {
        val offer = prepare(file) ?: continue
        best.add(offer)
        if (best.size > 120) best.poll()
    }
    return best.sortedWith(TorBoxFirst.fileOrder)
}
