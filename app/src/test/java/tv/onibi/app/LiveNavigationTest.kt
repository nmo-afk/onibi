package tv.onibi.app

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-dpad")
internal class LiveNavigationTest {
    private fun Activity.item(tag: String): View? = window.decorView.findViewWithTag<View>(tag)
    private fun labels(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun searchFollowsLiveTvAndFirstUseStillOffersBothConnections() {
        // Inspect the initial screen before onResume starts remote shelf refreshes.
        val main=Robolectric.buildActivity(MainActivity::class.java).create()
        val setup=Robolectric.buildActivity(LivePlaylistActivity::class.java).create()
        try {
            val host=main.get()
            val live=requireNotNull(host.item("nav:live"))
            val group=live.parent as ViewGroup
            assertSame(host.item("nav:search"),group.getChildAt(group.indexOfChild(live)+1))
            assertNull(host.item("nav:sports"))
            assertTrue(live.performClick())
            assertEquals(LivePlaylistActivity::class.java.name,shadowOf(host).nextStartedActivity.component?.className)
            assertNotNull(setup.get().item("Connect Xtream"))
            assertNotNull(setup.get().item("Add an M3U playlist"))
        } finally {
            setup.destroy()
            main.destroy()
        }
    }

    @Test fun xtreamShowsSearchGuideAndProviderGroupsIncludingASportsGroup() {
        val controller=Robolectric.buildActivity(XtreamActivity::class.java).create()
        try {
            val host=controller.get()
            // Supply the result of a groups request without contacting a service.
            XtreamActivity::class.java.getDeclaredField("groups").apply { isAccessible=true }
                .set(host,listOf(XtreamGroup("42","Sports")))
            XtreamActivity::class.java.getDeclaredMethod("showGroups",String::class.java)
                .apply { isAccessible=true }.invoke(host,null as String?)
            val text=labels(host.window.decorView)
            assertTrue(text.none { it.contains("My Sports") })
            assertEquals(1,text.count { it=="Sports" })
            assertNotNull(host.item("group:42"))
            assertTrue(requireNotNull(host.item("Search channels and programmes")).performClick())
            val search=shadowOf(host).nextStartedActivity
            assertEquals(SearchActivity::class.java.name,search.component?.className)
            assertEquals("Xtream",search.getStringExtra("feed"))
            assertTrue(requireNotNull(host.item("TV guide   ·   All channels")).performClick())
            assertEquals(TimelineActivity::class.java.name,shadowOf(host).nextStartedActivity.component?.className)
        } finally {
            controller.destroy()
        }
    }

    @Test fun settingsKeepPlaylistAndSearchWithoutTeamConfiguration() {
        val controller=Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val host=controller.get()
            assertNotNull(host.item("m3u"))
            assertNotNull(host.item("search"))
            assertNull(host.item("teams"))
            assertNull(host.item("sports"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
