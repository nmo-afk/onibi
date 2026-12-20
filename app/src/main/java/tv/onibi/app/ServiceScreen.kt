package tv.onibi.app

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

internal abstract class ServiceScreen : Activity() {
    protected lateinit var tv: TvStyle
    private val worker = Executors.newSingleThreadExecutor()
    private val focusable = mutableListOf<View>()
    private var pendingRequest: java.util.concurrent.Future<*>? = null
    private var busy = false
    private var requestGeneration = 0
    private var status: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tv = TvStyle(this)
    }

    protected fun screen(
        title: String, description: String = "", restore: String? = currentFocus?.tag as? String,
        content: LinearLayout.() -> Unit
    ) {
        focusable.clear()
        val page = tv.column().apply {
            setBackgroundColor(tv.background)
            setPadding(tv.dp(42), tv.dp(25), tv.dp(42), tv.dp(30))
        }
        page.addView(tv.label(title, 34, bold = true))
        if (description.isNotBlank()) {
            page.addView(tv.label(description, 16, tv.muted), full(top = 7))
        }
        status = tv.label("", 16, tv.accent).apply { visibility = View.GONE }
        page.addView(status, full(top = 9))
        page.content()
        TvFocus().apply {
            focusable.forEach { addRow(listOf(it)) }
            apply()
        }
        val scroll = ScrollView(this).apply {
            isFocusable = false
            isVerticalScrollBarEnabled = false
            addView(page, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        setContentView(scroll)
        val target = focusable.firstOrNull { it.tag == restore } ?: focusable.firstOrNull()
        scroll.post {
            if (target?.isAttachedToWindow == true) {
                target.requestFocus()
                target.requestRectangleOnScreen(Rect(0, 0, target.width, target.height), true)
            }
        }
    }

    protected fun LinearLayout.action(title: String, key: String = title, onClick: () -> Unit) {
        val button = tv.control(title).apply {
            gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
            setPadding(tv.dp(18),tv.dp(9),tv.dp(18),tv.dp(9))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            register(this, key)
            setOnClickListener { if (!busy) onClick() }
        }
        addView(button, full(top = 9))
    }

    protected fun LinearLayout.episodeRow(item: PlaybackTitle,heading: String,onClick: () -> Unit) {
        val preview = Artwork.address(item.still)
        if (preview==null && item.overview.isNullOrBlank()) {
            if (item.released==false) note(heading) else action(heading,item.providerId,onClick)
            return
        }
        val line = tv.row()
        if (preview!=null && !BrowsePerformance.light) {
            val image = TmdbArtworkView(this@ServiceScreen,Artwork(preview,null))
            line.addView(image,LinearLayout.LayoutParams(tv.dp(144),tv.dp(81)).apply { marginEnd=tv.dp(12) })
        }
        val text = heading + item.overview?.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
        val label = if (item.released==false) tv.label(text,16,tv.muted) else tv.control(text).apply {
            register(this,item.providerId)
            setOnClickListener { if (!busy) onClick() }
        }
        label.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        label.setPadding(tv.dp(14),tv.dp(9),tv.dp(14),tv.dp(9))
        label.setSingleLine(false)
        label.maxLines = 3
        label.ellipsize = android.text.TextUtils.TruncateAt.END
        label.contentDescription = text
        line.addView(label,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
        addView(line,full(top=8))
    }

    protected fun LinearLayout.note(text: String) {
        addView(tv.label(text, 16, tv.muted), full(top = 10))
    }

    protected fun LinearLayout.pairing(grant: DeviceGrant) {
        val row = tv.row()
        val size = tv.dp(157).coerceIn(144, 480)
        val qr = PairingQr.bitmap(grant.url, size)
        if (qr != null) {
            row.addView(ImageView(this@ServiceScreen).apply {
                setImageBitmap(qr)
                contentDescription = "Scan to open the activation page"
            }, LinearLayout.LayoutParams(size, size).apply { marginEnd = tv.dp(22) })
        }
        val prompt = if (qr == null) "Open this page on your phone" else "Scan with your phone or open"
        val instructions = tv.column().apply {
            addView(tv.label(prompt, 16, tv.muted))
            addView(tv.label(grant.url, 18, tv.accent, true))
            addView(tv.label("Enter this code", 16, tv.muted), full(top = 12))
            addView(tv.label(grant.code, 31, bold = true))
        }
        row.addView(instructions, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(row, full(top = 15))
    }

    protected fun LinearLayout.field(
        label: String, value: String = "", privateValue: Boolean = false, url: Boolean = false
    ): EditText {
        addView(tv.label(label, 15, bold = true), full(top = 12))
        return EditText(this@ServiceScreen).apply {
            setSingleLine()
            inputType = when {
                privateValue -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                url -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (privateValue) isSaveEnabled = false
            setText(value)
            setTextColor(tv.text)
            contentDescription = label
            setPadding(tv.dp(13), tv.dp(8), tv.dp(13), tv.dp(8))
            register(this, label)
            this@field.addView(this, full())
        }
    }

    private fun register(view: View, key: String) {
        view.id = View.generateViewId()
        view.tag = key
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        focusable.add(view)
    }

    protected fun message(text: String) {
        status?.let {
            it.text = text
            it.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
    }

    protected fun cancelRequest(): Boolean {
        val wasBusy = busy
        pendingRequest?.cancel(true)
        pendingRequest = null
        requestGeneration++
        busy = false
        return wasBusy
    }

    protected fun <T> load(label: String, work: () -> T, success: (T) -> Unit) {
        if (busy) return
        busy = true
        val generation = ++requestGeneration
        message(label)
        pendingRequest = worker.submit {
            val result = runCatching(work)
            runOnUiThread {
                if (isFinishing || isDestroyed || generation != requestGeneration) return@runOnUiThread
                busy = false
                result.onSuccess {
                    message("")
                    success(it)
                }.onFailure {
                    val error = when (it) {
                        is ServiceError, is XtreamError -> it.message
                        else -> null
                    } ?: "The service returned something Onibi couldn’t use."
                    message(error)
                    Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    protected fun play(
        title: String, subtitle: String, url: String, live: Boolean = false, tracking: PlaybackTitle? = null
    ) {
        startActivity(playbackIntent(title, subtitle, url, live, tracking))
    }

    protected fun playbackIntent(
        title: String, subtitle: String, url: String, live: Boolean = false, tracking: PlaybackTitle? = null
    ): Intent = Intent(this, PreviewActivity::class.java).apply {
            putExtra(PreviewActivity.EXTRA_TITLE, title)
            putExtra(PreviewActivity.EXTRA_SUBTITLE, subtitle)
            if (url.isNotBlank()) putExtra("play_token", PlaySession.claim(url))
            putExtra(PreviewActivity.EXTRA_LIVE, live)
            if (tracking != null) {
                copyIdentity(tracking)
                putExtra(PreviewActivity.EXTRA_TRAKT_IMDB, tracking.imdbId)
                if (tracking.season != null) putExtra(PreviewActivity.EXTRA_SEASON, tracking.season)
                if (tracking.episode != null) putExtra(PreviewActivity.EXTRA_EPISODE, tracking.episode)
                if (tracking.progressPercent != null) putExtra(PreviewActivity.EXTRA_RESUME, tracking.progressPercent)
            }
        }

    private fun full(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = tv.dp(top)
    }

    private val reminderHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val remind = object : Runnable {
        override fun run() {
            MatchReminders.showDue(this@ServiceScreen)
            reminderHandler.postDelayed(this, 60_000)
        }
    }

    override fun onResume() {
        super.onResume()
        reminderHandler.post(remind)
    }

    override fun onPause() {
        reminderHandler.removeCallbacks(remind)
        super.onPause()
    }

    override fun onDestroy() {
        requestGeneration++
        worker.shutdownNow()
        super.onDestroy()
    }
}
