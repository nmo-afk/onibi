package tv.onibi.app

import android.app.Activity
import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextClock
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30], qualifiers="w960dp-h540dp-land-television-mdpi-dpad")
@LooperMode(LooperMode.Mode.PAUSED)
internal class Release111UiTest {
    private fun waitFor(ms:Long)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)

    @Test fun weatherPreferenceChangedInSettingsAppliesWhenTheHeaderBecomesVisible() {
        val host=Robolectric.buildActivity(Activity::class.java).setup().get()
        val weather=Weather.get(host)
        val field=Weather::class.java.getDeclaredField("cached").apply { isAccessible=true }
        val previous=field.get(weather)
        val enabled=weather.enabled()
        val block=HeaderWeather(TvStyle(host))
        try {
            field.set(weather,Weather.Reading("8°C · Rain",61,true,System.currentTimeMillis()))
            weather.setEnabled(true)
            // In legacy Robolectric a simulated window can remain GONE even after visible().
            // Supply the actual return-to-foreground event instead of expecting a hidden view to update.
            block.onVisibilityAggregated(true)
            assertEquals(View.VISIBLE,block.getChildAt(2).visibility)
            block.onVisibilityAggregated(false)
            weather.setEnabled(false)
            block.onVisibilityAggregated(true)
            assertEquals(View.GONE,block.getChildAt(2).visibility)
            assertEquals(View.GONE,block.getChildAt(3).visibility)
            assertEquals(View.VISIBLE,block.getChildAt(0).visibility)
            weather.setEnabled(true)
            assertEquals(View.VISIBLE,block.getChildAt(2).visibility)
        } finally {
            block.onVisibilityAggregated(false)
            field.set(weather,previous)
            weather.setEnabled(enabled)
            host.finish()
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun fullHeaderFitsWithExpandedSectionAndWeatherCanBeHidden() {
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible().windowFocusChanged(true)
        val host=controller.get()
        val w=Weather.get(host)
        val cache=Weather::class.java.getDeclaredField("cached").apply { isAccessible=true }
        val previous=cache.get(w)
        val enabled=w.enabled()
        try {
            cache.set(w,Weather.Reading("-10°C · Thunderstorms",95,false,System.currentTimeMillis()))
            w.setEnabled(true)
            val row=host.liveHeader(TvStyle(host),false) {}
            host.setContentView(row,FrameLayout.LayoutParams(-1,60))
            waitFor(100)
            row.findViewWithTag<View>("nav:live").requestFocusFromTouch()
            waitFor(200)
            val block=row.findViewWithTag<HeaderWeather>("header:time")
            assertEquals("HH:mm",(block.getChildAt(0) as TextClock).format12Hour)
            assertEquals("EEEE, d MMMM yyyy",(block.getChildAt(1) as TextClock).format24Hour)
            assertEquals(View.VISIBLE,block.windowVisibility)
            assertTrue((0..3).all { block.getChildAt(it).height>0 })
            assertTrue(block.getChildAt(3).bottom<=block.height)
            assertTrue(block.getChildAt(0).top>=0)
            val line=block.getChildAt(2) as TextView
            assertEquals("-10°C · Thunderstorms",line.text.toString())
            assertNotNull(line.compoundDrawables[0])
            assertTrue(line.visibility==View.VISIBLE && line.width<=block.width)
            val width=block.width
            w.setEnabled(false)
            waitFor(100)
            assertEquals(View.GONE,line.visibility)
            assertEquals(View.VISIBLE,block.getChildAt(1).visibility)
            assertEquals(width,block.width)
        } finally {
            controller.pause().stop().destroy()
            cache.set(w,previous)
            w.setEnabled(enabled)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun gridSortsBothLevelsAndUsesStationArtWhenNoTitleCanBeMatched() {
        val controller=Robolectric.buildActivity(LiveBrowserActivity::class.java).create()
        val live=controller.get()
        val stage=Robolectric.buildActivity(Activity::class.java).setup().visible().windowFocusChanged(true)
        fun field(key:String)=LiveBrowserActivity::class.java.getDeclaredField(key).apply { isAccessible=true }
        val feed=LiveFeed::class.java.getDeclaredConstructor(XtreamAccount::class.java,M3uProfile::class.java)
            .apply { isAccessible=true }.newInstance(null,M3uProfile("https://example.invalid/test.m3u",""))
        try {
            field("feed").set(live,feed)
            val index=LiveDirectory.Index(emptyMap())
            val group="US| 24/7 TV"
            val station=XtreamChannel("z","24/7 Zoo",null,groupId="1",groupName=group)
            val fallback=station.copy(id="a",name="24/7 A/B",logo="https://static.example.org/ab.jpg")
            val bytes=ByteArrayOutputStream().also {
                Bitmap.createBitmap(30,40,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,it)
            }.toByteArray()
            assertTrue(StationLogos.load(live,feed.scope,fallback,feed.imageOrigin) { _,_->bytes })
            index.add(station)
            index.add(station.copy(id="m",name="24/7 Mystery",groupId="2"))
            index.add(fallback)
            field("continuous").set(live,index.nonstop)
            field("directory").set(live,index.folders())
            field("group").set(live,"24/7")
            fun grid(key:String):GridView {
                field("category").set(live,key)
                LiveBrowserActivity::class.java.getDeclaredMethod("show").apply { isAccessible=true }.invoke(live)
                return field("grid").get(live) as GridView
            }
            val all=grid("*")
            val single=grid("1")
            assertEquals(3,all.adapter.count)
            assertEquals(2,single.adapter.count)
            for (wall in listOf(all,single)) {
                val view=wall.adapter.getView(0,null,wall) as FrameLayout
                assertEquals("24/7 A/B",view.contentDescription)
                stage.get().setContentView(view,FrameLayout.LayoutParams(150,195))
                waitFor(200)
                assertTrue(view.getChildAt(0) is ImageView)
                assertNotNull((view.getChildAt(0) as ImageView).drawable)
                assertEquals("A/B",(view.getChildAt(1) as TextView).text.toString())
            }
        } finally {
            StationLogos.clear(live,feed.scope)
            stage.pause().stop().destroy()
            controller.destroy()
        }
    }
}
