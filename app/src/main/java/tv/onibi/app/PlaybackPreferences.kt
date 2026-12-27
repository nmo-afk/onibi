package tv.onibi.app

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi

internal class PlaybackPreferences : ServiceScreen() {
    private val prefs by lazy { getSharedPreferences("track_defaults",MODE_PRIVATE) }
    private val audio by lazy { audioOrder(this,false).toMutableList() }
    private val subtitles by lazy { textOrder(this).toMutableList() }
    private val common = listOf("en","es","ja","fr","de","it","pt","pt-br","ko","zh","hi","ar")
    private var editing = false
    private var animeMode = ""
    private val animeModes = linkedMapOf("en" to "English dub","ja" to "Japanese with subtitles","default" to "Use audio defaults")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        animeMode=savedInstanceState?.getString("anime_audio") ?: animeMode(this)
        savedInstanceState?.getStringArrayList("audio")?.let { audio.apply { clear(); addAll(it) } }
        savedInstanceState?.getStringArrayList("text")?.let { subtitles.apply { clear(); addAll(it) } }
        home()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("anime_audio",animeMode)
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
            val size=prefs.getInt("caption_size",1).coerceIn(0,3)
            val shade=prefs.getInt("caption_shade",2).coerceIn(0,3)
            action("Subtitle size  ·  "+listOf("Small","Medium","Large","Extra large")[size],"caption_size") {
                prefs.edit().putInt("caption_size",(size+1)%4).apply()
                home("caption_size")
            }
            action("Subtitle background  ·  "+listOf("Outline only","Dim","Dark","Black")[shade],"caption_shade") {
                prefs.edit().putInt("caption_shade",(shade+1)%4).apply()
                home("caption_shade")
            }
            action("Subtitle color  ·  "+if (prefs.getBoolean("warm_text",true)) "Warm white" else "White","color") {
                prefs.edit().putBoolean("warm_text",!prefs.getBoolean("warm_text",true)).apply()
                home("color")
            }
            action("OpenSubtitles.com  ·  "+if (OpenSubtitles(this@PlaybackPreferences).connected()) "Connected" else "Connect","external") {
                subtitleAccount()
            }
            action("Anime  ·  ${animeModes[animeMode]}","anime") {
                android.app.AlertDialog.Builder(this@PlaybackPreferences).setTitle("Preferred anime audio")
                    .setOnKeyListener(RemoteGuard()).setItems(animeModes.values.toTypedArray()) { _,index ->
                        animeMode = animeModes.keys.elementAt(index)
                        home("anime")
                    }.setNegativeButton("Cancel",null).show()
            }
            if (animeMode=="en") note("Autoplay requires English audio. If Onibi can’t confirm a dub, choose a file manually.")
            if (animeMode=="default") note("Anime follows your general audio order. Autoplay can start a file in any language.")
            if (animeMode=="ja") note("Uses your subtitle order, or English if empty. Forced only and Off still apply.")
            for ((label, mode) in listOf("Save  ·  Preferred subtitles" to "preferred",
                "Save  ·  Forced subtitles only" to "forced", "Save  ·  Subtitles off" to "off")) {
                action(label + if (mode == prefs.getString("mode","preferred")) "  ✓" else "") {
                    if (listOf(audio,subtitles).any { list -> list.size>5 || list.any { !valid(it) } }) {
                        message("Remove invalid or extra languages before saving.")
                    } else {
                        prefs.edit().putString("mode",mode).putString("audio",audio.joinToString(", "))
                            .putBoolean("player_audio_default",audio.isEmpty())
                            .putString("text",subtitles.joinToString(", ")).putString("anime_audio",animeMode).apply()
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
            action(if (sound) "Save audio order" else "Save subtitle order") {
                if (list.size>5 || list.any { !valid(it) }) return@action message("Remove invalid languages before saving.")
                val edit=prefs.edit().putString(if (sound) "audio" else "text",list.joinToString(", "))
                edit.putBoolean(if (sound) "player_audio_default" else "player_text_default",list.isEmpty())
                edit.apply()
                home(if (sound) "audio" else "text")
            }
        }
    }
    private fun subtitleAccount() {
        editing=true
        val service=OpenSubtitles(applicationContext)
        screen("OpenSubtitles.com","Use your own API key and account. Downloads count against the service quota.") {
            note("Automatic downloads only run for movies and TV episodes without a matching embedded track. Only the IMDb ID, episode numbers and languages are searched.")
            if (service.connected()) {
                val on=prefs.getBoolean("external_auto",true)
                action("Automatic subtitles  ·  "+if (on) "On" else "Off") {
                    prefs.edit().putBoolean("external_auto",!on).apply()
                    subtitleAccount()
                }
                action("Disconnect OpenSubtitles") { service.disconnect(); home("external") }
            } else {
                val key=field("API key",privateValue=true)
                val user=field("Username")
                val pass=field("Password",privateValue=true)
                action("Connect and enable automatic downloads") {
                    val api=key.text.toString().trim()
                    val name=user.text.toString().trim()
                    val password=pass.text.toString()
                    load("Checking your account…",{ service.connect(api,name,password) }) {
                        prefs.edit().putBoolean("external_auto",true).apply()
                        home("external")
                    }
                }
            }
            action("Back") { home("external") }
        }
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() { if (editing) home() else finish() }

    companion object {
        internal fun valid(code: String) = code.matches(Regex("[a-z]{2,3}(-[a-z0-9]{2,8})?"))
        private fun languages(text: String) = text.lowercase().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        // Old builds wrote an empty string when saving general track defaults.
        fun animeMode(context: Context) = context.getSharedPreferences("track_defaults",Context.MODE_PRIVATE)
            .getString("anime_audio",null)?.takeIf { it=="ja" || it=="default" } ?: "en"
        fun requiredAudio(context: Context) = animeMode(context).takeUnless { it=="default" }

        fun textOrder(context: Context): List<String> {
            val saved=context.getSharedPreferences("track_defaults",Context.MODE_PRIVATE)
            return languages(saved.getString("text","").orEmpty()).filter(::valid).ifEmpty {
                if (saved.getBoolean("player_text_default",false)) emptyList() else listOf("en")
            }
        }
        fun audioOrder(context: Context,anime: Boolean): List<String> {
            val prefs = context.getSharedPreferences("track_defaults",Context.MODE_PRIVATE)
            val first = if (anime) requiredAudio(context) else null
            val saved=languages(prefs.getString("audio","").orEmpty()).filter(::valid)
            // Earlier builds also wrote an empty string when only subtitles had been set.
            val general=if (saved.isEmpty() && !prefs.getBoolean("player_audio_default",false)) listOf("en") else saved
            return (listOfNotNull(first)+general).distinct()
        }

        @OptIn(UnstableApi::class)
        fun defaults(context: Context, original: TrackSelectionParameters,anime: Boolean=false): TrackSelectionParameters {
            val prefs = context.getSharedPreferences("track_defaults", Context.MODE_PRIVATE)
            val mode = prefs.getString("mode","preferred")
            val audio = audioOrder(context,anime)
            val text = textOrder(context).ifEmpty {
                if (anime && prefs.getString("anime_audio","")=="ja") listOf("en") else emptyList()
            }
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
