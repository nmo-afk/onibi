package tv.onibi.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.view.*
import android.view.KeyEvent.*
import android.widget.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/** Exercise the actual player view tree and remote dispatch. A controlled Media3 clock
 * drives episode boundaries. Only bundledClipRealExoCommands uses the real player.
 * All title and track data is synthetic. No external streams or accounts are needed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w960dp-h540dp-land-television-xhdpi-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
internal class PlayerUiTest {
    val app get() = RuntimeEnvironment.getApplication()
    val loop get() = shadowOf(Looper.getMainLooper())
    val cur=PlaybackTitle("Harbor Lights","Crossing  ·  S1 E8","tt1234567",1,8,releaseYear=2020,tmdbId=501,released=true)
    val after=cur.copy(title="The return",subtitle="Crossing  ·  S1 E9",episode=9)
    var ctrl: ActivityController<PreviewActivity>?=null
    val a get()=ctrl!!.get()
    var playing=false
    var plays=0
    var pauses=0
    var releases=0
    var state=Player.STATE_READY
    var duration=2594000L
    var pos=7000L
    var seekable=true
    var baseTime=0L
    var speed=1f
    var elapsed=false
    val playhead get()=minOf(duration,pos + if (playing && elapsed) ((SystemClock.elapsedRealtime()-baseTime)*speed).toLong() else 0L)
    private val tracks by lazy {
        fun selected(type: String)=Tracks.Group(
            TrackGroup(type,Format.Builder().setLanguage("en").setSampleMimeType(type).build()),
            false,intArrayOf(C.FORMAT_HANDLED),booleanArrayOf(true))
        Tracks(listOf(selected(MimeTypes.AUDIO_AAC),selected(MimeTypes.TEXT_VTT)))
    }
    val fake by lazy {
        Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { p,m,x ->
            when(m.name) {
                "getApplicationLooper","getPlaybackLooper"->Looper.getMainLooper()
                "equals"->p===x?.get(0)
                "hashCode"->System.identityHashCode(p)
                "toString"->"Test media session"
                "play"->{ plays++; if (!playing) baseTime=SystemClock.elapsedRealtime(); playing=true; null }
                "pause"->{ pauses++; pos=playhead; playing=false; null }
                "release"->{ releases++; null }
                "getPlayWhenReady"->playing
                "isPlaying"->playing && state==Player.STATE_READY
                "getPlaybackState"->state
                "getPlaybackParameters"->PlaybackParameters(speed)
                "getAvailableCommands"->Player.Commands.EMPTY
                "isCommandAvailable"->false
                "getCurrentTimeline"->Timeline.EMPTY
                "isCurrentMediaItemSeekable"->seekable
                "getDuration","getContentDuration"->duration
                "getCurrentPosition","getContentPosition"->playhead
                "getBufferedPosition","getContentBufferedPosition"->minOf(duration,playhead+15000L)
                "getVideoSize"->VideoSize.UNKNOWN
                "getCurrentTracks"->tracks
                "getMediaMetadata"->androidx.media3.common.MediaMetadata.EMPTY
                "getTrackSelectionParameters"->TrackSelectionParameters.DEFAULT
                "seekToDefaultPosition"->{ pos=0; state=Player.STATE_READY; null }
                "seekTo"->{ pos=x!!.last() as Long; baseTime=SystemClock.elapsedRealtime(); null }
                else->when(m.returnType) {
                    java.lang.Boolean.TYPE->false
                    java.lang.Long.TYPE->0L
                    java.lang.Integer.TYPE->0
                    java.lang.Float.TYPE->0f
                    else->null
                }
            }
        } as ExoPlayer
    }

    fun f(name:String)=PreviewActivity::class.java.getDeclaredField(name).apply { isAccessible=true }
    val ep get()=f("episodeState").get(a) as EpisodeState
    val overlay get()=f("overlay").get(a) as EpisodeOverlay
    val strip get()=f("controls").get(a) as LinearLayout
    val listener get()=f("playbackListener").get(a) as Player.Listener
    val focused get()=when(val button=root.findFocus()) {
        is PlayerButton -> button.title
        is TextView -> button.text.toString()
        else -> null
    }
    private fun focus(label:String) {
        repeat(strip.childCount) {
            if (focused==label) return
            send(KEYCODE_DPAD_RIGHT)
        }
        fail("Could not reach $label using the remote")
    }
    val root get()=a.window.decorView
    fun texts(v:View=root):List<String> {
        if (v.visibility!=View.VISIBLE) return emptyList()
        if (v is PlayerButton) return listOf(v.title)
        if (v is TextView) return listOf(v.text.toString())
        if (v is ViewGroup) return (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        return emptyList()
    }
    fun snap(name:String) {
        loop.idleFor(50,TimeUnit.MILLISECONDS)
        val folder=System.getProperty("ui.out") ?: return
        // Stand in for the video surface with Onibi's bundled TV landscape.
        val player=f("playerView").get(a) as androidx.media3.ui.PlayerView
        player.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        player.setBackgroundResource(R.drawable.hero_tv)
        val b=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File(folder,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        b.recycle()
        println("LAYOUT $name ${root.width} x ${root.height} focus=$focused labels=${texts()}")
    }
    fun start(manual:Boolean=false,run:Int=1,verified:Boolean=true,autoplay:Boolean=true,episode:Boolean=true,preload:Boolean=false,anime:Boolean=false,seconds:Int=0) {
        app.getSharedPreferences("onibi_settings",0).edit().clear().apply {
            if (!autoplay) putBoolean("next_automatic",false)
            if (seconds>0) putInt("next_seconds",seconds)
        }.commit()
        LocalProgress(app).remember(listOf(cur,after))
        val i=Intent(app,PreviewActivity::class.java)
            .putExtra("stream_url","android.resource://tv.onibi.app.playback/raw/onibi_preview")
            .putExtra("title",if (episode) cur.title else "A movie").putExtra("subtitle",cur.subtitle)
            .putExtra("source_options",Bundle().apply { putBoolean("manual",manual) })
            .putExtra(RUN_NUMBER,run)
        if (anime) {
            i.putExtra("native_anime",51).putExtra("native_episode",8)
                .putExtra("anime_playback",true).putExtra("verified_episode",verified)
                .putExtra("anime_scope",AnimeProgress(app).scope)
            i.getBundleExtra("source_options")!!.apply {
                putInt("anime_number",8)
                putInt("anilist_next",9)
            }
        } else if (episode) i.copyIdentity(cur).putExtra("verified_episode",verified)
            .putExtra("trakt_imdb",cur.imdbId).putExtra("season",1).putExtra("episode",8)
        ctrl=Robolectric.buildActivity(PreviewActivity::class.java,i).create()
        f("player").set(a,fake)
        // Supply community markers locally. A live IntroDB request for the synthetic
        // IMDb ID would race the cached following-episode lookup on the same worker.
        ep.readOnline=true
        if (preload) { ep.lookedUp=true; ep.following=FollowingEpisode("Crossing","S1 E9   ·   The return",after) }
        ctrl!!.start().resume().visible().windowFocusChanged(true)
        assertFalse(a.isFinishing)
        assertTrue(a.hasWindowFocus())
        listener.onRenderedFirstFrame()
        loop.idle()
        assertTrue(playing)
    }
    fun pressed(code:Int,rep:Int=0):Boolean {
        val now=SystemClock.uptimeMillis()
        val handled=a.dispatchKeyEvent(KeyEvent(now,now,ACTION_DOWN,code,rep))
        if (!a.isFinishing) a.dispatchKeyEvent(KeyEvent(now,now,ACTION_UP,code,0))
        loop.idle()
        return handled
    }
    fun send(code:Int) { assertTrue("Remote code $code",pressed(code)) }
    fun tick() {
        val tick=f("episodeTick").get(a) as Runnable
        (f("panel").get(a) as View).removeCallbacks(tick)
        tick.run()
        loop.idle()
    }
    fun at(secondsLeft:Int) {
        elapsed=false
        pos=duration-secondsLeft*1000L
        tick()
    }
    fun episode(manual:Boolean=false,run:Int=1,autoplay:Boolean=true,preload:Boolean=false) {
        start(manual=manual,run=run,autoplay=autoplay,preload=preload)
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        assertTrue((f("viewingMs").get(a) as Long)>=1000)
        elapsed=false
        pos=duration-duration/20-1
        tick()
        (f("episodeJob").get(a) as? Future<*>)?.get(4,TimeUnit.SECONDS)
        loop.idle()
        assertTrue("metadata lookup",ep.lookedUp)
        assertEquals("S1E9",after.providerId,ep.following?.tv?.providerId)
        assertFalse("one millisecond before 95%",overlay.hasNext)
        pos++
        tick()
        assertTrue("expected the next episode popup at 95%",overlay.hasNext)
        assertFalse(ep.advanced)
        at(30)
        assertTrue("prompt remains available through the credits",overlay.hasNext)
    }
    fun end() {
        pos=duration
        state=Player.STATE_ENDED
        listener.onPlaybackStateChanged(state)
        loop.idle()
    }
    fun advanced(run:Int=2) {
        assertTrue("not finished",a.isFinishing)
        assertTrue(ep.advanced)
        assertEquals(1,releases)
        assertFalse(playing)
        assertEquals(Activity.RESULT_OK,shadowOf(a).resultCode)
        val result=shadowOf(a).resultIntent
        assertEquals(run,result.getIntExtra(RUN_NUMBER,-1))
        val row=JSONObject(result.getStringExtra("continue_episode")!!).decodeTitle()
        assertEquals(after.providerId,row.providerId)
        assertTrue(follows(cur,row))
        assertNull(f("player").get(a))
    }

    @After fun close() {
        if (ctrl!=null) { ctrl!!.pause().stop().destroy(); ctrl=null }
    }


    @Test fun selectOpensTransportWithoutPausingOrRestartingPlayback() {
        start()
        val before=plays
        send(KEYCODE_DPAD_CENTER)
        assertTrue(playing)
        assertEquals(0,pauses)
        assertEquals(before,plays)
        assertEquals("Pause",focused)
        send(KEYCODE_DPAD_CENTER)
        assertFalse(playing)
        assertEquals(1,pauses)
    }

    @Test fun stripToggleAndStop() {
        start()
        send(KEYCODE_DPAD_DOWN)
        snap("Onibi-10-1-Controls")
        assertEquals("Pause",focused)
        send(KEYCODE_DPAD_CENTER)
        assertFalse(playing)
        assertEquals(1,pauses)
        assertEquals(View.VISIBLE,strip.visibility)
        assertEquals("Play",focused)
        snap("Onibi-Step08-Paused")
        send(KEYCODE_DPAD_CENTER)
        assertTrue(playing)
        assertEquals(2,plays)
        send(KEYCODE_DPAD_DOWN)
        focus("Stop")
        assertEquals("Stop",focused)
        send(KEYCODE_DPAD_CENTER)
        assertEquals(1,releases)
        assertNull(f("player").get(a))
        assertTrue(a.isFinishing)
        assertEquals(PreviewActivity.RETURN_TO_BROWSE,shadowOf(a).resultCode)
        assertFalse(ep.advanced)
    }
    private fun assertCompactPrompt(count:Int) {
        val row=(root.findFocus() as TextView).parent as LinearLayout
        val box=row.parent as View
        val density=app.resources.displayMetrics.density
        assertEquals(254f,box.width/density,1f)
        assertEquals(70f,box.height/density,5f)
        assertEquals(count,row.childCount)
        for (i in 0 until count) {
            val button=row.getChildAt(i) as TextView
            assertEquals(20f,button.height/density,1f)
            assertEquals(1,button.lineCount)
            val space=button.width-button.paddingLeft-button.paddingRight
            assertTrue("Clipped action: ${button.text}",button.paint.measureText(button.text.toString())<=space+1)
        }
    }

    @Test fun countdownToNext() {
        episode()
        loop.idleFor(1350,TimeUnit.MILLISECONDS)
        snap("Onibi-10-1-UpNext")
        assertCompactPrompt(3)
        assertEquals("Play When Finished",focused)
        assertTrue(texts().any { it.startsWith("Up next in") && it.endsWith("0:30") })
        assertFalse(a.isFinishing)
        at(1)
        assertEquals(0,releases)
        end()
        advanced()
    }


    @Test fun remotePlayPauseIgnoresHoldAndStopReleasesOnce() {
        start()
        send(KEYCODE_MEDIA_PLAY_PAUSE)
        assertFalse(playing)
        assertEquals("Play",focused)
        assertTrue(pressed(KEYCODE_MEDIA_PLAY_PAUSE,1))
        assertFalse(playing)
        send(KEYCODE_MEDIA_PLAY)
        assertTrue(playing)
        send(KEYCODE_MEDIA_PAUSE)
        assertFalse(playing)
        send(KEYCODE_DPAD_CENTER)
        assertTrue(playing)
        send(KEYCODE_MEDIA_STOP)
        send(KEYCODE_MEDIA_STOP)
        assertTrue(a.isFinishing)
        assertEquals(1,releases)
        assertFalse(ep.advanced)
    }
    @Test fun playNowHandsOffImmediately() {
        episode()
        assertEquals("Play When Finished",focused)
        send(KEYCODE_DPAD_LEFT)
        assertEquals("Play Now",focused)
        send(KEYCODE_DPAD_CENTER)
        advanced()
    }
    @Test fun waitUntilFinishedHandsOffOnce() {
        episode()
        send(KEYCODE_DPAD_CENTER)
        assertEquals(EndChoice.FINISH,ep.choice)
        assertFalse(overlay.visible)
        assertFalse(a.isFinishing)
        at(1)
        assertFalse(a.isFinishing)
        end()
        advanced()
        send(KEYCODE_DPAD_CENTER)
        assertEquals(1,releases)
    }
    @Test fun cancelStopsAutomaticButKeepsPlaying() {
        episode()
        send(KEYCODE_DPAD_RIGHT)
        assertEquals("Cancel Autoplay",focused)
        send(KEYCODE_DPAD_CENTER)
        assertTrue(playing)
        assertFalse(overlay.visible)
        end()
        assertFalse(a.isFinishing)
        assertFalse(ep.advanced)
        assertEquals(0,releases)
    }
    @Test fun backOnPromptCancelsOnlyAutoplay() {
        episode()
        send(KEYCODE_BACK)
        assertTrue(playing)
        assertEquals(EndChoice.CANCEL,ep.choice)
        end()
        assertFalse(a.isFinishing)
        assertFalse(overlay.visible)
    }
    @Test fun stopDuringCountdownCannotStartAnotherEpisode() {
        episode()
        send(KEYCODE_MEDIA_STOP)
        assertEquals(1,releases)
        assertTrue(a.isFinishing)
        assertFalse(ep.advanced)
        assertFalse(overlay.visible)
        assertEquals(PreviewActivity.RETURN_TO_BROWSE,shadowOf(a).resultCode)
    }
    @Test fun fifthEpisodeNeedsAnAnswer() {
        episode(run=5)
        assertTrue(texts().any { it.startsWith("Still watching?") })
        end()
        assertFalse(ep.advanced)
        assertTrue(overlay.hasNext)
        assertEquals("Play Now",focused)
        send(KEYCODE_DPAD_CENTER)
        advanced(1)
    }
    @Test fun choosingSourceManuallyDoesNotAutoStart() {
        episode(manual=true)
        assertEquals("Play Now",focused)
        end()
        assertFalse(ep.advanced)
        assertTrue(overlay.hasNext)
        assertTrue(texts().contains("Stay Here"))
        loop.idleFor(50,TimeUnit.MILLISECONDS)
        assertCompactPrompt(2)
    }
    @Test fun disabledAutoplayNeedsExplicitChoice() {
        episode(autoplay=false)
        assertFalse(texts().any { it.startsWith("Up next in") })
        end()
        assertFalse(ep.advanced)
        assertTrue(overlay.hasNext)
    }
    @Test fun visibleCountdownContinuesWhenTransportHasFocus() {
        episode()
        send(KEYCODE_DPAD_DOWN)
        assertTrue(overlay.hasNext)
        assertEquals("Pause",focused)
        assertTrue(texts().any { it.contains("Options") })
        assertFalse(texts().contains("Play Now"))
        end()
        advanced()
    }

    @Test fun cancelWhileControlsAreOpenStillPreventsHandoff() {
        episode()
        send(KEYCODE_DPAD_DOWN)
        send(KEYCODE_BACK)
        assertFalse(overlay.visible)
        assertEquals("Pause",focused)
        end()
        assertFalse(ep.advanced)
        assertTrue(!a.isFinishing)
    }
    @Test fun noPromptForUnverifiedItem() {
        start(verified=false)
        at(30)
        end()
        assertFalse(overlay.visible)
        assertFalse(ep.advanced)
    }
    @Test fun noPromptForMovie() {
        start(episode=false)
        at(30)
        end()
        assertFalse(overlay.visible)
        assertFalse(ep.advanced)
    }


    @Test fun bundledClipRealExoCommands() {
        ctrl=Robolectric.buildActivity(PreviewActivity::class.java,Intent(app,PreviewActivity::class.java))
            .create().start().resume().visible().windowFocusChanged(true)
        val engine=f("player").get(a) as ExoPlayer
        assertTrue(engine.playWhenReady)
        assertNull(engine.playerError)
        send(KEYCODE_DPAD_DOWN)
        assertEquals("Pause",focused)
        send(KEYCODE_DPAD_CENTER)
        assertFalse(engine.playWhenReady)
        assertEquals(View.VISIBLE,strip.visibility)
        assertEquals("Play",focused)
        send(KEYCODE_DPAD_CENTER)
        assertTrue(engine.playWhenReady)
        send(KEYCODE_DPAD_DOWN)
        focus("Stop")
        assertEquals("Stop",focused)
        send(KEYCODE_DPAD_CENTER)
        assertNull(f("player").get(a))
        assertTrue(a.isFinishing)
        assertEquals(PreviewActivity.RETURN_TO_BROWSE,shadowOf(a).resultCode)
    }

    @Test fun actualSegmentStartDrivesBothSkipAndTheEarlyCreditsPrompt() {
        episode(preload=true)
        ep.community=EpisodeSegments(Segment(10_000,100_000),Segment(duration-300_000,duration-15_000))
        pos=12_000
        tick()
        assertTrue(texts().toString(),"Skip Intro" in texts())
        loop.idleFor(50,TimeUnit.MILLISECONDS)
        assertEquals(40f,requireNotNull(root.findFocus()).height/app.resources.displayMetrics.density,1f)
        send(KEYCODE_DPAD_CENTER)
        assertEquals(99_000L,playhead)
        tick()
        assertFalse("Skip Intro" in texts())
        at(301)
        assertFalse(overlay.hasNext)
        at(300)
        assertTrue("Next should appear on early credits, before 95%",overlay.hasNext)
        assertTrue(playing)
        snap("Onibi-UpNext-Outro")
        assertCompactPrompt(4)
        send(KEYCODE_DPAD_RIGHT)
        send(KEYCODE_DPAD_RIGHT)
        assertEquals("Skip Outro",focused)
        send(KEYCODE_DPAD_CENTER)
        assertEquals("Outro uses its original end",duration-15_000,playhead)
    }

    @Test fun animeChapterIntroLeavesOneSecondAndLatePressCannotSeekBack() {
        duration=1_440_000
        start(anime=true)
        ep.chapters=listOf(VideoChapter("Opening",10_000),VideoChapter("Part A",100_000))
        pos=15_000
        tick()
        assertEquals("Skip Intro",focused)
        pos=99_200 // The button was still visible between player ticks.
        send(KEYCODE_DPAD_CENTER)
        assertEquals(99_200L,playhead)
        tick()
        assertFalse("Skip Intro" in texts())
        pos=88_000
        tick()
        send(KEYCODE_DPAD_CENTER)
        assertEquals(99_000L,playhead)
        assertEquals(100_000L,requireNotNull(ep.segments(duration,true).intro).end)
    }

    @Test fun lateCreditsChapterOverridesPercentageAndEarlierOnlineTiming() {
        start(preload=true)
        ep.chapters=listOf(VideoChapter("End Credits",duration-30_000))
        ep.community=EpisodeSegments(outro=Segment(duration-240_000,duration-60_000))
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        at(120)
        assertFalse(overlay.hasNext)
        at(31)
        assertFalse(overlay.hasNext)
        at(30)
        assertTrue(overlay.hasNext)
        assertTrue("Skip Outro" in texts())
        assertFalse(ep.advanced)
    }

    @Test fun animeResumedNearNinetyPercentShowsNextAtNinetyWithoutMarkers() {
        duration=1_440_000
        pos=1_291_000
        elapsed=true
        start(anime=true)
        (f("episodeJob").get(a) as? Future<*>)?.get(4,TimeUnit.SECONDS)
        loop.idleFor(2500,TimeUnit.MILLISECONDS)
        assertEquals(9,ep.following?.number)
        assertFalse(overlay.hasNext)
        at(144)
        assertTrue(overlay.hasNext)
        assertTrue(texts().any { it.endsWith("2:24") })
        assertFalse("Skip Outro" in texts())
        assertFalse(ep.advanced)
        at(145)
        assertFalse(overlay.hasNext)
        at(30)
        assertTrue(overlay.hasNext)
        assertFalse("Skip Outro" in texts())
        assertFalse(ep.advanced)
        end()
        assertTrue(ep.advanced)
        assertEquals(1,releases)
    }

    @Test fun resumingPastNinetyFivePercentDoesNotWaitForTheLastThreeMinutes() {
        duration=7_200_000
        pos=6_900_000
        elapsed=true
        start()
        (f("episodeJob").get(a) as? Future<*>)?.get(4,TimeUnit.SECONDS)
        loop.idleFor(2500,TimeUnit.MILLISECONDS)
        assertTrue(ep.lookedUp)
        assertTrue(overlay.hasNext)
        assertTrue(playing)
        assertFalse(ep.advanced)
    }

    @Test fun explicitThirtySecondPromptIsPreserved() {
        start(preload=true,seconds=30)
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        at(31)
        assertFalse(overlay.hasNext)
        at(30)
        assertTrue(overlay.hasNext)
    }

    @Test fun scheduledPromptFreezesOnPauseAndAdvancesAtEnd() {
        pos=duration-duration/20-6_000
        elapsed=true
        start()
        // Deliver the Media3 events batch that follows the first-frame listener callback.
        listener.onEvents(fake,Player.Events(androidx.media3.common.FlagSet.Builder().add(Player.EVENT_RENDERED_FIRST_FRAME).build()))
        loop.idle()
        (f("episodeJob").get(a) as? Future<*>)?.get(5,TimeUnit.SECONDS)
        loop.idle()
        loop.idleFor(5100,TimeUnit.MILLISECONDS)
        assertTrue("lookup started from rendered frame at playhead=$playhead",ep.lookedUp)
        assertFalse(overlay.visible)
        loop.idleFor(1050,TimeUnit.MILLISECONDS)
        assertTrue(overlay.hasNext)
        assertEquals("Play When Finished",focused)
        send(KEYCODE_MEDIA_PLAY_PAUSE)
        listener.onIsPlayingChanged(false)
        listener.onEvents(fake,Player.Events(androidx.media3.common.FlagSet.Builder().add(Player.EVENT_IS_PLAYING_CHANGED).build()))
        loop.idleFor(650,TimeUnit.MILLISECONDS)
        assertEquals("Play",focused)
        assertFalse(overlay.visible)
        val paused=playhead
        loop.idleFor(31500,TimeUnit.MILLISECONDS)
        assertFalse(ep.advanced)
        assertEquals("Play",focused)
        assertFalse(overlay.visible)
        assertEquals(paused,playhead)
        send(KEYCODE_MEDIA_PLAY_PAUSE)
        listener.onIsPlayingChanged(true)
        listener.onEvents(fake,Player.Events(androidx.media3.common.FlagSet.Builder().add(Player.EVENT_IS_PLAYING_CHANGED).build()))
        loop.idleFor(duration/20-500,TimeUnit.MILLISECONDS)
        assertFalse(ep.advanced)
        assertTrue(overlay.hasNext)
        assertTrue(duration-playhead in 1..999)
        end()
        advanced()
    }

    @Test fun onlyTheFocusedIconHasALavenderCircle() {
        start(preload=true)
        send(KEYCODE_DPAD_DOWN)
        loop.idleFor(80,TimeUnit.MILLISECONDS)
        fun color(button: View): Int {
            val bitmap=Bitmap.createBitmap(button.width,button.height,Bitmap.Config.ARGB_8888)
            button.draw(Canvas(bitmap))
            // Above every glyph but inside the selector circle.
            val pixel=bitmap.getPixel(button.width/2,button.height/10)
            bitmap.recycle()
            return pixel
        }
        val accent=TvStyle(a).accent
        val initial=strip.focusedChild
        val next=(0 until strip.childCount).map { strip.getChildAt(it) as PlayerButton }
            .single { it.action==PlayerAction.NEXT }
        assertEquals(accent,color(initial))
        assertEquals(0,color(next))
        focus("Next Episode")
        assertEquals(0,color(initial))
        assertEquals(accent,color(next))
        assertTrue(next.isFocused)
        assertEquals("Next Episode",next.contentDescription)
    }

    @Test fun stoppingWhileNextIsBeingCheckedPreventsADelayedStart() {
        start()
        val now=SystemClock.uptimeMillis()
        a.dispatchKeyEvent(KeyEvent(now,now,ACTION_DOWN,KEYCODE_MEDIA_NEXT,0))
        send(KEYCODE_MEDIA_STOP)
        loop.idleFor(2,TimeUnit.SECONDS)
        assertTrue(a.isFinishing)
        assertFalse(ep.advanced)
        assertEquals(1,releases)
        assertEquals(PreviewActivity.RETURN_TO_BROWSE,shadowOf(a).resultCode)
    }

    @Test fun nextButtonAdvancesVerifiedEpisodeBeforeCredits() {
        start(preload=true)
        send(KEYCODE_DPAD_DOWN)
        assertTrue(texts(strip).containsAll(listOf("Pause","Next Episode","Stop")))
        focus("Next Episode")
        snap("Onibi-10-1-Next")
        send(KEYCODE_DPAD_CENTER)
        advanced()
    }

    @Test fun mediaNextUsesTheRealMetadataLookupEvenWhilePaused() {
        start()
        send(KEYCODE_MEDIA_PAUSE)
        assertTrue(pressed(KEYCODE_MEDIA_NEXT))
        (f("episodeJob").get(a) as? Future<*>)?.get(4,TimeUnit.SECONDS)
        loop.idle()
        advanced()
    }

    @Test fun nextIsExplicitWhenBothAutomaticFeaturesAreOff() {
        start(manual=true,autoplay=false,preload=true)
        f("episodeOptions").set(a,EpisodeOptions(false,false,30,5,false,false))
        send(KEYCODE_MEDIA_NEXT)
        advanced()
    }

    @Test fun mediaNextDoesNotReplaceAnEpisodeWithAGap() {
        start(preload=true)
        ep.following=FollowingEpisode("Crossing","Wrong episode",after.copy(episode=11))
        send(KEYCODE_MEDIA_NEXT)
        assertFalse(a.isFinishing)
        assertFalse(ep.advanced)
        assertEquals(0,releases)
    }

    private fun replay(anime:Boolean) {
        start(anime=anime)
        if (anime) for (n in 8..10) AnimeProgress(app).mark(51,n,true,"Crossing",false)
        else {
            LocalProgress(app).mark(cur,true)
            LocalProgress(app).mark(after,true)
        }
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        at(80)
        (f("episodeJob").get(a) as? Future<*>)?.get(5,TimeUnit.SECONDS)
        loop.idle()
        at(30)
        assertTrue(overlay.hasNext)
        if (anime) send(KEYCODE_MEDIA_NEXT) else end()
        assertTrue(ep.advanced)
        assertEquals(1,releases)
        val handoff=if (anime) shadowOf(a).nextStartedActivity else shadowOf(a).resultIntent
        assertTrue(handoff.getBooleanExtra(REPLAY_HANDOFF,false))
        if (anime) {
            assertEquals(9,ep.following?.number)
            assertEquals(true,AnimeProgress(app).read(51)[10]?.done)
        } else {
            advanced()
            assertTrue(LocalProgress(app).finished(after))
        }
    }

    @Test fun creditsAdvanceIntoWatchedEpisodeOnTvReplay() = replay(false)
    @Test fun remoteNextAdvancesIntoWatchedAnimeWithoutRegressingHistory() = replay(true)

    @Test fun repeatChainReachesFirstNewEpisodeWithoutChangingTheNormalNextUpRules() {
        val rows=(8..11).map { cur.copy(episode=it) }
        val local=LocalProgress(app)
        local.remember(rows)
        rows.take(3).forEach { local.mark(it,true) }
        assertNull(NextEpisodeLookup(app,null).tv(rows[0]))
        rows.dropLast(1).forEach { row ->
            val next=NextEpisodeLookup(app,null,true).tv(row)?.tv
            assertEquals(row.episode!!+1,next?.episode)
        }
        assertFalse(local.finished(rows.last()))
        assertFalse(follows(rows[0],rows[1].copy(released=false)))
        assertFalse(follows(rows[0],rows[1].copy(tmdbId=222)))
        assertTrue(follows(rows[0],rows[1].copy(season=2,episode=1),true))
    }

    @Test fun completedFinaleReleasesOnlyOnce() {
        start(preload=true)
        ep.following=null
        end()
        loop.idleFor(15,TimeUnit.SECONDS)
        assertTrue(a.isFinishing)
        assertFalse(ep.advanced)
        assertEquals(1,releases)
    }

    @Test fun naturalEndBoundsAStalledLookupAndIgnoresLateWork() {
        start()
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        f("episodeJob").set(a,java.util.concurrent.FutureTask<Unit> {})
        end()
        assertFalse(a.isFinishing)
        loop.idleFor(5,TimeUnit.SECONDS)
        assertTrue(a.isFinishing)
        assertFalse(ep.advanced)
        assertEquals(1,releases)
    }

    @Test fun unavailableNextKeepsTheCurrentFile() {
        start(preload=true)
        ep.following=null
        send(KEYCODE_MEDIA_NEXT)
        assertTrue(playing)
        assertFalse(ep.advanced)
        assertEquals(0,releases)
    }

    @Test fun movieAndUnknownEpisodesHaveNoNextButton() {
        start(verified=false)
        send(KEYCODE_DPAD_DOWN)
        assertFalse(texts(strip).contains("Next Episode"))
        pressed(KEYCODE_MEDIA_NEXT)
        assertFalse(ep.advanced)
    }

    @Config(qualifiers="w640dp-h360dp-land-television-xhdpi-nonav")
    @Test fun compactTransportFitsAndAllButtonsCanBeReached() {
        start(preload=true)
        send(KEYCODE_DPAD_DOWN)
        loop.idleFor(50,TimeUnit.MILLISECONDS)
        for (i in 0 until strip.childCount) {
            val child=strip.getChildAt(i) as PlayerButton
            assertTrue("Width at $i",child.width>=TvStyle(a).dp(40))
            assertTrue(child.left>=0 && child.right<=strip.width)
            assertTrue(child.isFocused)
            assertEquals(child.title,focused)
            if (child.action==PlayerAction.SOUND) snap("Onibi-10-1-Compact")
            send(KEYCODE_DPAD_RIGHT)
        }
        assertEquals("More",focused)
    }

    @Test fun closingControlsBeforeEndRestoresPrompt() {
        episode()
        send(KEYCODE_DPAD_DOWN)
        assertFalse(texts().contains("Play Now"))
        send(KEYCODE_DPAD_UP)
        assertEquals("Play When Finished",focused)
        assertTrue(overlay.hasNext)
        end()
        advanced()
    }


    @Test fun sourceScreenReceivesOneAutomaticRequestForFollowingEpisode() {
        episode()
        end()
        advanced()
        val request=TitleSourcesActivity.intent(app,cur,manual=false)
        // Restore the picker waiting for the playback result. Recreating it performs no provider search.
        val c=Robolectric.buildActivity(TitleSourcesActivity::class.java,request)
            .create(Bundle().apply { putBoolean("has_searched",true); putBoolean("awaiting_player",true) })
            .start().resume()
        try {
            val screen=c.get()
            val callback=TitleSourcesActivity::class.java.getDeclaredMethod("onActivityResult",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType,Intent::class.java)
            callback.isAccessible=true
            callback.invoke(screen,51,shadowOf(a).resultCode,shadowOf(a).resultIntent)
            assertTrue(screen.isFinishing)
            val next=shadowOf(screen).nextStartedActivity
            assertNotNull("Expected source selection request",next)
            assertEquals(TitleSourcesActivity::class.java.name,next.component?.className)
            assertEquals(1,next.getIntExtra("season",0))
            assertEquals(9,next.getIntExtra("episode",0))
            assertEquals(cur.imdbId,next.getStringExtra("imdb_id"))
            assertEquals(2,next.getIntExtra(RUN_NUMBER,0))
            assertFalse(next.getBooleanExtra("manual",true))
            assertNull(shadowOf(screen).nextStartedActivity)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun openControlsAtEndAfterChoosingFinish() {
        episode()
        send(KEYCODE_DPAD_CENTER)
        assertEquals(EndChoice.FINISH,ep.choice)
        send(KEYCODE_DPAD_DOWN)
        assertTrue(strip.isShown)
        end()
        advanced()
    }

    @Test fun jumpingStraightToLastSecondNeverTriggersUnseenAutoStart(){
        start(preload=true)
        elapsed=true
        baseTime=SystemClock.elapsedRealtime()
        loop.idleFor(2100,TimeUnit.MILLISECONDS)
        at(1)
        assertTrue(overlay.hasNext)
        assertFalse(ep.offered)
        end()
        assertFalse(ep.advanced)
        assertTrue(overlay.hasNext)
    }
}
