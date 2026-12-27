package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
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
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
internal class CatalogueUiTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val loop get()=shadowOf(Looper.getMainLooper())
    private val items=(1..108).map { n ->
        MediaItem("show$n","Series $n","2026","A complete description. ".repeat(30)+"Last sentence.",ItemKind.SHOW,
            listOf("Drama"),progressPercent=if (n%3==1) 46.0 else null,released=n%3!=2)
    }
    private fun snap(host: MainActivity,name: String) {
        val folder=System.getProperty("ui.out") ?: return
        val root=host.window.decorView
        val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(folder,"Onibi-Step08-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }

    @Test fun defaultOrderAndGenreListsKeepEachSectionDistinct() {
        val home=HomeLayout(app)
        val data=ConnectedShelves(rows=mapOf("Anime Trending" to listOf(items[0])))
        for (section in DemoCatalog.sections) {
            val names=home.rows(section).map { it.title }
            if (section.id in setOf("tv","movies")) {
                assertEquals("Providers",names.first())
                assertTrue(names[1].endsWith("Recommended"))
                assertTrue(names[2].contains("Because You Watched"))
                assertTrue(names[3].startsWith("In Progress"))
            }
            val row=section.rows.single { it.title.startsWith("Genres") }
            val tags=data.homeRow(row)!!.items.map { it.title }
            when (section.id) {
                "tv" -> assertTrue("Action & Adventure" in tags && "TV Movie" !in tags)
                "movies" -> assertTrue("Action" in tags && "Reality" !in tags)
                else -> assertEquals(listOf("Drama"),tags)
            }
        }
    }

    @Test fun exactProgressMarkersDoNotMarkAWholeShowOrAnotherEditionCompleted() {
        val progress=LocalProgress(app)
        val original=PlaybackTitle("Episode","Original","tt1234001",2,4,tmdbId=51)
        progress.save(original,100000,100000)
        val show=items[0].copy(imdbId=original.imdbId,tmdbId=51,progressPercent=null)
        val ep=show.copy(kind=ItemKind.EPISODE,season=2,episode=4)
        val marks=CardMarks(app)
        assertTrue(marks.state(ep)?.watched==true)
        assertNull(marks.state(show))
        assertNull(marks.state(ep.copy(imdbId="tt1234002")))
        assertNull(marks.state(ep.copy(episode=1)))
        assertEquals(46,marks.state(items[0])?.progress)
        assertEquals("Upcoming",marks.state(items[1])?.state)
        marks.update(ConnectedShelves(rows=mapOf("Next Episodes" to listOf(ep.copy(episode=5)))))
        assertTrue(marks.state(ep.copy(episode=5))?.current==true)
    }

    @Suppress("UNCHECKED_CAST","DEPRECATION")
    @Test fun spotlightAndSevenColumnPagesKeepFocusAcrossDetailAndBack() {
        val type=MainActivity::class.java
        val controller=Robolectric.buildActivity(type).create()
        val host=controller.get()
        fun field(name: String)=type.getDeclaredField(name).apply { isAccessible=true }
        fun view(tag: String)=requireNotNull(host.window.decorView.findViewWithTag<View>(tag)) { tag }
        fun settle() {
            (field("pageRequest").get(host) as? Future<*>)?.get(5,TimeUnit.SECONDS)
            loop.idleFor(120,TimeUnit.MILLISECONDS)
        }
        try {
            // Seed a fresh session before onResume. No live catalogue or account calls.
            val data=ConnectedShelves(items.first(),mapOf("TV Shows Recommended" to items),
                source="Trending",featured=items.take(3))
            val cache=field("shelves").get(host) as MutableMap<String,Any>
            val entry=type.declaredClasses.single { it.simpleName=="ShelfSnapshot" }.declaredConstructors.first()
            entry.isAccessible=true
            val key=field("currentConnection").get(host) ?: "offline"
            field("currentConnection").set(host,key)
            cache["tv"]=entry.newInstance(key,SystemClock.elapsedRealtime(),data)
            (field("updateHome").get(host) as ()->Unit).invoke()
            controller.start().resume().visible().windowFocusChanged(true)
            settle()
            val featured=view("spotlight") as TextView
            featured.requestFocus()
            fun turn(code: Int) { featured.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code)); settle() }
            turn(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue(featured.text.toString(),featured.text.contains("2 / 3"))
            turn(KeyEvent.KEYCODE_DPAD_LEFT)
            turn(KeyEvent.KEYCODE_DPAD_LEFT)
            assertTrue(featured.text.contains("3 / 3"))
            val hero=(featured.parent as View).parent as View
            assertTrue("Spotlight height ${hero.height}",hero.height>=TvStyle(host).dp(390))
            snap(host,"Spotlight")
            val category=MediaItem("saved/Drama","Drama","Collection","Your shows",ItemKind.CATEGORY,listOf("Drama"))
            type.getDeclaredMethod("select",MediaItem::class.java).apply { isAccessible=true }.invoke(host,category)
            settle()
            val first=view("wall:0:show1")
            assertEquals(view("wall:0:show2").id,first.nextFocusRightId)
            assertEquals(view("wall:0:show8").id,first.nextFocusDownId)
            assertEquals(view("wall:next").id,view("wall:0:show49").nextFocusDownId)
            assertNotNull(first.findViewWithTag<View>("card:marker"))
            snap(host,"Posters")
            view("wall:next").performClick()
            settle()
            val target=view("wall:1:show68")
            assertTrue(target.requestFocus())
            target.performClick()
            settle()
            view("detail:info").performClick()
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.findViewById<TextView>(android.R.id.message).text.endsWith("Last sentence."))
            dialog.dismiss()
            settle()
            host.onBackPressed()
            settle()
            snap(host,"Return")
            assertTrue("Expected the selected card on page two",view("wall:1:show68").hasFocus())
            assertTrue(view("wall:1:show68").getGlobalVisibleRect(android.graphics.Rect()))
            view("wall:next").performClick()
            settle()
            assertNotNull(view("wall:2:show108"))
            assertNull(host.window.decorView.findViewWithTag<View>("wall:next"))
            view("wall:prev").performClick()
            settle()
            assertTrue(view("wall:1:show50").hasFocus())
        } finally { controller.pause().stop().destroy() }
    }
}
