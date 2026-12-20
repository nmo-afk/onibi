package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Local fixtures only. No network, signed URLs, account login, playback or hardware required. */
class ProviderAndMappingTest {
    private val series = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,
        releaseYear=2021,tmdbId=77,released=true)

    @Test fun defaultsRespectAnExplicitChoiceAndNeverForceUnverifiedEpisodes() {
        assertTrue(PlayDefaults.autoplay(true,null,false,true,true))
        assertFalse(PlayDefaults.autoplay(false,null,false,true,true))
        assertFalse(PlayDefaults.autoplay(true,false,false,true,true))
        assertTrue(PlayDefaults.autoplay(false,true,false,true,true))
        assertFalse(PlayDefaults.autoplay(true,true,true,true,true))
        assertFalse(PlayDefaults.autoplay(true,true,false,null,true))
        assertFalse(PlayDefaults.autoplay(true,true,false,false,true))
        assertFalse(PlayDefaults.autoplay(true,true,false,true,false))
    }

    @Test fun onePieceAbsoluteNumberHasTwoDifferentOrders() {
        // Small extract of the public mapping. No real account history.
        val row = JSONObject("""{
            "tmdb_show:37854:s14":{"523-580":"523-580"},
            "tvdb_show:81797:s15":{"517-541":"1-25","543-579":"26-62"},
            "tvdb_show:81797:s0":{"542":"39"}
        }""")
        val mapped = requireNotNull(EpisodeMap.lookup(row,539))
        assertEquals(EpisodeTarget("37854",14,539),mapped.tmdb)
        assertEquals(EpisodeTarget("81797",15,23),mapped.tvdb)
        assertEquals(EpisodeTarget("81797",0,39),EpisodeMap.lookup(row,542)?.tvdb)
        assertEquals(EpisodeTarget("81797",15,26),EpisodeMap.lookup(row,543)?.tvdb)
        assertNull(EpisodeMap.lookup(row,581))
    }

    @Test fun explicitRangesAllowSeasonBoundariesAndRejectAmbiguity() {
        val row = JSONObject("""{"tmdb_show:72:s1":{"1-12":"1-12"},"tmdb_show:72:s2":{"13-":"1-"}}""")
        assertEquals(EpisodeTarget("72",1,12),EpisodeMap.lookup(row,12)?.tmdb)
        assertEquals(EpisodeTarget("72",2,1),EpisodeMap.lookup(row,13)?.tmdb)
        assertEquals(10,EpisodeMap.translate("1-12","1-6,8-13",9))
        assertNull(EpisodeMap.translate("1-3","1|3",2))
        assertNull(EpisodeMap.translate("1-6","1-7",3))
        assertNull(EpisodeMap.translate("1-","1-5",3))
        assertNull(EpisodeMap.translate("1-6","1-3,3-5",2))
        assertNull(EpisodeMap.lookup(row.put("tmdb_show:81:s0",JSONObject().put("13","1")),13))
        assertNull(EpisodeMap.lookup(JSONObject("""{"tmdb_show:81:s0":{}}"""),1))
        assertEquals(EpisodeTarget("42",null,1),EpisodeMap.lookup(
            JSONObject("""{"tmdb_movie:42":{"1":"1"}}"""),1)?.tmdb)
    }

    @Test fun mappedAbsoluteFilesRequireEditionEvidenceAndOneEpisode() {
        val t=series.copy(season=14,episode=539,lookupSeason=15,lookupEpisode=23,anime=21,absolute=539,
            mapping="example-map",tvdbSeason=15,tvdbEpisode=23)
        fun match(label: String) = FileEvidence.match(t,"",TorBoxFile(1,label,5500))
        assertEquals(Match.CHECKED,match("Example (2021) - 539 [1080p].mkv"))
        assertEquals(Match.UNKNOWN,match("Example - 539.mkv"))
        assertEquals(Match.UNKNOWN,match("Example.2021.S14E539.mkv"))
        assertEquals(Match.CHECKED,match("Example.2021.S15E23.mkv"))
        assertNull(match("Example - 539-540.mkv"))
        assertNull(match("Example (2021) - 538.mkv"))
        assertNull(match("Example (2021) - 539.sample.mkv"))
        assertNull(match("Example - 1080p.mkv"))
        assertNull(match("Example.2021.S15E24.mkv"))
        assertEquals(t,JSONObject(t.encodeTitle().toString()).decodeTitle())
    }

    @Test fun nativeCatalogueChecksTheParentAndFinalFile() {
        val parent = ProviderVideo("7","Example",true,"",2021,"tt1234567",77)
        val item = parent.copy(id="8",name="Pilot",extension="mkv",season=1,episode=1)
        assertEquals(Match.CHECKED,providerMatch(series,parent,item))
        assertEquals(Match.CONFLICT,providerMatch(series,parent,item.copy(imdb="tt1234580")))
        assertEquals(Match.CONFLICT,providerMatch(series,parent.copy(year=2019),item))
        assertEquals(Match.WRONG_EPISODE,providerMatch(series,parent,item.copy(episode=2)))
        assertEquals(Match.UNKNOWN,providerMatch(series,parent,item.copy(name="Example.S01E01E02")))
        assertEquals(Match.UNKNOWN,providerMatch(series,parent.copy(imdb=null,tmdb=null),item))
    }

    @Test fun duplicatePreferenceDoesNotTradeConfidenceForSpeed() {
        val first = StreamChoice("A","Pilot",720,"https://example.invalid/movie",null,match=Match.CHECKED)
        val second = first.copy(providerId="B",resolution=1080)
        val order = listOf("A","B")
        assertTrue(first.betterThan(second,order))
        assertFalse(first.copy(pending=true).betterThan(second,order))
        assertFalse(first.copy(match=Match.UNKNOWN).betterThan(second,order))
        val native = first.copy(url=null,document="content://media/video/1")
        assertFalse(native.needsCloud)
        val plan = SourceAttempt(false)
        assertEquals(native,plan.next(listOf(native),false))
        assertNull(plan.next(listOf(second),true))
    }

    @Test fun jellyfinRequiresIdentityAndASingleDirectFile() {
        val parent = JSONObject("""{"Name":"Example","ProviderIds":{"Imdb":"tt1234567","Tmdb":"77"},"ProductionYear":2021}""")
        val file = JSONObject("""{"Protocol":"File","Path":"Example.S01E01.mkv","SupportsDirectPlay":true}""")
        val sources = JSONArray().put(file)
        val item = JSONObject().put("Id","a".repeat(32)).put("MediaSources",sources)
        fun offer() = JellySearch.offer(series,"owner",parent,item)
        assertFalse(offer().offers.single().needsCloud)
        file.put("Path","Example.S01E02.mkv")
        assertTrue(offer().offers.isEmpty())
        file.put("Path","Example.S01E01.mkv")
        sources.put(file)
        assertTrue(offer().offers.isEmpty())
        assertFalse(JellySearch.matches(series,parent.put("ProductionYear",2005)))
        assertTrue(runCatching { JellySession.baseAddress("https://example.invalid/?token=invalid") }.isFailure)
    }

    @Test fun signInAndLanguageInputStayBounded() {
        val link="https://anilist.co/api/v2/oauth/authorize?client_id=42&response_type=token"
        assertEquals(link,PairingQr.page(link))
        assertNull(PairingQr.page("$link&extra=true"))
        assertNull(PairingQr.page("https://anilist.co/api/v2/oauth/authorize?client_id=0&response_type=token"))
        assertTrue(PlaybackPreferences.valid("pt-br"))
        assertFalse(PlaybackPreferences.valid("english"))
    }
}
