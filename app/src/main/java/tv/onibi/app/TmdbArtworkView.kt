package tv.onibi.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.view.ViewTreeObserver
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.URI
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

internal class TmdbArtworkView @JvmOverloads constructor(
    context: Context,
    private val artwork: Artwork = Artwork(null, null),
    private val role: ArtRole = ArtRole.CARD,
    private val reader: (URI, Context) -> Bitmap? = Companion::load,
    private val onLoaded: ((Boolean) -> Unit)? = null
) : ImageView(context) {
    var unavailable: (() -> Unit)? = null
    private val worker get() = if (role == ArtRole.SPOTLIGHT) featured else cards
    private var choice = 0
    private var preview = false
    private var reported = false
    private var waiting = false
    private var tree: ViewTreeObserver? = null
    private var scrollAncestors = emptyList<View>()
    private var request: FutureTask<Unit>? = null
    private var generation = 0
    private var failed = false
    private var retried = false
    private var showingArtwork = false
    private val visibleBounds = Rect()
    private val viewportBounds = Rect()
    private val retry = Runnable { waiting = false; updateArtwork() }
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener(::updateArtwork)
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener(::updateArtwork)

    init {
        scaleType = if (role == ArtRole.LOGO) ScaleType.FIT_START else ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        scrollAncestors = generateSequence(parent) { it.parent }.mapNotNull {
            when (it) {
                is ScrollView -> it
                is HorizontalScrollView -> it
                else -> null
            }
        }.toList()
        tree = viewTreeObserver.apply {
            addOnScrollChangedListener(scrollListener)
            addOnGlobalLayoutListener(layoutListener)
        }
        updateArtwork()
    }

    override fun onDetachedFromWindow() {
        tree?.takeIf { it.isAlive }?.apply {
            removeOnScrollChangedListener(scrollListener)
            removeOnGlobalLayoutListener(layoutListener)
        }
        tree = null
        scrollAncestors = emptyList()
        resetArtwork()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isAttachedToWindow) updateArtwork()
    }

    private fun visibleOnScreen(): Boolean =
        isAttachedToWindow && isShown && windowVisibility == View.VISIBLE &&
            getGlobalVisibleRect(visibleBounds) && !visibleBounds.isEmpty &&
            // TV layout containers allow children to draw outside their bounds.
            // A tile's global rect can therefore extend beyond a scroll viewport.
            scrollAncestors.all {
                it.getGlobalVisibleRect(viewportBounds) && visibleBounds.intersect(viewportBounds)
            }

    private fun updateArtwork() {
        if (artwork.choices.isEmpty()) return
        if (!visibleOnScreen()) {
            if (request != null) cancelRequest()
            if (showingArtwork || preview) clearArtwork()
            return
        }
        if (showingArtwork || failed || request != null || waiting) return
        val uri = artwork.choices[choice]
        val key = uri.toString()
        bitmaps.get(key)?.let {
            showBitmap(it, uri)
            return
        }
        // A poster already on screen can stand in immediately while its scene downloads.
        if (role == ArtRole.SPOTLIGHT && !preview && artwork.poster != null && uri != artwork.poster) {
            bitmaps.get(artwork.poster.toString())?.let {
                setImageDrawable(PosterBackdrop(it))
                preview = true
            }
        }

        val ticket = ++generation
        val target = WeakReference(this)
        val app = context.applicationContext
        val read = reader
        val task = FutureTask {
            val result = read(uri, app)
            if (!Thread.currentThread().isInterrupted) {
                main.post { target.get()?.finishRequest(ticket, result) }
            }
        }
        request = task
        try {
            worker.execute(task)
        } catch (_: RejectedExecutionException) {
            request = null
            waitForRetry(250)
        }
    }

    private fun finishRequest(ticket: Int, bitmap: Bitmap?) {
        if (ticket != generation || !isAttachedToWindow) return
        request = null
        when {
            bitmap != null -> if (visibleOnScreen()) showBitmap(bitmap, artwork.choices[choice])
            choice < artwork.choices.lastIndex -> {
                choice++
                updateArtwork()
            }
            retried -> {
                failed = true
                unavailable?.invoke()
                if (role != ArtRole.LOGO) BrowsePerformance.unavailable++
            }
            else -> {
                choice = 0
                retried = true
                waitForRetry(1_500)
            }
        }
    }

    private fun waitForRetry(ms: Long) {
        waiting = true
        postDelayed(retry, ms)
    }

    private fun showBitmap(bitmap: Bitmap, uri: URI) {
        showingArtwork = true
        val usePoster = role == ArtRole.SPOTLIGHT && uri == artwork.poster
        if (role==ArtRole.LOGO && scaleType==ScaleType.FIT_XY) setImageDrawable(BrandArt(bitmap))
        else if (usePoster) setImageDrawable(PosterBackdrop(bitmap)) else {
            setImageBitmap(bitmap)
            drawable?.setFilterBitmap(true)
        }
        preview = false
        if (!reported && role != ArtRole.LOGO) {
            reported = true
            BrowsePerformance.pictures++
            if (usePoster || choice > 0) BrowsePerformance.substitutes++
        }
        onLoaded?.invoke(true)
    }

    private fun clearArtwork() {
        if (showingArtwork) onLoaded?.invoke(false)
        preview = false
        showingArtwork = false
        setImageDrawable(null)
    }

    private fun cancelRequest() {
        val pending = request ?: return
        request = null
        generation++
        pending.cancel(true)
        worker.remove(pending)
    }

    fun retryFailed() {
        if (!failed && !retried && choice == 0) return
        resetArtwork()
        updateArtwork()
    }

    private fun resetArtwork() {
        removeCallbacks(retry)
        cancelRequest()
        clearArtwork()
        choice = 0
        reported = false
        waiting = false
        failed = false
        retried = false
    }

    companion object {
        private const val MIB = 1024 * 1024
        private const val MAX_DOWNLOAD = 3 * MIB
        private val main = Handler(Looper.getMainLooper())
        private fun pool(size: Int, limit: Int) = ThreadPoolExecutor(
            size, size, 20L, TimeUnit.SECONDS, ArrayBlockingQueue(limit)
        ).apply { allowCoreThreadTimeOut(true) }

        private val cards = pool(2, 20)
        private val featured = pool(1, 2)
        private val idle = pool(1, 1)
        private var pending: FutureTask<Unit>? = null
        private val bitmaps = object : LruCache<String, Bitmap>(8 * MIB) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
        }
        @Volatile private var light = false

        fun configureCache(reduced: Boolean) {
            light = reduced
            if (light) cancelPrefetch()
            bitmaps.resize(if (light) 6 * MIB else 10 * MIB)
        }

        fun cacheInfo() = "${bitmaps.size() / 1024} KiB of ${bitmaps.maxSize() / MIB} MiB"

        fun trimCache() {
            cancelPrefetch()
            bitmaps.trimToSize(2 * MIB)
        }

        fun cancelPrefetch() {
            pending?.let { it.cancel(true); idle.remove(it) }
            pending = null
        }

        /** At most two nearby pictures, one at a time, after visible requests have run. */
        fun prefetch(context: Context, candidates: List<URI>) {
            cancelPrefetch()
            if (light || candidates.isEmpty() || cards.queue.isNotEmpty() || cards.activeCount > 0) return
            val app = context.applicationContext
            val task = FutureTask<Unit> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                for (uri in candidates.distinct().take(2)) {
                    if (Thread.currentThread().isInterrupted || cards.activeCount > 0 || light) break
                    load(uri, app)
                }
            }
            pending = task
            try {
                idle.execute(task)
            } catch (_: RejectedExecutionException) {
                pending = null
            }
        }

        private fun load(uri: URI, app: Context): Bitmap? {
            val key = uri.toString()
            return bitmaps.get(key) ?: loadBitmap(uri, app)?.also {
                if (!Thread.currentThread().isInterrupted) bitmaps.put(key, it)
            }
        }

        private fun loadBitmap(uri: URI, app: Context): Bitmap? = try {
            val disk = PublicMediaCache(app.cacheDir)
            val key = uri.toString()
            disk.read(key, MAX_DOWNLOAD, 7)?.let { decode(it) } ?: fetch(uri)?.let { bytes ->
                decode(bytes)?.also { disk.write(key, bytes, MAX_DOWNLOAD) }
            }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }

        /** Only the two screensaver frames hold decoded photos. The shared, bounded disk
         * cache still works offline and these images never evict the in-memory poster shelf. */
        internal fun backdrop(app: Context,uri: URI,cacheOnly: Boolean): Bitmap? {
            if (uri.host!="image.tmdb.org" || Artwork.address(uri.toString())!=uri) return null
            val key=uri.toString()
            val disk=PublicMediaCache(app.cacheDir)
            return try {
                disk.read(key,MAX_DOWNLOAD,7)?.let { decode(it,fullscreen=true) }
                    ?: if (cacheOnly || Thread.currentThread().isInterrupted) null
                    else fetch(uri)?.let { bytes ->
                        decode(bytes,fullscreen=true)?.also { disk.write(key,bytes,MAX_DOWNLOAD) }
                    }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }

        private fun fetch(uri: URI): ByteArray? {
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 7_000
                connection.setRequestProperty("Accept", "image/jpeg, image/webp, image/png")
                if (connection.responseCode != 200 || connection.contentLengthLong > MAX_DOWNLOAD) return null
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
                return connection.inputStream.use { input ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(16_384)
                    while (!Thread.currentThread().isInterrupted && System.nanoTime() < deadline) {
                        val count = input.read(buffer)
                        if (count < 0) return@use bytes.toByteArray()
                        if (bytes.size() + count > MAX_DOWNLOAD) return@use null
                        bytes.write(buffer, 0, count)
                    }
                    null
                }
            } finally {
                connection.disconnect()
            }
        }

        internal fun decode(bytes: ByteArray,fullscreen: Boolean=false): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val width = options.outWidth
            val height = options.outHeight
            if (width !in 1..16_384 || height !in 1..16_384) return null
            var sample = 1
            val compact=light && !BrowsePerformance.sharp
            if (fullscreen && (width<1280 || height<720 || width<=height)) return null
            val side = if (fullscreen) 2048 else if (compact) 960 else 1280
            val pixels = if (fullscreen) 2_200_000L else if (compact) 560_000L else 960_000L
            while (maxOf(width, height) > side * sample ||
                width.toLong() * height > pixels * sample * sample
            ) {
                sample *= 2
            }
            if (fullscreen && (width/sample<1280 || height/sample<720)) return null
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            // Preserve smooth gradients and transparent title art. Use the smaller pixel format for
            // large photographs on low-memory sticks while retaining the existing bitmap budgets.
            options.inPreferredConfig = if (light && options.outMimeType=="image/jpeg" &&
                width.toLong()*height/sample/sample>240_000L) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }
}
