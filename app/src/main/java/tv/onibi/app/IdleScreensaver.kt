package tv.onibi.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask

/** An overlay above the current browsing window. It never owns audio, focus, a
 * playback session or a wake lock. Fire OS can still put the device to sleep. */
internal class IdleScreensaver(
    private val host: Activity,
    private val eligible: ()->Boolean,
    private val source: ()->SlideSource,
    private val executor: Executor=worker
) {
    companion object {
        const val KEY="screensaver_minutes"
        const val DEFAULT=2
        val delays=listOf(1,2,5,10,0)
        fun minutes(context: Context)=context.getSharedPreferences("onibi_settings",Context.MODE_PRIVATE)
            .getInt(KEY,DEFAULT).takeIf { it in delays } ?: DEFAULT
        fun label(minutes: Int)=when (minutes) {
            0 -> "Off"
            1 -> "After 1 minute"
            else -> "After $minutes minutes"
        }
        private const val FADE=650L
        private val worker=Executors.newSingleThreadExecutor()
    }

    private val handler=Handler(Looper.getMainLooper())
    private var resumed=false
    private var focused=false
    private var generation=0
    private var request: FutureTask<Unit>?=null
    private var sourceSession: SlideSource?=null
    private var overlay: FrameLayout?=null
    private var current: SlideView?=null
    private var ready: ScreensaverFrame?=null
    private var expired=false
    private var preview=false
    private var wakeKey: Int?=null
    private var touch=false
    private val foreground get()=resumed && focused && !host.isFinishing && !host.isDestroyed
    private val start=Runnable { begin(false) }

    fun resume() {
        resumed=true
        focus(host.hasWindowFocus())
    }

    fun focus(value: Boolean) {
        focused=value
        if (!value) close() else arm()
    }

    fun pause() {
        resumed=false
        close()
        wakeKey=null
        touch=false
    }

    private fun arm() {
        handler.removeCallbacks(start)
        if (!foreground || sourceSession!=null) return
        val delay=minutes(host)
        if (delay>0) handler.postDelayed(start,delay*60_000L)
    }

    fun preview()=begin(true)

    private fun begin(manual: Boolean) {
        if (!foreground || sourceSession!=null) return
        if (!manual && (!eligible() || minutes(host)==0)) { arm(); return }
        handler.removeCallbacks(start)
        preview=manual
        sourceSession=source()
        expired=true
        prepare()
    }

    private fun prepare() {
        val slides=sourceSession ?: return
        val token=generation
        val job=FutureTask<Unit> {
            val next=try { slides.next() } catch (_: InterruptedException) { return@FutureTask }
                catch (_: Exception) { null }
            if (!Thread.currentThread().isInterrupted) handler.post {
                if (token!=generation || !foreground) return@post
                request=null
                ready=next
                if (expired) advance()
            }
        }
        request=job
        executor.execute(job)
    }

    private fun advance() {
        if (!foreground) return
        val picture=ready
        if (picture==null) {
            expired=true
            if (request!=null) return // Leave the last frame up during a slow download.
            if (preview && current==null)
                Toast.makeText(host,"No trending backdrops available. Check TMDb and your connection.",Toast.LENGTH_LONG).show()
            close()
            arm()
            return
        }
        expired=false
        ready=null
        val stage=overlay ?: FrameLayout(host).apply {
            tag="screensaver"
            isFocusable=false
            descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setBackgroundColor(Color.BLACK)
            (host.window.decorView as ViewGroup).addView(this,MATCH_PARENT,MATCH_PARENT)
            this@IdleScreensaver.overlay=this
        }
        val old=current
        val slide=SlideView(host,picture)
        current=slide
        stage.addView(slide,MATCH_PARENT,MATCH_PARENT)
        slide.startMotion()
        val fade=if (old==null) 0L else FADE
        if (old!=null) {
            slide.alpha=0f
            slide.animate().alpha(1f).setDuration(fade).start()
        }
        handler.postDelayed({
            if (old!=null) stage.removeView(old)
            // Keep a maximum of two decoded photos, even during the crossfade.
            prepare()
            read(slide,0)
        },fade)
    }

    private fun read(slide: SlideView,index: Int) {
        val text=slide.plot[index]
        slide.caption.text=text
        handler.postDelayed({
            if (index<slide.plot.lastIndex) read(slide,index+1) else advance()
        },TrendingTitle.readingMs(text))
    }

    private fun close() {
        generation++
        handler.removeCallbacksAndMessages(null)
        request?.cancel(true)
        request=null
        sourceSession=null
        ready=null
        current?.stopMotion()
        current?.animate()?.cancel()
        current=null
        overlay?.let { stage ->
            (stage.parent as? ViewGroup)?.removeView(stage)
            stage.removeAllViews()
        }
        overlay=null
    }

    // During an automatic cold start the original screen is still visible. Its
    // first key must work normally and invalidate any pending network result.
    private fun interact(): Boolean {
        val showing=overlay!=null
        if (sourceSession!=null) close()
        arm()
        return showing
    }

    fun key(event: KeyEvent): Boolean {
        val code=event.keyCode
        if (wakeKey==code) {
            if (event.action==KeyEvent.ACTION_UP) wakeKey=null
            if (event.action!=KeyEvent.ACTION_DOWN || event.repeatCount>0) return true
            wakeKey=null // A new press after a lost key-up.
        }
        if (!interact()) return false
        if (code==KeyEvent.KEYCODE_VOLUME_UP || code==KeyEvent.KEYCODE_VOLUME_DOWN ||
            code==KeyEvent.KEYCODE_VOLUME_MUTE || code==KeyEvent.KEYCODE_POWER) return false
        if (event.action==KeyEvent.ACTION_DOWN) wakeKey=code
        return true
    }

    fun pointer(event: MotionEvent): Boolean {
        if (event.actionMasked==MotionEvent.ACTION_DOWN) touch=interact()
        val handled=touch
        if (event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL) {
            touch=false
            arm()
        }
        return handled
    }

    fun motion()=interact()
}

/** Full bleed, with the lower-left safe area reserved for the title and plot. */
private class SlideView(context: Context,frame: ScreensaverFrame): FrameLayout(context) {
    private val tv=TvStyle(context)
    val plot=frame.story.plot
    val caption=tv.label(plot.first(),17,Color.WHITE)
    private val length=plot.sumOf { TrendingTitle.readingMs(it) }.coerceAtLeast(1L)
    private var startedAt=-1L
    private val photo=object : ImageView(context) {
        override fun onDraw(canvas: android.graphics.Canvas) {
            if (startedAt<0) return super.onDraw(canvas)
            val fraction=((android.os.SystemClock.uptimeMillis()-startedAt).toFloat()/length).coerceIn(0f,1f)
            val scale=1f+.125f*fraction*fraction*(3f-2f*fraction)
            val saved=canvas.save()
            canvas.scale(scale,scale,width*frame.target.first,height*frame.target.second)
            super.onDraw(canvas)
            canvas.restoreToCount(saved)
            // One texture at a time, no bitmap copies or layout work.
            if (fraction<1 && isAttachedToWindow) postInvalidateOnAnimation()
        }
    }
    fun startMotion() {
        if (android.animation.ValueAnimator.areAnimatorsEnabled()) startedAt=android.os.SystemClock.uptimeMillis()
    }
    fun stopMotion() { startedAt=-1L }
    override fun onDetachedFromWindow() { stopMotion(); super.onDetachedFromWindow() }
    init {
        val story=frame.story
        val width=resources.configuration.screenWidthDp
        val height=resources.configuration.screenHeightDp
        val small=height<500
        addView(photo.apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            setImageBitmap(frame.photo)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },MATCH_PARENT,MATCH_PARENT)
        fun shade(direction: GradientDrawable.Orientation,vararg colors: Int) {
            addView(View(context).apply { background=GradientDrawable(direction,colors) },MATCH_PARENT,MATCH_PARENT)
        }
        shade(GradientDrawable.Orientation.TOP_BOTTOM,0x00090810,0x08090810,0x41090810,0xbb090810.toInt(),0xf0090810.toInt())
        shade(GradientDrawable.Orientation.LEFT_RIGHT,0x52090810,0x29090810,0x00090810)

        val panel=tv.column()
        val line=listOf(if (story.tv) "TV SERIES" else "MOVIE",story.year,
            story.rating?.let { String.format(java.util.Locale.ROOT,"★ %.1f",it) }.orEmpty()).filter(String::isNotEmpty).joinToString("   •   ")
        panel.addView(tv.label(line,if (small) 11 else 13,tv.accent,true).apply {
            letterSpacing=.12f
            setShadowLayer(6f,0f,1f,Color.BLACK)
        })
        val title=tv.label(story.title,40,Color.WHITE,true).apply {
            typeface=Typeface.create("sans-serif",Typeface.BOLD)
            setShadowLayer(8f,0f,2f,Color.BLACK)
            textSize=when {
                small -> 26f
                story.title.length>50 -> 29f
                else -> 40f
            }
        }
        panel.addView(title,tv.wrap().apply { topMargin=tv.dp(5) })
        caption.apply {
            textSize=if (small) 14f else 17f
            setLineSpacing(0f,1.16f)
            setShadowLayer(6f,0f,1f,Color.BLACK)
            breakStrategy=android.graphics.text.LineBreaker.BREAK_STRATEGY_HIGH_QUALITY
        }
        panel.addView(caption,LinearLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT).apply { topMargin=tv.dp(10) })
        val panelWidth=(width*if (small) .82f else .69f).toInt().coerceAtMost(940)
        addView(panel,LayoutParams(tv.dp(panelWidth),WRAP_CONTENT,Gravity.START or Gravity.BOTTOM).apply {
            marginStart=tv.dp((width*.055f).toInt())
            bottomMargin=tv.dp((height*.085f).toInt())
        })
    }
}
