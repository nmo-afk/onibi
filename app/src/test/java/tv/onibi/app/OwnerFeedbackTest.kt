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
internal class OwnerFeedbackTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val title=PlaybackTitle("Test","Show","tt0012345",1,2,released=true)

    @Test fun animeIncludesMappedFilmsAndCannotEnterAnyTraktWriter() {
        val service=TraktClient(app)
        val queue=SyncQueue(app,"unused")
        assertTrue(title.forTrakt)
        val mapped=title.copy(anime=123,absolute=2,mapping="verified")
        for (t in listOf(mapped,mapped.copy(season=null,episode=null,absolute=1),
            title.copy(animeOnly=true),title.copy(mapping="former"),title.copy(anime=1))) {
            assertFalse(t.forTrakt)
            for (action in listOf("watched","unwatched","add","remove","stop","pause","start")) {
                assertFalse(queue.submit(action,t))
                assertThrows(ServiceError::class.java) { service.change(action,t,0,"unused") }
                assertThrows(ServiceError::class.java) { service.scrobble(action,t,98.0,"unused") }
            }
        }
        assertTrue(queue.entries().isEmpty())
    }

    @Test fun animeMutationsConfirmViewerMediaCountAndReadbackWithoutRepeatedWrites() {
        var progress=-1
        var writes=0
        var reads=0
        var who="123"
        var status="CURRENT"
        val service=AnimeTracking({ who }) { query,args ->
            assertEquals(34,args.getInt("id"))
            val entry=JSONObject().put("id",76).put("mediaId",34)
            if (query.startsWith("mutation")) {
                writes++
                progress=args.getInt("n")
                status=args.getString("s")
                JSONObject().put("SaveMediaListEntry",entry.put("progress",progress).put("status",status))
            } else {
                reads++
                val media=JSONObject().put("id",34).put("episodes",4)
                media.put("mediaListEntry",if (progress<0) JSONObject.NULL else entry.put("progress",progress).put("status",status))
                JSONObject().put("Media",media).put("Viewer",JSONObject().put("id",123))
            }
        }
        fun apply(n: Int,action: String)=service.sync("123",34,n,action)
        assertEquals(0,apply(1,"start"))
        assertEquals(2,reads)
        assertEquals(1,apply(1,"finish"))
        assertEquals(1,apply(1,"finish"))
        assertEquals(2,writes)
        progress=3
        assertEquals(3,apply(1,"finish"))
        assertThrows(ServiceError::class.java) { apply(2,"unwatched") }
        assertEquals(2,writes)
        assertEquals(4,apply(4,"finish"))
        assertEquals("COMPLETED",status)
        assertEquals(3,apply(4,"unwatched"))
        assertEquals("CURRENT",status)
        assertThrows(ServiceError::class.java) { apply(4,"reset") }
        assertEquals(0,apply(3,"reset"))
        who="456"
        assertThrows(ServiceError::class.java) { apply(4,"finish") }
        assertEquals(5,writes)
    }

    @Test fun mappedAnimeStaysSeparateEvenWhenAnOldHistoryItemLacksExtras() {
        val mapped=title.copy(anime=979,absolute=2,mapping="binding",tmdbId=3289)
        AnimeRoutes(app).save(AnimeRoute(mapped,"test",true))
        val keys=AnimeIdentities(app)
        assertTrue(keys.matches(title.imdbId,null,true))
        assertTrue(keys.matches(null,3289,true))
        assertFalse(keys.matches(null,3289,false))
        val client=TraktClient(app)
        assertFalse(client.allowed(title))
        assertThrows(ServiceError::class.java) { client.change("watched",title,0,"unused") }
        val entries=org.json.JSONArray("""[
          {"show":{"ids":{"imdb":"tt0012345"},"title":"Mapped"},"episode":{"season":1,"number":2}},
          {"movie":{"ids":{"tmdb":3289},"title":"Ordinary movie"}},
          {"movie":{"genres":["anime"],"title":"Anime film"}}]""")
        val review=keys.review(entries)
        assertEquals(2,review.size)
        assertTrue(review[0].contains("S1 E2"))
        assertTrue(review[1].contains("Anime film"))
        assertEquals(3,entries.length())
    }

    @Test fun manualSeriesDecisionIsCompactAndDoesNotOverflowTheResumeCache() {
        val profile=AnimeProgress(app)
        profile.markSeries(300,1270,true,"Long series")
        assertTrue(profile.read(300).getValue(1).done)
        assertTrue(profile.read(300).getValue(1270).done)
        profile.markSeries(300,1270,false,"Long series")
        assertFalse(profile.read(300).getValue(1).done)
        val progress=LocalProgress(app)
        val season=(1..22).map { title.copy(episode=it) }
        progress.markAll(season,true)
        assertTrue(season.all(progress::finished))
        progress.markAll(season,false)
        assertTrue(season.none(progress::finished))
        assertTrue(progress.upcoming().isEmpty())
    }

    @Test fun unconfirmedMutationAndAccountChangesAreNeverSuccess() {
        val media=JSONObject("""{"Viewer":{"id":1},"Media":{"id":8,"episodes":1,"mediaListEntry":null}}""")
        val service=AnimeTracking({ "1" }) { doc,_ ->
            if (doc.startsWith("mutation")) JSONObject("""{"SaveMediaListEntry":{"id":2,"mediaId":8,"progress":1,"status":"COMPLETED"}}""")
            else media
        }
        assertThrows(ServiceError::class.java) { service.sync("1",8,1,"finish") }
        assertThrows(ServiceError::class.java) { service.sync("1",5,1,"start") }
    }

    @Test fun newAniListEditsBeatStaleCompletionsWhileLocalResumesSurvive() {
        val entry=AnimeTitle(300,"Series","","",null,null,emptyList(),total=18,next=3,progressAt=5000L)
        val remote=AnimeGuide(entry,refreshed=true)
        val marks=mapOf(1 to AnimeMark(false,null,1000),2 to AnimeMark(false,27.0,2000),
            3 to AnimeMark(true,null,1000),4 to AnimeMark(false,35.0,1000),5 to AnimeMark(true,null,6000))
        assertEquals(setOf(4,5),remote.reconcile(marks).keys)
        assertEquals(3,remote.focus(remote.reconcile(marks)))
        assertEquals(marks,remote.copy(refreshed=false).reconcile(marks))
    }

    @Test fun explicitUndoClearsMarkersWithoutBorrowingAnotherEpisode() {
        val store=LocalProgress(app)
        store.mark(title,true)
        assertTrue(store.finished(title))
        assertNull(store.decision(title.copy(episode=3)))
        store.mark(title,false)
        assertFalse(store.finished(title))
        assertEquals(false,store.decision(title))
        assertNull(store.read(title))
        assertEquals("Mark unwatched",WatchActions.label(true))
        val anime=AnimeProgress(app)
        anime.mark(5,2,true,"Title",false)
        assertTrue(anime.read(5).getValue(2).done)
        anime.mark(5,2,false,"Title",false)
        assertFalse(anime.read(5).getValue(2).done)
    }

    @Test fun theatricalCopiesNeverEnterTheAutomaticPlanOrManualQualityOverride() {
        val source=StreamChoice("provider","Test",1080,"https://example.invalid/file",null,match=Match.CHECKED)
        for (tag in listOf("HDCAM","CAMRip","hd.ts.x264","TS","HDTC","CAM","TeleSync","TELECINE","DVD-SCR","Workprint","PreDVD")) {
            val rejected=source.copy(fileName="Title.2026.$tag.1080p.mp4")
            assertTrue(tag,rejected.theatrical)
            assertNull(SourceAttempt(false).next(listOf(rejected),true))
        }
        for (name in listOf("Castle.2025.WEB-DL.1080p.ts","Dreamscape.mkv","Camera.2020.1080p.BluRay.mp4"))
            assertFalse(name,source.copy(fileName=name).theatrical)
        assertTrue(AnimeAudio.canCheckTrack(source.copy(label="Dual Audio"),"en"))
        assertFalse(AnimeAudio.canCheckTrack(source.copy(label="Sub only"),"en"))
        assertFalse(AnimeAudio.canCheckTrack(source.copy(audioLanguages=setOf("ja")),"en"))
        assertFalse(AnimeAudio.canCheckTrack(source.copy(match=Match.UNKNOWN),"en"))
    }

    @Test fun openSubtitlesChecksEpisodeParentLanguageAndServesSeekableSrt() {
        val languages=listOf("en","es")
        val search=OpenSubtitles.search(title,languages)!!
        assertTrue(search.contains("parent_imdb_id=12345&season_number=1&episode_number=2"))
        assertNull(OpenSubtitles.search(title.copy(anime=53),languages))
        fun result(ep: Int,lang: String)=JSONObject("""{"data":[{"attributes":{"language":"$lang","files":[{"file_id":19}],
            "feature_details":{"parent_imdb_id":12345,"season_number":1,"episode_number":$ep}}}]}""")
        assertEquals(19,OpenSubtitles.choose(result(2,"en"),title,languages))
        assertNull(OpenSubtitles.choose(result(3,"en"),title,languages))
        assertNull(OpenSubtitles.choose(result(2,"fr"),title,languages))
        assertFalse(OpenSubtitles.safe("https://dl.opensubtitles.com.invalid/f.srt"))
        val parsed=OpenSubtitles.parse("1\r\n00:00:02,310 --> 00:00:04,710\r\n<i>Hi there</i>\r\n\r\n2\r\n00:00:08,000 --> 00:00:09,000\r\nWelcome!")
        assertEquals(2,parsed.size)
        assertEquals(SubLine(2310,4710,"Hi there"),parsed.first())
    }

    @Test fun externalEpisodeArtAndPlotsRequireMatchingAnimeAndNumbers() {
        val entry=AnimeTitle(42,"Title","","",null,null,emptyList(),total=5,malId=44,status="FINISHED")
        val guide=AnimeGuide(entry,refreshed=true)
        val data=JSONObject("""{"mappings":{"anilist_id":42,"mal_id":44},"episodes":{
            "1":{"episode":1,"title":{"en":"First"},"overview":"Synopsis","image":"https://artworks.thetvdb.com/banners/episodes/1/3.jpg"},
            "2":{"episode":3,"overview":"Wrong"},"S1":{"episode":4,"overview":"Special"}}}""")
        val more=AnimeDetails.read(guide,data)
        assertEquals("First",more.names[1])
        assertEquals(setOf(1),more.pictures.keys)
        assertEquals(mapOf(1 to "Synopsis"),more.plots)
        assertEquals(guide,AnimeDetails.read(guide.copy(),data.put("mappings",JSONObject("""{"anilist_id":5}"""))))
    }

    @Test fun mixedCreditsPromptWithoutSkippingScenes() {
        val segments=CommunitySegments.aniSkip(JSONObject("""{"found":true,"results":[
            {"skipType":"mixed-ed","episodeLength":0,"interval":{"startTime":1100,"endTime":1195}}
        ]}"""),1200000L)
        assertEquals(1100000L,segments.promptAt(1200000L,30))
        assertNull(segments.outro)
    }
}
