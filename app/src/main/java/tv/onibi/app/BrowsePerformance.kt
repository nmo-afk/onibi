package tv.onibi.app

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window

/** Session counters only. No media names, addresses, account information or persistent logs. */
internal object BrowsePerformance {
    private const val KEY = "browse_mode"
    var mode = BrowseMode.AUTO
        private set
    var light = false
        private set
    private var forceSharp=false
    val sharp get() = forceSharp || !light
    fun changeArtwork(context: Context) {
        forceSharp=!forceSharp
        context.getSharedPreferences("onibi_settings",Context.MODE_PRIVATE).edit().putBoolean("sharp_art",forceSharp).apply()
    }
    val frames = NavigationFrames()
    var pictures = 0
    var substitutes = 0
    var unavailable = 0
    var catalogue = "No catalogue loaded this session"
    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        frames.record(SystemClock.uptimeMillis(), metrics.getMetric(FrameMetrics.TOTAL_DURATION))
    }
    private var observing: Window? = null

    fun configure(context: Context, selected: BrowseMode? = null) {
        val settings = context.getSharedPreferences("onibi_settings", Context.MODE_PRIVATE)
        if (selected != null) settings.edit().putString(KEY, selected.name).apply()
        forceSharp=settings.getBoolean("sharp_art",false)
        val saved = settings.getString(KEY, null)
        mode = selected ?: BrowseMode.entries.firstOrNull { it.name == saved }
            ?: BrowseMode.AUTO
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        light = mode.light(manager?.isLowRamDevice == true, info.totalMem shr 20, manager?.memoryClass ?: 0)
        TmdbArtworkView.configureCache(light)
    }

    fun observe(window: Window) {
        if (observing === window) return
        observing?.let(::stop)
        runCatching {
            window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            observing = window
        }
    }

    fun stop(window: Window) {
        if (observing !== window) return
        observing = null
        runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
    }

    fun reset() {
        frames.reset()
        pictures = 0
        substitutes = 0
        unavailable = 0
    }

    fun label(): String = if (mode != BrowseMode.AUTO) mode.label
        else if (light) "Auto (Light)" else "Auto (Full)"
}

internal class DiagnosticsActivity : ServiceScreen() {
    override fun onResume() {
        super.onResume()
        display()
    }

    @androidx.annotation.RequiresApi(30)
    private fun lastExit():String?=runCatching {
        val manager=getSystemService(ActivityManager::class.java) ?: return null
        val events=manager.getHistoricalProcessExitReasons(packageName,0,12)
        events.firstNotNullOfOrNull { event ->
            val type=when (event.reason) {
                android.app.ApplicationExitInfo.REASON_CRASH -> "App crash"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                android.app.ApplicationExitInfo.REASON_ANR -> "App stopped responding"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory"
                else -> return@firstNotNullOfOrNull null
            }
            val time=java.text.DateFormat.getDateTimeInstance().format(java.util.Date(event.timestamp))
            "Last reported exit  ·  $type  ·  $time"
        }
    }.getOrNull()

    private fun display() {
        val stats = BrowsePerformance
        screen("Browsing diagnostics", "Onibi ${BuildConfig.VERSION_NAME}") {
            if(android.os.Build.VERSION.SDK_INT>=30) lastExit()?.let { note(it) }
            note("Catalogue  ·  ${stats.catalogue}")
            note("Images shown  ·  ${stats.pictures}    Alternate images  ·  ${stats.substitutes}    Failed  ·  ${stats.unavailable}")
            note("Remote navigation  ·  ${stats.frames.summary()}")
            note("Image cache  ·  ${TmdbArtworkView.cacheInfo()}")
            action("Browsing mode  ·  ${stats.label()}", "browse:mode") {
                val next = BrowseMode.entries[(stats.mode.ordinal + 1) % BrowseMode.entries.size]
                stats.configure(this@DiagnosticsActivity, next)
                display()
            }
            if (stats.light) {
                action("High detail backdrops  ·  "+if (stats.sharp) "On" else "Off","browse:detail") {
                    stats.changeArtwork(this@DiagnosticsActivity)
                    display()
                }
                note("Use larger TMDb backdrops in Light mode. This uses more image data and leaves the cache limit unchanged.")
            }
            note("Auto uses your device memory. Light moves directly between posters and skips background downloads. Video quality is unchanged.")
            action("Reset counters", "browse:reset") {
                stats.reset()
                display()
            }
        }
    }
}
