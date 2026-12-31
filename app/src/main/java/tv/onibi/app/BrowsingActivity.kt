package tv.onibi.app

import android.app.Activity
import android.content.Intent
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Keep the shortcut outside the page's ScrollView, grid or recycled episode list. */
abstract class BrowsingActivity : Activity() {
    // The player has its own Activity. Never put an idle overlay over playback,
    // pairing, provider resolution or credential entry.
    internal open fun screensaverAllowed()=currentFocus !is android.widget.EditText && when (this) {
        is MainActivity,is MovieActivity,is LiveBrowserActivity,is TimelineActivity,is SearchActivity,is TraktActivity,is AniListActivity,
        is AnimeMappingActivity,is LivePlaylistActivity,is XtreamActivity,is MediaHubActivity,is LocalFilesActivity -> true
        else -> false
    }
    internal open val saver by lazy {
        IdleScreensaver(this,::screensaverAllowed,{
            TrendingSlides(applicationContext,resources.displayMetrics.widthPixels>=1920 && BrowsePerformance.sharp)
        })
    }
    protected fun previewScreensaver()=saver.preview()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        saver.focus(hasFocus)
    }

    final override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        saver.key(event) || WatchActions.menu(window.decorView.findFocus(),event) || dispatchBrowseKey(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        saver.pointer(event) || super.dispatchTouchEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        saver.motion() || super.dispatchGenericMotionEvent(event)

    private var pageView: View? = null
    private var bar: LinearLayout? = null
    private var returnFocus: View? = null
    private var opening = false
    private val refreshBar: () -> Unit = { updateBar() }

    override fun setContentView(view: View) {
        val hadBarFocus = bar?.hasFocus()==true
        returnFocus=null
        bar=null
        pageView=view
        super.setContentView(view,FrameLayout.LayoutParams(-1,-1))
        updateBar()
        if (hadBarFocus) focusNowPlaying()
    }

    override fun onResume() {
        super.onResume()
        saver.resume()
        opening=false
        NowPlaying.onRemoved=refreshBar
        NowPlaying.current(this)
        updateBar()
    }

    override fun onPause() {
        saver.pause()
        if (NowPlaying.onRemoved===refreshBar) NowPlaying.onRemoved=null
        super.onPause()
    }

    override fun onDestroy() {
        saver.pause()
        if (isFinishing && isTaskRoot) NowPlaying.stop()
        super.onDestroy()
    }

    private fun updateBar() {
        val page = pageView ?: return
        val item = NowPlaying.summary
        if (bar?.tag==item?.id) return
        bar?.let {
            if (it.hasFocus()) focusPage()
            (it.parent as? ViewGroup)?.removeView(it)
        }
        bar=null
        val style=TvStyle(this)
        val height=style.dp(54)
        val layout=page.layoutParams as FrameLayout.LayoutParams
        layout.topMargin=if (item==null) 0 else height
        page.layoutParams=layout
        if (item==null) return

        val row = style.row().apply {
            tag=item.id
            setBackgroundColor(style.background)
            setPadding(style.dp(36),0,style.dp(36),0)
        }
        fun action(label: String,primary: Boolean=false,select: () -> Unit) {
            val button = style.control(label,primary=primary).apply {
                isFocusable=true
                // Rewind is consumed before Android can exit touch mode. Match the list buttons.
                isFocusableInTouchMode=true
                id=View.generateViewId()
                setSingleLine()
                setOnClickListener { select() }
            }
            row.addView(button,LinearLayout.LayoutParams(-2,style.dp(38)))
        }
        action("Now Playing",true) { openSession(item.id) }
        row.addView(style.label("Rewind to focus",12,style.accent).apply { setSingleLine() },
            LinearLayout.LayoutParams(-2,-2).apply { marginStart=style.dp(12) })
        row.addView(style.label(item.title,15,style.text,true).apply {
            setSingleLine()
            ellipsize=TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=style.dp(16); marginEnd=style.dp(12) })
        row.addView(style.label(if (item.live) "Return to live" else "Paused   ·   ${item.time}",13,style.accent),
            LinearLayout.LayoutParams(-2,-2).apply { marginEnd=style.dp(18) })
        action("Stop") { NowPlaying.stop() }
        bar=row
        addContentView(row,FrameLayout.LayoutParams(-1,height,Gravity.TOP))
    }

    protected fun nowPlayingFocused() = bar?.hasFocus()==true

    protected fun focusNowPlaying(): Boolean {
        val row=bar ?: return false
        if (!row.hasFocus()) returnFocus=pageView?.findFocus()
        return row.getChildAt(0).requestFocus()
    }

    private fun focusPage() {
        val target=returnFocus
        returnFocus=null
        if (target?.isAttachedToWindow!=true || !target.requestFocus()) pageView?.requestFocus()
    }

    private fun openSession(id: String) {
        if (opening || isFinishing || NowPlaying.summary?.id!=id) return
        opening=true
        if (bar?.hasFocus()==true) focusPage()
        startActivity(Intent(this,PreviewActivity::class.java).putExtra(NowPlaying.SESSION,id))
    }

    protected open fun dispatchBrowseKey(event: KeyEvent): Boolean {
        val row=bar ?: return super.dispatchKeyEvent(event)
        val key=event.keyCode
        // Rewind seeks inside PreviewActivity. While browsing it jumps to the pinned
        // shortcut without walking the list or starting another stream.
        if (key==KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) focusNowPlaying()
            return true
        }
        if (event.action==KeyEvent.ACTION_DOWN) {
            if (key==KeyEvent.KEYCODE_MEDIA_STOP) {
                if (event.repeatCount==0) NowPlaying.stop()
                return true
            }
            // The guide already uses Play to tune the highlighted station.
            if ((key==KeyEvent.KEYCODE_MEDIA_PLAY || key==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) &&
                (row.hasFocus() || this !is TimelineActivity)) {
                if (event.repeatCount==0) openSession(row.tag as String)
                return true
            }
            if (row.hasFocus()) {
                when (key) {
                    KeyEvent.KEYCODE_DPAD_UP -> return true
                    KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_BACK -> {
                        if (event.repeatCount==0) focusPage()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        row.getChildAt(if (key==KeyEvent.KEYCODE_DPAD_LEFT) 0 else row.childCount-1).requestFocus()
                        return true
                    }
                }
            } else if (key==KeyEvent.KEYCODE_DPAD_UP) {
                val focus=currentFocus
                if (focus==null || focus.tag==TOP_EDGE || (focus.tag as? String)?.startsWith("nav:")==true ||
                    (focus.id!=View.NO_ID && focus.nextFocusUpId==focus.id)) return focusNowPlaying()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    internal companion object {
        const val TOP_EDGE="now:top"
    }
}
