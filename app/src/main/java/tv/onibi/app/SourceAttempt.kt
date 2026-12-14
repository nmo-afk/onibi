package tv.onibi.app

import android.content.Context
import java.security.MessageDigest
import java.util.Base64

internal val StreamChoice.identity: String
    get() = libraryFile?.toString() ?: url ?: magnet.orEmpty().substringBefore('&').lowercase()

internal class SourceAttempt(private val fallback: Boolean) {
    private val tried = mutableSetOf<String>()
    val canAdvance get() = tried.size < if (fallback) 4 else 1

    fun available(choice: StreamChoice, connected: Boolean) =
        choice.match.auto && (choice.url != null || connected) && choice.identity !in tried

    fun next(choices: List<StreamChoice>, connected: Boolean): StreamChoice? {
        if (!canAdvance) return null
        return choices.firstOrNull { available(it, connected) }?.also { tried.add(it.identity) }
    }
}

// Persist only opaque fingerprints, never signed links, magnet strings or credentials.
internal class SourceMemory(context: Context) {
    private val prefs = context.getSharedPreferences("source_history", Context.MODE_PRIVATE)
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    fun fingerprint(choice: StreamChoice) = digest(choice.providerId + "|" + choice.identity)

    private fun packKey(title: PlaybackTitle) = digest("season|${title.imdbId}|${title.season}")
    fun pack(title: PlaybackTitle) = prefs.getString(packKey(title), null)
    fun savePack(title: PlaybackTitle, value: String?) {
        if (title.series) prefs.edit().putString(packKey(title), value).apply()
    }
    fun packHash(choice: StreamChoice) = if (choice.url == null && choice.magnet != null)
        digest(choice.identity) else null

    fun preferred(title: PlaybackTitle) = prefs.getString(digest(title.providerId), null)
    fun remember(title: PlaybackTitle, fingerprint: String) {
        val edit = prefs.edit()
        if (prefs.all.size >= 200) prefs.all.keys.firstOrNull()?.let { edit.remove(it) }
        edit.putString(digest(title.providerId), fingerprint).apply()
    }
}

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

internal class LocalProgress(context: Context) {
    private val prefs = context.getSharedPreferences("device_progress", Context.MODE_PRIVATE)
    fun read(title: PlaybackTitle) = prefs.getFloat(title.providerId, 0f).takeIf { it > 0f }?.toDouble()
    fun finished(title: PlaybackTitle) = prefs.getBoolean("done:${title.providerId}", false)

    fun nextEpisode(episodes: List<PlaybackTitle>): PlaybackTitle? {
        val ordered = episodes.sortedBy { it.episode }
        ordered.firstOrNull { read(it) != null }?.let { return it }
        val last = ordered.lastOrNull { finished(it) } ?: return null
        return ordered.firstOrNull { it.episode == (last.episode ?: 0) + 1 && it.season == last.season }
    }

    fun save(title: PlaybackTitle, position: Long, duration: Long) {
        val percent = resumePoint(position, duration) ?: return
        val edit = prefs.edit()
        if (title.series) {
            val done = "done:${title.providerId}"
            if (position.toDouble() / duration >= 0.95) edit.putBoolean(done, true)
            else if (percent > 0f) edit.remove(done)
        }
        if (percent == 0f) edit.remove(title.providerId) else edit.putFloat(title.providerId, percent)
        edit.apply()
    }
}

// File names are suggestions only. They cannot establish the IMDb identity of an edition.
internal fun libraryMatches(title: PlaybackTitle, items: List<TorBoxItem>, limit: Int): List<StreamChoice> {
    fun tokens(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    val name = tokens(if (title.series) title.subtitle.substringBefore("  ·") else title.title)
    if (name.isBlank()) return emptyList()
    val seriesCode = Regex("""(?i)\b(s\d+e\d+|\d+x\d+)\b""")
    val quality = Regex("""(?i)\b(2160|1080|720|480)p?\b""")
    return items.asSequence().flatMap { item ->
        item.files.asSequence().mapNotNull { file ->
            val clean = tokens(file.name)
            if (!(" $clean ").contains(" $name ") && !(" ${tokens(item.name)} ").contains(" $name ")) return@mapNotNull null
            if (!title.series && seriesCode.containsMatchIn(clean)) return@mapNotNull null
            if (TorBoxClient.chooseFile(listOf(file), title.season, title.episode) == null) return@mapNotNull null
            val pixels = if (" 4k " in " $clean ") 2160 else quality.find(clean)?.groupValues?.get(1)?.toInt()
            if (limit > 0 && (pixels ?: 0) > limit) return@mapNotNull null
            val match = Edition.evaluate(title, "${item.name} ${file.name}", strict = true)
            if (match.blocked) return@mapNotNull null
            StreamChoice("Library", file.name.take(130), pixels, null, null, libraryFile = item.id to file.id, match = match)
        }
    }.take(30).toList()
}
