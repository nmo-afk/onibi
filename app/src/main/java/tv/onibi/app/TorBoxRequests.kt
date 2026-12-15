package tv.onibi.app

import android.content.Context
import java.util.concurrent.TimeUnit

internal class TorBoxCooldown(seconds: Long) :
    ServiceError("TorBox is limiting requests. Wait at least $seconds seconds before trying again.")

/** Shared by sign-in, library and playback. A cooldown never schedules a retry. */
internal class TorBoxRequests(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("torbox_requests", Context.MODE_PRIVATE)

    fun blocked() = prefs.getLong(UNTIL,0L)>now()

    fun execute(send: () -> OnibiHttp.Response): OnibiHttp.Response = synchronized(lock) {
        if (Thread.currentThread().isInterrupted) throw ServiceError("Request cancelled.")
        val remaining = prefs.getLong(UNTIL, 0L) - now()
        if (remaining > 0) throw TorBoxCooldown(1L + (remaining - 1L) / 1000L)
        val response = send()
        if (response.code == 429) {
            throw TorBoxCooldown(blockFor(response.retryAfterSeconds))
        }
        response
    }

    fun blockFor(requested: Long?): Long = synchronized(lock) {
            val seconds = maxOf(60L,requested ?: 0L)
            val time = now()
            val wait = TimeUnit.SECONDS.toMillis(seconds).coerceAtMost(Long.MAX_VALUE - time)
            // Persist only the deadline so relaunching the app cannot restart the request burst.
            prefs.edit().putLong(UNTIL,maxOf(prefs.getLong(UNTIL,0L),time+wait)).commit()
            seconds
    }

    private companion object {
        const val UNTIL = "blocked_until_ms"
        val lock = Any()
    }
}
