package tv.onibi.app

import android.content.Intent
import android.os.SystemClock
import java.util.UUID

/** Transient stream locations belong to one player instance. Never write them to saved state. */
internal object PlaySession {
    private val urls = linkedMapOf<String,String>()
    @Synchronized fun claim(url: String): String {
        val key = UUID.randomUUID().toString()
        if (urls.size >= 6) urls.remove(urls.keys.first())
        urls[key] = url
        return key
    }
    @Synchronized fun read(key: String) = urls[key]
    @Synchronized fun release(key: String) { urls.remove(key) }
}

internal class SourceTimings {
    private var pressed = SystemClock.elapsedRealtime()
    private var first = 0L
    private var selected = 0L
    private var manual = false
    fun offer() { if (first == 0L) first = SystemClock.elapsedRealtime() }
    fun select(automatic: Boolean) {
        offer()
        selected = SystemClock.elapsedRealtime()
        manual = !automatic
    }
    fun attach(request: Intent) {
        val ready = SystemClock.elapsedRealtime()
        request.putExtra("offer_ms",first-pressed)
        request.putExtra("choice_ms",if (manual) (selected-first).coerceAtLeast(0) else 0L)
        request.putExtra("resolve_ms",(ready-selected).coerceAtLeast(0))
        request.putExtra("ready_at",ready)
    }
}

internal fun Intent.copyIdentity(t: PlaybackTitle) = apply {
    t.tmdbId?.let { putExtra("seed_id",it) }
    t.released?.let { putExtra("released",it) }
    t.updatedAt?.let { putExtra("progress_time",it) }
    t.anime?.let { putExtra("anime_id",it) }
    t.mapping?.let { putExtra("anime_binding",it) }
    t.lookupSeason?.let { putExtra("lookup_season",it) }
    t.lookupEpisode?.let { putExtra("lookup_episode",it) }
    t.releaseYear?.let { putExtra("release_year",it) }
}
internal fun PlaybackTitle.fromRequest(i: Intent) = copy(
    tmdbId=i.getIntExtra("seed_id",0).takeIf { it>0 },
    releaseYear=i.getIntExtra("release_year",0).takeIf { it>0 } ?: releaseYear,
    released=if (i.hasExtra("released")) i.getBooleanExtra("released",false) else null,
    updatedAt=i.getLongExtra("progress_time",0).takeIf { it>0 },
    anime=i.getIntExtra("anime_id",0).takeIf { it>0 },
    mapping=i.getStringExtra("anime_binding"),
    lookupSeason=i.getIntExtra("lookup_season",-1).takeIf { it>=0 },
    lookupEpisode=i.getIntExtra("lookup_episode",-1).takeIf { it>0 })

