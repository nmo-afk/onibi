package tv.onibi.app

import android.content.Intent
import android.widget.LinearLayout

internal class SettingsActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", MODE_PRIVATE) }

    override fun onResume() {
        super.onResume()
        showSettings()
    }

    private fun showSettings() {
        screen("Settings", "Accounts, stream providers and playback preferences") {
            destination("TorBox  ·  ${connection(TorBoxClient(this@SettingsActivity).connected)}", "torbox", TorBoxActivity::class.java)
            destination("Trakt  ·  ${connection(TraktClient(this@SettingsActivity).connected)}", "trakt", TraktActivity::class.java)
            val metadata = TmdbClient(this@SettingsActivity)
            val metadataStatus = if (metadata.usingBackend) "Backend configured" else connection(metadata.connected)
            destination("TMDb metadata  ·  $metadataStatus", "tmdb", TmdbActivity::class.java)
            destination("AniList  ·  ${connection(AniListClient(this@SettingsActivity).connected)}", "anilist", AniListActivity::class.java)
            destination(
                "Xtream Codes  ·  ${connection(OnibiSecrets(this@SettingsActivity).read(XtreamActivity.KEY) != null)}",
                "xtream", XtreamActivity::class.java
            )
            destination("Stream providers", "providers", SourceProvidersActivity::class.java)
            destination("Browsing diagnostics  ·  ${BrowsePerformance.label()}", "diagnostics", DiagnosticsActivity::class.java)
            action("Play test clip  ·  Offline", "preview") {
                startActivity(Intent(this@SettingsActivity, PreviewActivity::class.java))
            }
            toggle("Play movies automatically", "autoplay_movie")
            toggle("Play episodes automatically", "autoplay_episode")
            toggle("Try another source if playback cannot start", "autoplay_fallback")
            toggle("Require edition evidence for all autoplay", "strict_edition")
            toggle("Autoplay from the fastest provider", "fast_provider")
            action("Clear device playback history and recommendations") {
                getSharedPreferences("device_progress", MODE_PRIVATE).edit().clear().apply()
                getSharedPreferences("source_history", MODE_PRIVATE).edit().clear().apply()
                getSharedPreferences("viewing_seeds", MODE_PRIVATE).edit().clear().apply()
                TraktClient(this@SettingsActivity).connectionKey()?.let {
                    getSharedPreferences("viewing_seeds_$it",MODE_PRIVATE).edit().clear().apply()
                }
                message("Device playback history cleared.")
            }
            val resolution = settings.getInt("max_resolution", 0)
            action("Maximum resolution  ·  ${if (resolution == 0) "Any" else "${resolution}p"}", "resolution") {
                val choices = listOf(0, 2160, 1080, 720)
                settings.edit().putInt("max_resolution", choices[(choices.indexOf(resolution) + 1) % choices.size]).apply()
                showSettings()
            }
            destination("Audio and subtitle defaults","audio",PlaybackPreferences::class.java)
            destination("Home rows and personal lists","rows",HomeRowsActivity::class.java)
            destination("Pending Trakt changes","sync",SyncActivity::class.java)
            destination("Search all","search",SearchActivity::class.java)
            destination("My teams and spelling variants","teams",TeamsActivity::class.java)
            if (xtream()!=null) {
                destination("Sports","sports",SportsBoard::class.java)
                destination("Saved provider library","library",VideoLibrary::class.java)
            }
        }
    }

    private fun LinearLayout.destination(title: String, key: String, activity: Class<*>) {
        action(title, key) { startActivity(Intent(this@SettingsActivity, activity)) }
    }

    private fun LinearLayout.toggle(title: String, name: String, default: Boolean = false) {
        val value = settings.getBoolean(name, default)
        action("$title  ·  ${if (value) "On" else "Off"}", name) {
            settings.edit().putBoolean(name, !value).apply()
            showSettings()
        }
    }

    private fun connection(saved: Boolean) = if (saved) "Connected" else "Connect"
}
