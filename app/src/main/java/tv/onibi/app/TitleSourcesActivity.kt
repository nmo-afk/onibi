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
    private var timings = SourceTimings()
    private var videos = emptyList<ProviderVideo>()
    private var libraryBusy = false
    private var catalogBusy = false
    private var extraTask: java.util.concurrent.Future<*>? = null
    private var libraryTask: java.util.concurrent.Future<*>? = null
    private var suppressed = false
    private val subscription by lazy { xtream() }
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
            intent.getIntExtra("release_year", 0).takeIf { it in 1900..2100 }).fromRequest(intent)
        if (!AnimeBinding.permits(this,title) || title.released == false) {
            screen(title.title,"This episode needs a current mapping and release date.") { action("Back") { finish() } }
            return
        }
        val preferAutoplay = !intent.getBooleanExtra("manual", false) && (!series || title.released == true) && title.anime==null &&
            settings.getBoolean(if (series) "autoplay_episode" else "autoplay_movie", false)
        val local = LocalProgress(this).resume(title)
        title = title.copy(progressPercent = local)
        if (local != null && savedInstanceState == null) {
            screen(title.title, title.subtitle) {
                action("Resume on this device · ${local.toInt()}%") {
                    title = title.copy(progressPercent = local)
                    search(preferAutoplay)
                }
                action("Start from beginning") { title = title.copy(progressPercent = null); search(preferAutoplay) }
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
        if (!inPlayer && (cancelRequest() || searching || libraryBusy || catalogBusy || resolveTask != null || attempt != null)) {
            reset()
            message("Search stopped. Select Search again to retry.")
        }
        super.onStop()
    }

    private fun reset() {
        generation++
        searchTask?.cancel(true)
        extraTask?.cancel(true)
        libraryTask?.cancel(true)
        libraryBusy = false
        catalogBusy = false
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
        timings = SourceTimings()
        suppressed = false
        videos = emptyList()
        streams.clear()
        rejected = 0
        strict = settings.getBoolean("strict_edition", false)
        savedPack = memory.pack(title)
        library = emptyList()
        checkedLibrary = false
        page = 0
        started = android.os.SystemClock.elapsedRealtime()
        suppressed = TorBoxRequests(this).blocked()
        hasTorBox = torBox.connected && !suppressed
        val providers = SourceProviders(this).read()
        providerOrder = providers.filter { it.enabled }.map { it.id }
        preferFast = settings.getBoolean("fast_provider", false)
        val token = generation
        subscription?.let { a ->
            extraTask = workers.submit {
                val data = runCatching { ProviderCatalog(applicationContext,a).query(title.series,target=title) }.getOrDefault(emptyList())
                runOnUiThread {
                    if (token == generation && !isFinishing && !inPlayer && resolveTask == null) {
                        videos = data.take(30)
                        if (videos.isNotEmpty()) timings.offer()
                        showChoices()
                    }
                }
            }
        }
        if (providerOrder.isEmpty()) {
            showChoices()
            return
        }
        screen(title.title, title.subtitle) {
            action("Search again") { search(autoplay) }
            action("Back") { finish() }
        }
        message("Finding sources…")
        if (autoplay) attempt = SourceAttempt(settings.getBoolean("autoplay_fallback", false))
        searching = true
        val preferred = memory.preferred(title)
        val languages = getSharedPreferences("track_defaults",MODE_PRIVATE).getString("audio","").orEmpty()
            .split(",").map { it.trim().lowercase().substringBefore("-") }.filter { it.isNotBlank() }
        searchTask = workers.submit {
            val result = runCatching {
                StreamSources(providers).search(title, settings.getInt("max_resolution", 0)) { batch ->
                    val checked = batch.map { choice ->
                        val saved = savedPack != null && memory.packHash(choice) == savedPack
                        choice.copy(match = Edition.evaluate(title, "${choice.fileName} ${choice.label}", strict, saved))
                    }
                    val ranked = checked.filterNot { it.match.blocked }
                        .sortedBy { languages.indexOf(it.language?.lowercase()?.substringBefore("-").orEmpty()).takeIf { n -> n>=0 } ?: Int.MAX_VALUE }
                        .sortedByDescending {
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
                        if (ranked.isNotEmpty()) timings.offer()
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
        if (resolveTask != null || libraryBusy || catalogBusy || inPlayer) return
        attempt = null
        val token = generation
        libraryBusy = true
        message("Matching TorBox files…")
        libraryTask = workers.submit {
            val result = runCatching { libraryMatches(title, torBox.library(), settings.getInt("max_resolution",0)) }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                libraryBusy = false
                library = result.getOrDefault(emptyList())
                checkedLibrary = result.isSuccess
                if (library.isNotEmpty()) timings.offer()
                if (result.exceptionOrNull() is TorBoxCooldown) suppressed = true
                if (!inPlayer && resolveTask == null) {
                    showChoices()
                    if (result.isFailure) message(result.exceptionOrNull()?.message ?: "Library unavailable.")
                }
            }
        }
    }

    private fun selectVideo(video: ProviderVideo) {
        if (catalogBusy || libraryBusy || resolveTask != null) return
        val a = subscription ?: return
        attempt = null
        val token = generation
        catalogBusy = true
        message("Checking provider episode…")
        extraTask = workers.submit {
            val candidates = runCatching {
                if (video.series) ProviderCatalog(applicationContext,a).episodes(video)
                    .filter { it.season == title.season && it.episode == title.episode }
                else listOf(video)
            }.getOrDefault(emptyList())
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                catalogBusy = false
                if (!foreground || inPlayer || resolveTask != null) return@runOnUiThread
                showChoices()
                if (candidates.isEmpty()) {
                    message("No corresponding provider episode. Browse the provider library manually.")
                    return@runOnUiThread
                }
                android.app.AlertDialog.Builder(this).setTitle("Confirm ${Edition.label(title)} · ${video.label}")
                    .setItems(candidates.map { "Play · ${it.label}" }.toTypedArray()) { _,i ->
                        val item = candidates[i]
                        if (Edition.evaluate(title.copy(lookupSeason=null,lookupEpisode=null),video.label+" "+item.name).blocked) {
                            message("This file conflicts with the selected edition.")
                        } else open(StreamChoice("Xtream",item.label,null,null,null,video=item,match=Match.UNKNOWN))
                    }.setNegativeButton("Cancel",null).show()
            }
        }
    }

    private fun manual(choice: StreamChoice) {
        if (resolveTask != null || catalogBusy || libraryBusy || choice.pending) return
        attempt = null
        if (choice.match != Match.UNKNOWN) open(choice)
        else android.app.AlertDialog.Builder(this).setTitle("Check ${Edition.label(title)}")
            .setMessage(choice.fileName.ifBlank { choice.label })
            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).setPositiveButton("Use this file") { _,_ -> open(choice) }.show()
    }

    private fun showChoices() {
        if (catalogBusy || libraryBusy) return
        screen(title.title, title.subtitle, (currentFocus?.tag as? String)?.takeUnless { it == "Search again" }) {
            val episode = if (!title.series) "" else "  ·  S${title.season} E${title.episode}" +
                (title.lookupEpisode?.let { "  ·  Provider S${title.lookupSeason} E$it" } ?: "")
            note("Looking for ${Edition.label(title)}$episode" + if (rejected > 0) "  ·  $rejected conflicting results hidden" else "")
            if (hasTorBox && !checkedLibrary && !suppressed)
                action(if (libraryBusy) "Checking TorBox…" else "Check TorBox library","cloud") { checkLibrary() }
            if (suppressed) note("TorBox is limiting requests. Wait before searching again.")
            if (videos.isNotEmpty()) note("Saved provider catalogue · Confirm before playback")
            for (video in videos) action("Xtream  ·  ${video.label}","xtream:${video.id}") { selectVideo(video) }
            if (subscription != null) action("Browse provider library") {
                attempt = null
                startActivity(Intent(this@TitleSourcesActivity,VideoLibrary::class.java))
            }
            if (providerOrder.isEmpty()) action("Set up stream providers") {
                startActivity(Intent(this@TitleSourcesActivity, SourceProvidersActivity::class.java))
            }
            if (checkedLibrary) {
                note(if (library.isEmpty()) "No file names matched." else "Possible matches · Check the file name before playing.")
                library.forEachIndexed { i, file ->
                    action("${file.match.label} · ${file.label}", "library:$i") {
                        if (resolveTask == null) {
                            manual(file)
                        }
                    }
                }
            }
            if (!checkedLibrary && streams.isEmpty() && !searching) note("No streams matched. Try a different provider or resolution limit.")
            val start = page * 30
            for (index in start until minOf(start + 30, streams.size)) {
                val entry = streams[index]
                val kind = if (entry.pending) "Unavailable" else if (entry.url == null) "TorBox" else "Direct"
                val display = entry.fileName.ifBlank { entry.label }
                val suffix = listOfNotNull(entry.resolution?.let { "${it}p" },entry.language,
                    entry.fileIndex?.let { "File ${it+1}" },entry.bytes?.let { "${it/1048576} MB" }).joinToString(" · ")
                action("${entry.match.label} · $display  ·  ${entry.provider}  ·  $kind  $suffix",
                    "stream:${memory.fingerprint(entry)}") { manual(entry) }
            }
            if (start + 30 < streams.size) action("More sources") { page++; showChoices() }
            if (page > 0) action("Previous sources") { page--; showChoices() }
            action("Search again") { search(false) }
            action("Back") { finish() }
        }
        if (searching) message("Finding more sources…")
        else if (title.series && title.released==null) message("Air date unconfirmed. Select a source manually.")
    }

    private fun advance() {
        val plan = attempt ?: return
        if (!foreground || inPlayer || resolveTask != null || isFinishing) return
        val available = if (preferFast) streams else streams.sortedBy { providerOrder.indexOf(it.providerId) }
        if (savedPack != null && searching && available.none { it.match == Match.PACK }) return
        val ordered = available.sortedByDescending { it.match == Match.PACK }
        val eligible = if (preferFast || !searching) ordered else ordered.filter { it.match == Match.PACK || it.providerId == providerOrder.firstOrNull() }
        val cap = settings.getInt("max_resolution",0)
        val next = plan.next(eligible.filter { cap == 0 || it.resolution != null }, hasTorBox)
        if (next != null) open(next)
        else if (!searching || !plan.canAdvance) {
            attempt = null
            message(if (streams.any { it.match == Match.UNKNOWN }) "Check the edition and select a file manually."
                else "Autoplay found no working source. Choose a source or check TorBox.")
        }
    }

    private fun open(entry: StreamChoice) {
        if (inPlayer || resolveTask != null || !foreground || !AnimeBinding.permits(this,title)) return
        if (entry.url == null && entry.video == null && (suppressed || !hasTorBox)) {
            message(if (suppressed) "TorBox requested a pause. Try later." else "Connect TorBox in Settings to play this source.")
            return
        }
        val automatic = attempt != null
        timings.select(automatic)
        if (!automatic) started = android.os.SystemClock.elapsedRealtime()
        message("Opening ${entry.provider}…")
        val token = generation
        resolveTask = workers.submit {
            val result = runCatching {
                entry.video?.let { v -> subscription?.let { v.url(it) } } ?: entry.url ?: entry.libraryFile?.let { (torrent, file) ->
                    torBox.fileUrl(torrent, file)
                } ?: entry.magnet?.let {
                    torBox.resolve(it, title, automatic && (strict || Edition.ambiguous(title) || entry.match==Match.CHECKED), entry.match == Match.PACK, entry)
                }
            }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                resolveTask = null
                if (!foreground) {
                    attempt = null
                    message("Opening stopped. Choose a source.")
                    return@runOnUiThread
                }
                val failure = result.exceptionOrNull()
                if (failure is TorBoxCooldown) {
                    suppressed = true
                    reset()
                    showChoices()
                    message(failure.message.orEmpty())
                    return@runOnUiThread
                }
                val url = result.getOrNull()
                if (url == null) {
                    if (failure != null || entry.url==null) attempt = null
                    showChoices()
                    message(if (failure is ServiceError) failure.message.orEmpty() else "No single matching cached file. Check the library or choose another source.")
                    advance()
                    return@runOnUiThread
                }
                inPlayer = true
                val plan = attempt
                val fallback = entry.url!=null && plan != null && plan.canAdvance && (searching || streams.any { plan.available(it, hasTorBox) })
                val request = playbackIntent(title.title, title.subtitle, url, tracking = title)
                    .carryDiscovery(intent)
                    .putExtra("allow_next", fallback)
                    .putExtra("torbox_playback",entry.url==null && entry.video==null)
                    .putExtra("hls", entry.hls)
                    .putExtra("pack_hash", memory.packHash(entry))
                    .putExtra("source_hash", memory.fingerprint(entry))
                    .putExtra("started_at", started)
                timings.attach(request)
                startActivityForResult(request, PLAYER)
            }
        }
    }

    @Deprecated("Fire TV activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PLAYER || !inPlayer) return
        inPlayer = false
        val next = data?.getStringExtra("continue_episode")?.let { runCatching { org.json.JSONObject(it).decodeTitle() }.getOrNull() }
        if (next!=null && next.imdbId==title.imdbId && next.released==true && AnimeBinding.permits(this,next)) {
            reset()
            startActivity(Companion.intent(this,next,manual=next.anime!=null).carryDiscovery(intent))
            finish()
            return
        }
        if (data?.getBooleanExtra("rate_limited",false)==true) suppressed=true
        if (resultCode != PreviewActivity.NEXT_SOURCE) attempt = null
        val resume = data?.getDoubleExtra("switch_progress",0.0)?.takeIf { it in 0.01..94.99 }
        if (resume != null) title = title.copy(progressPercent=resume)
        else if (resultCode!=PreviewActivity.NEXT_SOURCE) title = title.copy(progressPercent=LocalProgress(this).read(title))
        showChoices()
    }

    companion object {
        private const val PLAYER = 51
        fun intent(context: Context, title: PlaybackTitle, manual: Boolean = false) =
            Intent(context, TitleSourcesActivity::class.java).apply {
                copyIdentity(title)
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
