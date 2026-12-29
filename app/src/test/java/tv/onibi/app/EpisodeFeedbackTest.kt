package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class EpisodeFeedbackTest {
    private val app get()=RuntimeEnvironment.getApplication()

    @Test fun leavingAtNinetyFourPercentCompletesAnimeInBothStoresOnlyForEpisodes() {
        val history=AnimeProgress(app)
        history.save(42,1,89999,100000)
        history.save(42,2,94000,100000)
        history.save(43,1,94000,100000,film=true)
        assertFalse(history.read(42).getValue(1).done)
        assertTrue(history.read(42).getValue(2).done)
        assertNull(history.read(42).getValue(2).percent)
        assertFalse(history.read(43).getValue(1).done)
        assertTrue(playbackComplete(90000,100000,true))
        assertFalse(playbackComplete(94000,100000))
        val show=PlaybackTitle("Show","","tt1234999",tmdbId=36)
        val binding=AnimeBinding(42,show,1,1,12,true)
        binding.save(app)
        val mapped=requireNotNull(binding.map(show.copy(season=1,episode=2,released=true)))
        val store=LocalProgress(app)
        store.save(mapped,94000,100000)
        assertTrue(store.finished(mapped))
        assertNull(store.resume(mapped))
        val regular=show.copy(imdbId="tt1234567",season=1,episode=2,released=true)
        store.save(regular,94000,100000)
        assertFalse(store.finished(regular))
        assertEquals(94.0,store.resume(regular))
    }

    @Test fun verifiedEpisodeCanPlayAndUpcomingItemsUseOnlyTheirOwnDates() {
        val client=AniListClient(app) { query,_ ->
            assertTrue(query.contains("airingSchedule"))
            JSONObject("""{"Media":{"id":42,"title":{"english":"Example"},"status":"RELEASING","episodes":12,
                "format":"TV","nextAiringEpisode":{"episode":3,"airingAt":1950000000},
                "airingSchedule":{"nodes":[{"episode":4,"airingAt":1950604800}]}}}""")
        }
        val guide=client.guide(42,null)
        val route=PlaybackTitle("Example","","tt1234001",1,2,anime=42,absolute=2,released=true)
        assertTrue(guide.canPlay(2,route))
        assertTrue(guide.canPlay(2,null))
        assertFalse(guide.canPlay(3,null))
        assertFalse(guide.canPlay(2,route.copy(absolute=1)))
        assertFalse(guide.copy(refreshed=false).canPlay(2,route))
        assertEquals(requireNotNull(guide.airDate(3)).plusDays(7),guide.airDate(4))
        assertNull(guide.airDate(5))
        val date=requireNotNull(episodeDate("2031-04-17"))
        assertEquals("2031-04-17",date.toString())
        val line=EpisodeLine("key",3,"Episode",upcoming=true,airDate=date)
        assertEquals(date.airLabel(),line.state)
        assertEquals("Upcoming",line.copy(airDate=episodeDate("unknown")).state)
    }

    @Test fun defaultPromptUsesNinetyFivePercentForTvAndNinetyForAnime() {
        val prefs=app.getSharedPreferences("timing_fixture",0)
        val tv=EpisodeOptions.read(prefs,false,false).seconds
        val anime=EpisodeOptions.read(prefs,true,false).seconds
        assertEquals(0,tv)
        assertEquals(0,anime)
        val missing=EpisodeSegments()
        assertEquals(1_296_000L,missing.promptAt(1_440_000,anime,true)) // 21:36 of 24:00
        assertEquals(1_368_000L,missing.promptAt(1_440_000,tv)) // 22:48 of 24:00
        assertEquals(2_565_000L,missing.promptAt(2_700_000,tv)) // 42:45 of 45:00
        assertEquals(3_420_000L,missing.promptAt(3_600_000,tv)) // 57:00 of 60:00
        assertEquals(54_001L,missing.promptAt(60_001,anime,true))
        assertEquals(57_001L,missing.promptAt(60_001,tv))
    }

    @Test fun chapterTakesPriorityOverOnlineMarkersAndBothFallbacks() {
        val file=1_440_000L
        val early=file-180_000
        val late=file-30_000
        for (anime in listOf(false,true)) {
            val state=EpisodeState()
            state.community=EpisodeSegments(creditsAt=early)
            assertEquals(early,state.segments(file,true).promptAt(file,0,anime))
            state.chapters=listOf(VideoChapter("End credits",late),VideoChapter("Epilogue",file-8_000))
            val marked=state.segments(file,true)
            assertEquals(late,marked.promptAt(file,0,anime))
            assertEquals(late,marked.promptAt(file,45,anime))
            assertEquals(file-8_000,requireNotNull(marked.outro).end)
            state.chapters=listOf(VideoChapter("ED",early))
            assertEquals(early,state.segments(file,false).promptAt(file,0,anime))
            state.chapters=emptyList()
            state.community=EpisodeSegments(creditsAt=late)
            assertEquals(late,state.segments(file,true).promptAt(file,0,anime))
            assertNull(state.segments(file,true).outro)
        }
    }

    @Test fun explicitCountdownStillUsesMarkersAndCanBeResetToTheDefault() {
        val prefs=app.getSharedPreferences("timing_custom",0)
        prefs.edit().putInt("next_seconds",45).apply()
        val file=1_440_000L
        for (anime in listOf(false,true)) {
            val seconds=EpisodeOptions.read(prefs,anime,false).seconds
            assertEquals(45,seconds)
            assertEquals(file-45_000,EpisodeSegments().promptAt(file,seconds,anime))
            assertEquals(file-75_000,EpisodeSegments(creditsAt=file-75_000).promptAt(file,seconds,anime))
        }
        prefs.edit().remove("next_seconds").apply()
        assertEquals(0,EpisodeOptions.read(prefs,false,false).seconds)
    }

    @Test fun resumeUsesOnlyAnExactIntroAndHonorsOfflineMode() {
        val prefs=app.getSharedPreferences("intro_fixture",0)
        val file=1440000L
        val intro=Segment(45000,120000)
        val first=EpisodeState()
        first.community=EpisodeSegments(intro=intro)
        first.restoreIntro(prefs,"viewer-3-file",file,true)
        fun resume(key: String,runtime: Long,online: Boolean): Segment? {
            val state=EpisodeState()
            state.restoreIntro(prefs,key,runtime,online)
            return state.segments(runtime,online).intro
        }
        val saved=requireNotNull(resume("viewer-3-file",file,true))
        assertTrue(saved.contains(62000))
        assertFalse(saved.contains(121000))
        assertNull(resume("viewer-2-file",file,true))
        assertNull(resume("viewer-3-file",file+1,true))
        assertNull(resume("viewer-3-file",file,false))
    }
}
