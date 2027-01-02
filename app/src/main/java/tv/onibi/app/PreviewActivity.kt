package tv.onibi.app

import android.content.Intent
import androidx.media3.exoplayer.analytics.AnalyticsListener
import android.app.Activity
import android.app.AlertDialog
import android.os.SystemClock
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
    private var playbackListener: Player.Listener? = null
    private var analyticsListener: AnalyticsListener? = null
    private var transferred = false
    private var fromShortcut = false
    private lateinit var owner: PlaybackOwner
    private var subtitleAccess = SubtitleAccess()
    private var position = 0L
    private var playWhenReady = true
    private lateinit var panel: LinearLayout
    private lateinit var controls: TransportRow
    private lateinit var toggle: PlayerButton
    private val controlsOpen get() = controls.visibility==View.VISIBLE
    private lateinit var progress: PlaybackTimeline
    private lateinit var timeline: LinearLayout
    private lateinit var time: TextView
    private lateinit var length: TextView
    private lateinit var remainingTime: TextView
    private lateinit var playbackState: TextView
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
    private val spokenOrder by lazy { PlaybackPreferences.audioOrder(this,
        nativeAnime!=null || trackedTitle?.anime!=null || intent.getBooleanExtra("anime_playback",false)) }
    private val audioTimeout = Runnable {
        audioTimer=false
        if (checkingAudio && issue==null && player?.playbackState==Player.STATE_READY) rejectAudio()
    }
    private val seek = SeekSteps()
    private var stats = PlaybackStats(0)
    private val hidePanel = Runnable {
        if (player?.isPlaying == true && issue == null && !controlsOpen && menu==null) {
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
            timeline.visibility = if (timed) View.VISIBLE else View.GONE
            remainingTime.visibility=timeline.visibility
            if (timed) {
                val now = active.currentPosition.coerceIn(0L, duration)
                val rate = active.playbackParameters.speed
                val end = System.currentTimeMillis() + ((duration-now)/rate).toLong()
                val finish = android.text.format.DateFormat.getTimeFormat(this@PreviewActivity).format(java.util.Date(end))
                val remaining = playbackTime(((duration-now)/rate).toLong())
                val endTime = if (active.isPlaying) "   ·   Ends at $finish" else ""
                val pace = if (rate==1f) "" else "   ·   ${rate}×"
                time.text=playbackTime(now)
                length.text=playbackTime(duration)
                remainingTime.text="$remaining left$pace$endTime"
                progress.update(now,active.bufferedPosition,duration)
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
    private var episodeState=EpisodeState()
    private lateinit var overlay: EpisodeOverlay
    private var episodeJob: java.util.concurrent.Future<*>?=null
    private var episodeGeneration=0
    private var nextRequested=false
    private var foreground=false
    private var episodeViewer: String?=null
    private val sourceOptions by lazy { intent.getBundleExtra("source_options") ?: Bundle() }
    private val isEpisode by lazy {
        !live && intent.getBooleanExtra("verified_episode",false) &&
            ((trackedTitle?.season ?: 0)>0 || nativeAnime!=null && sourceOptions.getInt("anime_number",0)>0)
    }
    private val animeId get()=nativeAnime ?: trackedTitle?.anime
    private val animeNumber get()=if (nativeAnime!=null) nativeNumber else trackedTitle?.absolute
    private val manualSelection get()=sourceOptions.getBoolean("manual",false)
    private val runNumber by lazy { intent.getIntExtra(RUN_NUMBER,1).coerceIn(1,10000) }
    private lateinit var episodeOptions: EpisodeOptions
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
                if (!animeSession && tracker.allowed(title)) ViewingHistory(this@PreviewActivity).record(title.series,intent)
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
    private val animeSession get()=animeId!=null || intent.getBooleanExtra("anime_playback",false)
    private val introStore by lazy { getSharedPreferences("onibi_intro_times",MODE_PRIVATE) }
    private val animeSkipKey by lazy {
        val source=intent.getStringExtra("source_hash")?.takeIf { it.isNotBlank() }
        if (!isEpisode || animeId==null || animeNumber==null || source==null) null
        else opaque("${animeProgress.scope}/$animeId/$animeNumber/$source")
    }
    private var sentStart=false
    private var sentFinish=false
    private fun syncAnime(active: Player) {
        val id=animeId ?: return
        val n=animeNumber ?: if (trackedTitle?.series==false) 1 else return
        if (n !in 1..10000 || !animeProgress.current() || nativeAnime!=null &&
            intent.getStringExtra("anime_scope")!=animeProgress.scope) return
        if (trackedTitle?.let { !AnimeBinding.permits(this,it) || !progressStore.sameViewer() }==true) return
        val movie=!isEpisode
        animeProgress.save(id,n,active.currentPosition,active.duration,
            intent.getStringExtra("anime_heading") ?: sourceOptions.getString("title"),movie)
        val viewer=episodeViewer
        val finished=playbackComplete(active.currentPosition,active.duration,!movie)
        if (sentFinish || !finished && (sentStart || viewingMs<10_000)) return
        sentStart=true
        sentFinish=finished
        // Publish the first position and completion even when the network is offline.
        ShelfChanges.changed(true)
        if (viewer==null) return
        val app=applicationContext
        val profile=animeProgress
        trackerQueue.execute {
            if (!profile.current()) return@execute
            try {
                AniListClient(app).syncEpisode(id,n,viewer,if (finished) "finish" else "start")
                ShelfChanges.changed(true)
            } catch (e: Exception) {
                if (profile.current()) android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (profile.current()) android.widget.Toast.makeText(app,
                        "Saved locally. "+(if (e is ServiceError) e.message else "Check AniList before retrying."),
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // A replay is local to this episode. Check again on the next file so the
    // first new episode after a run of watched ones is still tracked normally.
    private fun replaying():Boolean {
        if (!isEpisode) return false
        episodeState.replay?.let { return it }
        val id=animeId
        val watched=sourceOptions.getBoolean(REPLAY_EPISODE,false) ||
            if (id!=null) animeProgress.read(id)[animeNumber]?.done==true
            else trackedTitle?.let { progressStore.finished(it) }==true
        episodeState.replay=watched
        return watched
    }

    private fun checkpoint(active: Player) {
        if (!rendered || active.duration <= 0 || viewingMs < 1_000) return
        if (lastSavedPosition==active.currentPosition || replaying()) return
        lastSavedPosition=active.currentPosition
        trackedTitle?.let { progressStore.save(it,active.currentPosition,active.duration) }
        if (animeSession) syncAnime(active)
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
        val shortcut = intent.getStringExtra(NowPlaying.SESSION)
        val retained = if (shortcut!=null) {
            val item = NowPlaying.take(this,shortcut)
            if (item==null) {
                android.widget.Toast.makeText(this,"Playback closed. Reopen the title to continue.",android.widget.Toast.LENGTH_SHORT).show()
                return finish()
            }
            setIntent(item.request)
            fromShortcut=true
            item
        } else {
            // Starting another title replaces the old selection, even for a different provider.
            NowPlaying.stop()
            null
        }
        val tuned = savedInstanceState?.getString("tuned_id") ?: intent.getStringExtra("tuned_id")
        channelIndex = if (tuned!=null) lineup.indexOfFirst { it.id==tuned }
            else savedInstanceState?.getInt("channel") ?: intent.getIntExtra("channel_index", -1)
        rendered = false
        forgotPack = savedInstanceState?.getBoolean("forgot_pack")==true
        allowFallback = savedInstanceState==null && intent.getBooleanExtra("allow_next",false)
        accountKey
        if (intent.hasExtra("anime_number")) progressStore.captureAnimeViewer()
        episodeState=retained?.episodeState ?: EpisodeState()
        if (savedInstanceState?.containsKey(REPLAY_EPISODE)==true)
            episodeState.replay=savedInstanceState.getBoolean(REPLAY_EPISODE)
        if (animeId!=null) episodeViewer=AniListClient(applicationContext).connectionKey()
        savedInstanceState?.getString("next_choice")?.let { saved ->
            episodeState.choice=EndChoice.values().firstOrNull { it.name==saved } ?: EndChoice.DEFAULT
        }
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

        if (intent.hasExtra("archive_id")) intent.putExtra("provider_scope",liveAccount?.scope)
        owner = retained?.owner ?: PlaybackOwner(applicationContext,intent,isTorBox,trackedTitle)
        retained?.let { item ->
            allowFallback=false
            previousChannel=item.previousChannel
            retryCount=item.retryCount
            forgotPack=item.forgotPack
            item.session?.let { active ->
                player=active
                rendered=true
                resumeApplied=true
                position=active.currentPosition
                speed=active.playbackParameters.speed
                viewingMs=item.viewingMs
                lastSave=viewingMs
                lastSavedPosition=position
                remembered=item.remembered
                manualAudio=item.manualAudio
                externalText=item.subtitles
                subtitleAccess=item.subtitleAccess
                stats=item.stats
                openedAt=item.openedAt
                preparedMs=item.preparedMs
                firstFrameAt=item.firstFrameAt
            }
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            useController=false
            isFocusable=true
            isFocusableInTouchMode=true
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        val captions=getSharedPreferences("track_defaults",MODE_PRIVATE)
        fun style(view: androidx.media3.ui.SubtitleView) {
            val size=listOf(.029f,.035f,.042f,.05f)[captions.getInt("caption_size",1).coerceIn(0,3)]
            val shade=listOf(0,125,204,255)[captions.getInt("caption_shade",2).coerceIn(0,3)]
            val ink=if (captions.getBoolean("warm_text",true)) 0xfffff2d7.toInt() else Color.WHITE
            view.setApplyEmbeddedStyles(false)
            view.setFractionalTextSize(size)
            view.setBottomPaddingFraction(.055f)
            view.setStyle(androidx.media3.ui.CaptionStyleCompat(ink,Color.argb(shade,0,0,0),
                Color.TRANSPARENT,androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,Color.BLACK,Typeface.DEFAULT))
        }
        playerView.subtitleView?.let(::style)
        extraCaptions=androidx.media3.ui.SubtitleView(this).apply { style(this) }
        root.addView(extraCaptions,FrameLayout.LayoutParams(-1,-1))
        val tv=TvStyle(this)
        panel=tv.column().apply {
            setPadding(dp(36),dp(55),dp(36),dp(16))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT,0x800b0913.toInt(),0xba080614.toInt(),0xcd080614.toInt()))
        }
        fun label(text: String,size: Int,color: Int=Color.WHITE)=caption(text,size,color).apply {
            setSingleLine()
            ellipsize=android.text.TextUtils.TruncateAt.END
            includeFontPadding=false
            setShadowLayer(dp(3).toFloat(),0f,1f,Color.BLACK)
        }
        val header=tv.row()
        playbackState=label("",16).apply { typeface=Typeface.DEFAULT_BOLD }
        header.addView(playbackState,tv.wrap().apply { marginEnd=dp(14) })
        val identity=tv.row()
        heading=label(lineup.getOrNull(channelIndex)?.name ?: intent.getStringExtra("anime_heading")
            ?: intent.getStringExtra(EXTRA_TITLE) ?: if (streamUrl==null) "Offline preview" else "Onibi",17).apply {
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
            maxWidth=dp((resources.configuration.screenWidthDp*.36f).toInt())
        }
        identity.addView(heading)
        if (!live) (intent.getStringExtra("anime_caption") ?: intent.getStringExtra(EXTRA_SUBTITLE))
            ?.takeIf(String::isNotBlank)?.let {
                identity.addView(label(it,14,0xffeae7f4.toInt()),LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(12) })
            }
        header.addView(identity,LinearLayout.LayoutParams(0,-2,1f))
        remainingTime=label("",13,0xffeae7f4.toInt()).apply { visibility=View.GONE }
        header.addView(remainingTime,tv.wrap().apply { marginStart=dp(10) })
        panel.addView(header,LinearLayout.LayoutParams(-1,-2))
        if (live && lineup.isNotEmpty()) {
            programmeInfo=caption("",16,0xfff1ebfa.toInt()).apply {
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                visibility=View.GONE
                panel.addView(this)
            }
        }
        progress=PlaybackTimeline(tv)
        time=label("",14).apply { typeface=Typeface.DEFAULT_BOLD }
        length=label("",14).apply { typeface=Typeface.DEFAULT_BOLD }
        timeline=tv.row().apply {
            visibility=View.GONE
            addView(time)
            addView(progress,LinearLayout.LayoutParams(0,dp(15),1f).apply {
                marginStart=dp(14)
                marginEnd=dp(14)
            })
            addView(length)
        }
        panel.addView(timeline,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        details=caption("",14,tv.accent).apply { visibility=View.GONE }
        panel.addView(details)
        controls=TransportRow(this)
        panel.addView(controls,LinearLayout.LayoutParams(-1,dp(48)).apply { topMargin=dp(8) })
        status=caption("",13,0xffeeebf9.toInt()).apply {
            setPadding(0,dp(7),0,0)
            setShadowLayer(dp(3).toFloat(),0f,1f,Color.BLACK)
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.addView(status)
        root.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        overlay=EpisodeOverlay(this,root,::episodeAction)
        setContentView(root)
        playerView.requestFocus()
        status.text = "Opening video…"
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing || !::panel.isInitialized) return
        episodeOptions=EpisodeOptions.read(getSharedPreferences("onibi_settings",MODE_PRIVATE),animeSession,manualSelection)
        player?.let { active ->
            // A verified, paused session still owns its exact media, track overrides and buffer.
            // Never re-prepare, seek, resolve another URL or rerun autoplay on this path.
            if (!owner.valid(applicationContext,intent) || active.playerError!=null) return finish()
            playerView.player=active
            attachListeners(active,shouldSeek=false)
            active.play()
            showPanel()
            return
        }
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
        val app = applicationContext
        val access = subtitleAccess
        val httpFactory: androidx.media3.datasource.DataSource.Factory = when {
            site!=null -> androidx.media3.datasource.DataSource.Factory {
                AnimeFileSource(site,uri.toString())
            }
            news!=null -> androidx.media3.datasource.DataSource.Factory {
                EasynewsFileSource(app,news,uri.toString())
            }
            authenticated!=null -> androidx.media3.datasource.DataSource.Factory {
                JellyFileSource(authenticated,uri.toString())
            }
            else -> transport
        }
        val base = DefaultDataSource.Factory(app,httpFactory)
        val input = if (site!=null) androidx.media3.datasource.ResolvingDataSource.Factory(base) { spec ->
            val resource = spec.uri
            if (site.address(resource.toString(),true)!=resource.toString() &&
                !(resource.scheme=="content" && resource==access.uri)) throw java.io.IOException("Invalid episode resource")
            spec
        } else if (live && channelIndex >= 0) androidx.media3.datasource.DataSource.Factory {
            LiveFormat(base.createDataSource()) { ambiguousLive }
        } else base
        ambiguousLive = uri.toString().takeIf { live && !correctedLive && !isHls(it,null) && !intent.getBooleanExtra("hls",false) }
        val policy = if (isTorBox || authenticated!=null || news!=null || site!=null) object : DefaultLoadErrorHandlingPolicy(0) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo) = C.TIME_UNSET
            override fun isEligibleForFallback(exception: java.io.IOException) = false
        } else PlaybackLoadPolicy
        val markers=episodeState
        val mediaInput=if (isEpisode && (episodeOptions.skip || episodeOptions.prompt) &&
            !intent.getBooleanExtra("hls",false) && !isHls(uri.toString(),null)) {
            androidx.media3.datasource.DataSource.Factory {
                ChapterSource(input.createDataSource(),uri) { markers.chapters=it }
            }
        } else input
        val sources = DefaultMediaSourceFactory(mediaInput).setLoadErrorHandlingPolicy(policy)
        val media = MediaItem.Builder().setUri(uri).apply {
            externalText?.let { setSubtitleConfigurations(listOf(it)) }
            if (correctedLive || intent.getBooleanExtra("hls", false) || isHls(uri.toString(), null)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val session = ExoPlayer.Builder(app).setMediaSourceFactory(sources).build()
        player = session
        playerView.player = session
        session.setAudioAttributes(AudioAttributes.DEFAULT, true)
        if (!live) session.setPlaybackSpeed(speed)
        session.trackSelectionParameters = selectedTracks ?: PlaybackPreferences.defaults(this, session.trackSelectionParameters,
            trackedTitle?.anime!=null || intent.getBooleanExtra("anime_playback",false))
        if (externalText != null && selectedTracks == null) enableText(session)
        if (localClip) session.repeatMode = Player.REPEAT_MODE_ONE
        val resume = resumePercent
        val shouldSeek = !live && !localClip && !resumeApplied && resume != null
        checkingAudio=requiredAudio!=null && !manualAudio
        requestedAudio=false
        audioTimer=false
        attachListeners(session,shouldSeek)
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

    private fun attachListeners(session: ExoPlayer, shouldSeek: Boolean) {
        session.addAnalyticsListener(object : AnalyticsListener {
            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                if (player === session) stats.dropped += droppedFrames
            }
        }.also { analyticsListener=it })
        session.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player !== this@PreviewActivity.player) return
                if (events.contains(Player.EVENT_TRACKS_CHANGED)) updateTrackLabels(session)
                if (events.containsAny(Player.EVENT_TRACKS_CHANGED,Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    if (checkingAudio) confirmAudio(session)
                    else if (!manualAudio && requiredAudio==null && streamUrl!=null &&
                        (events.contains(Player.EVENT_TRACKS_CHANGED) || session.playbackState==Player.STATE_READY))
                        PreferredAudio.select(session,spokenOrder)
                }
                stats.state(player.isPlaying, player.playbackState == Player.STATE_BUFFERING, player.playWhenReady)
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYER_ERROR)) showPanel()
                if (isEpisode && events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED,Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_RENDERED_FIRST_FRAME,Player.EVENT_POSITION_DISCONTINUITY,Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                    Player.EVENT_PLAYER_ERROR,Player.EVENT_TRACKS_CHANGED)) scheduleEpisode()
            }

            override fun onRenderedFirstFrame() {
                if (session !== player) return
                if (!live && issue==null && !isFinishing) {
                    setResult(RESULT_CANCELED)
                    lastHttp = null
                }
                rendered = true
                scheduleEpisode()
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
                if (playbackState==Player.STATE_READY) checkCaptions(session)
                if (playbackState==Player.STATE_READY && preparedMs==null) preparedMs=(SystemClock.elapsedRealtime()-openedAt).coerceAtLeast(0)
                if (playbackState == Player.STATE_ENDED) {
                    pauseTracking(session)
                    if (isEpisode) {
                        // The transport row can coexist with a visible countdown. Never discard an
                        // explicit Play When Finished just because the viewer used the controls.
                        if (!foreground || ((menu!=null || !hasWindowFocus()) && episodeState.choice!=EndChoice.FINISH))
                            episodeState.offered=false
                        closeControls()
                        scheduleEpisode()
                    } else if (!live && rendered && issue==null && session.playerError==null &&
                        (nativeAnime!=null && sourceOptions.getInt("anime_number",0)>0 ||
                            trackedTitle?.series==true && (trackedTitle?.episode ?: 0)>0)) {
                        // Unverified episode files can finish, but cannot trigger a handoff.
                        stopPlayback()
                        return
                    }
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
                    recordTorBoxLimit(applicationContext,error)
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
        }.also { playbackListener=it })
    }

    private fun detach(active: ExoPlayer) {
        clearEpisodeWork()
        playbackListener?.let { active.removeListener(it) }
        analyticsListener?.let { active.removeAnalyticsListener(it) }
        playbackListener=null
        analyticsListener=null
        playerView.player=null
        player=null
        position=active.currentPosition
        pauseTracking(active)
        if (rendered && active.isCurrentMediaItemSeekable && accountKey==tracker.connectionKey())
            fileId?.let { id -> FileProgress(this,accountKey).save(id,position,active.duration,
                intent.getBooleanExtra("provider_episode",false)) }
    }

    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        if (isFinishing) return
        if (::overlay.isInitialized && overlay.visible) return episodeAction(EpisodeAction.CANCEL)
        val active=player
        if (rendered && issue==null && active?.playbackState==Player.STATE_ENDED) return stopPlayback()
        // Back still cancels an opening file or returns a failed attempt to source selection.
        if (active==null || !canParkPlayback(rendered,checkingAudio,issue!=null || active.playerError!=null,
                active.playbackState) || !owner.valid(applicationContext,intent)) return finish()
        allowFallback=false
        active.pause()
        val request=Intent(intent)
        if (live) lineup.getOrNull(channelIndex)?.let {
            request.putExtra("tuned_id",it.id).putExtra("channel_index",channelIndex).putExtra(EXTRA_TITLE,it.name)
        }
        val duration=active.duration
        detach(active)
        // Keep only the channel selection for live TV so browsing never occupies an IPTV connection.
        if (live) active.release()
        val subtitle = if (live) "" else intent.getStringExtra("anime_caption") ?: intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()
        val item=PausedPlayback(request,owner,isTorBox,if (live) null else active,
            heading.text.toString().cleanLabel(150),subtitle.cleanLabel(120),position,duration,
            viewingMs,remembered,forgotPack,retryCount,manualAudio,externalText,subtitleAccess,stats,
            openedAt,preparedMs,firstFrameAt,previousChannel,episodeState)
        transferred=true
        NowPlaying.park(this,item)
        setResult(RETURN_TO_BROWSE)
        finish()
    }

    private fun stopPlayback() {
        if (isFinishing) return
        allowFallback=false
        player?.let {
            it.pause()
            detach(it)
            it.release()
        }
        setResult(RETURN_TO_BROWSE)
        finish()
    }

    override fun onStop() {
        if (!::panel.isInitialized) return super.onStop()
        allowFallback=false
        guideGeneration++
        panel.removeCallbacks(updateProgramme)
        panel.removeCallbacks(audioTimeout)
        panel.removeCallbacks(sample)
        ambiguousLive = null
        closeControls()
        menu?.dismiss()
        menu = null
        panel.removeCallbacks(hidePanel)
        panel.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player?.let {
            selectedTracks = it.trackSelectionParameters
            detach(it)
            if (!checkingAudio && (resumeApplied || resumePercent == null)) playWhenReady = it.playWhenReady
            it.release()
        }
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing && !transferred) {
            streamToken?.let { PlaySession.release(it) }
            intent.getStringExtra("lineup")?.let { LiveLineups.forget(it) }
        }
        captionWork?.cancel(true)
        if (::extraCaptions.isInitialized) extraCaptions.removeCallbacks(captionTick)
        guideWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        foreground=true
        if (downloaded.isNotEmpty()) captionTick.run()
        player?.takeIf { it.playbackState==Player.STATE_READY }?.let(::checkCaptions)
        scheduleEpisode()
    }

    override fun onPause() {
        nextRequested=false
        foreground=false
        cancelEndTimeout()
        if (::panel.isInitialized) {
            panel.removeCallbacks(episodeTick)
            overlay.hide()
        }
        super.onPause()
    }

    // A pending metadata request may finish after the last frame. Give it one
    // bounded window, then detach the player and invalidate any late callback.
    private var endTimeout:Runnable?=null
    private fun cancelEndTimeout() {
        endTimeout?.let { panel.removeCallbacks(it) }
        endTimeout=null
    }
    private fun awaitEpisodeResult(active:ExoPlayer) {
        if (endTimeout!=null) return
        endTimeout=Runnable {
            endTimeout=null
            if (active===player && active.playbackState==Player.STATE_ENDED &&
                foreground && !isFinishing && hasWindowFocus() && menu==null &&
                !episodeState.advanced && episodeState.choice!=EndChoice.CANCEL &&
                !overlay.hasNext && issue==null && active.playerError==null) stopPlayback()
        }.also { panel.postDelayed(it,4000L) }
    }

    private fun clearEpisodeWork() {
        cancelEndTimeout()
        nextRequested=false
        episodeGeneration++
        episodeJob?.cancel(true)
        episodeJob=null
        panel.removeCallbacks(episodeTick)
        overlay.hide()
    }

    private fun scheduleEpisode() {
        if (!foreground || !::panel.isInitialized || isFinishing || !isEpisode || player==null) return
        panel.removeCallbacks(episodeTick)
        panel.post(episodeTick)
    }

    private val episodeTick=object : Runnable {
        override fun run() {
            val active=player ?: return
            if (!foreground || isFinishing || !isEpisode || episodeState.advanced) return
            val duration=active.duration
            val ended=active.playbackState==Player.STATE_ENDED
            if (!ended) cancelEndTimeout()
            if (!rendered || checkingAudio || issue!=null || active.playerError!=null) {
                overlay.hide()
                return
            }
            val canClose=ended && hasWindowFocus() && menu==null && episodeState.choice!=EndChoice.CANCEL
            if (duration<=0) {
                if (canClose) stopPlayback()
                overlay.hide()
                return
            }
            val position=if (ended) duration else active.currentPosition.coerceIn(0L,duration)
            val remaining=duration-position
            val options=episodeOptions
            val data=episodeState
            if (canClose && !nextRequested && (!options.prompt || viewingMs<1000L ||
                    data.lookedUp && data.following==null)) {
                stopPlayback()
                return
            }
            if (canClose && (nextRequested || !data.lookedUp)) awaitEpisodeResult(active)
            else cancelEndTimeout()
            if (!options.prompt && !options.skip) return
            if (animeId!=null) {
                val key=animeSkipKey
                if (key!=null) data.restoreIntro(introStore,key,duration,options.online)
            }
            val segments=data.segments(duration,options.online)
            val promptAt=segments.promptAt(duration,options.seconds,animeSession)
            if (episodeJob==null && hasWindowFocus() && (active.isPlaying || ended)) {
                // On a late resume, prepare the successor before the selected marker or fallback.
                // Deliver it before waiting on an optional online timestamp request.
                val nearPrompt=position>=promptAt-30_000L
                val needNext=options.prompt && !data.lookedUp && data.choice!=EndChoice.CANCEL &&
                    (viewingMs>=10_000 || remaining<=180_000L || nearPrompt)
                val needSegments=!needNext && options.online && !data.readOnline && !ended
                if (needNext || needSegments) lookupEpisode(active,duration,needNext,needSegments)
            }
            // Keep the countdown independent of the auto-hiding transport panel.
            if (active.isPlaying && !ended) {
                val interval=if (data.lookedUp && remaining>600_000L && position>duration/2) 1500L else 500L
                panel.postDelayed(this,interval)
            }
            if (!hasWindowFocus() || menu!=null || nextRequested) {
                overlay.hide()
                return
            }
            // A seek back before the intro is a new opportunity to skip it.
            if (position<(data.dismissed?.start ?: 0L)) data.dismissed=null
            val promptDue=position>=promptAt
            if (!promptDue && data.choice==EndChoice.DEFAULT) data.offered=false
            val next=data.following?.takeIf { promptDue && options.prompt && data.choice!=EndChoice.CANCEL && viewingMs>=1000 }
            if (next!=null && ended && options.automatic(runNumber,data.choice,data.offered)) {
                continueEpisode(active,next)
                // Identity or availability may have changed during the countdown.
                if (!data.advanced && !isFinishing && player===active) stopPlayback()
                return
            }
            val skip=if (options.skip && !controlsOpen && !ended && active.isCurrentMediaItemSeekable) when {
                segments.intro?.canSkipIntro(position)==true && data.dismissed!=segments.intro -> EpisodeAction.INTRO
                segments.outro?.contains(position)==true && data.dismissed!=segments.outro -> EpisodeAction.OUTRO
                else -> null
            } else null
            if (controlsOpen && !active.playWhenReady && !ended) {
                overlay.hide()
                return
            }
            val prompt=next?.takeIf { data.choice==EndChoice.DEFAULT || ended }
            // A jump to the last frame must not silently launch another source.
            if (prompt!=null && !ended && active.isPlaying && remaining>=3000L*active.playbackParameters.speed)
                data.offered=true
            overlay.show(prompt,skip,remaining,active.playbackParameters.speed,ended,
                options.confirmation(runNumber),options.automatic(runNumber,data.choice,data.offered) && !ended,controlsOpen)
        }
    }

    private fun lookupEpisode(active: Player,duration: Long,needNext: Boolean,needSegments: Boolean) {
        val token=++episodeGeneration
        val app=applicationContext
        val current=trackedTitle
        val id=animeId
        val n=animeNumber
        val viewer=episodeViewer
        val account=accountKey
        val label=heading.text.toString()
        val mal=intent.getIntExtra("timing_mal",0).takeIf { it>0 }
            ?: sourceOptions.getInt("search_mal",0).takeIf { it>0 }
        val nextNumber=sourceOptions.getInt("anilist_next",0).takeIf { sourceOptions.containsKey("anilist_next") }
        val episodeName=sourceOptions.getString("next_name")
        val replay=needNext && replaying()
        episodeJob=guideWorker.submit {
            val next=if (!needNext) null else runCatching {
                val lookup=NextEpisodeLookup(app,account,replay)
                if (id!=null && n!=null) lookup.anime(id,n,viewer,label,nextNumber,episodeName)
                else current?.let { lookup.tv(it) }
            }.getOrNull()
            if (Thread.currentThread().isInterrupted) return@submit
            val times=if (needSegments) runCatching { CommunitySegments.read(current,mal,n,duration) }.getOrNull() else null
            runOnUiThread {
                if (token!=episodeGeneration || active!==player || isFinishing || isDestroyed) return@runOnUiThread
                episodeJob=null
                if (needNext) {
                    episodeState.lookedUp=true
                    episodeState.following=next
                }
                if (needSegments) {
                    episodeState.readOnline=true
                    if (times!=null) episodeState.community=times
                }
                if (nextRequested) requestNext() else scheduleEpisode()
            }
        }
    }

    // Both the media key and the transport icon use the same metadata-only lookup.
    // Keep this file open until a verified successor is available. A concurrent lookup
    // completes the request above, without running a second job or warming a stream.
    private fun requestNext() {
        val active=player ?: return
        nextRequested=false
        if (!isEpisode || !foreground || isFinishing || !hasWindowFocus() || menu!=null ||
            issue!=null || checkingAudio || active.playerError!=null || episodeState.advanced) return
        if (!rendered || !owner.valid(applicationContext,intent)) {
            android.widget.Toast.makeText(this,"Next episode is unavailable.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val next=episodeState.following
        if (next!=null) {
            continueEpisode(active,next,direct=true)
            return
        }
        if (episodeState.lookedUp) {
            android.widget.Toast.makeText(this,"No verified next episode was found.",android.widget.Toast.LENGTH_SHORT).show()
            showPanel()
            scheduleEpisode()
            return
        }
        nextRequested=true
        if (episodeJob==null) lookupEpisode(active,active.duration,needNext=true,needSegments=false)
        showPanel()
    }

    private fun episodeAction(action: EpisodeAction) {
        val active=player ?: return
        if (!foreground || !hasWindowFocus() || isFinishing || active.playerError!=null || issue!=null || checkingAudio) return
        val data=episodeState
        if (active.duration<=0 || data.advanced) return
        val segments=data.segments(active.duration,episodeOptions.online)
        if (action==EpisodeAction.NOW || action==EpisodeAction.FINISH) {
            if (!overlay.hasNext || active.playbackState!=Player.STATE_ENDED &&
                active.currentPosition<segments.promptAt(active.duration,episodeOptions.seconds,animeSession)) return
        }
        val outro=segments.outro?.takeIf { it.contains(active.currentPosition) }
        val intro=segments.intro?.takeIf { it.canSkipIntro(active.currentPosition) }
        when (action) {
            EpisodeAction.INTRO,EpisodeAction.OUTRO -> {
                val part=(if (action==EpisodeAction.INTRO) intro else outro) ?: return
                if (!active.isCurrentMediaItemSeekable) return
                previousTime=-1
                stats.seek()
                data.dismissed=part
                active.seekTo(if (action==EpisodeAction.INTRO) part.introTarget else part.end)
            }
            EpisodeAction.CANCEL,EpisodeAction.STAY -> {
                if (overlay.hasNext) data.choice=EndChoice.CANCEL
                data.dismissed=outro ?: intro
            }
            EpisodeAction.FINISH -> {
                data.choice=EndChoice.FINISH
                data.offered=true
                data.dismissed=outro
            }
            EpisodeAction.NOW -> {
                val next=data.following ?: return
                return continueEpisode(active,next)
            }
        }
        overlay.hide()
        if (!controlsOpen) playerView.requestFocus()
        scheduleEpisode()
    }

    private fun continueEpisode(active: ExoPlayer,next: FollowingEpisode,direct: Boolean=false) {
        val state=episodeState
        if (state.advanced || active!==player || !foreground || isFinishing || !hasWindowFocus() ||
            issue!=null || active.playerError!=null || !rendered || checkingAudio ||
            (!direct && (state.choice==EndChoice.CANCEL || viewingMs<1000))) return
        if (!owner.valid(applicationContext,intent) || accountKey!=tracker.connectionKey()) {
            state.choice=EndChoice.CANCEL
            overlay.hide()
            android.widget.Toast.makeText(this,"Playback changed. Reopen the episode list.",android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val run=episodeOptions.nextRun(runNumber)
        val tv=next.tv
        val handoff=if (tv!=null) {
            val current=trackedTitle ?: return
            if (!follows(current,tv,finale=tv.season!=current.season) ||
                !AnimeBinding.permits(this,tv) || (!replaying() && progressStore.finished(tv))) {
                state.choice=EndChoice.CANCEL
                overlay.hide()
                if (direct) android.widget.Toast.makeText(this,"Next episode is unavailable or already watched.",android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            TitleSourcesActivity.intent(this,tv,manual=manualSelection).carryDiscovery(intent).putExtra(RUN_NUMBER,run)
        } else {
            val id=next.anime ?: return
            if (id!=animeId || next.number!=(animeNumber ?: 0)+1 || !animeProgress.current() ||
                episodeViewer!=AniListClient(this).connectionKey() ||
                (!replaying() && animeProgress.read(id)[next.number]?.done==true)) return
            Intent(this,AnimeMappingActivity::class.java).putExtra("id",id).putExtra("name",next.name)
                .putExtra("next_number",next.number).putExtra("requested_episode",next.number)
                .putExtra(ANIME_ADVANCE,true).putExtra(DIRECT_ADVANCE,nativeAnime!=null)
                .putExtra(REPLAY_HANDOFF,replaying())
                .putExtra(RUN_NUMBER,run).putExtra("manual",manualSelection)
        }
        // Only an end event or an explicit next-episode action reaches this point. Close the
        // selected file before source selection for the successor can begin.
        state.advanced=true
        allowFallback=false
        active.pause()
        detach(active)
        active.release()
        if (tv!=null && !fromShortcut && intent.hasExtra("source_options")) {
            // Finish the existing picker before the next one is opened, keeping the back stack bounded.
            setResult(RESULT_OK,Intent().putExtra("continue_episode",tv.encodeTitle().toString())
                .putExtra(REPLAY_HANDOFF,replaying())
                .putExtra(RUN_NUMBER,run))
        } else if (tv==null && !fromShortcut && sourceOptions.getBoolean("from_anime_browser",false) &&
            !sourceOptions.containsKey("detached_picker")) {
            setResult(RESULT_OK,handoff)
        } else {
            setResult(RETURN_TO_BROWSE)
            startActivity(handoff)
        }
        finish()
    }

    private fun pauseTracking(active: Player) {
        checkpoint(active)
        if (!reportedStart) return
        reportedStart = false
        if (active.duration > 0) report(if (playbackComplete(active.currentPosition,active.duration) && viewingMs >= 1000)
            "stop" else "pause",active)
    }

    private fun report(action: String, session: Player): Boolean {
        val entry = trackedTitle ?: return false
        val client = tracker
        val key = accountKey ?: return false
        if (animeSession || !entry.forTrakt || replaying()) return false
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
        outState.putString("next_choice",episodeState.choice.name)
        episodeState.replay?.let { outState.putBoolean(REPLAY_EPISODE,it) }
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
        if (!hasFocus) nextRequested=false
        if (!hasFocus || !::panel.isInitialized) return
        if (player!=null && panel.visibility==View.VISIBLE) showPanel()
        scheduleEpisode()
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

    private fun jump(active: Player, forward: Boolean, at: Long, held: Boolean=false) {
        val target = seek.position(at,held,forward,active.currentPosition,active.duration,
            active.isCurrentMediaItemSeekable,live,streamUrl==null) ?: return
        previousTime=-1
        stats.seek()
        active.seekTo(target)
    }

    private fun restart(active: Player) {
        episodeState.dismissed=null
        episodeState.offered=false
        previousTime=-1
        stats.seek()
        active.seekTo(0)
        active.play()
    }

    private fun togglePlayback(active: Player) {
        if (active.playbackState==Player.STATE_ENDED) {
            active.seekToDefaultPosition()
            active.play()
        } else if (active.playWhenReady) {
            pauseForControls(active)
            return
        } else active.play()
        closeControls()
    }

    // Only explicit viewing commands expose the transport. Buffering, audio checks,
    // moving into the background and parking Now Playing must not steal focus.
    private fun pauseForControls(active: Player) {
        active.pause()
        openControls(active)
        if (controlsOpen) {
            details.visibility=View.GONE
            toggle.requestFocus()
        }
    }

    private fun closeControls() {
        if (!controlsOpen) return
        playerView.requestFocus()
        controls.visibility=View.GONE
        controls.removeAllViews()
        scheduleEpisode()
    }

    private fun openControls(active: Player) {
        if (controlsOpen || active!==player || issue!=null || checkingAudio) return
        val tv=TvStyle(this)
        val step=if (streamUrl==null) 2 else 10
        fun button(kind: PlayerAction,action: ()->Unit): PlayerButton {
            val view=PlayerButton(tv,kind,step).apply {
                setOnClickListener {
                    if (player===active && !isFinishing && issue==null && !checkingAudio) {
                        if (kind!=PlayerAction.NEXT) nextRequested=false
                        action()
                        if (!isFinishing) showPanel()
                    }
                }
            }
            controls.addView(view,LinearLayout.LayoutParams(dp(48),-1))
            return view
        }
        overlay.hide()
        details.visibility=View.GONE
        val seekable=!live && active.isCurrentMediaItemSeekable && active.duration>0
        toggle=button(PlayerAction.PAUSE) { togglePlayback(active) }
        if (seekable) {
            button(PlayerAction.RESTART) { restart(active) }
            button(PlayerAction.BACKWARD) { jump(active,false,SystemClock.uptimeMillis()) }
            button(PlayerAction.FORWARD) { jump(active,true,SystemClock.uptimeMillis()) }
        }
        if (live && lineup.isNotEmpty()) {
            button(PlayerAction.CHANNELS) { closeControls(); chooseChannel(active) }
            if (previousChannel in lineup.indices) button(PlayerAction.PREVIOUS) { closeControls(); tune(active,previousChannel) }
        }
        if (isEpisode) button(PlayerAction.NEXT) { requestNext() }
        button(PlayerAction.STOP) { stopPlayback() }
        controls.firstTool=controls.childCount
        button(PlayerAction.INFO) { details.visibility=if (details.isShown) View.GONE else View.VISIBLE }
        button(PlayerAction.SOUND) { chooseTracks(active,"Audio") }
        button(PlayerAction.TEXT) { chooseTracks(active,"Subtitles") }
        if (!live) button(PlayerAction.SPEED) { chooseTracks(active,"Speed") }
        if (trackedTitle!=null || nativeAnime!=null) button(PlayerAction.SOURCE) { changeSource(active) }
        button(PlayerAction.MORE) { chooseTracks(active) }
        controls.visibility=View.VISIBLE
        panel.visibility=View.VISIBLE
        updateTrackLabels(active)
        toggle.requestFocus()
        scheduleEpisode()
    }

    private fun updateTrackLabels(active: Player) {
        if (!controlsOpen) return
        for (i in controls.firstTool until controls.childCount) {
            val button=controls.getChildAt(i) as PlayerButton
            val type=when (button.action) {
                PlayerAction.SOUND -> C.TRACK_TYPE_AUDIO
                PlayerAction.TEXT -> C.TRACK_TYPE_TEXT
                else -> continue
            }
            val group=active.currentTracks.groups.firstOrNull { it.type==type && it.isSelected }
            val index=group?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) } }
            button.track(if (index==null) null else group.getTrackFormat(index).language)
        }
    }

    private fun controlKey(code: Int): Boolean {
        val index=controls.indexOfChild(controls.focusedChild).takeIf { it>=0 } ?: 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN -> closeControls()
            KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val next=index+if (code==KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                controls.getChildAt(next.coerceIn(0,controls.childCount-1)).requestFocus()
            }
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_NUMPAD_ENTER ->
                (controls.focusedChild ?: toggle).performClick()
            else -> return false
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (isFinishing) return true
        if (code==KeyEvent.KEYCODE_MEDIA_NEXT && isEpisode) {
            if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0 && !nextRequested) requestNext()
            return true
        }
        if (nextRequested && event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
            nextRequested=false
            showPanel()
            scheduleEpisode()
            if (code==KeyEvent.KEYCODE_BACK) return true
        }
        if (code==KeyEvent.KEYCODE_MEDIA_STOP) {
            if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) stopPlayback()
            return true
        }
        if (::overlay.isInitialized && overlay.key(event)) return true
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
        if (controlsOpen && error==null && controlKey(code)) {
            if (!isFinishing) showPanel()
            return true
        }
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
            code in setOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER,
                KeyEvent.KEYCODE_BUTTON_A,KeyEvent.KEYCODE_DPAD_DOWN) ||
                (live && code==KeyEvent.KEYCODE_MENU && !controlsOpen) -> openControls(active)
            code==KeyEvent.KEYCODE_MENU -> chooseTracks(active)
            forward || rewind -> jump(active,forward,event.eventTime,event.repeatCount>0)
            code==KeyEvent.KEYCODE_MEDIA_PAUSE -> pauseForControls(active)
            code==KeyEvent.KEYCODE_MEDIA_PLAY && active.playbackState!=Player.STATE_ENDED -> {
                active.play()
                closeControls()
            }
            else -> togglePlayback(active)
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
        if (error!=null || checkingAudio) closeControls()
        playbackState.text=when {
            error!=null -> "Stopped"
            ending -> "Finished"
            playing -> if (live) "Live" else "Playing"
            active?.playbackState==Player.STATE_BUFFERING -> "Buffering"
            active?.playbackState==Player.STATE_READY -> "Paused"
            else -> "Opening"
        }
        status.text = when {
            nextRequested -> "Checking next episode…   ·   Back to cancel"
            controlsOpen && active!=null -> {
                toggle.action=when {
                    ending -> PlayerAction.REPLAY
                    active.playWhenReady -> PlayerAction.PAUSE
                    else -> PlayerAction.PLAY
                }
                val key=(controls.focusedChild as? PlayerButton) ?: toggle
                val cue=if (key.action==PlayerAction.NEXT) episodeState.following?.caption else null
                key.title + (cue?.let { "   ·   $it" } ?: "") + "      ↑  Video"
            }
            error!=null || checkingAudio || active?.playbackState!=Player.STATE_READY -> state
            live && lineup.isNotEmpty() -> "${if (playing) "Live TV" else "Paused"}   ·   ← → Switch   ·   ↓ Channels   ·   Menu controls   ·   ↑ Info"
            else -> "$state   ·   ↓ Controls   ·   ↑ Info   ·   Back to browse"
        }
        tick.run()
        if (playing && error == null && menu == null && !controlsOpen && !nextRequested) panel.postDelayed(hidePanel, 3_200)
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
        closeControls()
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
        manualAudio=false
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

    private lateinit var extraCaptions: androidx.media3.ui.SubtitleView
    private var captionsRequested=false
    private var captionWork: java.util.concurrent.Future<*>?=null
    private var downloaded=emptyList<SubLine>()
    private var captionDisabled=false
    private var lastLine: SubLine?=null
    private val captionTick=object : Runnable {
        override fun run() {
            extraCaptions.removeCallbacks(this)
            val session=player
            val position=session?.currentPosition ?: -1L
            val match=downloaded.binarySearchBy(position) { it.start }
            val line=downloaded.getOrNull(if (match<0) -match-2 else match)
                ?.takeIf { !captionDisabled && position<it.end && session!=null && externalText==null &&
                    !session.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT) }
            if (lastLine!=line) {
                lastLine=line
                extraCaptions.setCues(if (line==null) emptyList() else
                    listOf(androidx.media3.common.text.Cue.Builder().setText(line.text).build()))
            }
            if (!captionDisabled && downloaded.isNotEmpty() && foreground && session!=null)
                extraCaptions.postDelayed(this,if (session.isPlaying) 125L else 500L)
        }
    }
    private fun checkCaptions(session: Player) {
        val t=trackedTitle ?: return
        if (live || captionsRequested || animeSession || !t.forTrakt || externalText!=null || captionDisabled ||
            session.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)) return
        val prefs=getSharedPreferences("track_defaults",MODE_PRIVATE)
        val languages=PlaybackPreferences.textOrder(this)
        if (prefs.getString("mode","preferred")!="preferred" || !prefs.getBoolean("external_auto",true) ||
            languages.isEmpty() || C.TRACK_TYPE_TEXT in session.trackSelectionParameters.disabledTrackTypes) return
        val service=OpenSubtitles(applicationContext)
        if (!service.connected()) return
        captionsRequested=true
        // No extra prepare, seek, file probe or second media connection, including on TorBox.
        captionWork=captionWorker.submit {
            val lines=runCatching { service.fetch(t,languages) }.getOrDefault(emptyList())
            if (lines.isNotEmpty() && !Thread.currentThread().isInterrupted) runOnUiThread {
                if (isDestroyed || isFinishing || externalText!=null || !service.connected()) return@runOnUiThread
                downloaded=lines
                captionTick.run()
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
        subtitleAccess.uri = sub.uri
        selectedTracks = null
        player?.let { active ->
            val item = active.currentMediaItem ?: return@let
            enableText(active)
            active.setMediaItem(item.buildUpon().setSubtitleConfigurations(listOf(sub)).build(),active.currentPosition)
            active.prepare()
        }
    }

    private fun changeSource(active: Player) {
        if (player!==active || isFinishing || !owner.valid(applicationContext,intent)) return
        val percent = if (active.duration>0) active.currentPosition*100.0/active.duration else 0.0
        if (fromShortcut) {
            val metadata = intent.getBundleExtra("source_options") ?: return
            startActivity(Intent(this,TitleSourcesActivity::class.java).putExtras(metadata)
                .putExtra("switch_progress",percent).putExtra("manual",true).putExtra("detached_picker",true))
        } else setResult(RESULT_OK,Intent().putExtra("switch_progress",percent))
        finish()
    }

    private fun chooseTracks(active: Player, section: String?=null) {
        if (menu != null) return
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(type: Int, name: String, override: TrackSelectionOverride? = null, disabled: Boolean = false) {
            options += name to {
                val parameters = active.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, disabled)
                if (type==C.TRACK_TYPE_AUDIO) manualAudio=override!=null
                else { captionDisabled=disabled || override!=null; captionTick.run() }
                if (override != null) parameters.setOverrideForType(override)
                active.trackSelectionParameters = parameters.build()
                if (type==C.TRACK_TYPE_AUDIO && override==null) PreferredAudio.select(active,spokenOrder)
            }
        }
        val episode = trackedTitle
        if (section==null && (episode!=null || nativeAnime!=null))
            options += "Change source and keep my place" to { changeSource(active) }
        val pack = intent.getStringExtra("pack_hash")
        if (section==null && episode != null && episode.series && rendered && pack != null) {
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
            if (section!=null && section!=label) continue
            val groups = active.currentTracks.groups.filter { it.type == type }
            if (groups.none { it.isSupported } && (audio || downloaded.isEmpty())) continue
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
            if ((section==null || section=="Subtitles") && !isTorBox && streamUrl!=null)
                options += "Add local subtitles  ·  SRT or VTT" to { chooseSubtitle() }
            if (section==null && active.isCurrentMediaItemSeekable)
                options += "Start from the beginning" to { restart(active) }
            if (section==null || section=="Speed") for (rate in listOf(0.75f,1f,1.25f,1.5f,2f)) {
                options += ("Speed  ·  $rate×" + if (speed == rate) "   ✓" else "") to {
                    speed = rate
                    active.setPlaybackSpeed(rate)
                }
            }
        }
        if (section==null && isEpisode && episodeState.following!=null && episodeOptions.prompt) {
            val cancelled=episodeState.choice==EndChoice.CANCEL
            options+=(if (cancelled) "Show next episode at credits" else "Cancel autoplay for this episode") to {
                episodeState.choice=if (cancelled) EndChoice.DEFAULT else EndChoice.CANCEL
                episodeState.offered=false
                overlay.hide()
                scheduleEpisode()
            }
        }
        if (section==null) options += "Stop playback" to { stopPlayback() }
        val builder = AlertDialog.Builder(this).setTitle(section ?: "Playback")
        if (options.isEmpty()) builder.setMessage("No selectable tracks in this video.")
        else builder.setItems(options.map { it.first }.toTypedArray()) { _, index ->
            if (player === active) options[index].second()
        }
        menu = builder.setOnKeyListener(RemoteGuard()).setNegativeButton("Close", null).setOnDismissListener {
            menu = null
            if (player === active) {
                showPanel()
                scheduleEpisode()
            }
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
        internal const val RETURN_TO_BROWSE = RESULT_FIRST_USER + 4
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
        private val captionWorker=Executors.newSingleThreadExecutor()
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
