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

internal class TmdbArtworkView @JvmOverloads constructor(context: Context, imageUrl: String? = null) : ImageView(context) {
    private val address = imageUrl?.let(::artworkAddress)
    private var tree: ViewTreeObserver? = null
    private var scrollAncestors = emptyList<View>()
    private var request: FutureTask<Unit>? = null
    private var generation = 0
    private var failed = false
    private var retried = false
    private var showingArtwork = false
    private val visibleBounds = Rect()
    private val viewportBounds = Rect()
    private val retry = Runnable(::updateArtwork)
    private val scrollListener = ViewTreeObserver.OnScrollChangedListener(::updateArtwork)
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener(::updateArtwork)

    init {
        scaleType = ScaleType.CENTER_CROP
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
        val uri = address ?: return
        removeCallbacks(retry)
        if (!visibleOnScreen()) {
            cancelRequest()
            clearArtwork()
            return
        }
        if (showingArtwork || failed || request != null) return
        val key = uri.toString()
        bitmaps.get(key)?.let {
            showBitmap(it)
            return
        }

        val ticket = ++generation
        val target = WeakReference(this)
        val app = context.applicationContext
        val task = FutureTask {
            val result = bitmaps.get(key) ?: loadBitmap(uri, app)?.also { bitmaps.put(key, it) }
            if (!Thread.currentThread().isInterrupted) {
                main.post { target.get()?.finishRequest(ticket, result) }
            }
        }
        request = task
        try {
            executor.execute(task)
        } catch (_: RejectedExecutionException) {
            request = null
            postDelayed(retry, 250)
        }
    }

    private fun finishRequest(ticket: Int, bitmap: Bitmap?) {
        if (ticket != generation || !isAttachedToWindow) return
        request = null
        when {
            bitmap != null -> if (visibleOnScreen()) showBitmap(bitmap)
            retried -> failed = true
            else -> {
                retried = true
                postDelayed(retry, 1_500)
            }
        }
    }

    private fun showBitmap(bitmap: Bitmap) {
        showingArtwork = true
        setImageBitmap(bitmap)
    }

    private fun clearArtwork() {
        if (!showingArtwork) return
        showingArtwork = false
        setImageDrawable(null)
    }

    private fun cancelRequest() {
        val pending = request ?: return
        request = null
        generation++
        pending.cancel(true)
        executor.remove(pending)
    }

    fun retryFailed() {
        if (!failed && !retried) return
        failed = false
        retried = false
        updateArtwork()
    }

    private fun resetArtwork() {
        removeCallbacks(retry)
        cancelRequest()
        clearArtwork()
        failed = false
        retried = false
    }

    companion object {
        fun trimCache() {
            bitmaps.trimToSize(2 * 1024 * 1024)
        }

        const val MAX_DOWNLOAD = 3 * 1024 * 1024
        const val MAX_SIDE = 1280
        const val MAX_PIXELS = 960_000
        private val main = Handler(Looper.getMainLooper())
        private val executor = ThreadPoolExecutor(
            2, 2, 20L, TimeUnit.SECONDS, ArrayBlockingQueue(20)
        ).apply { allowCoreThreadTimeOut(true) }
        private val bitmaps = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
        }

        private fun artworkAddress(value: String): URI? {
            val uri = try {
                URI(value)
            } catch (_: java.net.URISyntaxException) {
                return null
            }
            val path = uri.rawPath.orEmpty()
            return uri.takeIf {
                val allowed = when (it.host?.lowercase()) {
                    "image.tmdb.org" -> path.startsWith("/t/p/")
                    "s4.anilist.co" -> path.startsWith("/file/anilistcdn/media/anime/")
                    else -> false
                }
                allowed && it.scheme == "https" &&
                    it.port in listOf(-1, 443) && it.rawUserInfo == null && it.rawQuery == null &&
                    it.rawFragment == null && path.length in 6..512 &&
                    '%' !in path && path == it.normalize().rawPath
            }
        }

        private fun loadBitmap(uri: URI, app: Context): Bitmap? = try {
            val disk = PublicMediaCache(app.cacheDir)
            val key = uri.toString()
            disk.read(key, MAX_DOWNLOAD, 7)?.let(::decode) ?: fetch(uri)?.let { bytes ->
                decode(bytes)?.also { disk.write(key, bytes, MAX_DOWNLOAD) }
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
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

        private fun decode(bytes: ByteArray): Bitmap? {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val width = options.outWidth
            val height = options.outHeight
            if (width !in 1..16_384 || height !in 1..16_384) return null
            var sample = 1
            while (maxOf(width, height) > MAX_SIDE * sample ||
                width.toLong() * height > MAX_PIXELS.toLong() * sample * sample
            ) {
                sample *= 2
            }
            options.inJustDecodeBounds = false
            options.inSampleSize = sample
            options.inPreferredConfig = Bitmap.Config.RGB_565
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }
}
