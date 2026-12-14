package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle

internal class TitleSourcesActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", Context.MODE_PRIVATE) }
    private val torBox by lazy { TorBoxClient(this) }
    private lateinit var title: PlaybackTitle
    private val streams = mutableListOf<StreamChoice>()
    private val memory by lazy { SourceMemory(this) }
    private val workers = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var searchTask: java.util.concurrent.Future<*>? = null
    private var resolveTask: java.util.concurrent.Future<*>? = null
    private var generation = 0
    private var attempt: SourceAttempt? = null
    private var inPlayer = false
    private var foreground = false
    private var started = 0L
    private var searching = false
    private var page = 0
    private var providerOrder = emptyList<String>()
    private var preferFast = false
    private var library = emptyList<StreamChoice>()
    private var checkedLibrary = false
    private var hasTorBox = false
    private var rejected = 0
    private var strict = false
    private var savedPack: String? = null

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
            intent.getDoubleExtra("resume_percent", -1.0).takeIf { it > 0.0 && it < 100.0 },
            intent.getIntExtra("release_year", 0).takeIf { it in 1900..2100 })
        val preferAutoplay = !intent.getBooleanExtra("manual", false) &&
            settings.getBoolean(if (series) "autoplay_episode" else "autoplay_movie", false)
        val local = LocalProgress(this).read(title)
        if (local != null && title.progressPercent == null && savedInstanceState == null) {
            screen(title.title, title.subtitle) {
                action("Resume on this device · ${local.toInt()}%") {
                    title = title.copy(progressPercent = local)
                    search(preferAutoplay)
                }
                action("Start from beginning") { search(preferAutoplay) }
            }
        } else search(preferAutoplay && savedInstanceState == null)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (::title.isInitialized && !inPlayer && attempt != null) advance()
    }

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun onStop() {
        if (!inPlayer && (cancelRequest() || searching || resolveTask != null)) {
            reset()
            message("Search stopped. Select Search again to retry.")
        }
        super.onStop()
    }

    private fun reset() {
        generation++
        searchTask?.cancel(true)
        resolveTask?.cancel(true)
        resolveTask = null
        attempt = null
        searching = false
    }

    override fun onDestroy() {
        reset()
        workers.shutdownNow()
        super.onDestroy()
    }

    private fun search(autoplay: Boolean) {
        reset()
        streams.clear()
        rejected = 0
        strict = settings.getBoolean("strict_edition", false)
        savedPack = memory.pack(title)
        library = emptyList()
        checkedLibrary = false
        page = 0
        started = android.os.SystemClock.elapsedRealtime()
        hasTorBox = torBox.connected
        val providers = SourceProviders(this).read()
        providerOrder = providers.filter { it.enabled }.map { it.id }
        preferFast = settings.getBoolean("fast_provider", false)
        if (providers.none(SourceProvider::enabled)) {
            screen(title.title, "Enable a stream provider to look for this title.") {
                if (hasTorBox) action("Check TorBox library") { checkLibrary() }
                action("Set up stream providers") { startActivity(Intent(this@TitleSourcesActivity, SourceProvidersActivity::class.java)) }
                action("Search again") { search(autoplay) }
            }
            return
        }
        screen(title.title, title.subtitle) {
            action("Search again") { search(autoplay) }
            action("Back") { finish() }
        }
        message("Finding sources…")
        if (autoplay) attempt = SourceAttempt(settings.getBoolean("autoplay_fallback", true))
        searching = true
        val token = generation
        val preferred = memory.preferred(title)
        searchTask = workers.submit {
            val result = runCatching {
                StreamSources(providers).search(title, settings.getInt("max_resolution", 0)) { batch ->
                    val checked = batch.map { choice ->
                        val saved = savedPack != null && memory.packHash(choice) == savedPack
                        choice.copy(match = Edition.evaluate(title, "${choice.fileName} ${choice.label}", strict, saved))
                    }
                    val ranked = checked.filterNot { it.match.blocked }.sortedByDescending {
                        when {
                            it.match == Match.PACK -> 4
                            !it.match.auto -> 0
                            preferred != null && memory.fingerprint(it) == preferred -> 3
                            it.match == Match.CHECKED -> 2
                            else -> 1
                        }
                    }
                    runOnUiThread {
                        if (token != generation || isFinishing) return@runOnUiThread
                        rejected += batch.size - ranked.size
                        streams.addAll(ranked)
                        if (!inPlayer && resolveTask == null) {
                            showChoices()
                            advance()
                        }
                    }
                }
            }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                searching = false
                if (!inPlayer && resolveTask == null) {
                    showChoices()
                    advance()
                    if (result.isFailure) message("Providers did not respond. Check settings and try again.")
                }
            }
        }
    }

    private fun checkLibrary() {
        if (resolveTask != null) return
        reset()
        load("Matching TorBox files…", {
            libraryMatches(title, torBox.library(), settings.getInt("max_resolution", 0))
        }) {
            library = it
            checkedLibrary = true
            showChoices()
        }
    }

    private fun showChoices() {
        screen(title.title, title.subtitle, (currentFocus?.tag as? String)?.takeIf { it.startsWith("stream:") }) {
            note("Looking for ${Edition.label(title)}" + if (rejected > 0) "  ·  $rejected conflicting results hidden" else "")
            if (hasTorBox && !checkedLibrary) action("Check TorBox library") { checkLibrary() }
            if (checkedLibrary) {
                note(if (library.isEmpty()) "No file names matched." else "Possible matches · Check the file name before playing.")
                library.forEachIndexed { i, file ->
                    action("${file.match.label} · ${file.label}", "library:$i") {
                        if (resolveTask == null) {
                            started = android.os.SystemClock.elapsedRealtime()
                            open(file)
                        }
                    }
                }
            }
            if (!checkedLibrary && streams.isEmpty() && !searching) note("No streams matched. Try a different provider or resolution limit.")
            val start = page * 30
            for (index in start until minOf(start + 30, streams.size)) {
                val entry = streams[index]
                val kind = if (entry.url == null) "TorBox" else "Direct"
                val display = entry.fileName.ifBlank { entry.label }
                action("${entry.match.label} · $display  ·  ${entry.provider}  ·  $kind", "stream:$index") {
                    if (resolveTask == null) {
                        attempt = null
                        started = android.os.SystemClock.elapsedRealtime()
                        open(entry)
                    }
                }
            }
            if (start + 30 < streams.size) action("More sources") { page++; showChoices() }
            if (page > 0) action("Previous sources") { page--; showChoices() }
            action("Search again") { search(false) }
            action("Back") { finish() }
        }
        if (searching) message("Finding more sources…")
    }

    private fun advance() {
        val plan = attempt ?: return
        if (!foreground || inPlayer || resolveTask != null || isFinishing) return
        val available = if (preferFast) streams else streams.sortedBy { providerOrder.indexOf(it.providerId) }
        if (savedPack != null && searching && available.none { it.match == Match.PACK }) return
        val ordered = available.sortedByDescending { it.match == Match.PACK }
        val eligible = if (preferFast || !searching) ordered else ordered.filter { it.match == Match.PACK || it.providerId == providerOrder.firstOrNull() }
        val next = plan.next(eligible, hasTorBox)
        if (next != null) open(next)
        else if (!searching || !plan.canAdvance) {
            attempt = null
            message(if (streams.any { it.match == Match.UNKNOWN }) "Check the edition and select a file manually."
                else "Autoplay found no working source. Choose a source or check TorBox.")
        }
    }

    private fun open(entry: StreamChoice) {
        if (entry.url == null && !hasTorBox) {
            message("Connect TorBox in Settings to play this source.")
            return
        }
        val automatic = attempt != null
        message("Opening ${entry.provider}…")
        val token = generation
        resolveTask = workers.submit {
            val url = entry.url ?: entry.libraryFile?.let { (torrent, file) ->
                runCatching { torBox.fileUrl(torrent, file) }.getOrNull()
            } ?: entry.magnet?.let {
                runCatching { torBox.resolve(it, title, automatic && strict, entry.match == Match.PACK) }.getOrNull()
            }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                resolveTask = null
                if (!foreground) {
                    attempt = null
                    message("Opening stopped. Choose a source.")
                    return@runOnUiThread
                }
                if (url == null) {
                    showChoices()
                    message("Cached file unavailable. Choose another source.")
                    advance()
                    return@runOnUiThread
                }
                inPlayer = true
                val plan = attempt
                val fallback = plan != null && plan.canAdvance && (searching || streams.any { plan.available(it, hasTorBox) })
                val request = playbackIntent(title.title, title.subtitle, url, tracking = title)
                    .carryDiscovery(intent)
                    .putExtra("allow_next", fallback)
                    .putExtra("hls", entry.hls)
                    .putExtra("pack_hash", memory.packHash(entry))
                    .putExtra("source_hash", memory.fingerprint(entry))
                    .putExtra("started_at", started)
                startActivityForResult(request, PLAYER)
            }
        }
    }

    @Deprecated("Fire TV activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PLAYER || !inPlayer) return
        inPlayer = false
        if (resultCode != PreviewActivity.NEXT_SOURCE) attempt = null
        showChoices()
    }

    companion object {
        private const val PLAYER = 51
        fun intent(context: Context, title: PlaybackTitle, manual: Boolean = false) =
            Intent(context, TitleSourcesActivity::class.java).apply {
                putExtra("title", title.title)
                putExtra("subtitle", title.subtitle)
                putExtra("imdb_id", title.imdbId)
                putExtra("media_type", title.providerType)
                if (title.season != null) putExtra("season", title.season)
                if (title.episode != null) putExtra("episode", title.episode)
                if (title.progressPercent != null) putExtra("resume_percent", title.progressPercent)
                title.releaseYear?.let { putExtra("release_year", it) }
                putExtra("manual", manual)
            }
    }
}
