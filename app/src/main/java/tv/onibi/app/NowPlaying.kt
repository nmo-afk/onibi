package tv.onibi.app

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import java.util.UUID

/** Compare local connection identifiers only. Checking the shortcut must never contact a service. */
internal class PlaybackOwner(
    context: Context, request: Intent, private val torBox: Boolean, private val tracking: PlaybackTitle?
) {
    private val trakt = TraktClient(context).connectionKey()
    private val anime = request.getBooleanExtra("anime_playback",false) || tracking?.anime!=null
    private val viewer = if (anime) AniListClient(context).connectionKey() else null
    private val cloud = if (torBox) TorBoxClient(context).owner else null

    fun valid(context: Context, request: Intent): Boolean {
        if (trakt!=TraktClient(context).connectionKey()) return false
        if (anime && viewer!=AniListClient(context).connectionKey()) return false
        if (tracking!=null && !AnimeBinding.permits(context,tracking)) return false
        if (torBox && (cloud!=TorBoxClient(context).owner || TorBoxRequests(context).blocked())) return false
        request.getStringExtra("play_token")?.let { if (PlaySession.read(it)==null) return false }
        request.getStringExtra("jelly_scope")?.let { if (JellySession.read(context)?.scope!=it) return false }
        request.getStringExtra("news_scope")?.let { if (!Easynews.current(context,it)) return false }
        request.getStringExtra("anime_scope")?.let { if (AnimeProgress(context).scope!=it) return false }
        request.getStringExtra("provider_scope")?.let { if (context.xtream()?.scope!=it) return false }
        request.getStringExtra("backup_scope")?.let { scope ->
            val primary = context.xtream() ?: return false
            val value = OnibiSecrets(context).read("xtream_alt_${primary.scope}") ?: return false
            if (runCatching { XtreamAccount.fromPreference(value).scope }.getOrNull()!=scope) return false
        }
        request.getStringExtra("lineup")?.let { token ->
            if (LiveLineups.read(token)==null || LiveFeed.open(context,request)?.scope!=request.getStringExtra("lineup_scope"))
                return false
        }
        return true
    }
}

@OptIn(UnstableApi::class)
internal fun recordTorBoxLimit(context: Context, error: PlaybackException) {
    val retry = generateSequence<Throwable>(error) { it.cause }.take(10)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.headerFields
        ?.entries?.firstOrNull { it.key.equals("Retry-After",true) }?.value?.firstOrNull()
    TorBoxRequests(context.applicationContext).blockFor(OnibiHttp.retryAfterSeconds(retry))
}

// Shared by the same source factory and every screen that reattaches to it.
internal class SubtitleAccess { @Volatile var uri: android.net.Uri? = null }

/** Owned by either the player screen or the single process-local slot. Never parcel a player or save a URL. */
internal class PausedPlayback(
    val request: Intent, val owner: PlaybackOwner, val torBox: Boolean, val session: ExoPlayer?,
    val title: String, val detail: String, val position: Long, val duration: Long,
    val viewingMs: Long, val remembered: Boolean, val forgotPack: Boolean,
    val retryCount: Int, val manualAudio: Boolean, val subtitles: MediaItem.SubtitleConfiguration?,
    val subtitleAccess: SubtitleAccess, val stats: PlaybackStats, val openedAt: Long, val preparedMs: Long?, val firstFrameAt: Long?,
    val previousChannel: Int, val episodeState: EpisodeState=EpisodeState()
) {
    val id = UUID.randomUUID().toString()
    val live get() = session==null
    val label get() = listOf(title,detail).filter(String::isNotBlank).distinct().joinToString("   ·   ")
    val clock get() = when {
        live -> "Live TV"
        duration>0 -> "${playbackTime(position)}  /  ${playbackTime(duration)}"
        else -> playbackTime(position)
    }
}

/** Accessed on the main looper, like the player. A stale or repeated launch cannot steal a newer session. */
@OptIn(UnstableApi::class)
@Suppress("DEPRECATION","OVERRIDE_DEPRECATION")
internal object NowPlaying : ComponentCallbacks2, android.content.SharedPreferences.OnSharedPreferenceChangeListener {
    data class Summary(val id: String,val title: String,val time: String,val live: Boolean)
    val summary get() = held?.let { Summary(it.id,it.label,it.clock,it.live) }
    val episodeId: String? get() = held?.request?.let { request ->
        val imdb=request.getStringExtra(PreviewActivity.EXTRA_TRAKT_IMDB) ?: return@let null
        val season=request.getIntExtra(PreviewActivity.EXTRA_SEASON,-1)
        val episode=request.getIntExtra(PreviewActivity.EXTRA_EPISODE,0)
        if (season>0 && episode>0 && !request.hasExtra("anime_id")) "$imdb:$season:$episode" else null
    }
    private fun accounts(context: Context) = context.getSharedPreferences("onibi_accounts", Context.MODE_PRIVATE)

    override fun onSharedPreferenceChanged(preferences: android.content.SharedPreferences?, key: String?) {
        app?.let { current(it) }
    }

    const val SESSION = "now_playing_id"
    private var held: PausedPlayback? = null
    private var app: Context? = null
    private var errorListener: Player.Listener? = null
    var onRemoved: (() -> Unit)? = null

    fun park(context: Context, item: PausedPlayback) {
        stop()
        val application = context.applicationContext
        app = application
        application.registerComponentCallbacks(this)
        held = item
        accounts(application).registerOnSharedPreferenceChangeListener(this)
        item.session?.let { paused ->
            val listener = object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (held!==item) return
                    if (item.torBox && PlaybackLoadPolicy.status(error)==429) recordTorBoxLimit(application,error)
                    stop()
                }
            }
            errorListener = listener
            paused.addListener(listener)
        }
    }

    fun current(context: Context): PausedPlayback? {
        val item = held ?: return null
        if (item.session?.playerError==null && item.owner.valid(context.applicationContext,item.request)) return item
        stop()
        return null
    }

    private fun detach(item: PausedPlayback) {
        held = null
        app?.let { accounts(it).unregisterOnSharedPreferenceChangeListener(this) }
        app?.unregisterComponentCallbacks(this)
        app = null
        errorListener?.let { item.session?.removeListener(it) }
        errorListener = null
        onRemoved?.invoke()
    }

    fun take(context: Context, id: String): PausedPlayback? {
        if (held?.id!=id) return null
        val item = current(context) ?: return null
        detach(item)
        return item
    }

    fun stop() {
        val item = held ?: return
        detach(item)
        item.session?.release()
        item.request.getStringExtra("play_token")?.let { PlaySession.release(it) }
        item.request.getStringExtra("lineup")?.let { LiveLineups.forget(it) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
    override fun onLowMemory() = stop()
    override fun onTrimMemory(level: Int) {
        if (level==ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level>=ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) stop()
    }
}
