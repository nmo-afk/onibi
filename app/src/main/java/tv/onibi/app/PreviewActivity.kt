package tv.onibi.app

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
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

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
                time.text = listOf(playbackTime(now), playbackTime(duration)).joinToString("  /  ")
                progress.progress = (now * progress.max / duration).toInt()
            }
            if (details.visibility == View.VISIBLE) details.text = stats.summary()
            if (active.isPlaying) panel.postDelayed(this, 500)
        }
    }
    private var rendered = false
    private val saveSource = Runnable {
        val entry = trackedTitle
        val hash = intent.getStringExtra("source_hash")
        if (entry != null && hash != null && rendered && player?.isPlaying == true) {
            SourceMemory(this).remember(entry, hash)
            ViewingHistory(this).record(entry.series, intent)
        }
    }

    private fun observePlaying() {
        panel.removeCallbacks(saveSource)
        if (rendered && player?.isPlaying == true && trackedTitle != null) panel.postDelayed(saveSource, 10_000)
    }

    private var reportedStart = false
    private var resumeApplied = false
    private lateinit var heading: TextView
    private val channelIds by lazy { intent.getStringArrayExtra("channel_ids").orEmpty() }
    private val channelLabels by lazy { intent.getStringArrayExtra("channel_labels").orEmpty() }
    private var channelIndex = -1
    private val liveAccount by lazy {
        OnibiSecrets(this).read(XtreamActivity.KEY)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
    }
    private val streamUrl: String? get() = if (live && channelIndex in channelIds.indices)
        liveAccount?.playbackUrl(channelIds[channelIndex]).orEmpty() else intent.getStringExtra(EXTRA_STREAM_URL)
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
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        channelIndex = savedInstanceState?.getInt("channel") ?: intent.getIntExtra("channel_index", -1)
        rendered = savedInstanceState?.getBoolean("rendered") == true
        position = savedInstanceState?.getLong("position") ?: 0L
        playWhenReady = savedInstanceState?.getBoolean("resume") ?: true
        resumeApplied = savedInstanceState?.getBoolean("resumeApplied") ?: false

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
        heading = caption(channelLabels.getOrNull(channelIndex) ?: intent.getStringExtra(EXTRA_TITLE) ?: "Onibi", 28, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(heading)
        intent.getStringExtra(EXTRA_SUBTITLE)?.takeIf(String::isNotBlank)?.let {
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
        val localClip = streamUrl == null
        val uri = if (localClip) Uri.parse("android.resource://$packageName/${R.raw.onibi_preview}")
            else runCatching { Uri.parse(OnibiHttp.parseUrl(streamUrl.orEmpty()).toString()) }.getOrNull()
        if (uri == null) {
            issue = PlaybackIssue.UNAVAILABLE
            showPanel()
            return
        }
        issue = null
        val transport = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, transport))
        val media = MediaItem.Builder().setUri(uri).apply {
            if (intent.getBooleanExtra("hls", false) || isHls(uri.toString(), null)) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val session = ExoPlayer.Builder(this).setMediaSourceFactory(sources).build()
        player = session
        playerView.player = session
        session.setAudioAttributes(AudioAttributes.DEFAULT, true)
        selectedTracks?.let { session.trackSelectionParameters = it }
        if (localClip) session.repeatMode = Player.REPEAT_MODE_ONE
        val resume = resumePercent
        val shouldSeek = !live && !localClip && !resumeApplied && resume != null
        session.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player !== this@PreviewActivity.player) return
                stats.state(player.isPlaying, player.playbackState == Player.STATE_BUFFERING, player.playWhenReady)
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYER_ERROR)) showPanel()
            }

            override fun onRenderedFirstFrame() {
                if (session !== player) return
                rendered = true
                stats.firstFrame(SystemClock.elapsedRealtime())
                observePlaying()
                if (session.isPlaying && !reportedStart) reportedStart = report("start", session)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_READY || !shouldSeek || resumeApplied) return
                resumeApplied = true
                if (session.duration > 0 && session.isCurrentMediaItemSeekable) {
                    session.seekTo((session.duration * resume / 100).toLong())
                }
                session.playWhenReady = playWhenReady
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (session !== player) return
                observePlaying()
                if (isPlaying && rendered && !reportedStart) {
                    reportedStart = report("start", session)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val response = generateSequence<Throwable>(error) { it.cause }.take(10)
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                if (session !== player || isFinishing) return
                val failure = PlaybackIssue.classify(error.errorCode, response?.responseCode)
                if (shouldSwitch(intent.getBooleanExtra("allow_next", false), rendered, failure)) {
                    setResult(NEXT_SOURCE)
                    finish()
                    return
                }
                issue = failure
                showPanel()
            }
        })
        session.setMediaItem(media, if (live) C.TIME_UNSET else position)
        session.playWhenReady = playWhenReady && !shouldSeek
        val now = SystemClock.elapsedRealtime()
        stats = PlaybackStats(if (rendered) now else intent.getLongExtra("started_at", now))
        session.prepare()
        showPanel()
    }

    override fun onStop() {
        panel.removeCallbacks(saveSource)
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
            if (rendered && it.playbackState != Player.STATE_IDLE) {
                trackedTitle?.let { title -> LocalProgress(this).save(title, position, it.duration) }
            }
            if (resumeApplied || resumePercent == null) playWhenReady = it.playWhenReady
            if (reportedStart) {
                report("stop", it)
                reportedStart = false
            }
            it.release()
        }
        super.onStop()
    }

    private fun report(action: String, session: Player): Boolean {
        val entry = trackedTitle ?: return false
        val client = tracker
        val key = client.connectionKey() ?: return false
        val duration = session.duration
        if (duration <= 0) return false
        val progress = session.currentPosition * 100.0 / duration.toDouble()
        trackerQueue.execute {
            if (client.connectionKey() == key) runCatching { client.scrobble(action, entry, progress) }
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("channel", channelIndex)
        outState.putBoolean("rendered", rendered)
        outState.putLong("position", player?.currentPosition ?: position)
        val playing = if (resumeApplied || resumePercent == null) player?.playWhenReady ?: playWhenReady
            else playWhenReady
        outState.putBoolean("resume", playing)
        outState.putBoolean("resumeApplied", resumeApplied)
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
        if (code !in playbackKeys) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val active = player ?: return true
        val forward = code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        val rewind = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND
        if (event.repeatCount != 0 && !(forward || rewind)) return true
        val error = issue
        when {
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_INFO ->
                details.visibility = if (details.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            live && code == KeyEvent.KEYCODE_DPAD_DOWN && channelIds.isNotEmpty() -> chooseChannel(active)
            error != null -> {
                if (error.transient && retryCount < MAX_RETRIES && code in retryKeys) {
                    retryCount++
                    issue = null
                    stats = PlaybackStats(SystemClock.elapsedRealtime())
                    if (live) active.seekToDefaultPosition()
                    active.prepare()
                    active.play()
                }
            }
            code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_MENU -> chooseTracks(active)
            forward || rewind -> {
                val target = seek.position(event.eventTime, event.repeatCount > 0, forward,
                    active.currentPosition, active.duration, active.isCurrentMediaItemSeekable, live, streamUrl == null)
                if (target != null) {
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
            error != null -> if (error.transient && retryCount < MAX_RETRIES)
                "${error.message}  ·  Select to retry  ·  Back for other sources"
                else "${error.message}  ·  Press Back to return"
            active == null || active.playbackState == Player.STATE_IDLE -> "Opening video…"
            active.playbackState == Player.STATE_BUFFERING -> "Buffering…"
            ending -> "Finished  ·  Select to replay"
            playing -> if (live) "Live  ·  Select to pause" else "Playing  ·  Select to pause"
            else -> "Paused  ·  Select to resume"
        }
        status.text = if (error == null && active?.playbackState == Player.STATE_READY)
            listOf(state, "↑ Info", if (live && channelIds.isNotEmpty()) "↓ Channels  ·  Menu for audio" else "↓ Audio & subtitles").joinToString("  ·  ") else state
        tick.run()
        if (playing && error == null && menu == null) panel.postDelayed(hidePanel, 3_200)
    }

    private fun chooseChannel(active: Player) {
        if (menu != null) return
        val account = liveAccount ?: return
        menu = AlertDialog.Builder(this).setTitle("Channels")
            .setSingleChoiceItems(channelLabels, channelIndex) { dialog, index ->
                if (player === active && channelIndex != index) {
                    channelIndex = index
                    heading.text = channelLabels[index]
                    retryCount = 0
                    issue = null
                    rendered = false
                    stats = PlaybackStats(SystemClock.elapsedRealtime())
                    active.stop()
                    active.trackSelectionParameters = active.trackSelectionParameters.buildUpon().clearOverrides().build()
                    active.setMediaItem(MediaItem.fromUri(account.playbackUrl(channelIds[index])))
                    active.prepare()
                    active.play()
                }
                dialog.dismiss()
            }
            .setOnDismissListener {
                menu = null
                if (player === active) showPanel()
            }.show()
    }

    private fun chooseTracks(active: Player) {
        if (menu != null) return
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(type: Int, name: String, override: TrackSelectionOverride? = null, disabled: Boolean = false) {
            options += name to {
                val parameters = active.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(type)
                    .setTrackTypeDisabled(type, disabled)
                if (override != null) parameters.setOverrideForType(override)
                active.trackSelectionParameters = parameters.build()
            }
        }
        val episode = trackedTitle
        val pack = intent.getStringExtra("pack_hash")
        if (episode != null && episode.series && rendered && pack != null) {
            val memory = SourceMemory(this)
            val saved = memory.pack(episode) == pack
            val prompt = if (saved) "Forget this season pack" else "Prefer this pack for season ${episode.season}"
            options += prompt to {
                memory.savePack(episode, if (saved) null else pack)
                android.widget.Toast.makeText(this, if (saved) "Pack forgotten" else "Pack preferred for this season",
                    android.widget.Toast.LENGTH_SHORT).show()
                Unit
            }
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
        val builder = AlertDialog.Builder(this).setTitle("Audio & subtitles")
        if (options.isEmpty()) builder.setMessage("No selectable tracks in this video.")
        else builder.setItems(options.map { it.first }.toTypedArray()) { _, index ->
            if (player === active) options[index].second()
        }
        menu = builder.setNegativeButton("Close", null).setOnDismissListener {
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
