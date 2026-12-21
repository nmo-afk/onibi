package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Offline inputs for the deferred test pass. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class AnimeGuideTest {
    private val item = AnimeTitle(21,"Example","","",null,null,emptyList(),
        next=1041,unaired=1150,format="TV",status="RELEASING")
    private val guide = AnimeGuide(item,refreshed=true)
    private val done = AnimeMark(true,null,100)
    private val partial = AnimeMark(false,35.0,200)
    private val direct = PlaybackTitle("Example","AniList episode 2","",releaseYear=2021,
        anime=21,absolute=2,animeName="Example",animeAlias="Rei",malId=33,animeOnly=true,released=true)

    @Test fun longListsOpenAtTheViewerAndNeverBridgeAGap() {
        val rows = mapOf(1041 to done,1042 to done,1044 to partial)
        assertEquals(1043,guide.focus(rows))
        assertEquals(1100,guide.focus(rows,1100))
        assertEquals(1150,guide.rows(rows,1043))
        assertEquals(1149,guide.last)
        assertEquals(true,guide.released(1149))
        assertEquals(false,guide.released(1150))
        assertEquals(1044,guide.copy(entry=item.copy(next=null)).focus(rows))
        assertEquals(1149,guide.copy(entry=item.copy(next=1150)).focus(rows))
    }

    @Test fun formatsAndReleaseEvidenceAreIndependentOfTvSeasons() {
        val film=guide.copy(entry=item.copy(next=1,unaired=null,format="MOVIE",status="FINISHED"))
        assertEquals(1,film.last)
        assertTrue(film.film)
        assertEquals(true,film.released(1))
        assertEquals(false,film.released(2))
        assertNull(film.copy(refreshed=false).released(1))
        val special=film.copy(entry=film.entry.copy(format="OVA",total=1))
        assertFalse(special.film)
        assertEquals(0,guide.copy(entry=item.copy(status="NOT_YET_RELEASED")).last)
        assertNull(guide.copy(entry=item.copy(unaired=null)).released(1000))
        assertEquals(12,guide.copy(entry=item.copy(total=12)).last)
    }

    @Test fun labelsUseExplicitNumbersAndRejectConflicts() {
        val titles=listOf("Episode 7 - Return","Episode 2 - First","Episode 2 - Other",
            "Ep. 4: The train","Episode 5-6 - Combined","Special","Episode 3.5 - Extra")
        val entries=JSONArray()
        titles.forEach { entries.put(JSONObject().put("title",it)) }
        assertEquals(mapOf(7 to "Return",4 to "The train"),AnimeGuide.labels(entries))
    }

    @Test fun nativeFilesRequireMatchingIdentityNumberAndRelease() {
        fun match(name: String,byId: Boolean=false) = AnimeEvidence.match(direct,name,"",byId)
        assertEquals(Match.CHECKED,match("Example (2021) - 02 [1080p].mkv"))
        assertEquals(Match.CHECKED,match("Rei - 02.mkv",true))
        assertEquals(Match.CHECKED,match("[AniList:21] Example - 02.mkv"))
        assertEquals(Match.UNKNOWN,match("Example - 02.mkv"))
        assertEquals(Match.UNKNOWN,match("Example Second Season - 02.mkv",true))
        assertEquals(Match.CONFLICT,match("[MAL:34] Example - 02.mkv",true))
        assertEquals(Match.CONFLICT,match("Example (2018) - 02.mkv",true))
        assertEquals(Match.WRONG_EPISODE,match("Example - 12.mkv",true))
        assertEquals(Match.WRONG_EPISODE,match("Example - 02-03.mkv",true))
        assertEquals(Match.WRONG_EPISODE,match("Example.S01E02.mkv",true))
        assertEquals(Match.UNKNOWN,AnimeEvidence.match(direct.copy(released=null),"Example - 02.mkv","",true))
        val source=StreamChoice("ID","Example",1080,"https://example.invalid/Example.E03.mkv",null,
            fileName="Example - 02.mkv")
        assertTrue(AnimeEvidence.manifest(direct,source).blocked)
    }

    @Test fun libraryNeverAssumesTheFirstTvSeasonForAnUnmappedEntry() {
        val collection = TorBoxItem(123,"Example",listOf(
            TorBoxFile(11,"Example (2021) - 02.mkv",700),
            TorBoxFile(12,"Example.S01E02.mkv",800),
            TorBoxFile(13,"Example (2021) - 03.mkv",900)))
        val file = libraryMatches(direct,listOf(collection),1080).single()
        assertEquals(123L to 11L,file.libraryFile)
        assertEquals(Match.CHECKED,file.match)
        assertTrue(libraryMatches(direct.copy(released=null),listOf(collection),0).isEmpty())
    }

    @Test fun manualSeasonsRetainSeparateAniListAndTvNumbers() {
        val app=RuntimeEnvironment.getApplication()
        val show=PlaybackTitle("Example","","tt1234567",tmdbId=34)
        val binding=AnimeBinding(45,show,3,14,12,true)
        binding.save(app)
        val episode=requireNotNull(binding.map(show.copy(season=3,episode=15,released=true)))
        assertEquals(2,episode.absolute)
        assertEquals("tt1234567:3:15",episode.providerId)
        assertEquals("tt1234567:1:2",episode.lookupId)
        assertTrue(AnimeBinding.permits(app,episode))
        assertFalse(AnimeBinding.permits(app,episode.copy(absolute=3)))
        val routes=AnimeRoutes(app)
        routes.save(routes.corrected(45,2,show.copy(season=1,episode=99,released=true)))
        assertFalse(AnimeBinding.permits(app,episode))
        assertNull(EpisodeMap.lookup(JSONObject("""{"tmdb_show:34:s1":{"1":"1"},"imdb_movie:tt1234567":{"1":"1"}}"""),1))
    }

    @Test fun olderDeviceOnlySeasonProgressRequiresTheSameBinding() {
        val app=RuntimeEnvironment.getApplication()
        val show=PlaybackTitle("Example","","tt1234567",tmdbId=34)
        val binding=AnimeBinding(45,show,3,14,12,true)
        binding.save(app)
        val episode=requireNotNull(binding.map(show.copy(season=3,episode=15,released=true)))
        val history=LocalProgress(app)
        history.save(episode.copy(absolute=null),50_000,100_000)
        assertEquals(50.0,history.read(episode))
        assertNull(history.read(episode.copy(absolute=3)))
        binding.copy(token="new").save(app)
        assertNull(history.read(episode))
    }

    @Test fun independentProgressNeverPretendsToBeTraktHistory() {
        val app=RuntimeEnvironment.getApplication()
        val store=AnimeProgress(app)
        store.save(70,87,50_000,100_000)
        assertEquals(50.0,store.read(70)[87]?.percent)
        assertNull(store.read(71)[87])
        assertTrue(LocalProgress(app).latest(true).isEmpty())
        store.save(70,87,98_000,100_000)
        assertEquals(true,store.read(70)[87]?.done)
        assertNull(store.read(70)[87]?.percent)
    }
}
