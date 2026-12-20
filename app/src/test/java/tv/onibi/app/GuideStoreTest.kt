package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GuideStoreTest {
    private val first = XtreamChannel("1", "One", null)
    private val second = XtreamChannel("2", "Two", null)
    private val match = XtreamProgramme("Liverpool vs Wolves", 900, 1800)

    @Test fun deviceResumeScreenCanOpenWithoutANetworkOrProvider() {
        val context = RuntimeEnvironment.getApplication()
        // Reproduce an empty, offline installation even though the public indexes now default on.
        SourceRegistry(context).pausePublicIndexes()
        val movie = PlaybackTitle("Film", "", "tt1234567")
        LocalProgress(context).save(movie, 50_000, 100_000)
        val request = TitleSourcesActivity.intent(context, movie, manual = true)
        val controller = org.robolectric.Robolectric.buildActivity(TitleSourcesActivity::class.java, request).setup()
        val activity = controller.get()
        val resume = activity.window.decorView.findViewWithTag<android.view.View>("Resume on this device · 50%")
        assertNotNull(resume)
        resume.performClick()
        assertNotNull(activity.window.decorView.findViewWithTag<android.view.View>("setup"))
        controller.pause().stop().destroy()
    }

    @Test fun cachesByChannelAndExpiresOldListings() {
        GuideStore(RuntimeEnvironment.getApplication()).use { store ->
            store.clear()
            assertEquals(listOf(match), store.listings(first, 1000) { listOf(match) })
            assertEquals(listOf(match), store.listings(first, 1100) { error("should hit cache") })
            assertTrue(store.listings(second, 1100) { emptyList() }.isEmpty())
            assertEquals(listOf(match), store.listings(first, 1601) { error("offline") })
            assertTrue(store.listings(first, 1800) { emptyList() }.isEmpty())
            store.clear()
        }
    }

    @Test fun mergesIdenticalBroadcastsAndSeparatesSessions() {
        val events = GuideWindow.sports(mapOf(
            first to listOf(match, match.copy(title = "Liverpool Women"), match.copy(title = "49ers Highlights"),
                match.copy(title = "F1 Sprint", start = 1200), match.copy(title = "F1 Qualifying", start = 1300)),
            second to listOf(match, match.copy(title = "49ers", end = 1000))
        ), 1000)
        assertEquals(3, events.size)
        assertEquals(listOf(first, second), events.first().channels)
    }

    @Test fun storesProgressSeparatelyAndNoRawSourceUrls() {
        val context = RuntimeEnvironment.getApplication()
        val memory = SourceMemory(context)
        val progress = LocalProgress(context)
        val a = PlaybackTitle("A", "", "tt1234567", 1, 1)
        val b = a.copy(episode = 2)
        val choice = StreamChoice("provider", "video", null, "https://example.org/?secret=abc", null)
        memory.remember(a, memory.fingerprint(choice))
        assertEquals(43, memory.preferred(a)?.length)
        assertNull(memory.preferred(b))
        memory.savePack(a, "season1")
        assertEquals("season1", memory.pack(b))
        assertNull(memory.pack(b.copy(season = 2)))
        assertNull(memory.pack(b.copy(imdbId = "tt7654321")))
        memory.savePack(b, null)
        assertNull(memory.pack(a))
        progress.save(a, 50_000, 100_000)
        assertEquals(50.0, progress.read(a))
        assertNull(progress.read(b))
        progress.save(a, 99_000, 100_000)
        assertNull(progress.read(a))
        assertEquals(b, progress.nextEpisode(listOf(b, a)))
        assertNull(progress.nextEpisode(listOf(a, b.copy(episode = 3))))
        assertNull(progress.nextEpisode(listOf(a, b.copy(season = 2))))
        progress.save(b, 50_000, 100_000)
        assertEquals(b, progress.nextEpisode(listOf(b, a)))
    }
}
