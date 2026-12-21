package tv.onibi.app

import android.content.Intent
import androidx.media3.exoplayer.analytics.AnalyticsListener
import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.os.SystemClock
import android.widget.ProgressBar
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.datasource.HttpDataSource
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
internal object PlaybackLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    fun status(error: Throwable): Int? = generateSequence(error) { it.cause }.take(10).firstNotNullOfOrNull {
        when (it) {
            is ProviderPause -> 429
            is VideoResponseError -> it.status.takeIf { status -> status in 100..599 }
            is HttpDataSource.InvalidResponseCodeException -> it.responseCode
            else -> null
        }
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if (loadErrorInfo.exception is LivePlaylist || status(loadErrorInfo.exception) == 429) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)

    override fun isEligibleForFallback(exception: java.io.IOException): Boolean =
        status(exception) != 429 && super.isEligibleForFallback(exception)
}

@OptIn(UnstableApi::class)
class PreviewActivity : Activity() {
    private lateinit var playerView: PlayerView
    private lateinit var status: TextView
    private var player: ExoPlayer? = null
    private var position = 0L
    private var playWhenReady = true
    private lateinit var panel: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var time: TextView
    private lateinit var details: TextView
    private var menu: AlertDialog? = null
    private var issue: PlaybackIssue? = null
    private var retryCount = 0
    private var selectedTracks: TrackSelectionParameters? = null
    private val requiredAudio by lazy {
        intent.getStringExtra("required_anime_audio")?.takeIf {
            !live && (nativeAnime!=null || trackedTitle?.anime!=null) && (it=="en" || it=="ja")
        }
    }
    private var checkingAudio = false
    private var requestedAudio = false
    private var audioTimer = false
    private var manualAudio = false
    private val audioTimeout = Runnable {
        audioTimer=false
        if (checkingAudio && issue==null && player?.playbackState==Player.STATE_READY) rejectAudio()
    }
    private val seek = SeekSteps()
    private var stats = PlaybackStats(0)
    private val hidePanel = Runnable {
        if (player?.isPlaying == true && issue == null) {
            panel.visibility = View.GONE
            details.visibility = View.GONE
            panel.removeCallbacks(tick)
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            val active = player ?: return
            if (panel.visibility != View.VISIBLE) return
            val duration = active.duration
            val timed = !live && duration > 0 && issue == null
            time.visibility = if (timed) View.VISIBLE else View.GONE
            progress.visibility = time.visibility
            if (timed) {
                val now = active.currentPosition.coerceIn(0L, duration)
                val rate = active.playbackParameters.speed
                val end = System.currentTimeMillis() + ((duration-now)/rate).toLong()
                val finish = android.text.format.DateFormat.getTimeFormat(this@PreviewActivity).format(java.util.Date(end))
                val remaining = if (active.isPlaying) "   ·   Ends at $finish" else ""
                time.text = "${playbackTime(now)}  /  ${playbackTime(duration)}   ·   ${rate}×$remaining"
                progress.progress = (now * progress.max / duration).toInt()
            }
            if (details.visibility == View.VISIBLE) details.text = diagnostics()
            if (active.isPlaying) panel.postDelayed(this, 500)
            else if (issue==null && active.playbackState==Player.STATE_BUFFERING) {
                val waited = (SystemClock.elapsedRealtime()-openedAt).coerceAtLeast(0)/1000
                if (!rendered && waited>=5) status.text = "Opening video  ·  ${waited}s  ·  Back to cancel"
                panel.postDelayed(this,1000)
            }
        }
    }
    private var lastHttp: Int? = null
    private var rendered = false
    private var viewingMs = 0L
    private var lastSave = 0L
    private var previousTime = -1L
    private var previousPosition = 0L
    private var remembered = false
    private var forgotPack = false
    private var allowFallback = false
    private var nextOffered = false
    private var lastSavedPosition = -1L
    private val accountKey by lazy { tracker.connectionKey() }
    private val progressStore by lazy { LocalProgress(this,accountKey) }
    private val nativeAnime by lazy { intent.getIntExtra("native_anime",0).takeIf { it>0 &&
        !live && intent.getBooleanExtra("anime_playback",false) && !intent.hasExtra(EXTRA_TRAKT_IMDB) } }
    private val nativeNumber by lazy { intent.getIntExtra("native_episode",0) }
    private val animeProgress by lazy { AnimeProgress(applicationContext) }
    private val sample = object : Runnable {
        override fun run() {
            val active = player ?: return
            val title = trackedTitle
            if (title==null && nativeAnime==null) return
            if (!active.isPlaying || !rendered) return
            val now = SystemClock.elapsedRealtime()
            val current = active.currentPosition
            if (previousTime >= 0L) {
                val delta = current - previousPosition
                val wall = (now-previousTime).coerceIn(0L,2_000L)
                if (delta in 1L..((wall * active.playbackParameters.speed).toLong()+300L)) viewingMs += wall
            }
            previousPosition = current
            previousTime = now
            if (title!=null && !remembered && viewingMs >= 10_000 && accountKey==tracker.connectionKey() &&
                (title.absolute==null || progressStore.sameViewer()) && AnimeBinding.permits(this@PreviewActivity,title)) {
                remembered = true
                val working = if (intent.getBooleanExtra("learn_pack",false) && !forgotPack)
                    intent.getStringExtra("pack_hash")?.let { SeasonPack(it,intent.getStringExtra("pack_torrent")) }
                    else null
                intent.getStringExtra("source_hash")?.let { SourceMemory(this@PreviewActivity).remember(title,it,
                    intent.getStringExtra("winning_provider"),working) }
                ViewingHistory(this@PreviewActivity).record(title.series,intent)
            }
            if (nativeAnime!=null && !remembered && viewingMs>=10_000 && animeProgress.current() &&
                intent.getStringExtra("anime_scope")==animeProgress.scope && intent.getBooleanExtra("learn_pack",false)) {
                remembered=true
                intent.getStringExtra("pack_hash")?.let {
                    SourceMemory(this@PreviewActivity).rememberAnimePack(requireNotNull(nativeAnime),
                        SeasonPack(it,intent.getStringExtra("pack_torrent")))
                }
            }
            if (viewingMs-lastSave >= 15_000) {
                checkpoint(active)
                lastSave = viewingMs
            }
            panel.postDelayed(this,1000)
        }
    }
    private fun checkpoint(active: Player) {
        if (!rendered || active.duration <= 0 || viewingMs < 1_000) return
        if (lastSavedPosition==active.currentPosition) return
        lastSavedPosition=active.currentPosition
        trackedTitle?.let { progressStore.save(it,active.currentPosition,active.duration) }
        nativeAnime?.let { id ->
            if (intent.getStringExtra("anime_scope")==animeProgress.scope)
                animeProgress.save(id,nativeNumber,active.currentPosition,active.duration)
        }
    }

    private fun observePlaying() {
        panel.removeCallbacks(sample)
        previousTime = -1
        if (rendered && player?.isPlaying == true && (trackedTitle!=null || nativeAnime!=null)) sample.run()
    }

    private val guideWorker = Executors.newSingleThreadExecutor()
    @Volatile private var ambiguousLive: String? = null
    private var correctedLive = false
    private var liveRecovered = false
    private var preparedMs: Long? = null
    private var openedAt = 0L
    private var firstFrameAt: Long? = null
    private var recovery = ""
    private val isTorBox by lazy {
        val host = streamToken?.let { PlaySession.read(it) }?.let { runCatching { Uri.parse(it).host?.trimEnd('.')?.lowercase() }.getOrNull() }
        intent.getBooleanExtra("torbox_playback",false) || host=="torbox.app" || host?.endsWith(".torbox.app")==true
    }
    private val streamToken by lazy { intent.getStringExtra("play_token") }
    private val archive by lazy {
        val id = intent.getStringExtra("archive_id") ?: return@lazy null
        val channel = XtreamChannel(id,"",null,archiveDays=intent.getIntExtra("archive_days",0))
        val programme = XtreamProgramme("",intent.getLongExtra("archive_from",0),intent.getLongExtra("archive_end",0))
        runCatching { liveAccount?.replayUrl(channel,programme,epochNow()) }.getOrNull().orEmpty()
    }

    private var reportedStart = false
    private var resumeApplied = false
    private lateinit var heading: TextView
    private val lineup by lazy {
        LiveLineups.read(intent.getStringExtra("lineup")) ?: run {
            val labels=intent.getStringArrayExtra("channel_labels")
            val guides=intent.getStringArrayExtra("channel_guides")
            intent.getStringArrayExtra("channel_ids").orEmpty().mapIndexed { i,id ->
                XtreamChannel(id,labels?.getOrNull(i).orEmpty(),null,guides?.getOrNull(i).orEmpty())
            }
        }
    }
    private var programmeInfo: TextView? = null
    private var previousChannel = -1
    private var lastSwitch = -1000L
    private var guideGeneration = 0
    private val updateProgramme = Runnable { refreshProgramme() }
    private var channelIndex = -1
    private val liveAccount by lazy {
        OnibiSecrets(this).read(XtreamActivity.KEY)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
    }
    private val feed by lazy { LiveFeed.open(this,intent) }
    private var channelStream: Pair<String,String>? = null
    private fun channelUrl(id: String): String? {
        if (intent.hasExtra("lineup_scope") && (feed==null || intent.getStringExtra("lineup_scope")!=feed?.scope)) return null
        channelStream?.takeIf { it.first == id }?.let { return it.second }
        return feed?.url(this,id)?.also { channelStream = id to it }
    }
    private val fileId by lazy { intent.getStringExtra("file_id") }
    private var speed = 1f
    private var externalText: MediaItem.SubtitleConfiguration? = null
    private val streamUrl: String? get() = when {
        live && channelIndex in lineup.indices -> channelUrl(lineup[channelIndex].id).orEmpty()
        intent.hasExtra("archive_id") -> archive.orEmpty()
        intent.hasExtra("play_token") -> streamToken?.let { PlaySession.read(it) }.orEmpty()
        else -> intent.getStringExtra(EXTRA_STREAM_URL)
    }
    private val live by lazy { intent.getBooleanExtra(EXTRA_LIVE, false) }
    private val resumePercent by lazy { intent.getDoubleExtra(EXTRA_RESUME, -1.0).takeIf { it > 0.0 && it < 100.0 } }
    private val tracker by lazy { TraktClient(applicationContext) }
    private val trackedTitle by lazy {
        val id = intent.getStringExtra(EXTRA_TRAKT_IMDB)?.takeIf { it.matches(Regex("tt[0-9]{6,12}")) }
        if (id == null || live || streamUrl == null) null
        else PlaybackTitle(
            intent.getStringExtra(EXTRA_TITLE).orEmpty(), intent.getStringExtra(EXTRA_SUBTITLE).orEmpty(), id,
            intent.getIntExtra(EXTRA_SEASON, -1).takeIf { it >= 0 },
            intent.getIntExtra(EXTRA_EPISODE, -1).takeIf { it > 0 }
        ).fromRequest(intent).takeIf { AnimeBinding.permits(this,it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tuned = savedInstanceState?.getString("tuned_id") ?: intent.getStringExtra("tuned_id")
        channelIndex = if (tuned!=null) lineup.indexOfFirst { it.id==tuned }
            else savedInstanceState?.getInt("channel") ?: intent.getIntExtra("channel_index", -1)
        rendered = false
        forgotPack = savedInstanceState?.getBoolean("forgot_pack")==true
        allowFallback = savedInstanceState==null && intent.getBooleanExtra("allow_next",false)
        accountKey
        if (intent.hasExtra("anime_number")) progressStore.captureAnimeViewer()
        nextOffered = savedInstanceState?.getBoolean("nextOffered") == true
        correctedLive = savedInstanceState?.getBoolean("corrected") == true
        liveRecovered = savedInstanceState?.getBoolean("recovered") == true
        position = savedInstanceState?.getLong("position") ?: intent.getLongExtra("file_start",0L)
        speed = savedInstanceState?.getFloat("speed",1f) ?: 1f
        playWhenReady = savedInstanceState?.getBoolean("resume") ?: true
        resumeApplied = savedInstanceState?.getBoolean("resumeApplied") ?: false
        retryCount = savedInstanceState?.getInt("manual_retries",0)?.coerceIn(0,MAX_RETRIES) ?: 0
        if (!live) issue = savedInstanceState?.getString("video_error")?.let { code ->
            PlaybackIssue.values().firstOrNull { it.name==code }
        }
        if (savedInstanceState?.getBoolean("rate_limited") == true) issue = PlaybackIssue.RATE_LIMITED

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply { useController = false }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(46), dp(44), dp(46), dp(28))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0xe6090a13.toInt())
            )
        }
        if (streamUrl == null || live) {
            panel.addView(caption(if (live) "Live TV" else "Offline preview", 13, 0xffdfb7f6.toInt()))
        }
        heading = caption(lineup.getOrNull(channelIndex)?.name ?: intent.getStringExtra("anime_heading") ?: intent.getStringExtra(EXTRA_TITLE) ?: "Onibi", 28, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(heading)
        if (live && lineup.isNotEmpty()) {
            programmeInfo=caption("",16,0xfff1ebfa.toInt()).apply {
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                visibility=View.GONE
                panel.addView(this)
            }
        }
        (intent.getStringExtra("anime_caption") ?: intent.getStringExtra(EXTRA_SUBTITLE))?.takeIf(String::isNotBlank)?.let {
            panel.addView(caption(it, 16, 0xffd9dde5.toInt()))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1_000
            progressTintList = ColorStateList.valueOf(0xffcfbcff.toInt())
            visibility = View.GONE
        }
        panel.addView(progress, LinearLayout.LayoutParams(-1, dp(12)).apply { topMargin = dp(8) })
        time = caption("", 14, Color.WHITE).apply { visibility = View.GONE }
        panel.addView(time)
        details = caption("", 14, 0xffcfbcff.toInt()).apply { visibility = View.GONE }
        panel.addView(details)
        status = caption("", 15, 0xffe8eaf2.toInt()).apply {
            setPadding(0, dp(10), 0, 0)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.addView(status)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)
        status.text = "Opening video…"
    }

    override fun onStart() {
        super.onStart()
        if (live && intent.hasExtra("lineup")) {
            if (channelIndex !in lineup.indices || feed==null ||
                LiveFeed.open(this,intent)?.scope!=intent.getStringExtra("lineup_scope")) {
                android.widget.Toast.makeText(this,"Reopen the channel list to continue.",android.widget.Toast.LENGTH_SHORT).show()
                finish()
                return
            }
            refreshProgramme()
        }
        // A lifecycle transition after an error is not permission to open the failed stream again.
        if (!live && issue!=null) {
            showPanel()
            return
        }
        startPlayer()
    }

    private fun rejectAudio() {
        if (isFinishing || !checkingAudio) return
        panel.removeCallbacks(audioTimeout)
        allowFallback=false
        setResult(RESULT_CANCELED,Intent().putExtra("audio_rejected",requiredAudio))
        finish()
    }

    // Hold this one selection paused until Media3 reports a playable main audio track.
    // An override has to take effect before playback or a resume seek can start.
    private fun confirmAudio(session: ExoPlayer) {
        val wanted = requiredAudio ?: return
        if (!checkingAudio || issue!=null || isFinishing || session!==player ||
            session.playbackState!=Player.STATE_READY) return
        var preferred: TrackSelectionOverride? = null
        for (group in session.currentTracks.groups) {
            if (group.type!=C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSupported(i)) continue
                val track = group.getTrackFormat(i)
                val special = track.roleFlags and (C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_VIDEO) != 0
                if (AnimeAudio.track(track.language,track.label,special)!=wanted) continue
                if (group.isTrackSelected(i)) {
                    panel.removeCallbacks(audioTimeout)
                    checkingAudio=false
                    resumeSelection(session)
                    return
                }
                if (preferred==null) preferred=TrackSelectionOverride(group.mediaTrackGroup,i)
            }
        }
        if (preferred==null) return rejectAudio()
        if (!requestedAudio) {
            requestedAudio=true
            session.trackSelectionParameters=session.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,false).setOverrideForType(preferred).build()
        }
        if (checkingAudio && !audioTimer) {
            audioTimer=true
            panel.postDelayed(audioTimeout,3000)
        }
    }

    private fun resumeSelection(session: ExoPlayer) {
        val resume = resumePercent
        if (!resumeApplied && resume!=null) {
            resumeApplied=true
            if (session.duration>0 && session.isCurrentMediaItemSeekable)
                session.seekTo((session.duration*resume/100).toLong())
        }
        session.playWhenReady=playWhenReady
    }

    private fun startPlayer() {
        if (player!=null || isFinishing) return
        if (issue == PlaybackIssue.RATE_LIMITED || (isTorBox && TorBoxRequests(applicationContext).blocked())) {
            issue = PlaybackIssue.RATE_LIMITED
            if (!live) setResult(RESULT_CANCELED,Intent().putExtra("rate_limited",isTorBox)
                .putExtra("playback_issue",PlaybackIssue.RATE_LIMITED.name))
            showPanel()
            return
        }
        if (intent.hasExtra("play_token") && streamUrl.isNullOrEmpty()) {
            finish()
            return
        }
        if (intent.hasExtra(EXTRA_TRAKT_IMDB) && (trackedTitle==null || tracker.connectionKey()!=accountKey ||
            trackedTitle?.let { !AnimeBinding.permits(this,it) || (it.absolute!=null && !progressStore.sameViewer()) }==true)) {
            finish()
            return
        }
        if (nativeAnime!=null && (nativeNumber !in 1..10000 || !animeProgress.current() ||
            animeProgress.scope!=intent.getStringExtra("anime_scope"))) {
            finish()
            return
        }
        val localClip = streamUrl == null
        val uri = if (localClip) Uri.parse("android.resource://$packageName/${R.raw.onibi_preview}")
            else if (intent.getBooleanExtra("local_document",false)) Uri.parse(streamUrl.orEmpty()).takeIf { it.scheme == "content" }
            else runCatching { Uri.parse(OnibiHttp.parseUrl(streamUrl.orEmpty()).toString()) }.getOrNull()
        if (uri == null) {
            issue = PlaybackIssue.UNAVAILABLE
            if (!live) setResult(RESULT_CANCELED,Intent().putExtra("playback_issue",PlaybackIssue.UNAVAILABLE.name))
            showPanel()
            return
        }
        issue = null
        TmdbArtworkView.cancelPrefetch()
        if (BrowsePerformance.light) TmdbArtworkView.trimCache()
        val transport = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
        val jellyId = intent.getStringExtra("jelly_item")
        val authenticated = jellyId?.let { id ->
            JellySession.read(this)?.takeIf { it.scope==intent.getStringExtra("jelly_scope") &&
                JellySession.valid(id) && it.stream(id)==uri.toString() }
        }
        val news = intent.getStringExtra("news_scope")
        val siteName = intent.getStringExtra("anime_site")
        val site = AnimeSite.values().firstOrNull { it.name==siteName }
        if ((siteName!=null && (jellyId!=null || news!=null || site?.address(uri.toString(),ownQuery=true)!=uri.toString())) ||
            (jellyId!=null && authenticated==null) || (news!=null && (jellyId!=null ||
            !Easynews.validDownload(uri.toString()) || !Easynews.current(applicationContext,news)))) {
            issue = PlaybackIssue.UNAVAILABLE
            if (!live) setResult(RESULT_CANCELED,Intent().putExtra("playback_issue",PlaybackIssue.UNAVAILABLE.name))
            showPanel()
            return
        }
        val httpFactory: androidx.media3.datasource.DataSource.Factory = when {
            site!=null -> androidx.media3.datasource.DataSource.Factory {
                AnimeFileSource(site,uri.toString())
            }
            news!=null -> androidx.media3.datasource.DataSource.Factory {
                EasynewsFileSource(applicationContext,news,uri.toString())
            }
            authenticated!=null -> androidx.media3.datasource.DataSource.Factory {
                JellyFileSource(authenticated,uri.toString())
            }
            else -> transport
        }
        val base = DefaultDataSource.Factory(this,httpFactory)
        val input = if (site!=null) androidx.media3.datasource.ResolvingDataSource.Factory(base) { spec ->
            val resource = spec.uri
            if (site.address(resource.toString(),true)!=resource.toString() &&
                !(resource.scheme=="content" && resource==externalText?.uri)) throw java.io.IOException("Invalid episode resource")
            spec
        } else if (live && channelIndex >= 0) androidx.media3.datasource.DataSource.Factory {
            LiveFormat(base.createDataSource()) { ambiguousLive }
        } else base
        ambiguousLive = uri.toString().takeIf { live && !correctedLive && !isHls(it,null) && !intent.getBooleanExtra("hls",false) }
        val policy = if (isTorBox || authenticated!=null || news!=null || site!=null) object : DefaultLoadErrorHandlingPolicy(0) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo) = C.TIME_UNSET
            override fun isEligibleForFallback(exception: java.io.IOException) = false
        } else PlaybackLoadPolicy
        val sources = DefaultMediaSourceFactory(input).setLoadErrorHandlingPolicy(policy)
        val media = MediaItem.Builder().setUri(uri).apply {
            externalText?.let { setSubtitleConfigurations(listOf(it)) }
            if (correctedLive || intent.getBooleanExtra("hls", false) || isHls(uri.toString(), null)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val session = ExoPlayer.Builder(this).setMediaSourceFactory(sources).build()
        player = session
        playerView.player = session
        session.setAudioAttributes(AudioAttributes.DEFAULT, true)
        if (!live) session.setPlaybackSpeed(speed)
        session.trackSelectionParameters = selectedTracks ?: PlaybackPreferences.defaults(this, session.trackSelectionParameters,
            trackedTitle?.anime!=null || intent.getBooleanExtra("anime_playback",false))
        if (externalText != null && selectedTracks == null) enableText(session)
        session.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                if (player === session) stats.dropped += droppedFrames
            }
        })
        if (localClip) session.repeatMode = Player.REPEAT_MODE_ONE
        val resume = resumePercent
        val shouldSeek = !live && !localClip && !resumeApplied && resume != null
        checkingAudio=requiredAudio!=null && !manualAudio
        requestedAudio=false
        audioTimer=false
        session.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player !== this@PreviewActivity.player) return
                if (checkingAudio && events.containsAny(Player.EVENT_TRACKS_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED))
                    confirmAudio(session)
                stats.state(player.isPlaying, player.playbackState == Player.STATE_BUFFERING, player.playWhenReady)
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYER_ERROR)) showPanel()
            }

            override fun onRenderedFirstFrame() {
                if (session !== player) return
                if (!live && issue==null && !isFinishing) {
                    setResult(RESULT_CANCELED)
                    lastHttp = null
                }
                rendered = true
                allowFallback = false
                ambiguousLive = null
                val now = SystemClock.elapsedRealtime()
                if (firstFrameAt==null) firstFrameAt = (now-openedAt).coerceAtLeast(0)
                stats.firstFrame(now)
                observePlaying()
                if (session.isPlaying && !reportedStart) reportedStart = report("start", session)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (session !== player) return
                if (playbackState==Player.STATE_READY && preparedMs==null) preparedMs=(SystemClock.elapsedRealtime()-openedAt).coerceAtLeast(0)
                if (playbackState == Player.STATE_ENDED) {
                    pauseTracking(session)
                    offerNext(session)
                }
                if (playbackState == Player.STATE_READY && shouldSeek && !resumeApplied && !checkingAudio)
                    resumeSelection(session)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (session !== player) return
                observePlaying()
                if (isPlaying && rendered && !reportedStart) {
                    reportedStart = report("start", session)
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (session === player && !playWhenReady && rendered) pauseTracking(session)
            }
            override fun onPlayerError(error: PlaybackException) {
                if (session !== player || isFinishing) return
                val http = PlaybackLoadPolicy.status(error)
                val current = streamUrl
                if (live && http == null && session.playWhenReady && channelIndex in lineup.indices && current != null) {
                    if (!correctedLive && !rendered && ambiguousLive == current &&
                        generateSequence<Throwable>(error) { it.cause }.take(10).any { it is LivePlaylist }) {
                        ambiguousLive = null
                        correctedLive = true
                        recovery = "Live playlist detected"
                        session.stop()
                        session.setMediaItem(MediaItem.Builder().setUri(current).setMimeType(MimeTypes.APPLICATION_M3U8).build())
                        session.prepare()
                        return
                    }
                    if (!liveRecovered && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                        liveRecovered = true
                        recovery = "Returned to live edge"
                        session.seekToDefaultPosition()
                        session.prepare()
                        return
                    }
                }
                panel.removeCallbacks(audioTimeout)
                requestedAudio=false
                audioTimer=false
                val failure = PlaybackIssue.classify(error.errorCode,http)
                lastHttp = http?.takeIf { it in 100..599 }
                val result = Intent().putExtra("playback_issue",failure.name).putExtra("http_status",lastHttp ?: 0)
                if (!live) setResult(RESULT_CANCELED,result)
                if (http==429 && isTorBox) {
                    val retry = generateSequence<Throwable>(error) { it.cause }.take(10)
                        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.headerFields
                        ?.entries?.firstOrNull { it.key.equals("Retry-After",true) }?.value?.firstOrNull()
                    TorBoxRequests(applicationContext).blockFor(OnibiHttp.retryAfterSeconds(retry))
                    setResult(RESULT_CANCELED,result.putExtra("rate_limited",true))
                }
                val switch = !live && !isTorBox && shouldSwitch(allowFallback,rendered,failure)
                allowFallback = false
                if (switch) {
                    setResult(NEXT_SOURCE,result)
                    finish()
                    return
                }
                issue = failure
                showPanel()
            }
        })
        session.setMediaItem(media, if (live) C.TIME_UNSET else position)
        session.playWhenReady = playWhenReady && !shouldSeek && !checkingAudio
        val now = SystemClock.elapsedRealtime()
        openedAt = if (rendered) now else intent.getLongExtra("ready_at",now)
        firstFrameAt = null
        preparedMs = null
        stats = PlaybackStats(if (rendered) now else intent.getLongExtra("started_at", now))
        session.prepare()
        showPanel()
    }

    override fun onStop() {
        allowFallback=false
        guideGeneration++
        panel.removeCallbacks(updateProgramme)
        panel.removeCallbacks(audioTimeout)
        panel.removeCallbacks(sample)
        ambiguousLive = null
        menu?.dismiss()
        menu = null
        panel.removeCallbacks(hidePanel)
        panel.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val active = player
        playerView.player = null
        player = null
        active?.let {
            selectedTracks = it.trackSelectionParameters
            position = it.currentPosition
            if (rendered && it.isCurrentMediaItemSeekable && accountKey == tracker.connectionKey()) {
                fileId?.let { id -> FileProgress(this,accountKey).save(id,position,it.duration) }
            }
            pauseTracking(it)
            if (!checkingAudio && (resumeApplied || resumePercent == null)) playWhenReady = it.playWhenReady
            it.release()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            streamToken?.let { PlaySession.release(it) }
            intent.getStringExtra("lineup")?.let { LiveLineups.forget(it) }
        }
        guideWorker.shutdownNow()
        super.onDestroy()
    }

    private fun offerNext(active: Player) {
        val current = trackedTitle ?: return
        if (nextOffered || !current.series || !rendered || viewingMs<1000 || menu!=null) return
        nextOffered = true
        // Return to the original AniList entry. Do not read future metadata or prepare a stream here.
        val n = current.absolute
        if (n!=null && current.anime!=null && intent.hasExtra("find_next_anime") &&
            intent.getBooleanExtra("from_anime_map",false)) {
            if (!intent.getBooleanExtra("find_next_anime",false) || !progressStore.sameViewer() || !progressStore.finished(current) ||
                !AnimeBinding.permits(this,current)) return
            menu = AlertDialog.Builder(this).setTitle("Finished AniList episode $n")
                .setMessage("Look up episode ${n+1}? AniList progress stays unchanged.")
                .setOnKeyListener(RemoteGuard()).setNegativeButton("Stay here",null)
                .setPositiveButton("Find next episode") { _,_ ->
                    if (player===active && active.playbackState==Player.STATE_ENDED &&
                        accountKey==tracker.connectionKey() && AnimeBinding.permits(this,current)) {
                        setResult(RESULT_OK,Intent().putExtra("next_number",n+1))
                        finish()
                    }
                }.setOnDismissListener { menu=null }.show()
            return
        }
        guideWorker.execute {
            val next = progressStore.nextAfter(current) ?: return@execute
            runOnUiThread {
                if (active!==player || isFinishing || active.playbackState!=Player.STATE_ENDED || menu!=null) return@runOnUiThread
                menu = AlertDialog.Builder(this).setTitle("Next episode · ${Edition.label(next)}")
                    .setMessage("S${next.season} E${next.episode}  ·  ${next.title}")
                    .setOnKeyListener(RemoteGuard())
                    .setNegativeButton("Stay here",null)
                    .setPositiveButton("Continue") { _,_ ->
                        if (player===active && AnimeBinding.permits(this,next)) {
                            setResult(RESULT_OK,Intent().putExtra("continue_episode",next.encodeTitle().toString()))
                            finish()
                        }
                    }.setOnDismissListener { menu=null }.show()
            }
        }
    }

    private fun pauseTracking(active: Player) {
        checkpoint(active)
        if (!reportedStart) return
        reportedStart = false
        if (active.duration > 0) report(if (active.currentPosition.toDouble()/active.duration >= 0.95 && viewingMs >= 1000)
            "stop" else "pause",active)
    }

    private fun report(action: String, session: Player): Boolean {
        val entry = trackedTitle ?: return false
        val client = tracker
        val key = accountKey ?: return false
        if (!AnimeBinding.permits(this,entry) || (entry.absolute!=null && !progressStore.sameViewer())) return false
        // Retain the canonical TV route for explicitly confirmed seasons. Automatic
        // mappings still require corroborating TVDB coordinates before scrobbling.
        if (entry.series && entry.absolute!=null &&
            (entry.tvdbSeason!=entry.season || entry.tvdbEpisode!=entry.episode) &&
            entry.anime?.let { AnimeBinding.get(this,it)?.token }!=entry.mapping) return false
        val duration = session.duration
        if (duration <= 0) return false
        val progress = session.currentPosition * 100.0 / duration.toDouble()
        val app = applicationContext
        trackerQueue.execute {
            if (client.connectionKey() == key && AnimeBinding.permits(app,entry)) {
                if (action == "start") runCatching { client.scrobble(action,entry,progress,key) }
                else runCatching { SyncQueue(app,key).submit(action,entry,progress) }
            }
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("channel", channelIndex)
        if (live) lineup.getOrNull(channelIndex)?.let { outState.putString("tuned_id",it.id) }
        outState.putFloat("speed",speed)
        outState.putBoolean("nextOffered",nextOffered)
        outState.putBoolean("forgot_pack",forgotPack)
        outState.putBoolean("corrected",correctedLive)
        outState.putBoolean("recovered",liveRecovered)
        outState.putLong("position", player?.currentPosition ?: position)
        val playing = if (!checkingAudio && (resumeApplied || resumePercent == null)) player?.playWhenReady ?: playWhenReady
            else playWhenReady
        outState.putBoolean("resume", playing)
        outState.putBoolean("resumeApplied", resumeApplied)
        outState.putBoolean("rate_limited", issue == PlaybackIssue.RATE_LIMITED)
        outState.putInt("manual_retries",retryCount)
        if (!live) outState.putString("video_error",issue?.name)
        super.onSaveInstanceState(outState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val channelKey = code==KeyEvent.KEYCODE_CHANNEL_UP || code==KeyEvent.KEYCODE_CHANNEL_DOWN
        if (code !in playbackKeys && !(live && channelKey)) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val active = player
        if (active==null) {
            if (event.repeatCount==0 && code in retryKeys && issue?.canRetryNow==true && retryCount<MAX_RETRIES) {
                retryCount++
                issue = null
                recovery = "Manual retry $retryCount"
                playWhenReady = true
                startPlayer()
            }
            return true
        }
        val forward = code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        val rewind = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND
        if (event.repeatCount != 0 && !(forward || rewind)) return true
        val error = issue
        when {
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_INFO ->
                details.visibility = if (details.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            live && error!=PlaybackIssue.RATE_LIMITED && lineup.isNotEmpty() && code==KeyEvent.KEYCODE_DPAD_DOWN -> chooseChannel(active)
            live && (channelKey || code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_DPAD_LEFT) -> {
                if (event.repeatCount!=0 || error==PlaybackIssue.RATE_LIMITED || lineup.size<2) return true
                val step=if (code==KeyEvent.KEYCODE_DPAD_RIGHT || code==KeyEvent.KEYCODE_CHANNEL_UP) 1 else -1
                tune(active,Math.floorMod(channelIndex+step,lineup.size))
            }
            error != null -> {
                if (error.canRetryNow && retryCount < MAX_RETRIES && code in retryKeys) {
                    if (isTorBox && TorBoxRequests(applicationContext).blocked()) {
                        issue = PlaybackIssue.RATE_LIMITED
                        setResult(RESULT_CANCELED,Intent().putExtra("rate_limited",true))
                        showPanel()
                        return true
                    }
                    retryCount++
                    issue = null
                    openedAt = SystemClock.elapsedRealtime()
                    firstFrameAt = null
                    preparedMs = null
                    recovery = "Manual retry $retryCount"
                    stats = PlaybackStats(openedAt)
                    if (live) active.seekToDefaultPosition()
                    active.prepare()
                    if (!checkingAudio) active.play()
                }
            }
            checkingAudio -> {
                if (code==KeyEvent.KEYCODE_MEDIA_PAUSE) playWhenReady=false
                if (code==KeyEvent.KEYCODE_MEDIA_PLAY) playWhenReady=true
            }
            code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_MENU -> chooseTracks(active)
            forward || rewind -> {
                val target = seek.position(event.eventTime, event.repeatCount > 0, forward,
                    active.currentPosition, active.duration, active.isCurrentMediaItemSeekable, live, streamUrl == null)
                if (target != null) {
                    previousTime = -1
                    stats.seek()
                    active.seekTo(target)
                }
            }
            code == KeyEvent.KEYCODE_MEDIA_PAUSE -> active.pause()
            code != KeyEvent.KEYCODE_MEDIA_PLAY && active.playWhenReady &&
                active.playbackState != Player.STATE_ENDED -> active.pause()
            else -> {
                if (active.playbackState == Player.STATE_ENDED) active.seekToDefaultPosition()
                active.play()
            }
        }
        showPanel()
        return true
    }

    private fun showPanel() {
        val active = player
        val error = issue
        val playing = active?.isPlaying == true
        val ending = active?.playbackState == Player.STATE_ENDED
        panel.removeCallbacks(hidePanel)
        panel.removeCallbacks(tick)
        panel.visibility = View.VISIBLE
        if (error == null && active?.playWhenReady == true && !ending) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val state = when {
            error != null -> if (error.canRetryNow && retryCount < MAX_RETRIES)
                "${error.message}  ·  Select to retry  ·  Back for other sources"
                else "${error.message}  ·  Press Back to return"
            checkingAudio -> "Checking the audio track…  ·  Back to cancel"
            active == null || active.playbackState == Player.STATE_IDLE -> "Opening video…"
            active.playbackState == Player.STATE_BUFFERING -> "Buffering…"
            ending -> "Finished  ·  Select to replay"
            playing -> if (live) "Live  ·  Select to pause" else "Playing  ·  Select to pause"
            else -> "Paused  ·  Select to resume"
        }
        status.text = if (error == null && active?.playbackState == Player.STATE_READY)
            listOf(state, "↑ Info", if (live && lineup.isNotEmpty()) "← → Switch  ·  ↓ Channels  ·  Menu for audio" else "↓ Audio & subtitles").joinToString("  ·  ") else state
        tick.run()
        if (playing && error == null && menu == null) panel.postDelayed(hidePanel, 3_200)
    }

    private fun diagnostics(): String {
        val format = player?.videoFormat
        val video = listOfNotNull(format?.sampleMimeType,format?.takeIf { it.height>0 }?.let { "${it.height}p" },
            player?.audioFormat?.sampleMimeType).joinToString("  ·  ")
        val timing = if (!intent.hasExtra("offer_ms")) "" else
            "\nFirst offer ${intent.getLongExtra("offer_ms",0)} ms  ·  Choosing ${intent.getLongExtra("choice_ms",0)} ms  ·  Opening ${intent.getLongExtra("resolve_ms",0)} ms"
        val stages = listOfNotNull(preparedMs?.let { "Ready $it ms" },firstFrameAt?.let { "Player to picture $it ms" },
            recovery.takeIf { it.isNotEmpty() }).joinToString("  ·  ")
        val kind = SourceKind.values().firstOrNull { it.name==intent.getStringExtra("source_kind") }?.name
        val detail = listOfNotNull(kind,issue?.message,lastHttp?.let { "HTTP $it" }).joinToString("  ·  ")
        return listOf(stats.summary()+timing,stages,video,detail).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun refreshProgramme() {
        val info=programmeInfo ?: return
        val c=lineup.getOrNull(channelIndex) ?: return
        val scope=feed?.scope ?: return
        val version=++guideGeneration
        panel.removeCallbacks(updateProgramme)
        panel.postDelayed(updateProgramme,60_000L)
        guideWorker.execute {
            val text = runCatching {
                GuideStore(applicationContext,scope).use { store ->
                    store.nowNext(c,epochNow()).label()
                }
            }.getOrNull().orEmpty()
            runOnUiThread {
                if (version!=guideGeneration || isFinishing || isDestroyed) return@runOnUiThread
                info.text=text
                info.visibility=if (text.isBlank()) View.GONE else View.VISIBLE
            }
        }
    }

    private fun tune(active: Player,index: Int) {
        if (active!==player || index !in lineup.indices || index==channelIndex ||
            issue==PlaybackIssue.RATE_LIMITED || SystemClock.elapsedRealtime()-lastSwitch<350) return
        val channel=lineup[index]
        val target=channelUrl(channel.id)
        if (target.isNullOrBlank()) {
            android.widget.Toast.makeText(this,"Channel unavailable. Refresh the playlist.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        lastSwitch=SystemClock.elapsedRealtime()
        previousChannel=channelIndex
        channelIndex=index
        heading.text=channel.name
        programmeInfo?.visibility=View.GONE
        refreshProgramme()
        retryCount=0
        issue=null
        lastHttp=null
        rendered=false
        openedAt=lastSwitch
        firstFrameAt=null
        preparedMs=null
        recovery=""
        stats=PlaybackStats(openedAt)
        active.stop()
        active.clearMediaItems()
        correctedLive=false
        liveRecovered=false
        ambiguousLive=target.takeUnless { isHls(it,null) }
        active.trackSelectionParameters=PlaybackPreferences.defaults(this,active.trackSelectionParameters)
        active.setMediaItem(MediaItem.fromUri(target))
        active.prepare()
        active.play()
    }

    private fun chooseChannel(active: Player,start: Int=channelIndex/40*40) {
        if (menu!=null || player!==active || start !in lineup.indices) return
        val source=feed ?: return
        val end=minOf(start+40,lineup.size)
        val labels=mutableListOf<String>()
        val actions=mutableListOf<()->Unit>()
        fun row(label: String,open: ()->Unit) { labels+=label; actions+=open }
        if (previousChannel in lineup.indices) row("Last channel  ·  ${lineup[previousChannel].name}") { tune(active,previousChannel) }
        if (start>0) row("Previous channels") { chooseChannel(active,start-40) }
        val first=labels.size
        for (i in start until end) row(lineup[i].name) { tune(active,i) }
        if (end<lineup.size) row("More channels") { chooseChannel(active,end) }
        val selected=if (channelIndex in start until end) first+channelIndex-start else -1
        val adapter=android.widget.ArrayAdapter(this,android.R.layout.select_dialog_singlechoice,labels.toMutableList())
        val dialogWindow=AlertDialog.Builder(this).setTitle("Channels  ·  ${start+1}–$end of ${lineup.size}")
            .setOnKeyListener(RemoteGuard())
            .setSingleChoiceItems(adapter,selected) { dialog,index ->
                dialog.dismiss()
                panel.post { if (player===active && !isFinishing) actions[index]() }
            }
            .setOnDismissListener {
                menu=null
                if (player===active) showPanel()
            }.show()
        menu=dialogWindow
        dialogWindow.listView.setSelection(if (selected>=0) selected else first)
        guideWorker.execute {
            val updated=runCatching {
                GuideStore(applicationContext,source.scope).use { db ->
                    val now=epochNow()
                    val copy=labels.toMutableList()
                    for (i in start until end) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val subtitle=db.nowNext(lineup[i],now).label()
                        if (subtitle.isNotBlank()) copy[first+i-start]+="\n$subtitle"
                    }
                    copy
                }
            }.getOrNull() ?: return@execute
            runOnUiThread {
                if (player===active && dialogWindow===menu && dialogWindow.isShowing) {
                    val focus=dialogWindow.listView.selectedItemPosition
                    adapter.setNotifyOnChange(false)
                    adapter.clear()
                    adapter.addAll(updated)
                    adapter.notifyDataSetChanged()
                    if (focus>=0) dialogWindow.listView.setSelection(focus)
                }
            }
        }
    }

    private fun enableText(active: Player) {
        active.trackSelectionParameters = active.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false)
            .setPreferredTextLanguages().setIgnoredTextSelectionFlags(0).setSelectUndeterminedTextLanguage(true).build()
    }

    private fun chooseSubtitle() {
        val request = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivityForResult(request,703) }.onFailure {
            android.widget.Toast.makeText(this,"No document picker available.",android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 703 || resultCode != RESULT_OK || live || isTorBox) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        val name = runCatching {
            contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty()
        val mime = when (name.substringAfterLast('.').lowercase()) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "vtt" -> MimeTypes.TEXT_VTT
            else -> {
                android.widget.Toast.makeText(this,"Choose a .srt or .vtt file.",android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        val sub = MediaItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setLabel("Local subtitles")
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        externalText = sub
        selectedTracks = null
        player?.let { active ->
            val item = active.currentMediaItem ?: return@let
            enableText(active)
            active.setMediaItem(item.buildUpon().setSubtitleConfigurations(listOf(sub)).build(),active.currentPosition)
            active.prepare()
        }
    }

    private fun chooseTracks(active: Player) {
        if (menu != null) return
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(type: Int, name: String, override: TrackSelectionOverride? = null, disabled: Boolean = false) {
            options += name to {
                val parameters = active.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, disabled)
                if (type==C.TRACK_TYPE_AUDIO) manualAudio=true
                if (override != null) parameters.setOverrideForType(override)
                active.trackSelectionParameters = parameters.build()
            }
        }
        val episode = trackedTitle
        if (episode != null || nativeAnime!=null) options += "Change source and keep my place" to {
            val percent = if (active.duration > 0) active.currentPosition*100.0/active.duration else 0.0
            setResult(RESULT_OK,Intent().putExtra("switch_progress",percent))
            finish()
        }
        val pack = intent.getStringExtra("pack_hash")
        if (episode != null && episode.series && rendered && pack != null) {
            val memory = SourceMemory(this)
            fun setPreference(forget: Boolean) {
                if (accountKey!=tracker.connectionKey() || (episode.absolute!=null && !progressStore.sameViewer()) ||
                    !AnimeBinding.permits(this,episode)) return
                forgotPack = forget
                memory.savePack(episode,if (forget) null else pack,intent.getStringExtra("pack_torrent"))
                android.widget.Toast.makeText(this,if (forget) "Pack forgotten" else "Pack preferred for this season",
                    android.widget.Toast.LENGTH_SHORT).show()
            }
            if (memory.pinned(episode)?.key!=pack)
                options += "Prefer this pack for season ${episode.season}" to { setPreference(false) }
            if (memory.pack(episode)==pack)
                options += "Forget this season pack" to { setPreference(true) }
        }
        for (type in listOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_TEXT)) {
            val audio = type == C.TRACK_TYPE_AUDIO
            val label = if (audio) "Audio" else "Subtitles"
            val groups = active.currentTracks.groups.filter { it.type == type }
            if (groups.none { it.isSupported }) continue
            add(type, "$label  ·  Automatic")
            if (!audio) add(type, "$label  ·  Off", disabled = true)
            var count = 0
            for (group in groups) {
                for (i in 0 until group.length) {
                    if (!group.isTrackSupported(i)) continue
                    count++
                    val format = group.getTrackFormat(i)
                    val language = format.language?.takeUnless { it == "und" }
                    val description = listOfNotNull(format.label, language).distinct()
                        .joinToString("  ·  ").ifBlank { "Track $count" }
                    val selected = if (group.isTrackSelected(i)) "  ✓" else ""
                    add(type, "$label  ·  $description$selected", TrackSelectionOverride(group.mediaTrackGroup, i))
                }
            }
        }
        if (!live) {
            if (!isTorBox && streamUrl != null) options += "Add local subtitles  ·  SRT or VTT" to { chooseSubtitle() }
            if (active.isCurrentMediaItemSeekable) options += "Start from the beginning" to { active.seekTo(0) }
            for (rate in listOf(0.75f,1f,1.25f,1.5f,2f)) {
                options += ("Speed  ·  $rate×" + if (speed == rate) "   ✓" else "") to {
                    speed = rate
                    active.setPlaybackSpeed(rate)
                }
            }
        }
        val builder = AlertDialog.Builder(this).setTitle("Playback")
        if (options.isEmpty()) builder.setMessage("No selectable tracks in this video.")
        else builder.setItems(options.map { it.first }.toTypedArray()) { _, index ->
            if (player === active) options[index].second()
        }
        menu = builder.setOnKeyListener(RemoteGuard()).setNegativeButton("Close", null).setOnDismissListener {
            menu = null
            if (player === active) showPanel()
        }.show()
    }

    private fun caption(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        internal const val NEXT_SOURCE = RESULT_FIRST_USER + 3
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_STREAM_URL = "stream_url"
        const val EXTRA_LIVE = "is_live"
        internal const val EXTRA_TRAKT_IMDB = "trakt_imdb"
        internal const val EXTRA_SEASON = "season"
        internal const val EXTRA_EPISODE = "episode"
        internal const val EXTRA_RESUME = "resume_percent"
        private const val MAX_RETRIES = 2
        private val retryKeys = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        private val trackerQueue = Executors.newSingleThreadExecutor()
        private val playbackKeys = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO
        )
    }
}
