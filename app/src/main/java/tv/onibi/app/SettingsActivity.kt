package tv.onibi.app

import android.content.Intent
import android.widget.LinearLayout

internal class SettingsActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", MODE_PRIVATE) }

    override fun onResume() {
        super.onResume()
        // Preserve a previous explicit source-picker choice on upgrade. From here
        // on the TV and anime switches are independent.
        if (!settings.contains("autoplay_anime"))
            settings.edit().putBoolean("autoplay_anime",settings.getBoolean("autoplay_episode",true)).apply()
        showSettings()
    }

    private fun showSettings() {
        screen("Settings", "Onibi ${BuildConfig.VERSION_NAME}   ·   Accounts, sources and playback") {
            action("Connections and start screen","connections") {
                startActivity(Intent(this@SettingsActivity,MediaHubActivity::class.java).putExtra("page","setup"))
            }
            destination("My library and shortcuts", "hub", MediaHubActivity::class.java)
            destination("Video files and folders", "files", LocalFilesActivity::class.java)
            destination("Live playlists and guide", "m3u", LivePlaylistActivity::class.java)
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
            destination("Sources and libraries", "providers", SourceProvidersActivity::class.java)
            destination("Browsing diagnostics  ·  ${BrowsePerformance.label()}", "diagnostics", DiagnosticsActivity::class.java)
            action("Play test clip  ·  Offline", "preview") {
                startActivity(Intent(this@SettingsActivity, PreviewActivity::class.java))
            }
            toggle("Play movies automatically", "autoplay_movie")
            toggle("Play verified TV episodes automatically", "autoplay_episode",true)
            toggle("Play verified anime automatically", "autoplay_anime",settings.getBoolean("autoplay_episode",true))
            note("Anime episodes and films use the anime audio preference. Use Choose a source for manual selection.")
            toggle("Remember working season packs", "remember_season_pack",true)
            toggle("Try another verified direct link before video starts", "autoplay_fallback")
            if (settings.getBoolean("autoplay_fallback",false)) {
                val limit = settings.getInt("direct_attempts",4).coerceIn(2,4)
                action("Direct playback attempts  ·  $limit total","direct_attempts") {
                    settings.edit().putInt("direct_attempts",if (limit==4) 2 else limit+1).apply()
                    showSettings()
                }
                note("Includes the first link. TorBox is always limited to one automatic selection.")
            }
            toggle("Use strict edition labels for provider results", "strict_edition", true)
            toggle("Autoplay from the fastest provider", "fast_provider")
            action("Clear device playback history and recommendations") {
                getSharedPreferences("device_progress", MODE_PRIVATE).edit().clear().apply()
                val user = TraktClient(this@SettingsActivity).connectionKey() ?: "local"
                for (prefix in listOf("source_history_", "file_progress_"))
                    getSharedPreferences(prefix + user,MODE_PRIVATE).edit().clear().apply()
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
