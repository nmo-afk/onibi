package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EpisodeContinuationTest {
    private val options=EpisodeOptions(true,true,30,5,true,false)
    private val current=PlaybackTitle("Series","", "tt1234567",1,8,releaseYear=2020,tmdbId=45,released=true)
    private val next=current.copy(episode=9)
    private val duration=1_200_000L

    @Test fun automaticContinuationRequiresAnOfferAndStopsAtTheInterval() {
        assertTrue(options.automatic(4,EndChoice.DEFAULT,true))
        assertEquals(5,options.nextRun(4))
        assertFalse(options.automatic(4,EndChoice.DEFAULT,false))
        assertFalse(options.automatic(4,EndChoice.CANCEL,true))
        assertFalse(options.automatic(5,EndChoice.DEFAULT,true))
        assertTrue(options.automatic(5,EndChoice.FINISH,true))
        assertEquals(1,options.nextRun(5))
        assertTrue(options.copy(confirmEvery=0).automatic(5,EndChoice.DEFAULT,true))
        val manual=options.copy(autoplay=false)
        assertFalse(manual.automatic(1,EndChoice.DEFAULT,true))
        assertTrue(manual.automatic(1,EndChoice.FINISH,true))
        assertFalse(options.copy(prompt=false).automatic(1,EndChoice.FINISH,true))
    }

    @Test fun onlyAnAdjacentReleasedEpisodeOfTheSameEditionQualifies() {
        assertTrue(follows(current,next))
        for (other in listOf(next.copy(imdbId="tt1111111"),next.copy(tmdbId=99),
            next.copy(releaseYear=2010),next.copy(episode=10),next.copy(season=0),
            next.copy(released=null),next.copy(released=false),next.copy(anime=101),
            next.copy(mapping="other"))) assertFalse(follows(current,other))
        val premiere=next.copy(season=2,episode=1)
        assertFalse(follows(current,premiere))
        assertTrue(follows(current,premiere,finale=true))
        assertFalse(follows(current,premiere.copy(season=3),finale=true))
        assertFalse(follows(current,premiere.copy(episode=2),finale=true))
        assertFalse(follows(current.copy(season=0),next.copy(season=0)))
    }

    @Test fun namedChaptersPreserveScenesAfterCredits() {
        val chapters=listOf(VideoChapter("OP",30_000),VideoChapter("Part A",120_000),
            VideoChapter("Ending theme",1_090_000),VideoChapter("Epilogue",1_180_000))
        val times=EpisodeChapters.segments(chapters,duration)
        assertEquals(Segment(30_000,120_000),times.intro)
        assertEquals(Segment(1_090_000,1_180_000),times.outro)
        assertEquals(1_090_000L,times.promptAt(duration,30))
        assertFalse(requireNotNull(times.outro).contains(1_181_000))
        assertNull(EpisodeChapters.segments(chapters+VideoChapter("Intro",1_000),duration).intro)
        assertNull(EpisodeChapters.segments(listOf(VideoChapter("Opening",10_000)),duration).intro)
    }

    @Test fun invalidMarkersFallBackToCountdownWithoutInventingSkips() {
        val times=EpisodeSegments(Segment(1500,1400),Segment(100,65000)).checked(duration)
        assertEquals(EpisodeSegments(),times)
        assertEquals(1_170_000L,times.promptAt(duration,30))
        assertEquals(40_000L,times.promptAt(60_000,90))
        assertEquals(EpisodeSegments(),EpisodeSegments(Segment(590_000,770_000),
            Segment(750_000,810_000)).checked(duration))
    }

    @Test fun communityTimesStayBoundToTheEpisodeAndRespectPostCredits() {
        val response=JSONObject("""{"media_type":"tv","imdb_id":"tt1234567","season":1,"episode":8,
            "intro":{"start_ms":15000,"end_ms":90000,"confidence":0.9},
            "outro":{"start_ms":1100000,"end_ms":1200000},"post_credits":{"start_ms":1170000}}""")
        val times=CommunitySegments.introDb(response,current,duration)
        assertEquals(Segment(15_000,90_000),times.intro)
        assertEquals(Segment(1_100_000,1_170_000),times.outro)
        assertEquals(EpisodeSegments(),CommunitySegments.introDb(response,next,duration))
        response.getJSONObject("intro").put("confidence",0.1)
        assertNull(CommunitySegments.introDb(response,current,duration).intro)
    }

    @Test fun animeTimesExcludeMismatchedCuts() {
        val response=JSONObject("""{"found":true,"results":[
            {"skipType":"op","episodeLength":1200.0,"interval":{"startTime":10.5,"endTime":100}},
            {"skipType":"ed","episodeLength":1280.0,"interval":{"startTime":1090,"endTime":1180}}]}""")
        val times=CommunitySegments.aniSkip(response,duration)
        assertEquals(Segment(10_500,100_000),times.intro)
        assertNull(times.outro)
        assertEquals(EpisodeSegments(),CommunitySegments.aniSkip(response.put("found",false),duration))
    }
}
