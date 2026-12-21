package tv.onibi.app

import android.content.Context
import android.media.MediaCodecList

internal enum class SourceSort(val label: String) {
    RECOMMENDED("Recommended"), PROVIDER("Provider priority"), QUALITY("Highest resolution"), SIZE("Smallest file")
}

/** Ranking is a local hint. It cannot establish a match, open a URL or check a cloud cache. */
internal class PlaybackRanking(context: Context, title: PlaybackTitle, private val memory: SourceMemory) {
    private val preferred = if (title.animeOnly) null else memory.preferred(title)
    private val audio = PlaybackPreferences.audioOrder(context,title.anime!=null)
        .map { it.substringBefore('-') }.distinct()
    private val anime = title.anime!=null
    private data class Score(val codec: String?,val unavailable: Boolean,val language: Int,
        val version: String?,val remembered: Boolean)
    private val scores = java.util.IdentityHashMap<StreamChoice,Score>()

    // Filled on the discovery worker. A missing or inconclusive system list never blocks a file.
    private fun evaluate(s: StreamChoice): Score {
        val text = (s.fileName+" "+s.label).lowercase().take(800)
        val format = codecs.entries.filter { it.value.containsMatchIn(text) }.singleOrNull()?.key
        val unsupported = format!=null && decoderTypes.isNotEmpty() && format.second !in decoderTypes
        val dual = anime && dualAudio.containsMatchIn(text)
        val sub = anime && subbed.containsMatchIn(text)
        val dub = anime && dubbed.containsMatchIn(text)
        val english = englishDub.containsMatchIn(text)
        val japanese = japaneseAudio.containsMatchIn(text)
        val explicit = when (val primary = s.language?.lowercase()?.substringBefore('-')) {
            "eng","english" -> "en"
            "jpn","japanese" -> "ja"
            else -> primary
        }
        val priority = audio.indexOfFirst { it==explicit || (it=="en" && english) || (it=="ja" && japanese) }
        val language = when {
            audio.isEmpty() -> 0
            priority>=0 -> priority*2
            audio.first() in listOf("en","ja") && dual -> 1
            audio.first()=="ja" && sub && !dub -> 1
            audio.first()=="en" && dub && !sub -> 1
            else -> Int.MAX_VALUE
        }
        val version = when {
            !anime -> null
            dual -> "Multi audio"
            dub && sub -> "Dub / sub"
            english -> "English dub"
            dub -> "Dub"
            sub -> "Sub"
            japanese -> "Japanese"
            else -> null
        }
        return Score(format?.first,unsupported,language,version,preferred!=null && memory.fingerprint(s)==preferred)
    }

    private fun score(s: StreamChoice): Score = synchronized(scores) { scores[s] } ?: evaluate(s).also {
        synchronized(scores) { scores[s]=it }
    }
    fun incompatible(s: StreamChoice) = score(s).unavailable
    fun hints(s: StreamChoice): String? = score(s).let {
        listOfNotNull(it.codec,it.version,if (it.unavailable) "Decoder missing" else null)
            .joinToString(" · ").ifBlank { null }
    }
    fun order(choices: List<StreamChoice>, providers: Map<String,Int>, sort: SourceSort,
              failed: Set<String>, cloud: Boolean): List<StreamChoice> {
        choices.forEach { score(it) }
        fun rank(s: StreamChoice) = providers[s.providerId] ?: if (s.libraryFile!=null) -1 else Int.MAX_VALUE
        val priority = compareBy<StreamChoice> { failed.isNotEmpty() && it.resultKey in failed }
            .thenBy { it.pending || (it.needsCloud && !cloud) }
        val selected = when (sort) {
            SourceSort.PROVIDER -> priority.thenBy { rank(it) }
            SourceSort.QUALITY -> priority.thenByDescending { it.resolution ?: 0 }
            SourceSort.SIZE -> priority.thenBy { it.bytes?.takeIf { b -> b>0 } ?: Long.MAX_VALUE }
            SourceSort.RECOMMENDED -> if (choices.all { it.libraryFile!=null })
                priority.thenBy { incompatible(it) }.then(TorBoxFirst.fileOrder)
            else priority
        }
        return choices.sortedWith(selected.thenBy { incompatible(it) }
            .thenByDescending { it.match==Match.PACK }
            .thenByDescending { it.match==Match.CHECKED }
            .thenBy { it.releasePage!=null || it.animePage!=null }
            .thenByDescending { score(it).remembered }
            .thenBy { it.needsCloud && it.libraryFile==null }
            .thenBy { score(it).language }
            .thenBy { rank(it) }
            .thenByDescending { it.resolution ?: 0 }
            .thenBy { it.bytes?.takeIf { b -> b>0 } ?: Long.MAX_VALUE })
    }

    companion object {
        private val codecs = mapOf(
            ("AV1" to "video/av01") to Regex("""\bav0?1\b"""),
            ("HEVC" to "video/hevc") to Regex("""\b(?:hevc|[xh][ ._-]?265)\b"""),
            ("AVC" to "video/avc") to Regex("""\b(?:avc|[xh][ ._-]?264)\b"""),
            ("VP9" to "video/x-vnd.on2.vp9") to Regex("""\bvp0?9\b""")
        )
        private val dualAudio = Regex("""\b(?:dual|multi)[ ._-]?audio\b""")
        private val subbed = Regex("""\b(?:sub|subs|subbed|engsub|hardsub)\b""")
        private val dubbed = Regex("""\b(?:dub|dubbed|engdub)\b""")
        private val englishDub = Regex("""\b(?:eng(?:lish)?[ ._-]?dub(?:bed)?|eng(?:lish)?[ ._-]?audio)\b""")
        private val japaneseAudio = Regex("""\b(?:jpn|japanese[ ._-]?audio)\b""")
        private val decoderTypes: Set<String> by lazy {
            runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
                    .flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.filter { it.startsWith("video/") }.toSet()
            }.getOrDefault(emptySet())
        }
    }
}
