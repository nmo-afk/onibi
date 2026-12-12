package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle

internal class TitleSourcesActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", Context.MODE_PRIVATE) }
    private val torBox by lazy { TorBoxClient(this) }
    private lateinit var title: PlaybackTitle
    private var streams = emptyList<StreamChoice>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("title").orEmpty()
        val imdbId = intent.getStringExtra("imdb_id").orEmpty()
        val series = intent.getStringExtra("media_type") == "series"
        val season = intent.getIntExtra("season", -1).takeIf { it >= 0 }
        val episode = intent.getIntExtra("episode", -1).takeIf { it > 0 }
        if (name.isBlank() || !imdbId.matches(Regex("tt[0-9]{6,12}")) || (series && (season == null || episode == null))) {
            screen("Sources unavailable", "Select a movie or an episode with a known IMDb match.") {
                action("Back") { finish() }
            }
            return
        }
        title = PlaybackTitle(name, intent.getStringExtra("subtitle").orEmpty(), imdbId,
            season.takeIf { series }, episode.takeIf { series },
            intent.getDoubleExtra("resume_percent", -1.0).takeIf { it > 0.0 && it < 100.0 })
        val preferAutoplay = !intent.getBooleanExtra("manual", false) &&
            settings.getBoolean(if (series) "autoplay_episode" else "autoplay_movie", false)
        search(preferAutoplay)
    }

    override fun onStop() {
        // A provider completing in the background must not launch a player over Fire TV Home.
        if (cancelRequest()) message("Search stopped. Select Search again to retry.")
        super.onStop()
    }

    private fun search(autoplay: Boolean) {
        val providers = SourceProviders(this).read()
        if (providers.none(SourceProvider::enabled)) {
            screen(title.title, "Enable a stream provider to look for this title.") {
                action("Set up stream providers") { startActivity(Intent(this@TitleSourcesActivity, SourceProvidersActivity::class.java)) }
                action("Search again") { search(autoplay) }
            }
            return
        }
        screen(title.title, title.subtitle) {
            action("Search again") { search(autoplay) }
            action("Back") { finish() }
        }
        load("Finding sources…", {
            StreamSources(providers).search(title, settings.getInt("max_resolution", 0))
        }) { choices ->
            streams = choices
            showChoices()
            if (autoplay && choices.isNotEmpty()) {
                val bound = if (settings.getBoolean("autoplay_fallback", true)) 4 else 1
                choose(choices.take(bound))
            }
        }
    }

    private fun showChoices() {
        screen(title.title, title.subtitle) {
            if (streams.isEmpty()) note("No streams matched. Try a different provider or resolution limit.")
            for ((index, entry) in streams.withIndex()) {
                val kind = if (entry.url == null) "TorBox" else "Direct"
                action("${entry.provider}  ·  $kind  ·  ${entry.label}", "stream:$index") { choose(listOf(entry)) }
            }
            action("Search again") { search(false) }
            action("Back") { finish() }
        }
    }

    private fun choose(options: List<StreamChoice>) {
        if (!torBox.connected && options.none { it.url != null }) {
            message("Connect TorBox in Settings to play this source.")
            return
        }
        load("Opening source…", {
            options.firstNotNullOfOrNull { entry ->
                entry.url ?: if (entry.magnet != null && torBox.connected) {
                    runCatching { torBox.resolve(entry.magnet, title.season, title.episode) }.getOrNull()
                } else null
            } ?: throw ServiceError("No playable cached file was available. Choose another source.")
        }) { url -> play(title.title, title.subtitle, url, tracking = title) }
    }

    companion object {
        fun intent(context: Context, title: PlaybackTitle, manual: Boolean = false) =
            Intent(context, TitleSourcesActivity::class.java).apply {
                putExtra("title", title.title)
                putExtra("subtitle", title.subtitle)
                putExtra("imdb_id", title.imdbId)
                putExtra("media_type", title.providerType)
                if (title.season != null) putExtra("season", title.season)
                if (title.episode != null) putExtra("episode", title.episode)
                if (title.progressPercent != null) putExtra("resume_percent", title.progressPercent)
                putExtra("manual", manual)
            }
    }
}
