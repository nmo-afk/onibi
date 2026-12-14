package tv.onibi.app

import android.app.Activity
import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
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
import org.robolectric.util.ReflectionHelpers
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class RemoteBrowsingTest {
    @Test fun highlightUpdatesBeforeArtworkAndSelectUsesNewestTitle() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val screen = controller.get()
        val banner = HomeSpotlight(TvStyle(screen), R.drawable.hero_tv)
        screen.setContentView(banner.shell)
        val first = MediaItem("1", "First", "", "First summary", ItemKind.MOVIE,
            fromAccount = true, backdropUrl = "https://image.tmdb.org/t/p/w780/first.jpg")
        val second = first.copy(id = "2", title = "Second", backdropUrl = null)
        banner.show(first, "Films", true)
        assertEquals(first, banner.displayed)
        banner.show(second, "Films", true)
        assertEquals(second, banner.displayed)
        shadowOf(Looper.getMainLooper()).idleFor(240, TimeUnit.MILLISECONDS)
        assertEquals(second, banner.displayed)
        val results = arrayListOf<View>()
        banner.shell.findViewsWithText(results, "Second", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(results.isNotEmpty())
        controller.pause().stop().destroy()
    }

    @Test fun failedBackdropUsesPortraitAndRefreshRetriesTheScene() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val screen = controller.get()
        val scene = URI("https://image.tmdb.org/t/p/w780/test.jpg")
        val poster = URI("https://image.tmdb.org/t/p/w342/test.jpg")
        val attempts = CopyOnWriteArrayList<URI>()
        val image = Bitmap.createBitmap(90, 135, Bitmap.Config.RGB_565)
        val view = TmdbArtworkView(screen, Artwork(scene, poster, poster), ArtRole.SPOTLIGHT,
            reader = { url, _ ->
                attempts.add(url)
                if (attempts.size == 1) null else image
            })
        screen.setContentView(view, FrameLayout.LayoutParams(480, 180))
        shadowOf(Looper.getMainLooper()).idle()
        // Robolectric on API 30 leaves the attached window marked GONE even after setup.
        // Model a visible TV window before dispatching the layout, as Android would.
        assertTrue(view.isAttachedToWindow && view.isShown)
        val info = ReflectionHelpers.getField<Any>(view, "mAttachInfo")
        ReflectionHelpers.setField(info, "mWindowVisibility", View.VISIBLE)
        view.viewTreeObserver.dispatchOnGlobalLayout()
        fun awaitPicture() {
            for (i in 1..100) {
                shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
                if (view.drawable != null) return
                Thread.sleep(5)
            }
            fail("No picture delivered. Tried $attempts")
        }
        awaitPicture()
        assertEquals(listOf(scene, poster), attempts.toList())
        assertTrue(view.drawable is PosterBackdrop)
        view.retryFailed()
        awaitPicture()
        assertEquals(listOf(scene, poster, scene), attempts.toList())
        assertFalse(view.drawable is PosterBackdrop)
        controller.pause().stop().destroy()
    }

    @Test fun movingAcrossPostersKeepsOnePriorCardAndHandlesTheEdges() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val screen = controller.get()
        val row = LinearLayout(screen)
        val buttons = List(15) { i ->
            TextView(screen).apply {
                text = "Film $i"
                isFocusable = true
                isFocusableInTouchMode = true
                row.addView(this, LinearLayout.LayoutParams(150, 166).apply { marginEnd = 10 })
            }
        }
        val shelf = PosterShelf(row)
        screen.setContentView(shelf, FrameLayout.LayoutParams(800, 166))
        BrowsePerformance.configure(screen, BrowseMode.LIGHT)
        shadowOf(Looper.getMainLooper()).idle()
        for (i in 0..14) {
            assertTrue(buttons[i].requestFocus())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(shelfOffset(i * 160, 160, 2400, 800), shelf.scrollX)
            assertTrue(buttons[i].left >= shelf.scrollX)
            assertTrue(buttons[i].right <= shelf.scrollX + shelf.width)
        }
        assertTrue(buttons.first().requestFocus())
        assertEquals(0, shelf.scrollX)
        controller.pause().stop().destroy()
    }
}
