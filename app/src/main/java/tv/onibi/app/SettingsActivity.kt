package tv.onibi.app

import android.content.Intent
import android.widget.LinearLayout

internal class SettingsActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", MODE_PRIVATE) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) PlaybackUpdates.offer(this)
    }

    override fun onResume() {
        super.onResume()
        // Preserve a previous explicit source-picker choice on upgrade. From here
        // on the TV and anime switches are independent.
        if (!settings.contains("autoplay_anime"))
            settings.edit().putBoolean("autoplay_anime",settings.getBoolean("autoplay_episode",true)).apply()
        when {
            editingScreensaver -> screensaverSettings()
            editingEpisodes -> episodeDisplay()
            inNextOptions -> nextOptions()
            else -> showSettings()
        }
    }

    private fun showSettings() {
        screen("Settings", "Onibi ${BuildConfig.VERSION_NAME}   ·   Accounts, sources and playback") {
            if (packageName == PlaybackUpdates.PACKAGE) action("Check for updates","updates") {
                PlaybackUpdates.check(this@SettingsActivity,true)
            }
            action("Connections and start screen","connections") {
                startActivity(Intent(this@SettingsActivity,MediaHubActivity::class.java).putExtra("page","setup"))
            }
            val weather=Weather.get(this@SettingsActivity)
            action("Liverpool weather  ·  ${if (weather.enabled()) "On" else "Off"}","weather") {
                weather.setEnabled(!weather.enabled())
                showSettings()
            }
            destination("Home rows and order","home_rows",HomeRowsActivity::class.java)
            action("Screensaver  ·  ${IdleScreensaver.label(IdleScreensaver.minutes(this@SettingsActivity))}","screensaver") {
                editingScreensaver=true
                screensaverSettings()
            }
            destination("Saved titles and TV app shortcuts", "hub", MediaHubActivity::class.java)
            destination("Video files and folders", "files", LocalFilesActivity::class.java)
            destination("Live playlists and guide", "m3u", LivePlaylistActivity::class.java)
            action(LiveRefresh.label(this@SettingsActivity),"live_selection") {
                LiveRefresh.options(this@SettingsActivity) { showSettings() }
            }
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
            toggle("Play movies automatically", "autoplay_movie",true)
            toggle("Play verified TV episodes automatically", "autoplay_episode",true)
            toggle("Play verified anime automatically", "autoplay_anime",settings.getBoolean("autoplay_episode",true))
            note("Anime episodes and films use the anime audio preference. Use Choose a source for manual selection.")
            action("Episode browser","episode_display") { episodeDisplay() }
            action("Next episode and skipping","next_options") { nextOptions() }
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
            val limits=SourceLimits.read(settings)
            action("Scraper time limit   ·   ${limits.seconds} seconds","scrape_seconds") {
                val seconds=SourceLimits.durations
                android.app.AlertDialog.Builder(this@SettingsActivity).setTitle("Limit each scraper search")
                    .setOnKeyListener(RemoteGuard()).setItems(seconds.map { "$it seconds" }.toTypedArray()) { _,i ->
                        settings.edit().putInt("scrape_seconds",seconds[i]).apply()
                        showSettings()
                    }.show()
            }
            fun resolutionLabel(n: Int)=if (n==0) "Any" else "${n}p"
            action("Minimum resolution   ·   ${resolutionLabel(limits.minimum)}","min_resolution") {
                val values=SourceLimits.floors.filter { limits.maximum==0 || it<=limits.maximum }
                android.app.AlertDialog.Builder(this@SettingsActivity).setTitle("Minimum for automatic source selection")
                    .setOnKeyListener(RemoteGuard()).setItems(values.map(::resolutionLabel).toTypedArray()) { _,i ->
                        settings.edit().putInt("min_resolution",values[i]).apply()
                        showSettings()
                    }.show()
            }
            note("Scraper time starts after the TorBox check. Lower and unknown resolutions can be revealed in source selection.")
            val resolution = settings.getInt("max_resolution", 0)
            action("Maximum resolution  ·  ${if (resolution == 0) "Any" else "${resolution}p"}", "resolution") {
                val choices = listOf(0, 2160, 1080, 720)
                settings.edit().putInt("max_resolution", choices[(choices.indexOf(resolution) + 1) % choices.size]).apply()
                showSettings()
            }
            destination("Audio and subtitle defaults","audio",PlaybackPreferences::class.java)
            destination("Pending Trakt changes","sync",SyncActivity::class.java)
            destination("Search all","search",SearchActivity::class.java)
        }
    }

    private var editingEpisodes=false
    private fun episodeDisplay() {
        editingEpisodes=true
        screen("Episode browser","TV, anime and provider series   ·   Changes apply the next time you open a series.") {
            fun cycle(key: String,label: String,values: List<Int>,names: List<String>) {
                val current=values.indexOf(settings.getInt(key,values.first())).coerceAtLeast(0)
                action("$label   ·   ${names[current]}",key) {
                    settings.edit().putInt(key,values[(current+1)%values.size]).apply()
                    episodeDisplay()
                }
            }
            cycle("episodes_height","Episode size",listOf(112,80,142),listOf("Standard","Compact","Large"))
            cycle("episodes_rail","Season column",listOf(154,120,190),listOf("Standard","Narrow","Wide"))
            for ((key,pair) in EpisodeDisplay.flags) {
                val enabled=settings.getBoolean(key,pair.second)
                action("${pair.first}   ·   ${if (enabled) "On" else "Off"}",key) {
                    settings.edit().putBoolean(key,!enabled).apply()
                    episodeDisplay()
                }
            }
            action("Restore episode browser defaults") {
                val edit=settings.edit().remove("episodes_height").remove("episodes_rail")
                EpisodeDisplay.flags.keys.forEach { edit.remove(it) }
                edit.apply()
                episodeDisplay()
            }
            action("Back to settings") { editingEpisodes=false; showSettings() }
        }
    }

    private var inNextOptions=false
    private var editingScreensaver=false
    private fun screensaverSettings() {
        val minutes=IdleScreensaver.minutes(this)
        screen("Screensaver","Full-screen scenes from trending movies and TV shows.") {
            action("Preview now","saver:preview") {
                android.widget.Toast.makeText(this@SettingsActivity,"Loading trending scenes…",android.widget.Toast.LENGTH_SHORT).show()
                previewScreensaver()
            }
            action("Start when idle  ·  ${IdleScreensaver.label(minutes)}","saver:delay") {
                val options=IdleScreensaver.delays
                settings.edit().putInt(IdleScreensaver.KEY,options[(options.indexOf(minutes)+1)%options.size]).apply()
                screensaverSettings()
            }
            note("Select the delay to cycle through 1, 2, 5 or 10 minutes and Off. Longer plots stay on screen longer.")
            note("Press a remote button to return to browsing. Video playback and device sleep follow their usual settings.")
            action("Back to settings") { editingScreensaver=false; showSettings() }
        }
    }

    private fun nextOptions() {
        inNextOptions=true
        screen("Next episode and skipping","These settings apply to episodes with a confirmed match.") {
            fun option(key: String,label: String,default: Boolean) {
                val enabled=settings.getBoolean(key,default)
                action("$label  ·  ${if (enabled) "On" else "Off"}",key) {
                    settings.edit().putBoolean(key,!enabled).apply()
                    nextOptions()
                }
            }
            fun cycle(key: String,label: String,choices: List<Int>,default: Int) {
                val value=settings.getInt(key,default)
                action("$label  ·  ${if (value==0) "Off" else value.toString()}",key) {
                    settings.edit().putInt(key,choices[(choices.indexOf(value)+1)%choices.size]).apply()
                    nextOptions()
                }
            }
            option("next_prompt","Show the next episode",true)
            option("next_automatic","Play when finished by default",true)
            note("When off, choose Play Now or Play When Finished in the prompt. Manual source selection always waits for your choice.")
            val seconds=settings.getInt("next_seconds",0)
            val timing=if (seconds==0) "95% TV, 90% anime" else "${seconds}s left"
            action("Without credit markers  ·  $timing","next_seconds") {
                val next=listOf(10,20,30,45,60,90).firstOrNull { it>seconds }
                val edit=settings.edit()
                if (next==null) edit.remove("next_seconds") else edit.putInt("next_seconds",next)
                edit.apply()
                nextOptions()
            }
            cycle("still_every","Ask if still watching after episodes",listOf(1,2,3,4,5,6,8,10,0),5)
            option("skip_controls","Show Skip Intro and Skip Outro",true)
            note("Credits chapters take priority over community timestamps and the countdown. Skip Intro leaves the last second of the opening. Press Select to skip.")
            option("online_segments","Look up community timestamps",true)
            note("For verified episodes, sends the IMDb ID, season and episode to IntroDB, or the MyAnimeList ID, episode and runtime to AniSkip. No account tokens or stream links are sent.")
            action("Back to settings") { inNextOptions=false; showSettings() }
        }
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        if (editingScreensaver) {
            editingScreensaver=false
            showSettings()
        } else if (editingEpisodes) {
            editingEpisodes=false
            showSettings()
        } else if (inNextOptions) {
            inNextOptions=false
            showSettings()
        } else finish()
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
