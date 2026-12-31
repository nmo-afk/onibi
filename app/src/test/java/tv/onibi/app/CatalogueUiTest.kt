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

    @Test fun loadingScreenKeepsOneBackdropAndOneBarAsStagesChange() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val host=c.get()
        try {
            host.intent.putExtra("series_backdrop","https://image.tmdb.org/t/p/original/sample.jpg")
            val layout=PreparingVideo(host,"A series","Episode 4","Checking your library…")
            assertTrue(layout.getChildAt(0) is TmdbArtworkView)
            // Local artwork only for the native render.
            val photo=android.widget.ImageView(host).apply {
                setImageResource(R.drawable.hero_tv)
                scaleType=android.widget.ImageView.ScaleType.CENTER_CROP
            }
            layout.removeViewAt(0)
            layout.addView(photo,0,android.widget.FrameLayout.LayoutParams(-1,-1))
            host.setContentView(layout)
            c.start().resume().visible().windowFocusChanged(true)
            loop.idleFor(160,TimeUnit.MILLISECONDS)
            val panel=layout.getChildAt(1) as android.widget.LinearLayout
            val bar=panel.getChildAt(panel.childCount-2) as android.widget.ProgressBar
            assertTrue(bar.isIndeterminate)
            layout.stage("Opening video…")
            assertEquals("Opening video…",(panel.getChildAt(panel.childCount-1) as TextView).text)
            assertSame(photo,layout.getChildAt(0))
            assertSame(bar,panel.getChildAt(panel.childCount-2))
            snap(host,"Autoplay")
        } finally { c.pause().stop().destroy() }
    }

    @Test fun filmActionsShareOneRowAndShowsSkipTheExtraDetailScreen() {
        val ctrl=Robolectric.buildActivity(android.app.Activity::class.java).create().start().resume().visible().windowFocusChanged(true)
        val host=ctrl.get()
        try {
            val film=MediaItem("fixture","The ferry","2021","A long story. ".repeat(260),ItemKind.MOVIE,
                rating=7.9,fromAccount=true)
            val page=TitleInformation(host,TvStyle(host),film,true)
            val tv=TvStyle(host)
            host.setContentView(page.scroll.apply { setPadding(tv.dp(44),tv.dp(24),tv.dp(44),tv.dp(24)) })
            page.enter()
            loop.idleFor(120,TimeUnit.MILLISECONDS)
            val controls=listOf("play","manual","watchlist","watched").map { key ->
                requireNotNull(page.scroll.findViewWithTag<View>("detail:$key"))
            }
            assertEquals(1,controls.map { it.parent }.distinct().size)
            assertTrue(controls.all { it.isFocusable && it.visibility==View.VISIBLE })
            assertTrue(controls.last().right<=page.scroll.width)
            assertTrue(page.scroll.canScrollVertically(1))
            assertSame(controls.first(),host.window.decorView.findFocus())
            assertTrue(host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
            host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_DOWN))
            loop.idleFor(500,TimeUnit.MILLISECONDS)
            assertTrue(page.scroll.scrollY>0)
            host.openTitlePage(film.copy(tmdbId=8))
            assertEquals(MovieActivity::class.java.name,shadowOf(host).nextStartedActivity.component?.className)
            host.openTitlePage(film.copy(kind=ItemKind.SHOW,tmdbId=8))
            assertEquals(TraktActivity::class.java.name,shadowOf(host).nextStartedActivity.component?.className)
            host.openTitlePage(film.copy(kind=ItemKind.SHOW,id="anilist:64",animeFormat="TV"))
            assertEquals(AnimeMappingActivity::class.java.name,shadowOf(host).nextStartedActivity.component?.className)
        } finally { ctrl.pause().stop().destroy() }
    }

    @Test fun watchedMenuKeepsOpenAndLibraryForAnApplicableCard() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try {
            val host=c.get()
            val card=android.widget.FrameLayout(host)
            val film=MediaItem("film","Movie","","",ItemKind.MOVIE,imdbId="tt0086765",released=true)
            for (done in listOf(false,true)) {
                WatchActions.bind(host,card,film,done)
                assertTrue(WatchActions.menu(card,KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_MENU)))
                loop.idle()
                val dialog=ShadowAlertDialog.getLatestAlertDialog()
                val list=dialog.listView
                assertEquals(if (done) "Mark unwatched" else "Mark watched",list.getItemAtPosition(0))
                assertEquals("Add to watchlist",list.getItemAtPosition(1))
                assertEquals("Remove from watchlist",list.getItemAtPosition(2))
                assertEquals("Open",list.getItemAtPosition(3))
                assertEquals("Library",list.getItemAtPosition(4))
                dialog.dismiss()
            }
        } finally { c.pause().stop().destroy() }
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
                else -> {
                    assertEquals(18,tags.size)
                    assertEquals(tags.distinct(),tags)
                    assertTrue("Drama" in tags && "Sci-Fi" in tags && "Slice of Life" in tags)
                }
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
            val providers=Directory.bundled(app,true).map { it.copy(logoUrl=null) }
            val data=ConnectedShelves(items.first(),mapOf("Providers" to providers,"TV Shows Recommended" to items,
                "TV Shows Watchlist" to items.take(7)),
                source="Trending",featured=items.take(3))
            val cache=field("shelves").get(host) as MutableMap<String,Any>
            val entry=type.declaredClasses.single { it.simpleName=="ShelfSnapshot" }.declaredConstructors.first()
            entry.isAccessible=true
            val key=field("currentConnection").get(host) ?: "offline"
            field("currentConnection").set(host,key)
            cache["tv"]=entry.newInstance(key,SystemClock.elapsedRealtime(),data,ShelfChanges.version("tv"))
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
            fun cards()=(field("homeCards").get(host) as List<List<View>>).filter { it.isNotEmpty() }
            val list=cards()
            val index=list.indexOfFirst { row -> row.any { (it.tag as? String)?.endsWith(":show1")==true } }
            assertTrue(list.map { it.first().tag }.toString(),index>=0 && list.size>=2)
            val step=if (index<list.lastIndex) 1 else -1
            val other=index+step
            fun focus()=cards().flatten().firstOrNull { it.isFocused }
            fun key(code: Int) {
                val from=requireNotNull(focus())
                for (type in listOf(KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP)) {
                    val event=KeyEvent(type,code)
                    if (code==KeyEvent.KEYCODE_DPAD_RIGHT) from.dispatchKeyEvent(event)
                    else host.dispatchKeyEvent(event)
                }
                val before=focus()?.tag
                settle()
                assertEquals("Key $code should keep its target after layout",before,focus()?.tag)
            }
            val services=cards().indexOfFirst { (it.first().tag as String).endsWith(":"+providers.first().id) }
            assertTrue(services>=0)
            assertTrue(cards()[services].first().requestFocus())
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            assertTrue("Last provider was ${focus()?.tag}",(focus()?.tag as String).endsWith(":"+providers.last().id))
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue((focus()?.tag as String).endsWith(":"+providers.first().id))
            assertTrue(cards()[index].last().requestFocus())
            settle()
            assertTrue("Focus at row end ${cards()[index].last().tag} attached=${cards()[index].last().isAttachedToWindow}",
                cards()[index].last().isFocused)
            key(if (step==1) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP)
            assertTrue("Vertical move expected ${cards()[other].first().tag}, got ${focus()?.tag}",cards()[other].first().hasFocus())
            assertTrue(cards()[other].last().requestFocus())
            key(if (step==1) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)
            assertTrue("Return expected ${cards()[index].first().tag}, got ${focus()?.tag}",cards()[index].first().hasFocus())
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            assertTrue("Left should reach the last card across all windows", (focus()?.tag as String).endsWith(":trakt/recommended"))
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue((focus()?.tag as String).endsWith(":show1"))
            repeat(8) {
                val end=cards()[index].last()
                if ((end.tag as String).endsWith(":show108") || (end.tag as String).contains(":trakt/")) return@repeat
                assertTrue(end.requestFocus())
                key(KeyEvent.KEYCODE_DPAD_RIGHT)
            }
            val end=cards()[index].last()
            assertTrue(end.requestFocus())
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue("Wrap from ${end.tag} to ${host.currentFocus?.tag}",cards()[index].first().hasFocus())
            assertTrue((cards()[index].first().tag as String).endsWith(":show1"))
            featured.requestFocus()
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
