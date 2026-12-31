package tv.onibi.app

import android.app.Activity
import android.content.DialogInterface
import android.widget.ListView
import android.widget.EditText
import org.robolectric.shadows.ShadowAlertDialog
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

    @Test fun gearFollowsLiveTvAndFirstUseStillOffersBothConnections() {
        // Inspect the initial screen before onResume starts remote shelf refreshes.
        val main=Robolectric.buildActivity(MainActivity::class.java).create()
        val setup=Robolectric.buildActivity(LivePlaylistActivity::class.java).create()
        try {
            val host=main.get()
            val live=requireNotNull(host.item("nav:live"))
            val group=live.parent as ViewGroup
            assertNull(host.item("nav:search"))
            assertNull(host.item("nav:settings"))
            assertSame(host.item("nav:more"),group.getChildAt(group.indexOfChild(live)+1))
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
            assertTrue(requireNotNull(host.item("group:42")).performClick())
            val timeline=shadowOf(host).nextStartedActivity
            assertEquals(TimelineActivity::class.java.name,timeline.component?.className)
            assertEquals("42",timeline.getStringExtra("group"))
            assertEquals("Sports",timeline.getStringExtra("group_name"))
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

    @Test fun categoryEditorPreservesHiddenChecksWhileSearchingAndAppliesOnlyOnSave() {
        val controller=Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val host=controller.get()
            var changes=0
            val groups=listOf(XtreamGroup(null,"All channels"),XtreamGroup("1","UK| BBC"),
                XtreamGroup("2","CA| Sports"),XtreamGroup("3","ASIA| UK"),XtreamGroup("4","VOD"))
            host.categoryDialog("example",groups) { changes++ }
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            fun descendants(v: View): List<View> = listOf(v)+if (v is ViewGroup)
                (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
            val views=descendants(dialog.window!!.decorView)
            val list=views.filterIsInstance<ListView>().single()
            assertEquals(2,list.count)
            assertTrue(list.isItemChecked(0))
            assertFalse(list.isItemChecked(1))
            val search=views.filterIsInstance<EditText>().single()
            search.setText("sports")
            assertEquals(1,list.count)
            list.performItemClick(list.adapter.getView(0,null,list),0,0)
            search.setText("")
            assertTrue(list.isItemChecked(0))
            assertTrue(list.isItemChecked(1))
            assertEquals(0,changes)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            assertEquals(1,changes)
            assertTrue(LiveSelection.current(host,"example").groupEnabled("CA| Sports","2"))
            host.categoryDialog("example",groups) { changes++ }
            val reset=ShadowAlertDialog.getLatestAlertDialog()
            reset.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            reset.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            assertEquals(2,changes)
            assertFalse(LiveSelection.current(host,"example").groupEnabled("CA| Sports","2"))
        } finally { controller.pause().stop().destroy() }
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
