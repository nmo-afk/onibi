package tv.onibi.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.widget.ListView
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** No requests. The series deliberately lacks stills to exercise fallback art. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
internal class EpisodeBrowserUiTest {
    private val ctrl=Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().windowFocusChanged(true)
    private val host=ctrl.get()
    private val tv=TvStyle(host)
    private lateinit var browser: SeasonBrowser
    private var opened: String?=null
    private fun idle(ms:Long=80L)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)
    private fun key(code:Int) {
        host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code))
        host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))
        idle()
    }

    private fun lines(n:Int)=(1..12).map { i ->
        val title=listOf("Low tide","Night watch","A missing log","In the fog","The crossing",
            "Turning point","Shore leave","Harbor lights","The return","On the horizon","Storm warning","Safe passage")[i-1]
        EpisodeLine("$n/$i",i,title,n,plot="A message reaches the harbor as the last ferry of the night heads out.",
            watched=i<8,current=i==8,percent=43.0.takeIf { i==8 },upcoming=i>9)
    }
    private fun open() {
        browser=SeasonBrowser(host,tv,"Crossing",(1..5).map { SeasonDetails(it,count=12) },
            EpisodeDisplay(host),load={ n -> browser.present(n,lines(n)) },
            select={ opened=it.key },back={})
        browser.display(2)
        idle(400)
    }

    @Test fun informationAboveSeasonOneOpensInPlaceAndBackPreservesSelection() {
        browser=SeasonBrowser(host,tv,"Crossing",listOf(SeasonDetails(1,count=12)),
            EpisodeDisplay(host),load={ n -> browser.present(n,lines(n)) },
            select={ opened=it.key },back={})
        browser.information={ MediaItem("fixture","Crossing","2026","Long synopsis. ".repeat(20),ItemKind.SHOW,rating=8.1) }
        browser.display(1)
        idle(350)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("series:information",host.window.decorView.findFocus()?.tag)
        assertTrue(host.window.decorView.findViewWithTag<android.view.View>("detail:watchlist").isShown)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("detail:watchlist",host.window.decorView.findFocus()?.tag)
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("detail:watchlist",host.window.decorView.findFocus()?.tag)
        assertTrue(browser.backToRail())
        idle()
        assertEquals("series:information",host.window.decorView.findFocus()?.tag)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("1/8",browser.selected?.key)
        assertNull(opened)
    }

    @Test fun freshSeriesStartsOnInformationAndALateSeasonCannotStealIt() {
        browser=SeasonBrowser(host,tv,"Crossing",listOf(SeasonDetails(1,count=12)),
            EpisodeDisplay(host),load={},select={ opened=it.key },back={})
        browser.information={ MediaItem("fixture","Crossing","2026","Synopsis",ItemKind.SHOW) }
        browser.startOnInformation=true
        browser.display(1)
        idle(350)
        browser.present(1,lines(1))
        idle(200)
        assertEquals("series:information",host.window.decorView.findFocus()?.tag)
        assertTrue(host.window.decorView.findViewWithTag<android.view.View>("detail:watchlist").isShown)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("1/8",browser.selected?.key)
    }

    @Test fun animeOpensOnInformationWithOneCompactRowAndRestoresEpisode() {
        val entry=AnimeTitle(51,"Crossing","Synopsis","TV",null,null,emptyList(),total=24,next=8,
            year=2022,format="TV",status="FINISHED")
        val anime=AnimeEpisodeBrowser(host,tv,AnimeGuide(entry,refreshed=true),emptyMap(),8,{},{})
        anime.startOnInformation=true
        anime.display()
        idle(400)
        assertTrue(anime.showingInformation)
        val button=host.window.decorView.findFocus()
        assertEquals("series:information",button.tag)
        val rail=button.parent as android.widget.LinearLayout
        assertEquals(tv.dp(51),rail.getChildAt(1).height)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertFalse(anime.showingInformation)
        assertEquals(tv.dp(51),rail.getChildAt(1).height)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        idle(200)
        assertEquals(8,anime.selected)
    }

    @After fun close() {
        if (::browser.isInitialized) browser.close()
        ctrl.pause().stop().destroy()
    }

    @Test fun lateMetadataKeepsCursorAndOpeningUsesTheFocusedEpisode() {
        open()
        System.getProperty("ui.out")?.let { output ->
            val v=host.window.decorView
            val bitmap=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bitmap))
            File(output,"Onibi-10-1-Episodes.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
            }
            bitmap.recycle()
        }
        assertEquals("2/8",browser.selected?.key)
        val list=host.window.decorView.findFocus() as ListView
        assertEquals("2/8",list.selectedView?.tag)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("2/9",browser.selected?.key)
        browser.present(2,lines(2).map { it.copy(plot="Details arrived") })
        idle()
        assertEquals("2/9",browser.selected?.key)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        idle(250)
        assertEquals("2/9",opened)
    }

    @Test fun remotePreviewAndReturnKeepSeparateSeasonPositions() {
        open()
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("2/7",browser.selected?.key)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        idle(400)
        assertEquals(3,browser.season)
        browser.present(2,lines(2))
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("3/8",browser.selected?.key)
        assertTrue(browser.backToRail())
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("2/7",browser.selected?.key)
    }

    @Test fun remoteCannotOpenAnUpcomingEpisode() {
        open()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("2/10",browser.selected?.key)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        idle(250)
        assertNull(opened)
    }

    @Test fun recycledCardDoesNotExposeUnwatchedSpoilers() {
        host.getSharedPreferences("onibi_settings",0).edit().putBoolean("episodes_spoilers",true).apply()
        val card=EpisodeCard(host,tv,EpisodeDisplay(host))
        val watched=lines(1)[1]
        val resume=lines(1)[7]
        card.bind(watched)
        assertTrue(card.contentDescription.contains(watched.name))
        card.bind(resume)
        val speech=card.contentDescription
        assertTrue(speech.contains("43%"))
        assertFalse(speech.contains(watched.name))
        assertFalse(speech.contains(resume.name))
        assertFalse(speech.contains(requireNotNull(resume.plot)))
    }
}
