package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** The real overlay and remote dispatch, with the app's bundled artwork standing in
 * for a movie and a show. Never open an external connection in these fixtures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
internal class ScreensaverUiTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private fun tick(ms: Long)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)
    private fun labels(view: View): List<String> = when(view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
        else -> emptyList()
    }

    class Sample: BrowsingActivity() {
        val root get()=window.decorView
        val layer get()=root.findViewWithTag<View>("screensaver")
        var presses=0
        var starts=0
        var allowed=true
        var empty=false
        var deferred=false
        val jobs=ArrayDeque<Runnable>()
        val film=TrendingTitle("The Last Screening",false,"2026",listOf(
            "On the final night of a small town cinema, a projectionist discovers a reel of film that shows the streets outside exactly one hour into the future."
        ),"film.jpg")
        val series=TrendingTitle("Harbor Lights",true,"2025",listOf(
            "When a radio signal cuts through a mountain village at dusk, two sisters trace the voice to a lighthouse that closed thirty years ago."
        ),"series.jpg")
        val movieImage by lazy { BitmapFactory.decodeResource(resources,R.drawable.hero_movies) }
        val showImage by lazy { BitmapFactory.decodeResource(resources,R.drawable.hero_tv) }
        override val saver by lazy {
            IdleScreensaver(this,{ allowed },{
                starts++
                var i=0
                SlideSource {
                    if (empty) null else if (i++%2==0) ScreensaverFrame(film,movieImage) else ScreensaverFrame(series,showImage)
                }
            },Executor { if (deferred) jobs.addLast(it) else it.run() })
        }
        override fun onCreate(saved: Bundle?) {
            super.onCreate(saved)
            setContentView(TvStyle(this).control("Return to this exact card").apply {
                tag="origin"
                isFocusable=true
                isFocusableInTouchMode=true
                setOnClickListener { presses++ }
            })
        }

        fun key(code: Int) {
            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code))
            dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))
        }
        fun snapshot(name: String) {
            val dir=System.getProperty("ui.out") ?: return
            val image=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(image))
            File(dir,"Onibi-Step11-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            image.recycle()
        }
    }

    private fun sample(run: Sample.()->Unit) {
        val controller=Robolectric.buildActivity(Sample::class.java).setup().windowFocusChanged(true)
        try {
            val host=controller.get()
            host.root.findViewWithTag<View>("origin").requestFocus()
            tick(50)
            host.run()
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun idleStartsAfterInactivityAndAlternatesMatchingFullScreenPhotosAndPlots()=sample {
        assertEquals(2,IdleScreensaver.minutes(this))
        tick(90_000)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tick(119_900)
        assertNull(layer)
        assertEquals(0,starts)
        tick(200)
        val cover=requireNotNull(layer)
        assertEquals(root.width,cover.width)
        assertEquals(root.height,cover.height)
        assertTrue(labels(cover).containsAll(listOf(film.title,film.plot.single())))
        snapshot("Movie")
        tick(TrendingTitle.readingMs(film.plot.single())-250)
        assertTrue(film.title in labels(cover))
        tick(1000)
        assertTrue(labels(cover).containsAll(listOf(series.title,series.plot.single())))
        assertFalse(film.title in labels(cover))
        snapshot("Series")
        tick(TrendingTitle.readingMs(series.plot.single())+800L)
        assertTrue(film.title in labels(cover))
        assertEquals(1,starts)
    }

    @Test fun wakeConsumesTheWholePressWithoutOpeningOrLeavingTheUnderlyingCard()=sample {
        val original=root.findFocus()
        assertEquals("origin",original.tag)
        saver.preview()
        tick(100)
        assertNotNull(layer)
        val now=SystemClock.uptimeMillis()
        val key=KeyEvent.KEYCODE_DPAD_CENTER
        assertTrue(dispatchKeyEvent(KeyEvent(now,now,KeyEvent.ACTION_DOWN,key,0)))
        assertTrue(dispatchKeyEvent(KeyEvent(now,now+80,KeyEvent.ACTION_DOWN,key,1)))
        assertTrue(dispatchKeyEvent(KeyEvent(now,now+120,KeyEvent.ACTION_UP,key,0)))
        tick(100)
        assertNull(layer)
        assertSame(original,root.findFocus())
        assertEquals(0,presses)
        key(key)
        tick(50)
        assertEquals(1,presses)
        saver.preview()
        tick(50)
        key(KeyEvent.KEYCODE_BACK)
        assertFalse(isFinishing)
        assertNull(layer)
    }

    @Test fun noOverlayWhileInactiveAndAnAbandonedRequestCannotCoverTheNextPage()=sample {
        allowed=false
        tick(121_000)
        assertEquals(0,starts)
        allowed=true
        onWindowFocusChanged(false)
        tick(121_000)
        assertEquals(0,starts)
        onWindowFocusChanged(true)
        deferred=true
        tick(121_000)
        assertEquals(1,jobs.size)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        jobs.removeFirst().run()
        tick(50)
        assertEquals(1,presses)
        assertNull(layer)
        deferred=false
        saver.preview()
        tick(100)
        assertNotNull(layer)
        saver.pause()
        tick(240_000)
        assertNull(layer)
        assertEquals(2,starts)
        assertFalse(BrowsingActivity::class.java.isAssignableFrom(PreviewActivity::class.java))
    }

    @Test fun emptyFeedAndOffLeaveBrowsingAloneButPreviewStillWorks()=sample {
        empty=true
        tick(121_000)
        assertEquals(1,starts)
        assertNull(layer)
        empty=false
        getSharedPreferences("onibi_settings",0).edit().putInt(IdleScreensaver.KEY,0).apply()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        tick(241_000)
        assertNull(layer)
        assertEquals(1,starts)
        saver.preview()
        tick(50)
        assertNotNull(layer)
        onWindowFocusChanged(false)
        assertNull(layer)
    }

    @Test fun settingsExposePreviewAndRememberIdleDelay() {
        val controller=Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val host=controller.get()
            fun view(tag: String)=requireNotNull(host.window.decorView.findViewWithTag<View>(tag))
            view("screensaver").performClick()
            assertTrue(view("saver:preview").isFocusable)
            view("saver:delay").performClick()
            assertEquals(5,IdleScreensaver.minutes(host))
            repeat(2) { view("saver:delay").performClick() }
            assertEquals(0,IdleScreensaver.minutes(host))
            assertFalse(host.screensaverAllowed())
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun decodingRejectsPortraitAndTinyArtAndKeepsAnHdImageInTheDiskCache() {
        fun bytes(w: Int,h: Int): ByteArray {
            val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val out=ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG,90,out)
            bitmap.recycle()
            return out.toByteArray()
        }
        assertNull(TmdbArtworkView.decode(bytes(720,1280),true))
        assertNull(TmdbArtworkView.decode(bytes(640,360),true))
        assertNull(TmdbArtworkView.decode(byteArrayOf(1,2,3),true))
        val uri=java.net.URI.create("https://image.tmdb.org/t/p/original/TestScene.jpg")
        PublicMediaCache(app.cacheDir).write(uri.toString(),bytes(1920,1080),3*1024*1024)
        val hd=requireNotNull(TmdbArtworkView.backdrop(app,uri,true))
        assertEquals(1920,hd.width)
        assertEquals(1080,hd.height)
        assertNull(TmdbArtworkView.backdrop(app,java.net.URI.create("https://other.example/movie.jpg"),true))
    }

    @Test fun twoTrendingRequestsFillARepeatableQueueAndMetadataIsReusedOffline() {
        val calls=mutableListOf<String>()
        val cache=PublicMediaCache(app.cacheDir)
        val client=TmdbClient({null},{},{ url,headers ->
            assertTrue(headers.isEmpty())
            calls+=url
            val tv=url.contains("%2Ftv%2F")
            val field=if (tv) "name" else "title"
            val name=if (tv) "Show" else "Film"
            OnibiHttp.Response(200,"""{"results":[
                {"id":1,"$field":"${name}1","overview":"First.","backdrop_path":"/${name}1.jpg"},
                {"id":2,"$field":"${name}2","overview":"Second.","backdrop_path":"/${name}2.jpg"},
                {"id":3,"$field":"No art","overview":"Omitted."},
                {"id":4,"$field":"Adult","adult":true,"overview":"Omitted.","backdrop_path":"/adult.jpg"}]}""")
        },"https://example.org/api/tmdb",cache)
        val picture=BitmapFactory.decodeResource(app.resources,R.drawable.hero_movies)
        val source=TrendingSlides(client,true) { uri,_ ->
            if (uri.path.contains("/original/")) null else picture
        }
        val result=(1..6).map { requireNotNull(source.next()).story }
        assertEquals(listOf(false,true,false,true,false,true),result.map { it.tv })
        assertEquals(4,result.take(4).distinct().size)
        assertEquals(2,calls.size)
        assertTrue(calls.all { it.contains("%2Ftrending%2F") && it.endsWith("%2Fweek") })
        assertNotNull(TrendingSlides(client,false) { _,_->picture }.next())
        assertEquals(2,calls.size)
    }
}
