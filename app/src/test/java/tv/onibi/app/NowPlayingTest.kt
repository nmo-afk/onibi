package tv.onibi.app

import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bookmark-only fixtures. Never open a media source or contact a service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class NowPlayingTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private fun bookmark(token: String): PausedPlayback {
        val request=Intent().putExtra("play_token",token).putExtra(PreviewActivity.EXTRA_LIVE,true)
        return PausedPlayback(request,PlaybackOwner(app,request,false,null),false,null,"Station","",
            0,0,0,false,false,0,false,null,SubtitleAccess(),PlaybackStats(0),0,null,null,-1)
    }

    @After fun release() {
        NowPlaying.stop()
    }

    @Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
    @Test fun rewindJumpsToTheBarAndDownRestoresTheBrowsedRow() {
        val item=bookmark(PlaySession.claim("https://example.invalid/"))
        NowPlaying.park(app,item)
        val controller=Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val host=controller.get()
            val row=requireNotNull(host.window.decorView.findViewWithTag<View>("xtream"))
            fun press(key: Int) {
                assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,key)))
                host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,key))
            }
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue(row.requestFocus())
            assertSame(row,host.window.decorView.findFocus())
            press(KeyEvent.KEYCODE_MEDIA_REWIND)
            assertEquals("Now Playing",(host.window.decorView.findFocus() as TextView).text.toString())
            assertNull(shadowOf(host).nextStartedActivity)
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            assertSame(row,host.window.decorView.findFocus())
            press(KeyEvent.KEYCODE_MEDIA_REWIND)
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertEquals("Stop",(host.window.decorView.findFocus() as TextView).text.toString())
            press(KeyEvent.KEYCODE_BACK)
            assertSame(row,host.window.decorView.findFocus())
            press(KeyEvent.KEYCODE_MEDIA_REWIND)
            assertTrue(host.window.decorView.findFocus()!!.performClick())
            assertEquals(item.id,shadowOf(host).nextStartedActivity.getStringExtra(NowPlaying.SESSION))
            assertSame(row,host.window.decorView.findFocus())
        } finally { controller.pause().stop().destroy() }
    }

    @Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun liveTvShortcutKeepsTheChannelDeepInTheSecondPage() {
        NowPlaying.park(app,bookmark(PlaySession.claim("https://example.invalid/")))
        val controller=Robolectric.buildActivity(XtreamActivity::class.java).setup()
        try {
            val host=controller.get()
            val type=XtreamActivity::class.java
            fun field(name: String,value: Any)=type.getDeclaredField(name).apply { isAccessible=true }.set(host,value)
            field("account",XtreamAccount.create("https://example.invalid","viewer","password"))
            field("group",XtreamGroup("1","UK"))
            field("channels",(1..80).map { XtreamChannel(it.toString(),"Station $it","$it") })
            field("paged",1)
            type.getDeclaredMethod("showChannels",String::class.java).apply { isAccessible=true }.invoke(host,"channel:77")
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val root=host.window.decorView
            val target=requireNotNull(root.findViewWithTag<View>("channel:77"))
            assertTrue(target.requestFocus())
            val toolbar=requireNotNull(root.findViewWithTag<View>("Search this group and its programmes"))
            val scroll=generateSequence(target.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().first()
            assertFalse(generateSequence(toolbar.parent) { it.parent }.contains(scroll))
            scroll.scrollTo(0,target.top)
            assertTrue(target.requestFocus())
            assertSame(target,root.findFocus())
            assertTrue(toolbar.getGlobalVisibleRect(android.graphics.Rect()))
            assertTrue(target.getGlobalVisibleRect(android.graphics.Rect()))
            System.getProperty("ui.out")?.let { folder ->
                val bitmap=android.graphics.Bitmap.createBitmap(root.width,root.height,android.graphics.Bitmap.Config.ARGB_8888)
                root.draw(android.graphics.Canvas(bitmap))
                java.io.File(folder,"Onibi-Step11.1-Live.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                }
                bitmap.recycle()
            }
            assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_LEFT)))
            assertSame(toolbar,root.findFocus())
            assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
            assertSame(target,root.findFocus())
            assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MEDIA_REWIND)))
            assertEquals("Rewind should move focus to the pinned control, current tag ${root.findFocus()?.tag}",
                "Now Playing",(root.findFocus() as? TextView)?.text?.toString())
            assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
            assertSame(target,root.findFocus())
            assertNull(shadowOf(host).nextStartedActivity)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun staleLaunchCannotTakeOrReleaseTheCurrentSelection() {
        val one=PlaySession.claim("https://one.invalid/")
        val two=PlaySession.claim("https://two.invalid/")
        val old=bookmark(one)
        val current=bookmark(two)
        NowPlaying.park(app,old)
        NowPlaying.park(app,current)
        assertNull(PlaySession.read(one))
        assertNull(NowPlaying.take(app,old.id))
        assertEquals(current.id,NowPlaying.summary?.id)
        assertSame(current,NowPlaying.take(app,current.id))
        assertNull(NowPlaying.take(app,current.id))
        assertNull(NowPlaying.summary)
        assertNotNull(PlaySession.read(two))
        PlaySession.release(two)
    }

    @Test fun discardInvalidatesBothShortcutAndToken() {
        val token=PlaySession.claim("https://example.invalid/")
        val item=bookmark(token)
        NowPlaying.park(app,item)
        NowPlaying.onLowMemory()
        assertNull(PlaySession.read(token))
        assertNull(NowPlaying.take(app,item.id))
    }
}
