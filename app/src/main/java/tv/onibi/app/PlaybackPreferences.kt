package tv.onibi.app

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi

internal class PlaybackPreferences : ServiceScreen() {
    private val prefs by lazy { getSharedPreferences("track_defaults",MODE_PRIVATE) }
    private val audio by lazy { languages(prefs.getString("audio","").orEmpty()).toMutableList() }
    private val subtitles by lazy { languages(prefs.getString("text","").orEmpty()).toMutableList() }
    private val common = listOf("en","es","ja","fr","de","it","pt","pt-br","ko","zh","hi","ar")
    private var editing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getStringArrayList("audio")?.let { audio.apply { clear(); addAll(it) } }
        savedInstanceState?.getStringArrayList("text")?.let { subtitles.apply { clear(); addAll(it) } }
        home()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("audio",ArrayList(audio))
        outState.putStringArrayList("text",ArrayList(subtitles))
        super.onSaveInstanceState(outState)
    }

    private fun display(code: String) = java.util.Locale.forLanguageTag(code)
        .getDisplayName(java.util.Locale.ENGLISH).ifBlank { code }
    private fun ordered(list: List<String>) = list.joinToString("  ›  ") { display(it) }.ifBlank { "Player default" }

    private fun home(restore: String?=null) {
        editing = false
        screen("Audio and subtitles","Choose up to five languages per track. Your first choice has priority.",restore) {
            action("Audio  ·  ${ordered(audio)}","audio") { editTracks(true) }
            action("Subtitles  ·  ${ordered(subtitles)}","text") { editTracks(false) }
            for ((label, mode) in listOf("Save  ·  Preferred subtitles" to "preferred",
                "Save  ·  Forced subtitles only" to "forced", "Save  ·  Subtitles off" to "off")) {
                action(label + if (mode == prefs.getString("mode","preferred")) "  ✓" else "") {
                    if (listOf(audio,subtitles).any { list -> list.size>5 || list.any { !valid(it) } }) {
                        message("Remove invalid or extra languages before saving.")
                    } else {
                        prefs.edit().putString("mode",mode).putString("audio",audio.joinToString(", "))
                            .putString("text",subtitles.joinToString(", ")).apply()
                        finish()
                    }
                }
            }
            note("Forced tracks depend on the source’s flags. Down or Menu can change tracks during playback.")
        }
    }

    private fun editTracks(sound: Boolean,restore: String?=null) {
        editing = true
        val list = if (sound) audio else subtitles
        val context = this
        screen(if (sound) "Audio languages" else "Subtitle languages",ordered(list),restore) {
            for ((i,code) in list.withIndex()) action("${i+1}   ${display(code)}",code) {
                val choices = mutableListOf("Remove")
                if (i>0) choices.add("Move up")
                if (i<list.lastIndex) choices.add("Move down")
                android.app.AlertDialog.Builder(context).setTitle(display(code)).setOnKeyListener(RemoteGuard())
                    .setItems(choices.toTypedArray()) { _,index ->
                        when (choices[index]) {
                            "Remove" -> list.removeAt(i)
                            "Move up" -> java.util.Collections.swap(list,i,i-1)
                            else -> java.util.Collections.swap(list,i,i+1)
                        }
                        editTracks(sound,code)
                    }.show()
            }
            if (list.size<5) {
                action("Add a language","add") {
                    val options = (common + java.util.Locale.getISOLanguages().sortedBy { display(it) })
                        .distinct().filter { valid(it) && it !in list }
                    android.app.AlertDialog.Builder(context).setTitle("Choose a language").setOnKeyListener(RemoteGuard())
                        .setItems(options.map(::display).toTypedArray()) { _,index ->
                            list.add(options[index])
                            editTracks(sound,options[index])
                        }.show()
                }
                action("Other language code…") {
                    val input = android.widget.EditText(context).apply { hint = "es-MX"; setSingleLine() }
                    android.app.AlertDialog.Builder(context).setTitle("Custom language").setView(input)
                        .setPositiveButton("Add") { _,_ ->
                            val code = input.text.toString().trim().lowercase()
                            if (!valid(code) || code in list) message("Enter a different language code, such as es-MX.")
                            else { list.add(code); editTracks(sound,code) }
                        }.setNegativeButton("Cancel",null).show()
                }
            }
            if (list.isNotEmpty()) action("Use player default") { list.clear(); editTracks(sound) }
            action("Done") { home(if (sound) "audio" else "text") }
        }
    }
    @Deprecated("Fire TV remote")
    override fun onBackPressed() { if (editing) home() else finish() }

    companion object {
        internal fun valid(code: String) = code.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,8})?"))
        private fun languages(text: String) = text.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        @OptIn(UnstableApi::class)
        fun defaults(context: Context, original: TrackSelectionParameters): TrackSelectionParameters {
            val prefs = context.getSharedPreferences("track_defaults", Context.MODE_PRIVATE)
            val mode = prefs.getString("mode","preferred")
            val audio = languages(prefs.getString("audio","").orEmpty())
            val text = languages(prefs.getString("text","").orEmpty())
            return original.buildUpon().clearOverrides().apply {
                val max = context.getSharedPreferences("onibi_settings",Context.MODE_PRIVATE).getInt("max_resolution",0)
                if (max in listOf(720,1080,2160)) setMaxVideoSize(Int.MAX_VALUE,max)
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
