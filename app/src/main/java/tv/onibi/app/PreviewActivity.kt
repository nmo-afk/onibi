package tv.onibi.app

import android.app.Activity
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
    private var failed = false
    private var reportedStart = false
    private var resumeApplied = false
    private val streamUrl by lazy { intent.getStringExtra(EXTRA_STREAM_URL) }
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        position = savedInstanceState?.getLong("position") ?: 0L
        playWhenReady = savedInstanceState?.getBoolean("resume") ?: true
        resumeApplied = savedInstanceState?.getBoolean("resumeApplied") ?: false

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply { useController = false }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        val panel = LinearLayout(this).apply {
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
        panel.addView(caption(intent.getStringExtra(EXTRA_TITLE) ?: "Onibi", 28, Color.WHITE).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        intent.getStringExtra(EXTRA_SUBTITLE)?.takeIf(String::isNotBlank)?.let {
            panel.addView(caption(it, 16, 0xffd9dde5.toInt()))
        }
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
            failed = true
            refreshStatus()
            return
        }
        failed = false
        val transport = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, transport))
        val media = MediaItem.Builder().setUri(uri).apply {
            if (uri.path?.endsWith(".m3u8", ignoreCase = true) == true) setMimeType(MimeTypes.APPLICATION_M3U8)
        }.build()
        val session = ExoPlayer.Builder(this).setMediaSourceFactory(sources).build()
        player = session
        playerView.player = session
        session.setAudioAttributes(AudioAttributes.DEFAULT, true)
        if (localClip) session.repeatMode = Player.REPEAT_MODE_ONE
        val resume = resumePercent
        val shouldSeek = !live && !localClip && !resumeApplied && resume != null
        session.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = refreshStatus()
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_READY || !shouldSeek || resumeApplied) return
                resumeApplied = true
                if (session.duration > 0 && session.isCurrentMediaItemSeekable) {
                    session.seekTo((session.duration * resume / 100).toLong())
                }
                session.playWhenReady = playWhenReady
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !reportedStart) {
                    reportedStart = report("start", session)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                refreshStatus()
            }
        })
        session.setMediaItem(media, if (live) C.TIME_UNSET else position)
        session.playWhenReady = playWhenReady && !shouldSeek
        session.prepare()
    }

    override fun onStop() {
        player?.let {
            position = it.currentPosition
            if (resumeApplied || resumePercent == null) playWhenReady = it.playWhenReady
            if (reportedStart) {
                report("stop", it)
                reportedStart = false
            }
            it.release()
        }
        playerView.player = null
        player = null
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
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return true
        val active = player ?: return true
        if (failed) return true
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (!live && active.isCurrentMediaItemSeekable) active.seekBack()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (!live && active.isCurrentMediaItemSeekable) active.seekForward()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> active.pause()
            KeyEvent.KEYCODE_MEDIA_PLAY -> active.play()
            else -> if (active.playWhenReady && active.playbackState != Player.STATE_ENDED) active.pause()
                else {
                    if (active.playbackState == Player.STATE_ENDED) active.seekToDefaultPosition()
                    active.play()
                }
        }
        return true
    }

    private fun refreshStatus() {
        val active = player
        status.text = when {
            failed -> "Playback couldn’t start. Press Back to choose another stream."
            active == null || active.playbackState == Player.STATE_IDLE -> "Opening video…"
            active.playbackState == Player.STATE_BUFFERING -> "Buffering…"
            active.playbackState == Player.STATE_ENDED -> "Finished  ·  Select to replay"
            active.isPlaying -> if (live) "Live  ·  Select to pause" else "Playing  ·  Select to pause"
            else -> "Paused  ·  Select to resume"
        }
    }

    private fun caption(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_STREAM_URL = "stream_url"
        const val EXTRA_LIVE = "is_live"
        internal const val EXTRA_TRAKT_IMDB = "trakt_imdb"
        internal const val EXTRA_SEASON = "season"
        internal const val EXTRA_EPISODE = "episode"
        internal const val EXTRA_RESUME = "resume_percent"
        private val trackerQueue = Executors.newSingleThreadExecutor()
        private val playbackKeys = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
        )
    }
}
