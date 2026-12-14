package tv.onibi.app

import androidx.media3.common.PlaybackException
import java.util.Locale

/** Keep the remote's repeat rate independent from the number of decoder seeks. */
internal class SeekSteps {
    private var lastSeek: Long? = null

    fun position(
        now: Long, held: Boolean, forward: Boolean, current: Long, duration: Long,
        seekable: Boolean, live: Boolean, preview: Boolean
    ): Long? {
        if (live || !seekable || duration <= 0) return null
        if (held && lastSeek?.let { now - it < 280L } == true) return null
        lastSeek = now
        val amount = if (preview) 2_000L else 10_000L
        return (current + if (forward) amount else -amount).coerceIn(0L, duration)
    }
}

internal fun playbackTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1_000
    return if (s >= 3_600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3_600, s / 60 % 60, s % 60)
        else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

internal enum class PlaybackIssue(val message: String, val transient: Boolean = false) {
    NETWORK("Connection interrupted", true),
    SERVER("Source temporarily unavailable", true),
    EXPIRED("Source expired or access denied"),
    UNSUPPORTED("Unsupported format or decoder"),
    UNAVAILABLE("Source unavailable");

    companion object {
        fun classify(code: Int, http: Int?): PlaybackIssue = when {
            http == 401 || http == 403 || http == 410 -> EXPIRED
            http == 408 || http == 429 || http in 500..599 -> SERVER
            http != null -> UNAVAILABLE
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                code == PlaybackException.ERROR_CODE_TIMEOUT ||
                code == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> NETWORK
            code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                code == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> UNSUPPORTED
            else -> UNAVAILABLE
        }
    }
}

/** Only retain counts for this attempt. Initial load, deliberate seeks and pause are excluded. */
internal class PlaybackStats(private val startedAt: Long) {
    var firstFrameMs: Long? = null
        private set
    var stalls = 0
        private set
    private var running = false
    private var seeking = false

    fun firstFrame(now: Long) {
        if (firstFrameMs == null) firstFrameMs = now - startedAt
    }

    fun seek() { seeking = true }

    fun state(playing: Boolean, buffering: Boolean, wantsPlay: Boolean) {
        if (running && buffering && wantsPlay && !seeking && firstFrameMs != null) stalls++
        if (playing) seeking = false
        running = playing
    }

    fun summary() = "First frame  ${firstFrameMs?.let { "$it ms" } ?: "—"}    ·    Stalls  $stalls"
}
