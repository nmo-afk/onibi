package tv.onibi.app

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi

internal class PlaybackPreferences : ServiceScreen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("track_defaults", MODE_PRIVATE)
        screen("Audio and subtitles", "Use language codes in order of preference, like en, es. Leave blank for the player’s default.") {
            val audio = field("Audio",prefs.getString("audio","").orEmpty())
            val text = field("Subtitles",prefs.getString("text","").orEmpty())
            for ((label, mode) in listOf("Save · Preferred subtitles" to "preferred",
                "Save · Forced subtitles only" to "forced", "Save · Subtitles off" to "off")) {
                action(label + if (mode == prefs.getString("mode","preferred")) "  ✓" else "") {
                    val a = languages(audio.text.toString())
                    val t = languages(text.text.toString())
                    if (listOf(a,t).any { list -> list.size > 5 || list.any { !it.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,8})?")) } }) {
                        message("Use up to five codes per field, for example en, es or pt-BR.")
                    } else {
                        prefs.edit().putString("mode",mode).putString("audio",a.joinToString(", "))
                            .putString("text",t.joinToString(", ")).apply()
                        finish()
                    }
                }
            }
            note("Forced tracks depend on the source’s flags. Down or Menu can change tracks during playback.")
        }
    }

    companion object {
        private fun languages(text: String) = text.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        @OptIn(UnstableApi::class)
        fun defaults(context: Context, original: TrackSelectionParameters): TrackSelectionParameters {
            val prefs = context.getSharedPreferences("track_defaults", Context.MODE_PRIVATE)
            val mode = prefs.getString("mode","preferred")
            val audio = languages(prefs.getString("audio","").orEmpty())
            val text = languages(prefs.getString("text","").orEmpty())
            return original.buildUpon().clearOverrides().apply {
                if (audio.isNotEmpty()) setPreferredAudioLanguages(*audio.toTypedArray())
                if (mode == "forced") {
                    setPreferredTextLanguages()
                    setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    setSelectUndeterminedTextLanguage(false)
                } else if (text.isNotEmpty()) setPreferredTextLanguages(*text.toTypedArray())
                setTrackTypeDisabled(C.TRACK_TYPE_TEXT, mode == "off")
            }.build()
        }
    }
}
