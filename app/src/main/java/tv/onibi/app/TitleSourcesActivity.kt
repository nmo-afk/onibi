package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.os.Bundle

internal class TitleSourcesActivity : ServiceScreen() {
    private val settings by lazy { getSharedPreferences("onibi_settings", Context.MODE_PRIVATE) }
    private val torBox by lazy { TorBoxClient(this) }
    private val animeProgress by lazy { AnimeProgress(applicationContext) }
    private var animeResume: Double? = null
    private lateinit var title: PlaybackTitle
    // Keep the English AniList display name out of canonical Trakt and provider IDs.
    private val heading get() = title.animeName ?: title.title
    private val caption get() = if (title.animeName==null) title.subtitle else
        listOfNotNull(if (title.animeEpisode) "AniList episode ${title.absolute}" else "Anime film",
            intent.getStringExtra("anime_episode_label")?.cleanLabel(140)).joinToString("  ·  ")
    private fun animeAutoplay(manual: Boolean) = AnimeSources.autoplay(title,
        settings.getBoolean("autoplay_anime",settings.getBoolean("autoplay_episode",true)),manual)
    private val audioName get() = if (ranking.requiredAudio=="ja") "Japanese audio" else "English dub"
    private var preferredAudioOnly = false
    private val streams = mutableListOf<StreamChoice>()
    private val positions = mutableMapOf<String,Int>()
    private fun indexResults() {
        positions.clear()
        streams.forEachIndexed { i, choice -> positions[choice.resultKey]=i }
    }
    private val memory by lazy { SourceMemory(this) }
    private lateinit var ranking: PlaybackRanking
    private var sort = SourceSort.RECOMMENDED
    private val failures = linkedMapOf<String,String>()
    private var playingKey: String? = null
    private var lastFailure: String? = null
    private val workers = java.util.concurrent.Executors.newFixedThreadPool(2)
    private var searchTask: java.util.concurrent.Future<*>? = null
    private var resolveTask: java.util.concurrent.Future<*>? = null
    private var detailRequests: RequestGroup? = null
    private var generation = 0
    private var attempt: SourceAttempt? = null
    private var fallbackOnly = false
    private var inPlayer = false
    private var foreground = false
    private var timings = SourceTimings()
    private var videos = emptyList<ProviderVideo>()
    private var libraryBusy = false
    private var catalogBusy = false
    private var extraTask: java.util.concurrent.Future<*>? = null
    private var libraryTask: java.util.concurrent.Future<*>? = null
    private var suppressed = false
    private var subscription: XtreamAccount? = null
    private val registry by lazy { SourceRegistry(applicationContext) }
    private var origins = emptyList<Origin>()
    private var aniListMal: Int? = null
    private val completed = linkedMapOf<String,DiscoveryState>()
    private var revisit = false
    private var accountKey: String? = null
    private var animeViewer: String? = null
    private fun currentViewer() = accountKey==TraktClient(this).connectionKey() &&
        (title.anime==null || animeViewer==AniListClient(this).connectionKey())
    private fun stillValid() = if (title.animeOnly) {
        title.imdbId.isEmpty() && title.anime!=null && title.released!=false && title.mapping==null &&
            (title.absolute==null || title.absolute in 1..10000)
    } else AnimeBinding.permits(this,title)
    private var searched = false
    private var started = 0L
    private var searching = false
    private var page = 0
    private var quality: String? = null
    private var includeOtherQualities=false
    private lateinit var limits: SourceLimits

    private fun android.widget.LinearLayout.qualityOverride() {
        val min=limits.minimum
        if (min<=0) return
        val hidden=streams.count { !limits.visible(it) }
        val label=if (includeOtherQualities) "Return to ${min}p minimum"
            else "Include lower and unknown quality  ·  Manual only"+if (hidden>0) "  ·  $hidden hidden" else ""
        action(label,"quality_override") {
            attempt=null
            includeOtherQualities=!includeOtherQualities
            quality=null
            page=0
            showChoices()
        }
    }
    private var showOnlyAvailable = false
    // Several workers can finish together. Keep one pending repaint without delaying verified playback.
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var repaintQueued = false
    private val repaint = Runnable {
        repaintQueued=false
        if (searching && foreground && !isFinishing && !inPlayer && resolveTask==null &&
            !libraryBusy && !catalogBusy) showChoices()
    }
    private fun tier(s: StreamChoice): String = when (s.resolution ?: 0) {
        in 2160..Int.MAX_VALUE -> "4K+"
        in 1440..2159 -> "1440p"
        in 1080..1439 -> "1080p"
        in 720..1079 -> "720p"
        in 1..719 -> "SD"
        else -> "Other"
    }
    private val levels = listOf("4K+","1440p","1080p","720p","SD","Other")
    private fun filters() {
        attempt = null
        val sorts = SourceSort.values()
        val byAudio = if (ranking.requiredAudio!=null) listOf(if (preferredAudioOnly) "Show all audio" else "$audioName only") else emptyList()
        val labels = listOf("All resolutions") + levels + sorts.map { "Sort  ·  ${it.label}" } +
            byAudio + if (showOnlyAvailable) "Include unavailable sources" else "Hide unavailable sources"
        android.app.AlertDialog.Builder(this).setTitle("Filter results").setOnKeyListener(RemoteGuard())
            .setItems(labels.toTypedArray()) { _,index ->
                if (index == labels.lastIndex) showOnlyAvailable = !showOnlyAvailable
                else if (byAudio.isNotEmpty() && index==labels.lastIndex-1) preferredAudioOnly = !preferredAudioOnly
                else if (index>levels.size) sort = sorts[index-levels.size-1]
                else quality = levels.getOrNull(index - 1)
                page = 0
                showChoices()
            }.setNegativeButton("Cancel",null).show()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN &&
            event.keyCode in listOf(android.view.KeyEvent.KEYCODE_DPAD_DOWN,android.view.KeyEvent.KEYCODE_DPAD_UP,
                android.view.KeyEvent.KEYCODE_DPAD_CENTER,android.view.KeyEvent.KEYCODE_ENTER) && resolveTask == null)
            attempt = null
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        val resolving = resolveTask != null || libraryBusy || catalogBusy
        reset()
        if (resolving && ::title.isInitialized) {
            showChoices()
            message("Stopped. Choose a source or search again.")
        } else finish()
    }
    private var providerOrder = emptyList<String>()
    private var preferFast = false
    // Non-null while the source picker is showing only this account's TorBox files.
    // Constructing adapters does no network I/O. They are submitted in separate batches.
    private var pendingScrapers: List<Adapter>? = null
    private var libraryOwner: String? = null
    private var checkedLibrary = false
    private var hasTorBox = false
    private var rejected = 0
    private var strict = false
    private var savedPack: SeasonPack? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val name = intent.getStringExtra("title").orEmpty()
        // Only an explicit Change source from the shortcut can request a new manual search.
        val change = savedInstanceState==null && intent.hasExtra("switch_progress")
        val place = switchPosition(intent.getDoubleExtra("switch_progress",0.0))
        if (intent.hasExtra("anime_only")) {
            val id = intent.getIntExtra("anime_only",0)
            val n = intent.getIntExtra("anime_number",-1)
            if (name.isBlank() || id<=0 || n !in 0..10000) return finish()
            if (intent.hasExtra("anime_scope") && intent.getStringExtra("anime_scope")!=animeProgress.scope) return finish()
            val released = intent.getBooleanExtra("anilist_released",false) &&
                intent.getStringExtra("anime_scope")==animeProgress.scope
            title = PlaybackTitle(name,if (n==0) "Anime film" else "AniList episode $n","",
                anime=id,absolute=n.takeIf { it>0 },animeOnly=true,animeName=name,
                released=true.takeIf { released },releaseYear=intent.getIntExtra("release_year",0).takeIf { it in 1900..2200 },
                animeAlias=intent.getStringExtra("search_alias")?.cleanLabel(180)?.takeIf { it.isNotBlank() })
            accountKey = TraktClient(this).connectionKey()
            animeViewer = AniListClient(this).connectionKey()
            aniListMal = intent.getIntExtra("search_mal",0).takeIf { it>0 }
            val auto = animeAutoplay(intent.getBooleanExtra("manual",true))
            if (change && released) {
                animeResume=place
                search(false)
            } else if (savedInstanceState==null && released) {
                screen(name,title.subtitle) { note("Checking local progress…") }
                load("Checking your place…",{ animeProgress.read(id)[n.coerceAtLeast(1)]?.percent }) { resume ->
                    if (!currentViewer()) return@load finish()
                    if (resume==null) search(auto)
                    else screen(name,caption) {
                        action("Resume verified files  ·  ${resume.toInt()}%") { animeResume=resume; search(auto) }
                        action("Start from beginning") { animeResume=null; search(auto) }
                    }
                }
            } else if (savedInstanceState==null) search(false)
            else {
                searched=true
                inPlayer=savedInstanceState.getBoolean("awaiting_player",false)
                refreshOrigins()
                showChoices()
            }
            return
        }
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
        if (title.anime!=null && title.mapping!=null) {
            title = title.copy(animeAlias=intent.getStringExtra("search_alias")?.cleanLabel(180)?.takeIf { it.isNotBlank() },
                animeName=intent.getStringExtra("search_anime")?.cleanLabel(220)?.takeIf { it.isNotBlank() },
                animeYear=intent.getIntExtra("anime_year",0).takeIf { it in 1900..2200 },
                animeFilm=intent.getBooleanExtra("anime_film",false).takeIf { intent.hasExtra("anime_film") },
                malId=intent.getIntExtra("search_mal",0).takeIf { it>0 })
            aniListMal = title.malId
        }
        if (!stillValid() || title.released == false) {
            screen(title.title,"This episode needs a current mapping and release date.") { action("Back") { finish() } }
            return
        }
        accountKey = TraktClient(this).connectionKey()
        if (title.anime!=null) animeViewer = AniListClient(this).connectionKey()
        val key = if (series) "autoplay_episode" else "autoplay_movie"
        val configured = if (settings.contains(key)) settings.getBoolean(key,false) else null
        val manual = intent.getBooleanExtra("manual",false)
        val preferAutoplay = if (title.anime!=null) animeAutoplay(manual)
            else PlayDefaults.autoplay(series,configured,manual,title.released,true)
        if (change) {
            title=title.copy(progressPercent=place)
            return search(false)
        }
        val local = LocalProgress(this).resume(title)
        title = title.copy(progressPercent = local)
        if (savedInstanceState!=null && savedInstanceState.getBoolean("has_searched",false)) {
            // Recreating a screen must never repeat a provider search or a TorBox library request.
            searched = true
            inPlayer = savedInstanceState.getBoolean("awaiting_player",false)
            refreshOrigins()
            showChoices()
            message("Choose Search again to refresh sources.")
            return
        }
        if (local != null) {
            screen(heading, caption) {
                action("Resume on this device · ${local.toInt()}%") {
                    title = title.copy(progressPercent = local)
                    search(preferAutoplay)
                }
                action("Start from beginning") { title = title.copy(progressPercent = null); search(preferAutoplay) }
            }
        } else search(preferAutoplay && savedInstanceState == null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("has_searched",searched)
        outState.putBoolean("awaiting_player",inPlayer)
        super.onSaveInstanceState(outState)
    }

    private fun refreshOrigins() {
        limits=SourceLimits.read(settings)
        pendingScrapers = null
        libraryOwner = null
        providerOrder = emptyList()
        ranking = PlaybackRanking(applicationContext,title,memory)
        lastFailure = null
        failures.clear()
        suppressed = TorBoxRequests(this).blocked()
        libraryOwner = torBox.owner
        hasTorBox = libraryOwner != null && !suppressed
        checkedLibrary = false
        if (title.animeOnly) {
            title = AnimeIdentifiers(applicationContext).project(title.copy(malId=aniListMal,kitsuId=null))
            strict=true
            savedPack=memory.preference(title)
            origins = registry.entries().filter { AnimeSources.supports(it,title) }
            return
        }
        subscription = xtream()
        strict = settings.getBoolean("strict_edition",true)
        savedPack = memory.preference(title)
        if (title.anime!=null) title = AnimeIdentifiers(applicationContext)
            .project(title.copy(malId=aniListMal,kitsuId=null))
        origins = registry.entries()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (revisit && searched && !inPlayer) {
            revisit = false
            reset()
            streams.clear()
            positions.clear()
            videos = emptyList()
            completed.clear()
            refreshOrigins()
            showChoices()
            message("Sources updated. Choose Search again to find matches.")
        } else if (::title.isInitialized && !inPlayer && attempt != null) advance()
    }

    override fun onPause() {
        foreground = false
        super.onPause()
    }

    override fun onStop() {
        if (!inPlayer && (cancelRequest() || searching || libraryBusy || catalogBusy || resolveTask != null || attempt != null)) {
            reset()
            if (searched && !isFinishing) showChoices()
            message("Search stopped. Select Search again to retry.")
        }
        super.onStop()
    }

    private fun reset() {
        main.removeCallbacks(repaint)
        repaintQueued=false
        generation++
        searchTask?.cancel(true)
        extraTask?.cancel(true)
        libraryTask?.cancel(true)
        libraryBusy = false
        catalogBusy = false
        resolveTask?.cancel(true)
        detailRequests?.cancel()
        detailRequests = null
        resolveTask = null
        attempt = null
        fallbackOnly = false
        searching = false
    }

    override fun onDestroy() {
        reset()
        workers.shutdownNow()
        super.onDestroy()
    }

    private fun retryable(p: Origin): Boolean =
        (p.kind==SourceKind.INDEX || p.kind==SourceKind.SITE || p.kind==SourceKind.MANIFEST) &&
            (completed[p.key]==DiscoveryState.FAILED || completed[p.key]==DiscoveryState.TIMEOUT)

    private fun search(autoplay: Boolean,remainingOnly: Boolean=false,retryKey: String?=null) {
        if (searching || libraryBusy || catalogBusy || resolveTask!=null || inPlayer) return
        val waiting = if (remainingOnly) origins.filter {
            if (retryKey!=null) it.key==retryKey && retryable(it)
            else (it.kind==SourceKind.INDEX || it.kind==SourceKind.SITE) && completed[it.key]==DiscoveryState.QUEUED
        }.map { it.key }.toSet() else emptySet()
        if (remainingOnly && (waiting.isEmpty() || pendingScrapers!=null)) return
        reset()
        if (!stillValid() || !currentViewer()) {
            message("Account or edition changed. Reopen the title.")
            return
        }
        searched = true
        if (!remainingOnly) timings = SourceTimings()
        started = android.os.SystemClock.elapsedRealtime()
        if (!remainingOnly) {
            videos = emptyList()
            streams.clear()
            positions.clear()
            completed.clear()
            rejected = 0
            page = 0
            quality = null
            showOnlyAvailable = false
            preferredAudioOnly = false
            includeOtherQualities=false
            refreshOrigins()
            for (origin in origins) if (origin.enabled && origin.state!=DiscoveryState.SETUP &&
                origin.index?.format?.accepts(VideoCategory.of(title))!=false &&
                origin.site?.supports(title)!=false && !registry.permitted(origin,title))
                completed[origin.key] = DiscoveryState.RESTRICTED
        }
        val winner = if (remainingOnly || title.animeOnly || registry.explicitOrder) null else memory.preferredProvider(title)
        val preferred = when {
            remainingOnly -> origins.filter { it.key in waiting }
            winner!=null -> origins.partition { opaque(it.key)==winner }.let { (first,rest) -> first+rest }
            else -> origins
        }
        val selected=if (registry.explicitOrder) preferred else defaultOrigins(preferred)
        ranking.prioritySources=selected.takeWhile { it.isTorrentio }.mapTo(mutableSetOf()) { it.key }
        val jobs = registry.plan(selected,title,settings.getInt("max_resolution",0),strict,memory,savedPack)
        if (remainingOnly) {
            jobs.forEach { completed.remove(it.key) }
            discover(jobs)
            return
        }
        preferFast = settings.getBoolean("fast_provider",false)
        val cloud = selected.singleOrNull { it.kind==SourceKind.CLOUD && it.enabled && registry.permitted(it,title) }
        val first = TorBoxFirst(jobs,cloud?.state,autoplay)
        if (first.showLibrary) pendingScrapers = first.remaining
        providerOrder = first.initial.map { it.key }
        if (autoplay && first.initial.isNotEmpty())
            attempt = SourceAttempt(settings.getBoolean("autoplay_fallback",false),settings.getInt("direct_attempts",4))
        discover(first.initial)
    }

    private fun runScrapers(automatic: Boolean = false) {
        val next = pendingScrapers ?: return
        if (next.isEmpty() || !foreground || searching || libraryBusy || catalogBusy ||
            resolveTask!=null || inPlayer || isFinishing) return
        if (!stillValid() || !currentViewer() || libraryOwner!=torBox.owner) {
            attempt = null
            message("Account or edition changed. Reopen this title.")
            return
        }
        if (!automatic) attempt = null
        // Consume once, retaining the library choices and diagnostics. Neither an
        // expansion nor a retry submits the TorBox adapter again.
        pendingScrapers = null
        providerOrder = next.map { it.key }
        page = 0
        quality = null
        showOnlyAvailable = false
        preferredAudioOnly = false
        discover(next)
    }

    private fun discover(jobs: List<Adapter>) {
        if (jobs.isEmpty()) {
            attempt = null
            showChoices()
            return
        }
        main.removeCallbacks(repaint)
        repaintQueued = false
        searching = true
        showChoices()
        val token = ++generation
        val ranker = ranking
        val connected = hasTorBox
        val budget=if (jobs.all { it.key==SourceRegistry.CLOUD }) 20 else limits.seconds
        searchTask = workers.submit {
            val result = runCatching {
                Discovery.run(jobs,budget) { key,batch ->
                    val ordered = ranker.order(batch.offers,emptyMap(),SourceSort.RECOMMENDED,emptySet(),connected)
                    runOnUiThread {
                        if (token!=generation || isFinishing || inPlayer) return@runOnUiThread
                        if (key==SourceRegistry.CLOUD && (!currentViewer() || !stillValid() ||
                            libraryOwner!=torBox.owner || ordered.any { it.owner!=libraryOwner })) {
                            reset()
                            showChoices()
                            message("Account or edition changed. Reopen this title.")
                            return@runOnUiThread
                        }
                        accept(key,batch.copy(offers=ordered))
                        // Never advance on a partial callback from the library batch.
                        if (pendingScrapers!=null) return@runOnUiThread
                        if (resolveTask==null && !libraryBusy && !catalogBusy) {
                            if (!repaintQueued) {
                                repaintQueued=true
                                main.postDelayed(repaint,160L)
                            }
                            advance()
                        }
                    }
                }
            }
            runOnUiThread {
                if (token!=generation || isFinishing || inPlayer) return@runOnUiThread
                searching = false
                if (resolveTask==null && !libraryBusy && !catalogBusy) {
                    showChoices()
                    if (result.isFailure) { attempt=null; message("Search interrupted. Choose Search again.") }
                    else advance()
                }
            }
        }
    }

    private fun accept(key: String,result: SourceResult) {
        completed[key] = result.state
        registry.record(key,result.state)
        rejected += result.excluded
        if (key==SourceRegistry.CLOUD) {
            checkedLibrary = result.state!=DiscoveryState.CHECK
            if (result.state==DiscoveryState.PAUSED) { suppressed=true; hasTorBox=false; attempt=null }
        }
        if (key==SourceRegistry.XTREAM) videos = result.browse
        if (result.offers.isNotEmpty() || result.browse.isNotEmpty()) timings.offer()
        if (result.offers.isEmpty()) return
        for (entry in result.offers) {
            val identity = entry.resultKey
            val old = positions[identity]
            if (old==null) {
                positions[identity]=streams.size
                streams.add(entry)
            } else {
                val previous = streams[old]
                // Keep the entire better offer. Never copy an audio claim onto a different match.
                val better = if (entry.verified && previous.verified && entry.match==previous.match &&
                    entry.pending==previous.pending && ranking.audioAllowed(entry)!=ranking.audioAllowed(previous))
                    ranking.audioAllowed(entry) else entry.betterThan(previous,providerOrder)
                if (better) streams[old]=entry
            }
        }
    }

    private fun configure(target: Class<*>) {
        if (resolveTask!=null || libraryBusy || catalogBusy) return
        reset()
        revisit = true
        startActivity(Intent(this,target))
    }

    private fun checkLibrary(allDownloads: Boolean=false) {
        if ((title.animeOnly && title.released!=true) || searching || resolveTask!=null || libraryBusy || catalogBusy || inPlayer || suppressed) return
        attempt = null
        if (!currentViewer() || !stillValid() || libraryOwner!=torBox.owner)
            return message("Account or episode changed. Reopen this title.")
        val job = registry.plan(registry.entries(),title,settings.getInt("max_resolution",0),strict,memory,savedPack,cloudOnly=true,allDownloads=allDownloads)
            .singleOrNull() ?: return message("Check TorBox connection, search settings and cooldown.")
        val token = generation
        libraryBusy = true
        message(if (allDownloads) "Searching saved TorBox downloads…  ·  Back to cancel"
            else "Reading the TorBox library…  ·  Back to cancel")
        libraryTask = workers.submit {
            val result = runCatching { job.discover(RequestGroup()) }.getOrElse {
                SourceResult(if (it is TorBoxCooldown) DiscoveryState.PAUSED else DiscoveryState.FAILED)
            }
            runOnUiThread {
                if (token!=generation || isFinishing) return@runOnUiThread
                libraryBusy = false
                val owner = torBox.owner
                streams.removeAll { it.libraryFile!=null && (it.owner!=owner ||
                    (!allDownloads && it.cloudKind==CloudKind.TORRENT && result.state in
                        setOf(DiscoveryState.FOUND,DiscoveryState.EMPTY,DiscoveryState.FILTERED))) }
                indexResults()
                if (!foreground || !stillValid() || !currentViewer() || libraryOwner!=owner ||
                    result.offers.any { it.owner!=owner }) {
                    if (foreground) {
                        showChoices()
                        message("Account or episode changed. Reopen this title.")
                    }
                    return@runOnUiThread
                }
                accept(job.key,result)
                page = 0
                showChoices()
                if (allDownloads) message("Saved downloads   ·   ${result.state.label}   ·   ${result.offers.size} matches")
            }
        }
    }

    private fun selectVideo(video: ProviderVideo) {
        if (catalogBusy || libraryBusy || resolveTask != null) return
        if (searching) reset()
        val a = subscription ?: return
        if (!currentViewer() || xtream()?.scope!=a.scope) return message("Account changed. Search again.")
        val target = libraryOrder(title,registry.useTvdb(SourceRegistry.XTREAM))
            ?: return message("No TVDB episode. Review the anime order in Xtream settings.")
        attempt = null
        val token = generation
        catalogBusy = true
        message("Checking provider episode…")
        extraTask = workers.submit {
            val result = runCatching {
                if (video.series) ProviderCatalog(applicationContext,a).episodes(video)
                    .filter { it.season == target.season && it.episode == target.episode }
                else listOf(video)
            }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                catalogBusy = false
                if (!foreground || inPlayer || resolveTask != null) return@runOnUiThread
                showChoices()
                val failure = result.exceptionOrNull()
                if (failure!=null || a.scope!=xtream()?.scope || !currentViewer()) {
                    message(when {
                        failure is CatalogueConflict -> failure.message.orEmpty()
                        failure is XtreamError && failure.rateLimited -> "Provider requested a pause. Try later."
                        else -> "Couldn’t verify this provider. Check your connection and catalogue."
                    })
                    return@runOnUiThread
                }
                val candidates = result.getOrNull().orEmpty().map { XtreamEdition.offer(target,a.scope,video,it) }
                if (candidates.isEmpty()) {
                    message("No corresponding provider episode. Browse the provider library manually.")
                    return@runOnUiThread
                }
                android.app.AlertDialog.Builder(this).setTitle("Confirm ${Edition.label(title)} · ${video.label}")
                    .setItems(candidates.map { "Play · ${it.label}" }.toTypedArray()) { _,i ->
                        val item = candidates[i]
                        val cap = settings.getInt("max_resolution",0)
                        if (item.match.blocked) message("This file conflicts with the selected edition.")
                        else if (cap>0 && (item.resolution ?: 0)>cap) message("This file exceeds your resolution limit.")
                        else open(item)
                    }.setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).show()
            }
        }
    }

    private fun inspectRelease(choice: StreamChoice,release: ReleasePage) {
        if (!foreground || inPlayer || !currentViewer() || !stillValid()) return
        if (!hasTorBox || suppressed || TorBoxRequests(this).blocked()) {
            message(if (suppressed || TorBoxRequests(this).blocked()) "TorBox is paused." else "Connect TorBox to use this release.")
            return
        }
        // Stop the metadata fan-out first. One chosen page may provide a hash, never a playback URL.
        reset()
        val token = generation
        val group = RequestGroup()
        detailRequests = group
        message("Reading this release from ${choice.provider}…   ·   Back to cancel")
        resolveTask = workers.submit {
            val result = runCatching { release.inspect(title,choice,group) }
            runOnUiThread {
                if (token!=generation || isFinishing) return@runOnUiThread
                detailRequests = null
                resolveTask = null
                if (!foreground || !currentViewer() || !stillValid()) return@runOnUiThread
                val cap = settings.getInt("max_resolution",0)
                val raw = result.getOrNull().orEmpty()
                val releases = raw.filter { !it.match.blocked && (cap==0 || (it.resolution ?: 0)<=cap) }
                if (releases.isEmpty()) {
                    showChoices()
                    val error = result.exceptionOrNull()
                    message(when {
                        error is CatalogueConflict -> "The release does not match the selected title or episode."
                        error is ServiceError -> error.message.orEmpty()
                        raw.isNotEmpty() -> "The selected release exceeds the quality limit."
                        else -> "Unable to read the selected release."
                    })
                    return@runOnUiThread
                }
                streams.remove(choice)
                indexResults()
                accept(choice.providerId,SourceResult(DiscoveryState.FOUND,releases))
                showChoices()
                if (releases.size==1) manual(releases.single())
                else android.app.AlertDialog.Builder(this@TitleSourcesActivity).setTitle("Choose a release")
                    .setItems(releases.map { it.label }.toTypedArray()) { _,i -> manual(releases[i]) }
                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
            }
        }
    }

    private fun <T> animeRequest(entry: AnimePage,work: (RequestGroup)->T,ready: (T)->Unit) {
        if (resolveTask!=null || inPlayer || !foreground || !currentViewer() || !entry.belongs(title) ||
            !stillValid()) return
        reset()
        val token = generation
        val group = RequestGroup()
        detailRequests = group
        message("Reading ${entry.site.label}…   ·   Back to cancel")
        resolveTask = workers.submit {
            val result = runCatching { work(group) }
            runOnUiThread {
                if (token!=generation || isFinishing) return@runOnUiThread
                detailRequests = null
                resolveTask = null
                if (!foreground || !currentViewer() || !stillValid()) return@runOnUiThread
                showChoices()
                result.onSuccess(ready).onFailure { error ->
                    message(when (error) {
                        is CatalogueConflict -> "This series has a different anime ID. Choose another result."
                        is ProviderAccess -> "The provider requires sign-in or an interactive player."
                        is ProviderPause -> "The site requested a pause. Try later."
                        else -> "The provider did not return a usable page. Choose another source."
                    })
                }
            }
        }
    }

    private fun inspectAnime(entry: AnimePage,name: String) {
        animeRequest(entry,{ group -> entry.inspect(title,group) }) { results ->
            val number = title.absolute
            val selected = if (title.animeEpisode) "$name  ·  AniList $number" else name
            val options = results.map { "${it.label}   ·   ${entry.site.label}" } + "Open title page in browser"
            android.app.AlertDialog.Builder(this).setTitle(selected)
                .setItems(options.toTypedArray()) { _,index ->
                    val destination = results.getOrNull(index)
                    if (destination==null) openSite(entry,entry.titleUrl,"Title page")
                    else episodeOptions(entry,destination)
                }.setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
            if (results.isEmpty()) message("Only the title page was found.")
        }
    }

    private fun episodeOptions(entry: AnimePage,destination: AnimeDestination) {
        android.app.AlertDialog.Builder(this).setTitle("${entry.site.label} · ${destination.label}")
            .setItems(arrayOf("Find a direct video for Onibi","Open episode in browser")) { _,index ->
                if (index==1) openSite(entry,destination.url,destination.label)
                else animeRequest(entry,{ group -> entry.direct(title,destination,group) }) { choices ->
                    val cap = settings.getInt("max_resolution",0)
                    val videos = choices.filter { cap==0 || (it.resolution ?: 0)<=cap }
                    if (videos.isEmpty()) {
                        if (choices.isEmpty()) openSite(entry,destination.url,"No compatible direct video")
                        else message("The episode exceeds your quality limit.")
                    } else {
                        val labels = videos.mapIndexed { i,file -> "Video ${i+1}   ·   ${file.label}   ·   ${tier(file)}" }
                        android.app.AlertDialog.Builder(this).setTitle("Confirm the episode")
                            .setItems(labels.toTypedArray()) { _,i -> open(videos[i]) }
                            .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
                    }
                }
            }.setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
    }

    private fun openSite(entry: AnimePage,url: String,label: String) {
        if (entry.site.address(url)!=url || !entry.belongs(title)) return
        android.app.AlertDialog.Builder(this).setTitle("$label   ·   ${entry.site.label}")
            .setMessage("Open ${entry.site.base} outside Onibi? Website playback needs a browser and will not update your progress.")
            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
            .setPositiveButton("Open website") { _,_ ->
                if (currentViewer() && stillValid()) {
                    val view = Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                    try { startActivity(view) }
                    catch (_: android.content.ActivityNotFoundException) { message("No browser available. Choose another source.") }
                    catch (_: SecurityException) { message("This device cannot open the website.") }
                }
            }.show()
    }

    private fun manual(choice: StreamChoice) {
        if (resolveTask != null || catalogBusy || libraryBusy || choice.pending) return
        attempt = null
        if (choice.animePage!=null) return inspectAnime(choice.animePage,choice.label)
        if (choice.releasePage!=null) return inspectRelease(choice,choice.releasePage)
        if (choice.match==Match.CHECKED || choice.match==Match.PACK) open(choice)
        else android.app.AlertDialog.Builder(this).setTitle("Check ${Edition.label(title)}")
            .setMessage(choice.fileName.ifBlank { choice.label } +
                if (choice.magnet!=null && choice.url==null) "\n\nUse TorBox only if this release is cached. A matching file is required." else "")
            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).setPositiveButton("Use this file") { _,_ -> open(choice) }.show()
    }

    private fun activeTvdb() = origins.any { origin ->
        origin.enabled && origin.kind in setOf(SourceKind.CATALOGUE,SourceKind.JELLYFIN) &&
            origin.state==DiscoveryState.READY && registry.permitted(origin,title) && registry.useTvdb(origin.key)
    }

    private fun recordFailure(key: String?,reason: String) {
        if (key!=null) failures[key]=reason
        lastFailure=reason
        page=0
    }

    // This dialog is suitable for a photo. No titles, free-form file names, provider URLs or account data.
    private fun showDiagnostics() {
        attempt=null
        val cap=settings.getInt("max_resolution",0)
        val rows=mutableListOf<String>()
        rows.add(VideoCategory.of(title).label + if (title.animeOnly) "  ·  AniList numbering" else "  ·  ${title.imdbId}")
        if (ranking.requiredAudio!=null) rows.add("$audioName  ·  ${streams.count { it.verified && ranking.audioAllowed(it) }} verified files labeled")
        if (title.series) rows.add("Episode S${title.season} E${title.episode}  ·  Provider S${title.lookupSeason ?: title.season} E${title.lookupEpisode ?: title.episode}")
        title.anime?.let { id -> rows.add("AniList $id"+title.absolute?.let { "  ·  Episode $it" }.orEmpty()+
            title.malId?.let { "  ·  MAL $it" }.orEmpty()+title.kitsuId?.let { "  ·  Kitsu $it" }.orEmpty()) }
        if (title.tvdbSeason!=null) rows.add("TVDB S${title.tvdbSeason} E${title.tvdbEpisode}")
        rows.add("Scrapers  ·  ${limits.seconds}s   ·   Minimum  " + (if (limits.minimum>0) "${limits.minimum}p" else "Any"))
        rows.add("Limit  " + (if (cap>0) "${cap}p" else "None") +
            "   ·   " + (timings.firstOfferMs?.let { "First result $it ms" } ?: "No results yet"))
        rows.add("${streams.size} results  ·  $rejected conflicts  ·  ${streams.count { ranking.incompatible(it) }} decoder limitations")
        rows.add("${streams.count { it.match==Match.CHECKED || it.match==Match.PACK }} verified  ·  ${streams.count { it.pending }} unavailable")
        if (pendingScrapers!=null) rows.add("TorBox first  ·  Other sources have not been searched")
        if (savedPack!=null) rows.add(if (streams.any { it.match==Match.PACK }) "Season pack matched" else "No verified file from the saved pack yet")
        val tries = if (settings.getBoolean("autoplay_fallback",false)) settings.getInt("direct_attempts",4).coerceIn(2,4) else 1
        rows.add("Automatic selections  ·  TorBox 1  ·  Direct up to $tries")
        rows.add("TorBox  ·  "+when { suppressed -> "Paused"; hasTorBox -> "Connected"; else -> "Disconnected" })
        lastFailure?.let { rows.add("Last failure  ·  $it") }
        for ((state,count) in completed.values.groupingBy { it }.eachCount()) rows.add("$count  ·  ${state.label}")
        val dialog=android.app.AlertDialog.Builder(this).setTitle("Playback details")
            .setItems(rows.toTypedArray(),null).setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
        dialog.window?.setDimAmount(1f)
    }

    private fun showLibrary(files: List<StreamChoice>, scrapers: List<Adapter>) {
        val description = if (title.animeName!=null) "$heading  ·  $caption" else if (title.series) "${Edition.label(title)}   ·   S${title.season} E${title.episode}"
            else Edition.label(title)
        if (searching) {
            screen("TorBox library",description) {
                note("Checking your saved files. Other providers are waiting.")
                action("Cancel library check") {
                    reset()
                    showChoices()
                }
            }
            return
        }
        val state = completed[SourceRegistry.CLOUD]
        val blocked = suppressed || TorBoxRequests(this).blocked()
        val ownerChanged = libraryOwner!=torBox.owner
        val visible = if (ownerChanged || blocked) emptyList() else files
        val verified = visible.count { it.match==Match.PACK || it.match==Match.CHECKED }
        val first = page * 30
        val rows = visible.drop(first).take(30)
        fun rowKey(file: StreamChoice) = "stream:${memory.fingerprint(file)}"
        val restore = (currentFocus?.tag as? String)?.takeIf { key ->
            key=="quality" || rows.any { rowKey(it)==key }
        } ?: rows.firstOrNull()?.let(::rowKey)
        screen("TorBox library",description,restore) {
            note(when {
                ownerChanged -> "TorBox account changed. Reopen this title."
                blocked || state==DiscoveryState.PAUSED -> "TorBox is paused. No automatic retry."
                state==DiscoveryState.TIMEOUT -> "Library check timed out. No other providers have been searched."
                state==DiscoveryState.FAILED || state==DiscoveryState.SETUP ->
                    "Couldn’t read your library. Check your connection or choose another source."
                state==null && !registry.includeCloud -> "Automatic library reads are off. Check your files or run scrapers."
                state==null || state==DiscoveryState.CHECK -> "Library check pending. Choose a search below."
                state==DiscoveryState.FILTERED && streams.isEmpty() -> "No TorBox files within your resolution limit."
                visible.isEmpty() && streams.isNotEmpty() && !includeOtherQualities && streams.none { limits.visible(it) } ->
                    "No files with a confirmed ${limits.minimum}p or higher resolution."
                visible.isEmpty() && streams.isNotEmpty() -> "No files with these filters."
                visible.isEmpty() -> "No matching TorBox files for this title."
                verified==0 -> "${visible.size} possible matches. Confirm the edition before playing."
                else -> "$verified verified  ·  ${visible.size} shown  ·  No outside providers searched"
            })
            lastFailure?.let { note("Last source  ·  $it") }
            if (ranking.requiredAudio!=null && visible.isNotEmpty()) note(audioStatus(visible))
            if (ownerChanged) {
                action("Reopen source selection") { search(false) }
                action("Back") { finish() }
                return@screen
            }
            if (!blocked && !checkedLibrary && streams.isEmpty())
                action("Check TorBox library","cloud") { checkLibrary() }
            if (scrapers.isNotEmpty())
                action("Run Scrapers   ·   Search other enabled sources","run_scrapers") { runScrapers() }
            else note("No other sources are enabled for this title.")
            if (streams.any { !limits.visible(it) } || includeOtherQualities) qualityOverride()
            for (file in rows) {
                choice(tv.sourceRow(file,tier(file),ranking.hints(file),failures[file.resultKey],hasTorBox),rowKey(file)) {
                    manual(file)
                }
            }
            if (first+30<visible.size) action("More TorBox files") { page++; showChoices() }
            if (page>0) action("Previous TorBox files") { page--; showChoices() }
            if (visible.isNotEmpty() || quality!=null || showOnlyAvailable || preferredAudioOnly)
                action("Sort and filter   ·   ${sort.label}   ·   ${quality ?: "All resolutions"}","quality") { filters() }
            if (!blocked && hasTorBox) {
                action("Search saved TorBox downloads   ·   Torrent, Usenet and web","all_downloads") { checkLibrary(true) }
                if (checkedLibrary || streams.isNotEmpty())
                    action("Refresh TorBox library","cloud") { checkLibrary() }
            }
            action("Playback details","diagnostics") { showDiagnostics() }
            action("Sources and libraries","setup") { configure(SourceProvidersActivity::class.java) }
            action("Back") { finish() }
        }
    }

    private fun audioStatus(files: List<StreamChoice>): String {
        val n = files.count { it.verified && !it.pending && ranking.audioAllowed(it) && it.resultKey !in failures }
        return when {
            n>0 -> "$audioName  ·  $n labeled matches  ·  Autoplay checks the track"
            searching -> "Looking for $audioName…"
            else -> "No verified file labeled for $audioName. Choose another version manually."
        }
    }

    private fun showChoices() {
        if (catalogBusy || libraryBusy) return
        val ranks = providerOrder.withIndex().associate { it.value to it.index }
        val policy=limits
        val filtered = ranking.order(streams,ranks,sort,failures.keys,hasTorBox).filter {
            (includeOtherQualities || policy.visible(it)) && (quality == null || tier(it)==quality) &&
            (!preferredAudioOnly || ranking.audioAllowed(it)) &&
            (!showOnlyAvailable || (it.releasePage==null && it.animePage==null && !it.pending &&
                (!it.needsCloud || hasTorBox) && (!it.torBoxStream || !suppressed) &&
                !ranking.incompatible(it) && it.resultKey !in failures)) }
        page = page.coerceIn(0,(filtered.size-1).coerceAtLeast(0)/30)
        pendingScrapers?.let { return showLibrary(filtered,it) }
        screen(heading, caption, (currentFocus?.tag as? String)?.takeUnless { it == "Search again" }) {
            lastFailure?.let { note("Last source   ·   $it. Choose a different result.") }
            if (title.animeOnly) note(if (title.released==true) "AniList  ·  Verified matches save progress locally. Other files need confirmation."
                else "Manual anime search  ·  Confirm the episode. History stays unchanged.")
            val episode = if (!title.series) "" else "  ·  S${title.season} E${title.episode}" +
                (title.lookupEpisode?.let { "  ·  Provider S${title.lookupSeason} E$it" } ?: "")
            note("Looking for ${Edition.label(title)}$episode" + if (rejected > 0) "  ·  $rejected conflicting results hidden" else "")
            if (title.tvdbEpisode!=null && title.tvdbSeason!=null && activeTvdb())
                note("TVDB order   ·   S${title.tvdbSeason} E${title.tvdbEpisode} for the selected libraries")
            if (streams.isNotEmpty()) {
                val counts = streams.groupingBy { tier(it) }.eachCount()
                val inspections = streams.count { it.releasePage!=null || it.animePage!=null }
                val summary = if (inspections==0) "${streams.size} sources" else "${streams.size} results · $inspections need inspection"
                note("$summary   ·   " + levels.joinToString("     ") { "$it  ${counts[it] ?: 0}" })
                if (ranking.requiredAudio!=null) note(audioStatus(streams))
                val mode = (quality ?: "All resolutions") + (if (preferredAudioOnly) "  ·  $audioName" else "") + if (showOnlyAvailable) "   ·   Ready to try" else ""
                action("${sort.label}   ·   $mode   ·   ${filtered.size} shown   ·   Sort and filter", "quality") { filters() }
                if (!searching && title.released!=false &&
                    ((!title.series && title.anime==null) || title.released==true)) {
                    val cap = settings.getInt("max_resolution",0)
                    val candidate = SourceAttempt(false)
                    val best = filtered.firstOrNull { canPlayAutomatically(it,cap) && candidate.available(it,hasTorBox) }
                    if (best!=null) action("Play best verified match   ·   ${best.provider}   ·   ${tier(best)}","best") {
                        attempt = null
                        if (best.needsCloud && best.libraryFile==null) {
                            android.app.AlertDialog.Builder(this@TitleSourcesActivity).setTitle("Use TorBox for this cached file?")
                                .setMessage(best.fileName.ifBlank { best.label })
                                .setPositiveButton("Play") { _,_ -> open(best,bestMatch=true) }
                                .setNegativeButton("Cancel",null).setOnKeyListener(RemoteGuard()).show()
                        } else open(best,bestMatch=true)
                    }
                }
                if (filtered.isEmpty() && (includeOtherQualities || streams.any { policy.visible(it) }))
                    note("Adjust the audio, resolution or availability filters.")
            }
            if (streams.any { !policy.visible(it) } || includeOtherQualities || videos.isNotEmpty() ||
                streams.any { it.releasePage!=null || it.animePage!=null }) qualityOverride()
            if (searching) action("Stop search","stop_search") { reset(); showChoices() }
            val start = page * 30
            for (index in start until minOf(start+30,filtered.size)) {
                val entry = filtered[index]
                val row = tv.sourceRow(entry,tier(entry),ranking.hints(entry),failures[entry.resultKey],hasTorBox)
                if (entry.pending) {
                    row.alpha = 0.55f
                    addView(row,android.widget.LinearLayout.LayoutParams(-1,-2).apply { topMargin=tv.dp(8) })
                } else choice(row,"stream:${memory.fingerprint(entry)}") { manual(entry) }
            }
            if (start+30<filtered.size) action("More sources") { page++; showChoices() }
            if (page>0) action("Previous sources") { page--; showChoices() }
            val active = origins.filter { it.enabled && it.state!=DiscoveryState.SETUP &&
                it.index?.format?.accepts(VideoCategory.of(title))!=false && it.site?.supports(title)!=false }
            val cloud = active.any { it.kind==SourceKind.CLOUD && registry.permitted(it,title) }
            if (searching && cloud && hasTorBox && !suppressed && SourceRegistry.CLOUD !in providerOrder && !checkedLibrary) {
                action("Stop search and check my TorBox library","cloud_now") {
                    if (resolveTask==null && !libraryBusy && !catalogBusy) {
                        reset()
                        checkLibrary()
                    }
                }
            }
            if (active.isEmpty()) {
                note(if (title.animeOnly) "Enable a video library, anime index or manifest with anime IDs."
                    else "Your catalogue supplies descriptions and artwork. Connect a library that holds your videos.")
                action("Set up a video source","setup") { configure(SourceProvidersActivity::class.java) }
            }
            val needsAccount = active.any { it.kind==SourceKind.INDEX && registry.permitted(it,title) } && !hasTorBox && !suppressed
            if (needsAccount) {
                note("Index results need TorBox. Direct links and your other libraries remain available.")
                action("Connect TorBox") { configure(TorBoxActivity::class.java) }
            }
            if (searched) action("Playback details   ·   Search and matching","diagnostics") { showDiagnostics() }
            if (completed.isNotEmpty()) {
                val details = origins.mapNotNull { p -> completed[p.key]?.let { "${p.name} · ${it.label}" } }
                if (details.size<=4) note(details.joinToString("    /    "))
                else {
                    val count = completed.values.count { it==DiscoveryState.FOUND || it==DiscoveryState.LISTED }
                    action("Search details   ·   $count of ${details.size} sources found matches","details") {
                        attempt = null
                        android.app.AlertDialog.Builder(this@TitleSourcesActivity).setTitle("Search details")
                            .setItems(details.toTypedArray(),null).setOnKeyListener(RemoteGuard())
                            .setNegativeButton("Back",null).show()
                    }
                }
            }
            val failedProviders = if (searching) emptyList() else origins.filter(::retryable)
            if (failedProviders.isNotEmpty()) action("Retry one provider   ·   ${failedProviders.size} unavailable","retry") {
                attempt=null
                val choices = failedProviders.map { "${it.name}   ·   ${completed[it.key]?.label}" }
                android.app.AlertDialog.Builder(this@TitleSourcesActivity).setTitle("Search only the selected provider")
                    .setItems(choices.toTypedArray()) { _,i -> search(false,remainingOnly=true,retryKey=failedProviders[i].key) }
                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
            }
            if (suppressed) note("TorBox is paused. No automatic retry. Choose Search again after the cooldown.")
            if (DiscoveryState.QUEUED in completed.values) {
                val left = origins.count { (it.kind==SourceKind.INDEX || it.kind==SourceKind.SITE) && completed[it.key]==DiscoveryState.QUEUED }
                if (!searching && left>0) action("Search $left sources that did not start","remaining") {
                    search(false,remainingOnly=true)
                }
                note("The search reached its time limit. Move a favorite up in Sources and libraries.")
            }
            if (DiscoveryState.ORDER in completed.values)
                note("Missing TVDB coordinates. Check the anime episode order under Sources and libraries.")
            if (completed[SourceRegistry.PLAYLIST]==DiscoveryState.STALE)
                note("Choose your current on-demand groups in Sources and libraries.")
            if (completed[SourceRegistry.XTREAM]==DiscoveryState.STALE)
                action("Save Xtream movies and series") { configure(VideoLibrary::class.java) }
            if (!searching && filtered.isEmpty() && videos.isEmpty() && active.isNotEmpty()) {
                val problem = completed.values.any { it==DiscoveryState.FAILED || it==DiscoveryState.TIMEOUT }
                note(when {
                    completed.values.any { it==DiscoveryState.ACCESS } -> "Check provider access or use a configured install link."
                    completed.values.any { it==DiscoveryState.UNSUPPORTED } -> "The provider returned unsupported links or required special headers."
                    completed.isNotEmpty() && completed.values.all { it==DiscoveryState.RESTRICTED } && !cloud ->
                        "Review the enabled categories and supported identifiers in Sources and libraries."
                    problem -> "Some sources could not respond. Check your connection or provider settings."
                    rejected>0 -> "The available files conflicted with the selected edition or episode."
                    completed.values.any { it==DiscoveryState.FILTERED } && streams.isEmpty() ->
                        "Matching files exceeded your quality limit. Check the maximum resolution in Settings."
                    title.animeOnly && streams.isEmpty() -> "No matching anime file. Back returns to episode and edition choices."
                    completed.isEmpty() && cloud -> "Check your TorBox library to look for this title."
                    streams.isEmpty() -> "No matching files from the selected libraries. Review sources or try another edition."
                    else -> "Adjust the results filter."
                })
            }
            if (cloud && hasTorBox && !suppressed && !searching) {
                action(if (checkedLibrary) "Refresh TorBox library" else "Check TorBox library","cloud") { checkLibrary() }
                action("Search saved TorBox downloads   ·   Torrent, Usenet and web","all_downloads") { checkLibrary(true) }
            }
            if (videos.isNotEmpty()) note("Possible Xtream matches   ·   Confirm the file before playing")
            for (video in videos) action("Xtream  ·  ${video.label}","xtream:${video.id}") { selectVideo(video) }
            if (subscription!=null) action("Browse provider library") { configure(VideoLibrary::class.java) }
            if (!title.animeOnly && !needsAccount && !hasTorBox && !suppressed && (streams.isEmpty() || streams.any { it.needsCloud })) action("Connect TorBox") { configure(TorBoxActivity::class.java) }
            if (active.isNotEmpty()) action("Sources and libraries","setup") { configure(SourceProvidersActivity::class.java) }
            if (!searching && active.isNotEmpty()) action("Search again") { search(false) }
            action("Back") { finish() }
        }
        if (searching) message("Finding more sources…   ·   ${streams.size} so far   ·   ${limits.seconds}s limit")
        else if (title.series && title.released==null) message("Air date unconfirmed. Select a source manually.")
    }

    private fun canPlayAutomatically(entry: StreamChoice,cap: Int) =
        (title.anime==null || AnimeSources.autoplay(title,enabled=true,manual=false)) &&
            ranking.audioAllowed(entry) && limits.meetsMinimum(entry.resolution) &&
            (cap==0 || entry.resolution?.let { it<=cap }==true) &&
            entry.verified && !entry.pending && entry.releasePage==null && entry.animePage==null &&
            !ranking.incompatible(entry) &&
            (!entry.torBoxStream || !suppressed) && entry.resultKey !in failures

    private fun advance() {
        val plan = attempt ?: return
        if (!foreground || inPlayer || resolveTask != null || isFinishing || libraryBusy || catalogBusy) return
        val first = pendingScrapers!=null
        if (first && searching) return
        if (first && !TorBoxFirst.canExpand(completed[SourceRegistry.CLOUD])) {
            attempt = null
            return
        }
        // The normal policy compares every result from this bounded discovery round.
        // A faster response must not outrank a smaller 4K file from another provider.
        if (searching && (!preferFast || (savedPack!=null && streams.none { it.match==Match.PACK }))) return
        if (!currentViewer() || !stillValid() || libraryOwner!=torBox.owner) {
            attempt=null
            return message("Account or episode changed. Reopen this title.")
        }
        if (suppressed || TorBoxRequests(this).blocked()) {
            attempt=null
            return message("TorBox is paused. Choose a direct source manually.")
        }
        val cap = settings.getInt("max_resolution",0)
        val eligible = streams.filter { canPlayAutomatically(it,cap) && (!fallbackOnly || plan.canFollow(it)) }
        val ranks = providerOrder.withIndex().associate { it.value to it.index }
        val ordered = ranking.order(eligible,ranks,SourceSort.RECOMMENDED,failures.keys,hasTorBox)
        val next = plan.next(ordered,hasTorBox)
        if (next != null) open(next)
        else if (first && plan.count==0 && !pendingScrapers.isNullOrEmpty()) {
            runScrapers(automatic=true)
        } else if (!searching || !plan.canAdvance) {
            attempt = null
            message(if (ranking.requiredAudio!=null && streams.none { it.verified && ranking.audioAllowed(it) })
                "No verified $audioName found. Select a source manually."
                else if (streams.any { it.match == Match.UNKNOWN }) "Check the edition and select a file manually."
                else "Autoplay found no working source. Choose a source or check TorBox.")
        }
    }

    private fun open(entry: StreamChoice,bestMatch: Boolean=false) {
        if (inPlayer || resolveTask != null || !foreground || !stillValid()) return
        if (!currentViewer() || entry.match.blocked || entry.pending || entry.releasePage!=null || entry.animePage!=null) {
            message("Account or match changed. Reopen this title.")
            return
        }
        if (title.animeOnly) {
            val url = entry.url
            val origin = origins.singleOrNull { it.key==entry.providerId } ?: return
            if (!origin.enabled || !registry.permitted(origin,title) ||
                (entry.verified && title.released!=true) || !animeProgress.current()) return
            val allowed = when (origin.kind) {
                SourceKind.CLOUD -> entry.libraryFile!=null && entry.owner!=null && url==null && entry.magnet==null
                SourceKind.FOLDERS,SourceKind.DEVICE -> entry.document!=null
                SourceKind.SAVED -> entry.saved!=null && entry.saved.service==origin.saved
                SourceKind.EASYNEWS -> entry.easynews!=null
                SourceKind.INDEX -> entry.animeFile && entry.magnet!=null && url==null
                SourceKind.MANIFEST -> entry.animeIdBound && entry.animeFile &&
                    (if (url!=null) url.startsWith("https://",true) && !entry.torBoxStream && entry.magnet==null
                     else entry.magnet!=null && entry.verified && title.released==true)
                SourceKind.SITE -> url!=null && origin.site?.address(url,true)==url && !entry.verified
                else -> false
            }
            if (!allowed) return
        }
        if (entry.torBoxStream && (suppressed || TorBoxRequests(this).blocked())) {
            attempt = null
            message("TorBox requested a pause. Try later.")
            return
        }
        if (entry.needsCloud && !hasTorBox) {
            attempt = null
            message("Connect TorBox in Settings to play this source.")
            return
        }
        val cloudOwner = if (entry.needsCloud) torBox.owner else null
        if (entry.needsCloud && (cloudOwner==null || cloudOwner!=libraryOwner ||
            entry.owner!=null && entry.owner!=cloudOwner)) {
            attempt = null
            message("TorBox account changed. Search again.")
            return
        }
        val automatic = attempt != null
        val cap = settings.getInt("max_resolution",0)
        if ((automatic || bestMatch) && title.anime!=null &&
            (!canPlayAutomatically(entry,cap) || ranking.requiredAudio!=PlaybackPreferences.requiredAudio(this))) {
            attempt=null
            return message("Audio or source changed. Search again.")
        }
        if (cap>0 && (entry.resolution ?: 0)>cap) {
            attempt = null
            return message("This file exceeds your resolution limit.")
        }
        val minimum=if (automatic || bestMatch || !includeOtherQualities) limits.minimum else 0
        if (minimum>0 && (entry.resolution ?: 0)<minimum) {
            attempt=null
            return message("Below ${minimum}p or unknown quality. Use Include lower and unknown quality to select manually.")
        }
        timings.select(automatic)
        if (!automatic) started = android.os.SystemClock.elapsedRealtime()
        val attemptNumber = attempt?.count ?: 1
        val opening = if (attemptNumber>1) "Trying direct link $attemptNumber" else "Opening ${entry.provider}"
        message("$opening…  ·  Back to cancel")
        val token = generation
        resolveTask = workers.submit {
            var pack = if (entry.verified && title.animeEpisode && entry.magnet==null)
                memory.packHash(entry)?.let { SeasonPack(it) } else null
            var learn = entry.seasonFiles || entry.catalogPack!=null
            val result = runCatching {
                when {
                    entry.playlist!=null -> PlaylistVideos.current(applicationContext)?.resolve(title,entry)
                    entry.easynews!=null -> entry.easynews.selected(applicationContext)
                    entry.saved!=null -> entry.saved.service.resolve(applicationContext,entry.saved)
                    entry.jelly!=null -> JellySession.read(applicationContext)?.takeIf { it.scope==entry.jelly.scope }?.stream(entry.jelly.id)
                    entry.document!=null && entry.providerId==SourceRegistry.FOLDERS -> FolderVideos.resolve(applicationContext,entry)
                    entry.document!=null -> DeviceVideos.resolve(applicationContext,entry)
                    entry.video!=null -> applicationContext.xtream()?.takeIf { it.scope==(entry.owner ?: subscription?.scope) }?.let { entry.video.url(it) }
                    entry.url!=null -> entry.url
                    entry.libraryFile!=null && entry.owner!=null ->
                        torBox.selectedFile(entry.cloudKind,entry.libraryFile.first,entry.libraryFile.second,entry.owner)
                    entry.magnet!=null && cloudOwner!=null -> torBox.resolve(entry.magnet,title,entry,
                        automatic=automatic,strict=strict,expectedOwner=cloudOwner,cap=cap,minimum=minimum)?.let { selected ->
                        CloudIndex.includeSelected(cloudOwner,selected.item)
                        if (title.animeEpisode && entry.verified) {
                            pack = selected.item.packFingerprint()?.let { fingerprint ->
                                SeasonPack(memory.cloudPack(cloudOwner,fingerprint),memory.torrentPack(cloudOwner,entry))
                            }
                            learn = pack!=null && selected.item.containsSeason(title)
                        }
                        selected.url
                    }
                    else -> null
                }
            }
            runOnUiThread {
                if (token != generation || isFinishing) return@runOnUiThread
                resolveTask = null
                if (!foreground || !currentViewer() || !stillValid()) {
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
                val url = result.getOrNull()?.takeIf {
                    (!entry.needsCloud || cloudOwner==torBox.owner) &&
                        (entry.saved==null || entry.saved.service.current(applicationContext,entry.saved.session)) &&
                        (entry.easynews==null || Easynews.current(applicationContext,entry.easynews.scope))
                }
                if (url == null) {
                    recordFailure(entry.resultKey,when {
                        failure is ProviderPause -> "Provider paused"
                        failure is ProviderAccess -> "Check provider access"
                        entry.needsCloud -> "No single matching cached file"
                        else -> "Could not open file"
                    })
                    if (failure != null || entry.url==null) attempt = null
                    showChoices()
                    message(if (failure is ServiceError) failure.message.orEmpty() else if (entry.needsCloud) "No single matching cached file. Check the library or choose another source."
                        else "The selected file or library changed. Refresh your sources.")
                    advance()
                    return@runOnUiThread
                }
                inPlayer = true
                playingKey = entry.resultKey
                generation++
                searchTask?.cancel(true)
                searching = false
                val plan = attempt
                val fallback = plan!=null && plan.canAdvance && entry.directAttemptKey!=null &&
                    streams.any { canPlayAutomatically(it,cap) && plan.canFollow(it) }
                val tracking = title.takeUnless { it.animeOnly || (it.anime!=null && !entry.verified) }
                val request = playbackIntent(title.title, title.subtitle, url, tracking = tracking)
                    .carryDiscovery(intent)
                    .putExtra("allow_next", fallback)
                    .putExtra("verified_episode",entry.verified && title.animeEpisode && title.released!=false)
                    .putExtra(RUN_NUMBER,intent.getIntExtra(RUN_NUMBER,1).coerceIn(1,10000))
                    .putExtra("torbox_playback",entry.torBoxStream)
                    .putExtra("local_document",entry.document!=null)
                    .putExtra("jelly_scope",entry.jelly?.scope)
                    .putExtra("jelly_item",entry.jelly?.id)
                    .putExtra("news_scope",entry.easynews?.scope)
                    .putExtra("anime_site",AnimeSite.values().firstOrNull { it.key==entry.providerId }?.name)
                    .putExtra("hls", entry.hls || isHls(url,null))
                    .putExtra("pack_hash",pack?.key)
                    .putExtra("pack_torrent",pack?.torrent ?: savedPack?.takeIf { it.key==pack?.key }?.torrent)
                    .putExtra("learn_pack",learn && pack!=null)
                    .putExtra("source_kind",origins.firstOrNull { it.key==entry.providerId }?.kind?.name)
                    .putExtra("winning_provider",opaque(entry.providerId).takeIf { entry.match==Match.CHECKED || entry.match==Match.PACK })
                    .putExtra("source_hash", memory.fingerprint(entry).takeIf { entry.match==Match.CHECKED || entry.match==Match.PACK })
                    .putExtra("started_at", started)
                if (title.anime!=null) {
                    request.putExtra("anime_playback",true).putExtra("anime_heading",heading)
                        .putExtra("anime_caption",caption)
                    if (automatic || bestMatch) request.putExtra("required_anime_audio",ranking.requiredAudio)
                }
                if (title.animeOnly) {
                    if (entry.verified && title.released==true) {
                        request.putExtra("native_anime",requireNotNull(title.anime))
                            .putExtra("native_episode",title.absolute ?: 1).putExtra("anime_scope",animeProgress.scope)
                        animeResume?.let { request.putExtra(PreviewActivity.EXTRA_RESUME,it) }
                    }
                }
                // Preserve title metadata only. The previous picker will close when Back is pressed.
                request.putExtra("source_options",Bundle(intent.extras ?: Bundle()).apply { remove("switch_progress") })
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
        if (resultCode==PreviewActivity.RETURN_TO_BROWSE) {
            reset()
            setResult(resultCode)
            finish()
            return
        }
        val key = playingKey
        playingKey = null
        val rejectedAudio = data?.getStringExtra("audio_rejected")
        if (rejectedAudio!=null) {
            attempt=null
            fallbackOnly=false
            recordFailure(key,if (rejectedAudio=="en") "No supported English audio track" else "No supported Japanese audio track")
            showChoices()
            return
        }
        val issue = PlaybackIssue.values().firstOrNull { it.name==data?.getStringExtra("playback_issue") }
        if (issue!=null) {
            val status = data?.getIntExtra("http_status",0)?.takeIf { it in 100..599 }
            recordFailure(key,issue.message+(status?.let { " (HTTP $it)" } ?: ""))
        } else if (key!=null && failures.remove(key)!=null) lastFailure=failures.values.lastOrNull()
        // A pack may have been learned, pinned or forgotten in the player. Update the
        // current picker without resubmitting a search or touching a playback link.
        if (title.animeEpisode && currentViewer() && stillValid() && libraryOwner==torBox.owner) {
            val changed = memory.preference(title)
            if (changed!=savedPack) {
                savedPack = changed
                streams.forEachIndexed { index,original ->
                    val checked = if (original.match==Match.PACK) original.copy(match=Match.CHECKED) else original
                    streams[index] = memory.preferVerified(checked,changed,libraryOwner)
                }
            }
        }
        val successor=data?.getStringExtra("continue_episode")
        if (resultCode==RESULT_OK && successor!=null) {
            val next=runCatching { org.json.JSONObject(successor).decodeTitle() }.getOrNull()
            reset()
            if (next!=null && currentViewer() && stillValid() && follows(title,next,next.season!=title.season) &&
                AnimeBinding.permits(this,next) && !LocalProgress(this,accountKey).finished(next)) {
                val manual=intent.getBooleanExtra("manual",false)
                startActivity(Companion.intent(this,next,manual).carryDiscovery(intent)
                    .putExtra(RUN_NUMBER,data.getIntExtra(RUN_NUMBER,1).coerceIn(1,10000)))
            }
            finish()
            return
        }
        val n=title.absolute
        if (resultCode==RESULT_OK && data!=null && n!=null && title.anime!=null &&
            data.getIntExtra("next_number",0)==n+1 && data.getIntExtra("id",0)==title.anime &&
            intent.getBooleanExtra("from_anime_browser",false) && currentViewer() && stillValid()) {
            reset()
            setResult(RESULT_OK,data)
            finish()
            return
        }
        if (data?.getBooleanExtra("rate_limited",false)==true) { suppressed=true; hasTorBox=false }
        fallbackOnly = resultCode==PreviewActivity.NEXT_SOURCE && issue!=null && !issue.transient &&
            !suppressed && key!=null && attempt?.canAdvance==true && settings.getBoolean("autoplay_fallback",false)
        if (!fallbackOnly) attempt = null
        val resume = switchPosition(data?.getDoubleExtra("switch_progress",0.0) ?: 0.0)
        if (title.animeOnly) {
            if (!currentViewer() || !stillValid()) return finish()
            if (resume!=null) animeResume=resume
            else if (issue==null && streams.any { it.resultKey==key && it.verified })
                animeResume=animeProgress.read(requireNotNull(title.anime))[title.absolute ?: 1]?.percent
        } else if (resume != null) title = title.copy(progressPercent=resume)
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
