package tv.onibi.app

import android.content.Context
import android.media.MediaCodecList

internal enum class SourceSort(val label: String) {
    RECOMMENDED("Recommended"), PROVIDER("Provider priority"), QUALITY("Highest resolution"), SIZE("Smallest file")
}

/** Shared by the picker, Play best and autoplay. Magnets still requiring a cache
 * check are not evidence that a file is already in the viewer's TorBox account. */
internal object SourcePriority {
    fun tier(choice: StreamChoice) = when {
        choice.match==Match.PACK -> 0
        !choice.verified -> 3
        choice.libraryFile!=null || (choice.url!=null && choice.torBoxStream) -> 1
        else -> 2
    }

    fun size(choice: StreamChoice) = choice.bytes?.takeIf { it>0 } ?: Long.MAX_VALUE

    val quality = compareByDescending<StreamChoice> { it.resolution ?: 0 }.thenBy { size(it) }

    fun recommended(route: (StreamChoice)->Int = ::tier) =
        compareBy<StreamChoice> { route(it) }.then(quality)
}

/** Ranking is a local hint. It cannot establish a match, open a URL or check a cloud cache. */
internal class PlaybackRanking(context: Context, title: PlaybackTitle, private val memory: SourceMemory) {
    private val preferred = if (title.animeOnly) null else memory.preferred(title)
    private val audio = PlaybackPreferences.audioOrder(context,title.anime!=null)
        .map { it.substringBefore('-') }.distinct()
    private val anime = title.anime!=null
    private data class Score(val codec: String?,val problem: String?,val tier: Int,val language: Int,
        val version: String?,val remembered: Boolean)
    private val scores = java.util.IdentityHashMap<StreamChoice,Score>()

    // Filled on the discovery worker. A missing or inconclusive system list never blocks a file.
    private fun evaluate(s: StreamChoice): Score {
        val text = (s.fileName+" "+s.label).lowercase().take(800).replace('_','.')
        val format = codec(text)
        val problem = format?.let { decoderProblem(it.second,s.resolution) }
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
        return Score(format?.first,problem,SourcePriority.tier(s),language,version,preferred!=null && memory.fingerprint(s)==preferred)
    }

    private fun score(s: StreamChoice): Score = synchronized(scores) { scores[s] } ?: evaluate(s).also {
        synchronized(scores) { scores[s]=it }
    }
    fun incompatible(s: StreamChoice) = score(s).problem!=null
    fun hints(s: StreamChoice): String? = score(s).let {
        listOfNotNull(it.problem,it.codec,it.version)
            .joinToString(" · ").ifBlank { null }
    }
    fun order(choices: List<StreamChoice>, providers: Map<String,Int>, sort: SourceSort,
              failed: Set<String>, cloud: Boolean): List<StreamChoice> {
        if (choices.isEmpty()) return choices
        val ratings = java.util.IdentityHashMap<StreamChoice,Score>(choices.size)
        choices.forEach { ratings[it]=score(it) }
        fun rank(s: StreamChoice) = providers[s.providerId] ?: if (s.libraryFile!=null) -1 else Int.MAX_VALUE
        val priority = compareBy<StreamChoice> { failed.isNotEmpty() && it.resultKey in failed }
            .thenBy { it.pending || (it.needsCloud && !cloud) || it.match.blocked }
        val recommended = compareBy<StreamChoice> { ratings.getValue(it).problem!=null }
            .thenBy { it.releasePage!=null || it.animePage!=null }
            .then(SourcePriority.recommended { ratings.getValue(it).tier })
        val selected = when (sort) {
            SourceSort.PROVIDER -> priority.thenBy { rank(it) }.then(recommended)
            SourceSort.QUALITY -> priority.then(SourcePriority.quality).then(recommended)
            SourceSort.SIZE -> priority.thenBy { SourcePriority.size(it) }.then(recommended)
            SourceSort.RECOMMENDED -> priority.then(recommended)
        }
        return choices.sortedWith(selected
            .thenBy { ratings.getValue(it).language }
            .thenByDescending { ratings.getValue(it).remembered }
            .thenBy { it.needsCloud && it.libraryFile==null }
            .thenBy { rank(it) }
            .thenBy { it.fileName.ifBlank { it.label } }
            .thenBy { it.identity })
    }

    companion object {
        private val codecs = mapOf(
            ("AV1" to "video/av01") to Regex("""\bav0?1\b"""),
            ("HEVC" to "video/hevc") to Regex("""\b(?:hevc|[xh][ ._-]?265)\b"""),
            ("AVC" to "video/avc") to Regex("""\b(?:avc|[xh][ ._-]?264)\b"""),
            ("VP9" to "video/x-vnd.on2.vp9") to Regex("""\bvp0?9\b""")
        )
        private fun codec(text: String) = codecs.entries.filter { it.value.containsMatchIn(text) }.singleOrNull()?.key

        fun decodable(choice: StreamChoice): Boolean {
            val format = codec((choice.fileName+" "+choice.label).lowercase().take(800).replace('_','.')) ?: return true
            return decoderProblem(format.second,choice.resolution)==null
        }

        private val dualAudio = Regex("""\b(?:dual|multi)[ ._-]?audio\b""")
        private val subbed = Regex("""\b(?:sub|subs|subbed|engsub|hardsub)\b""")
        private val dubbed = Regex("""\b(?:dub|dubbed|engdub)\b""")
        private val englishDub = Regex("""\b(?:eng(?:lish)?[ ._-]?dub(?:bed)?|eng(?:lish)?[ ._-]?audio)\b""")
        private val japaneseAudio = Regex("""\b(?:jpn|japanese[ ._-]?audio)\b""")
        // Consult the system locally once. One decoder with missing capability data
        // makes the ceiling inconclusive. Never reject a file on a guessed device model.
        private val decoders by lazy {
            runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
                    .flatMap { codec -> codec.supportedTypes.filter { it.startsWith("video/",true) }.map { type ->
                        type.lowercase() to runCatching {
                            codec.getCapabilitiesForType(type).videoCapabilities?.supportedHeights?.upper
                        }.getOrNull()
                    } }.groupBy({ it.first },{ it.second })
            }.getOrDefault(emptyMap())
        }

        internal fun decoderProblem(type: String,height: Int?,limits: Map<String,List<Int?>> = decoders): String? {
            if (limits.isEmpty()) return null
            val heights = limits[type] ?: return "Decoder missing"
            if (height!=null && heights.isNotEmpty() && heights.all { it!=null && it>0 && it<height })
                return "Resolution unsupported"
            return null
        }
    }
}
