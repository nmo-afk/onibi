package tv.onibi.app

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi

/** Language preference is a selection among supported tracks in this file. No network access. */
internal object PreferredAudio {
    private val english=Regex("""\b(?:english|eng|en)\b""",RegexOption.IGNORE_CASE)
    private val comment=Regex("""\b(?:commentary|descriptive|description|described|director[’']?s commentary|isolated score|audio guide|subs?|subtitles?|lyrics|karaoke)\b""",RegexOption.IGNORE_CASE)
    private val aliases=mapOf("eng" to "en","english" to "en","jpn" to "ja","jp" to "ja","japanese" to "ja",
        "spa" to "es","fra" to "fr","fre" to "fr","deu" to "de","ger" to "de","ita" to "it",
        "por" to "pt","rus" to "ru","kor" to "ko","zho" to "zh","chi" to "zh","hin" to "hi","ara" to "ar")
    private fun normalize(tag: String): String {
        val code=tag.lowercase().trim().replace('_','-')
        val base=code.substringBefore('-')
        return (aliases[base] ?: base)+code.removePrefix(base)
    }

    fun rank(order: List<String>,language: String?,label: String?,special: Boolean): Int? {
        val name=label.orEmpty().take(180).replace('_',' ')
        if (special || comment.containsMatchIn(name)) return null
        val tag=normalize(language.orEmpty())
        val actual=when (tag.substringBefore('-')) {
            "", "und","mul","zxx" -> when {
                english.containsMatchIn(name) -> "en"
                else -> AnimeAudio.track(null,name) ?: return null
            }
            else -> tag
        }
        val base=actual.substringBefore('-')
        for ((index,raw) in order.withIndex()) {
            val wanted=normalize(raw)
            if (base==wanted.substringBefore('-'))
                return 2*index+if (wanted==actual || '-' !in wanted) 0 else 1
        }
        return null
    }

    @OptIn(UnstableApi::class)
    fun select(player: Player,order: List<String>) {
        if (order.isEmpty() || player.playerError!=null) return
        var bestRank=Int.MAX_VALUE
        var best: TrackSelectionOverride?=null
        for (group in player.currentTracks.groups) {
            if (group.type!=C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val f=group.getTrackFormat(i)
                val special=f.roleFlags and (C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO)!=0
                val score=rank(order,f.language,f.label,special) ?: continue
                val selected=group.isTrackSelected(i)
                if (score<bestRank || (score==bestRank && selected)) {
                    bestRank=score
                    best=if (selected) null else TrackSelectionOverride(group.mediaTrackGroup,i)
                }
            }
        }
        val choice=best ?: return
        val parameters=player.trackSelectionParameters
        if (parameters.overrides[choice.mediaTrackGroup]==choice) return
        player.trackSelectionParameters=parameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false).setOverrideForType(choice).build()
    }
}
