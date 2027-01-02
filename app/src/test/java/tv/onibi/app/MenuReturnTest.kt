package tv.onibi.app

import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30,35],qualifiers="w960dp-h540dp-land-television-mdpi-dpad")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
internal class MenuReturnTest {
    @Test fun upReturnsTheHeadingAsWellAsTheFirstButton() {
        val ctrl=Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().windowFocusChanged(true)
        val host=ctrl.get()
        val loop=shadowOf(Looper.getMainLooper())
        try {
            loop.idleFor(500,TimeUnit.MILLISECONDS)
            val tag=if (host.packageName==PlaybackUpdates.PACKAGE) "updates" else "connections"
            val first=requireNotNull(host.window.decorView.findViewWithTag<View>(tag)) { "Missing first Settings action: $tag" }
            val scroll=generateSequence(first.parent) { it.parent }.filterIsInstance<ScrollView>().first()
            fun traverse(code:Int,hold:Boolean) {
                val start=SystemClock.uptimeMillis()
                repeat(39) { i ->
                    val now=SystemClock.uptimeMillis()
                    if (!host.dispatchKeyEvent(KeyEvent(if (hold) start else now,now,KeyEvent.ACTION_DOWN,code,if (hold) i else 0))) {
                        val direction=if (code==KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN
                        host.currentFocus?.focusSearch(direction)?.requestFocus(direction)
                    }
                    if (!hold || i==38) host.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))
                    loop.idleFor(if (hold) 64 else 350,TimeUnit.MILLISECONDS)
                }
                loop.idleFor(800,TimeUnit.MILLISECONDS)
            }
            for (hold in listOf(false,true)) {
                traverse(KeyEvent.KEYCODE_DPAD_DOWN,hold)
                assertTrue(scroll.scrollY>0)
                traverse(KeyEvent.KEYCODE_DPAD_UP,hold)
                assertTrue(first.hasFocus())
                assertEquals(0,scroll.scrollY)
            }
        } finally { ctrl.pause().stop().destroy() }
    }
}
