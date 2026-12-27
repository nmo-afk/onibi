package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject

/** Source labels decide which single file may be opened. The player then verifies
 * its actual audio tracks before starting. No language checks make network requests. */
internal object AnimeAudio {
    private const val en = """(?:eng(?:lish)?|en)"""
    private const val ja = """(?:jpn|japanese|ja|jp)"""
    private val english = spoken(en)
    private val japanese = spoken(ja)
    private val both = Regex("""\b(?:$en\s*[/+&]\s*$ja|$ja\s*[/+&]\s*$en)\b(?![\s.-]*(?:sub|cc))""")
    private val multi = Regex("""\b(?:dual|multi)[ ._-]?audio\b""")
    private val sub = Regex("""\b(?:sub|subs|subbed|subtitles?|engsub|hardsub)\b""")
    private val dub = Regex("""\b(?:dub|dubbed|engdub)\b""")
    private val restricted = Regex("""\b(?:sub(?:bed|s)?[ .-]+only|raw[ .-]+only|no[ .-]+dub|undubbed)\b""")
    private val commentary = Regex("""\b(?:commentary|audio[ ._-]+description|descriptive[ ._-]+audio|described[ ._-]+video)\b""",RegexOption.IGNORE_CASE)
    private fun spoken(lang: String) = Regex("""\b(?:$lang[ ._-]?(?:dub(?:bed)?|audio|voice)|(?:audio|dub(?:bed)?)\s*[:=]\s*$lang)\b(?![ ._-]*(?:subs?|subtitles?|cc)\b)""")

    private val languageTag = Regex("""(en|eng|ja|jp|jpn)(?:[-_](?:[a-z]{2}|\d{3}))?""")
    private val englishTrack = Regex("""^(?:english|eng)\b""")
    private val japaneseTrack = Regex("""^(?:japanese|jpn)\b""")

    fun code(raw: String?): String? {
        val tag = raw?.trim()?.lowercase() ?: return null
        return when (languageTag.matchEntire(tag)?.groupValues?.get(1) ?: tag) {
            "eng","english","en" -> "en"
            "jpn","japanese","ja","jp" -> "ja"
            else -> null
        }
    }

    // Only fields describing audio count. Subtitle arrays, the display name of
    // the provider, country flags and an unspecified dual audio flag don't.
    fun declared(item: JSONObject): Set<String> = buildSet {
        fun read(value: Any?) {
            when (value) {
                is String -> value.take(160).split(',', '/', '+', '|').mapNotNullTo(this,::code)
                is JSONArray -> for (i in 0 until minOf(24,value.length())) code(value.opt(i) as? String)?.let { add(it) }
            }
        }
        for (source in listOfNotNull(item,item.optJSONObject("behaviorHints"))) {
            for (field in listOf("audioLanguages","audioLanguage","audio_languages","audio_language"))
                read(source.opt(field))
        }
    }

    fun track(language: String?,label: String?,special: Boolean=false): String? {
        if (special || commentary.containsMatchIn(label.orEmpty()) ||
            sub.containsMatchIn(label.orEmpty().lowercase())) return null
        val primary = language?.trim()?.lowercase()
        val named = label?.trim()?.lowercase()?.let {
            when {
                englishTrack.containsMatchIn(it) -> "en"
                japaneseTrack.containsMatchIn(it) -> "ja"
                else -> null
            }
        }
        if (primary.isNullOrBlank() || primary=="und") return named
        return code(primary)?.takeIf { named==null || it==named }
    }

    data class Evidence(val spoken: Set<String>,val label: String) {
        fun allows(required: String?) = required==null || required in spoken
    }

    // Ambiguous audio can use the existing muted pre-playback track check. Never
    // treat subtitle names or the word Dual as proof of the spoken language.
    fun canCheckTrack(s: StreamChoice,required: String?): Boolean {
        if (required==null || !s.verified || s.pending) return false
        val text=(s.fileName+" "+s.label).lowercase().replace('_',' ')
        if (restricted.containsMatchIn(text) || commentary.containsMatchIn(text)) return false
        if (s.audioLanguages.isNotEmpty()) return required in s.audioLanguages
        val evidence=read(s)
        return required in evidence.spoken || multi.containsMatchIn(text) ||
            evidence.spoken.isEmpty() && s.language.isNullOrBlank() && !sub.containsMatchIn(text)
    }

    fun packAudio(parent: String,file: String): Set<String> {
        val name = file.lowercase().replace('_',' ')
        if (sub.containsMatchIn(name) || restricted.containsMatchIn(name) || commentary.containsMatchIn(name) ||
            english.containsMatchIn(name) || japanese.containsMatchIn(name) || dub.containsMatchIn(name)) return emptySet()
        return read(StreamChoice("",parent,null,null,null)).spoken
    }

    fun read(choice: StreamChoice): Evidence {
        val parts = listOf(choice.fileName,choice.label).distinct().map { it.lowercase().replace('_',' ').take(600) }
        val text = parts.joinToString(" ")
        val dual = multi.containsMatchIn(text)
        val subs = sub.containsMatchIn(text)
        val declared = choice.audioLanguages
        val spoken = mutableSetOf<String>()
        val listed = code(choice.language)
        for (part in parts) {
            if (commentary.containsMatchIn(part)) continue
            if (english.containsMatchIn(part)) spoken.add("en")
            if (japanese.containsMatchIn(part)) spoken.add("ja")
            if ((dual || "audio" in part) && both.containsMatchIn(part)) spoken.addAll(listOf("en","ja"))
        }
        if (declared.isNotEmpty()) {
            spoken.clear()
            spoken.addAll(declared)
        } else if (listed!=null && !subs && !commentary.containsMatchIn(text)) {
            if (spoken.isEmpty() || listed in spoken || dual) spoken.add(listed) else spoken.clear()
        }
        if (restricted.containsMatchIn(text)) spoken.remove("en")
        val label = when {
            "en" in spoken && "ja" in spoken -> "English + Japanese"
            "en" in spoken -> "English dub"
            "ja" in spoken -> "Japanese audio"
            dual -> "Multi audio · languages unknown"
            dub.containsMatchIn(text) -> "Dub · language unknown"
            subs -> "Subtitles · audio unknown"
            else -> "Audio unknown"
        }
        return Evidence(spoken,label)
    }
}
