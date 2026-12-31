package tv.onibi.app

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30], qualifiers="w960dp-h540dp-land-television-mdpi-dpad")
@LooperMode(LooperMode.Mode.PAUSED)
internal class Release110UiTest {
    private fun waitFor(ms:Long)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)

    @Test fun sectionFocusCancelsSkippedItemsAndRepeatsCannotReachMore() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible().windowFocusChanged(true)
        val host=controller.get()
        try {
            val tv=TvStyle(host)
            val root=tv.row()
            val seen=mutableListOf<String>()
            val buttons=sectionControls(host,tv,"tv") { key,_ -> seen+=key }
            root.addView(tv.wordmark())
            tv.addSections(root,buttons)
            host.setContentView(root)
            waitFor(100)
            assertEquals(BuildConfig.VERSION_NAME,root.findViewWithTag<TextView>("installed:version").text)
            buttons[1].requestFocusFromTouch()
            waitFor(60)
            buttons[2].requestFocusFromTouch()
            waitFor(210)
            assertEquals(listOf("anime-otaku"),seen)
            assertEquals("Anime",buttons[2].text.toString())
            assertTrue(buttons[1].text.isEmpty())
            val live=buttons[3]
            live.requestFocus()
            fun right(time:Long,repeat:Int=0) {
                live.dispatchKeyEvent(KeyEvent(time,time,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_RIGHT,repeat))
                live.dispatchKeyEvent(KeyEvent(time,time+1,KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_RIGHT,0))
            }
            right(100)
            right(200,1)
            assertTrue(live.hasFocus())
            right(300)
            assertSame(buttons.last(),root.findFocus())
            waitFor(200)
            assertEquals(listOf("anime-otaku"),seen)
            buttons.last().performClick()
            assertEquals("more",seen.last())
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun onlyTheFinalFocusedRowCanPaintItsPreview() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible().windowFocusChanged(true)
        val host=controller.get()
        try {
            val tv=TvStyle(host)
            val root=tv.column()
            val hero=HomeSpotlight(tv,R.drawable.hero_tv)
            root.addView(hero.shell,LinearLayout.LayoutParams(-1,200))
            val cards=listOf("First","Second").map { label ->
                tv.control(label).apply { isFocusable=true; isFocusableInTouchMode=true; root.addView(this) }
            }
            host.setContentView(root)
            waitFor(80)
            val drawn=mutableListOf<String>()
            cards.forEach { card ->
                card.requestFocus()
                hero.prepare(card,{}) { drawn+=card.text.toString() }
                waitFor(60)
                assertTrue(drawn.isEmpty())
            }
            waitFor(230)
            assertEquals(listOf("Second"),drawn)
            hero.prepare(cards.last(),{}) { fail("Exited row displayed") }
            hero.hide()
            waitFor(280)
            assertEquals(View.GONE,hero.shell.visibility)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun liveFoldersStayRegionalAndTheNineTileWallFits() {
        val groups=listOf("UK| EU GAME PASS PPV","UK| ITV X VIP","UK| PRIME RAW 60fps","UK| TRILLER TV PPV",
            "US| AT&T RAW 60fps","US| DIRTVISION PPV","US| FLO RACING PPV","US| FLO SPORTS PPV",
            "US| MOVIES HD/RAW 60fps","US| PEACOCK RAW 60fps","US| PRIME RAW 60fps","US| ROKU RAW 60fps",
            "US| SPORT HD/RAW 60fps","US| TUBI RAW 60fps","US| TV RAW 60fps")
        val explicit=listOf("UK| 24/7 HD/RAW","US| 24/7 ACTION/ADVENTURE RAW 60fps","US| 24/7 CARTOON RAW 60fps")
        val index=LiveDirectory.Index(emptyMap())
        (groups+explicit).forEachIndexed { i,g ->
            val c=XtreamChannel("$i",if (g in groups) "24/7 Example" else "Movies",null,groupId="$i",groupName=g)
            index.add(c)
            if (g in groups) index.add(c.copy(id="b$i",name="Ordinary TV"))
        }
        assertEquals(explicit,index.folders()["24/7"]?.map { it.name })
        assertEquals(11,index.folders()["US"]?.size)
        assertEquals(4,index.folders()["UK"]?.size)
        assertEquals(18,index.nonstop.size)
        for(height in listOf(486,540,720,1080)) assertTrue(3*LiveDirectory.landingHeight(height,9,4)+24+184<=height)
    }
}
