package tv.onibi.app

import java.net.URI

/** The second slot is the anchor. Avoid empty space at either end of a shelf. */
internal fun shelfOffset(left: Int, step: Int, content: Int, window: Int): Int =
    (left - step.coerceIn(0, (window - step).coerceAtLeast(0)))
        .coerceIn(0, (content - window).coerceAtLeast(0))

internal enum class BrowseMode(val label: String) {
    AUTO("Auto"), LIGHT("Light"), FULL("Full");

    fun light(lowRam: Boolean, ramMiB: Long, heapMiB: Int): Boolean =
        this == LIGHT || this == AUTO && (lowRam || ramMiB in 1..2300L || heapMiB in 1..128)
}

internal enum class ArtRole { CARD, SPOTLIGHT, LOGO }

/** Keep the two kinds of art distinct. A failed wide image may still have a usable portrait. */
internal data class Artwork(val first: URI?, val second: URI?, val poster: URI? = null) {
    val choices = listOfNotNull(first, second).distinct()

    companion object {
        fun forItem(item: MediaItem, wide: Boolean): Artwork {
            val poster = address(item.posterUrl)
            val scene = address(item.backdropUrl)
            return if (wide) Artwork(scene, poster, poster) else Artwork(poster, scene)
        }

        fun spotlight(item: MediaItem): Artwork {
            val wide=forItem(item,true)
            val scene=wide.first ?: return wide
            if (!BrowsePerformance.sharp || scene==wide.poster || scene.host!="image.tmdb.org" ||
                !scene.rawPath.startsWith("/t/p/w780/")) return wide
            val larger=address(scene.toString().replace("/t/p/w780/","/t/p/w1280/")) ?: return wide
            return Artwork(larger,wide.poster ?: scene,wide.poster)
        }

        fun address(value: String?): URI? {
            if (value.isNullOrBlank()) return null
            val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
            val path = uri.rawPath.orEmpty()
            val allowed = when (uri.host?.lowercase()) {
                "image.tmdb.org" -> path.startsWith("/t/p/")
                "s4.anilist.co" -> path.startsWith("/file/anilistcdn/media/anime/")
                else -> false
            }
            return uri.takeIf {
                allowed && it.scheme == "https" && (it.port == -1 || it.port == 443) &&
                    it.rawUserInfo == null && it.rawQuery == null && it.rawFragment == null &&
                    path.length in 6..512 && '%' !in path && path == it.normalize().rawPath
            }
        }
    }
}

/** Only other public artwork near the cursor. Never fetch a title or an account row speculatively. */
internal fun nearbyCards(sizes: List<Int>, row: Int, column: Int, direction: Int): List<Pair<Int, Int>> {
    if (row !in sizes.indices || column !in 0 until sizes[row]) return emptyList()
    return buildList {
        for (delta in 1..7) {
            val index = column + direction * delta
            if (index in 0 until sizes[row]) add(row to index)
        }
        val next = (row + 1..sizes.lastIndex).firstOrNull { sizes[it] > 0 }
        if (next != null) add(next to minOf(column, sizes[next] - 1))
    }
}

/** Latest frames during remote navigation, including the last part of a scroll. UI thread only. */
internal class NavigationFrames(private val capacity: Int = 120) {
    private val samples = IntArray(capacity)
    private var position = 0
    private var count = 0
    private var lastInput: Long? = null

    fun press(now: Long) { lastInput = now }

    fun record(now: Long, nanos: Long) {
        val start = lastInput ?: return
        if (now - start !in 0L..500L || nanos <= 0) return
        samples[position] = (1 + (nanos - 1) / 1_000_000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        position = (position + 1) % capacity
        count = minOf(count + 1, capacity)
    }

    fun summary(): String {
        if (count == 0) return "Move through a few posters to measure scrolling."
        val sorted = samples.copyOf(count).apply { sort() }
        val p90 = sorted[(count * 9 - 1) / 10]
        return "$count frames  ·  90% within $p90 ms  ·  ${sorted.count { it > 33 }} over 33 ms"
    }

    fun reset() { count = 0; position = 0; lastInput = null }
}
