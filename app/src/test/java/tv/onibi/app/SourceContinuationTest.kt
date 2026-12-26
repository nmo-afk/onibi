package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Offline examples for the approved test pass. These cases never resolve a playback link. */
class SourceContinuationTest {
    private val tv = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,
        releaseYear=2021,tmdbId=77,released=true)
    private val movie = PlaybackTitle("Example","2021","tt2345678",releaseYear=2021)
    private val anime = tv.copy(anime=21,absolute=539,season=14,episode=539,mapping="series",
        lookupSeason=15,lookupEpisode=23)

    @Test fun downloadSearchIsBoundedAndDoesNotGuessTheKind() {
        assertEquals("a b c d e f g h i j",TorBoxClient.savedQuery("A .a B C_D e F g h, i-j K"))
        assertEquals(200,TorBoxClient.savedQuery("a".repeat(250)).length)
        assertEquals("",TorBoxClient.savedQuery("  ---  "))
        fun row(kind: String) = JSONObject().put("id",7).put("name","Example (2021)")
            .put("download_type",kind).put("download_present",true).put("download_finished",true)
            .put("files",JSONArray().put(JSONObject().put("id",8).put("name","S01E01.mkv").put("size",9021)))
        val rows = JSONArray().put(row("torrent")).put(row("webdl")).put(row("usenet"))
            .put(row("torrent")).put(row("unknown"))
        val choices = libraryMatches(tv,TorBoxClient.savedItems(rows),0)
        assertEquals(setOf(CloudKind.TORRENT,CloudKind.WEB,CloudKind.USENET),choices.map { it.cloudKind }.toSet())
        assertEquals(3,choices.map { it.identity }.distinct().size)
        assertNotEquals(choices.first().copy(owner="a").identity,choices.first().copy(owner="b").identity)
        val infected = row("torrent")
        infected.getJSONArray("files").getJSONObject(0).put("infected",true)
        val skip = JSONArray().put(infected).put(row("webdl").put("cached",false))
            .put(row("torrent").put("download_finished",false)).put(row("usenet").put("download_present",false))
            .put(row("usenet").put("airlocked",true)).put(row("torrent").put("files",JSONArray()))
            .put(row("webdl").put("expires_at","2000-01-01T00:00:00Z"))
        assertTrue(TorBoxClient.savedItems(skip,1700000000000L).isEmpty())
    }

    @Test fun directTorBoxHostsAndPlaylistsCannotBypassThePicker() {
        val stream = StreamChoice("Example","Sample",720,"https://cdn.torbox.app/file",null)
        assertTrue(stream.torBoxStream)
        assertFalse(stream.copy(url="https://torbox.app.example.org/file").torBoxStream)
        assertFalse(stream.copy(url="https://example.org/a?site=torbox.app").torBoxStream)
        val item = stream.copy(url=null,match=Match.UNKNOWN,playlist=PlaylistMatch("one","movies","7"))
        assertFalse(item.needsCloud)
        assertNull(SourceAttempt(false).next(listOf(item),true))
        assertNotEquals(item.identity,item.copy(playlist=PlaylistMatch("two","movies","7")).identity)
    }

    @Test fun manifestsHonorShortAndFullStreamDeclarations() {
        val short = ManifestRules.read(JSONObject("""{"types":["movie"],"idPrefixes":["tt"],
            "resources":["stream","catalog"]}"""))
        assertTrue(short.supports(movie))
        assertFalse(short.supports(tv))
        val full = ManifestRules.read(JSONObject("""{"types":["movie"],"idPrefixes":["other:"],
            "resources":[{"name":"stream","types":["series"]},{"name":"stream","types":["movie"],"idPrefixes":["x:"]}]}"""))
        assertTrue(full.supports(tv))
        assertTrue(ManifestRules.restore(full.encode()).supports(anime))
        assertFalse(full.supports(movie))
        assertEquals(VideoCategory.ANIME,VideoCategory.of(movie.copy(anime=12)))
        assertEquals(VideoCategory.TV,VideoCategory.of(tv))
        assertEquals(VideoCategory.MOVIES,VideoCategory.of(movie))
        assertEquals("https://example.invalid/config/manifest.json?q=one%20two",
            ManifestRules.address("stremio://example.invalid/config/manifest.json?q=one%20two"))
        for (bad in listOf("http://example.invalid/manifest.json","https://name@example.invalid/manifest.json",
            "stremio://example.invalid/../manifest.json","https://example.invalid/%2e%2E/manifest.json",
            "https://example.invalid/config/%2e./manifest.json","https://api.torbox.app/manifest.json"))
            assertTrue(runCatching { ManifestRules.address(bad) }.isFailure)
        assertTrue(runCatching { ManifestRules.read(JSONObject("""{"types":["series"],"resources":["stream"],
            "behaviorHints":{"configurationRequired":true}}""")) }.isFailure)
    }

    @Test fun failedUnsupportedAndEmptyProvidersStayDistinct() {
        fun parse(body: String) = StreamSources.parse("Sample",body)
        assertTrue(parse("""{"streams":[]}""").isEmpty())
        assertTrue(runCatching { parse("""{"error":"offline"}""") }.exceptionOrNull() is ServiceError)
        val required = """{"streams":[{"url":"https://example.invalid/video",
            "behaviorHints":{"proxyHeaders":{"request":{"User-Agent":"client"}}}}]}"""
        assertTrue(runCatching { parse(required) }.exceptionOrNull() is UnsupportedStreams)
        val one = parse("""{"streams":[{"url":"https://example.invalid/title.mkv",
            "behaviorHints":{"filename":"Example_2021_1080p.mkv"}}]}""").single()
        assertEquals(1080,one.resolution)
        val order = listOf("no-match","slow","ready")
        assertEquals(setOf("no-match"),completedProviders(order,setOf("no-match","ready")))
        assertEquals(order.toSet(),completedProviders(order,order.toSet()))
    }

    @Test fun directFilenameCanVetoAnOtherwiseExactLabel() {
        val direct = StreamChoice("Library","Example (2021) S01E01",null,
            "https://example.invalid/Example.S01E02.mkv?display=S01E01",null)
        assertEquals(Match.WRONG_EPISODE,FileEvidence.provider(tv,direct,true))
        assertEquals(Match.UNKNOWN,FileEvidence.provider(tv,direct.copy(url="https://example.invalid/S01E01E02.mkv"),true))
        assertEquals(Match.CONFLICT,Edition.evaluate(tv,"Example 2021 Example 1999 S1E1",saved=true))
        assertEquals(Match.CONFLICT,Edition.evaluate(tv.copy(imdbId="tt11379026"),"Ghosts AU S1E1",saved=true))
    }

    @Test fun checkedPacksAreBoundToTheCatalogueAndSeries() {
        val show = ProviderVideo("7","Example",true,"",2021,"tt1234567",77)
        val details = JSONObject("""{"series_id":"7","year":2021,"tmdb":77,"imdb":"tt1234567"}""")
        assertEquals(show,XtreamEdition.details(show,details))
        assertNull(XtreamEdition.details(show,details.put("tmdb_id",83)))
        assertNotEquals(XtreamEdition.fingerprint("one",show),XtreamEdition.fingerprint("two",show))
        assertNotEquals(XtreamEdition.fingerprint("one",show),XtreamEdition.fingerprint("one",show.copy(name="Other")))
        val file = show.copy(id="8",name="Example.S01E01.720p",season=1,episode=1,extension="mkv",seriesName=show.name)
        val candidate = XtreamEdition.offer(tv,"one",show,file)
        assertEquals(Match.CHECKED,candidate.match)
        assertEquals(720,candidate.resolution)
        assertNotNull(candidate.catalogPack)
        assertNull(XtreamEdition.offer(tv,"one",show,file.copy(seriesName="Example 2019")).catalogPack)
    }

    @Test fun absoluteFilesStillNeedTheRightPackAndOneEpisode() {
        fun choose(name: String,pack: String="Example (2021)") =
            FileEvidence.match(anime,pack,TorBoxFile(3,name,400))
        assertEquals(Match.CHECKED,choose("0539.mkv"))
        assertEquals(Match.CHECKED,choose("[Group] Example 0539v2 [1080p].mkv"))
        assertEquals(Match.UNKNOWN,choose("539.mkv","Example"))
        assertNull(choose("539 - 540.mkv"))
        assertNull(choose("539.5.mkv"))
        assertNull(choose("539.mkv","Example (2020)"))
        assertNull(choose("538.mkv"))
        val sequel = anime.copy(season=2,episode=1,lookupSeason=null,lookupEpisode=null,absolute=1)
        assertEquals(Match.UNKNOWN,FileEvidence.match(sequel,"Example 2021",TorBoxFile(1,"01.mkv",55)))
    }

    @Test fun onlyTheLibraryRequestChangesOrder() {
        val source = anime.copy(tvdbSeason=15,tvdbEpisode=23)
        val request = requireNotNull(libraryOrder(source,true))
        assertEquals(15,request.season)
        assertEquals(23,request.episode)
        assertEquals(539,request.absolute)
        assertEquals(14,source.season)
        assertEquals(source,libraryOrder(source,false))
        assertNull(libraryOrder(anime,true))
        assertEquals(tv,libraryOrder(tv,true))
        assertEquals(movie,libraryOrder(movie,true))
        val alternate = source.copy(lookupSeason=14,lookupEpisode=539)
        assertEquals(Match.UNKNOWN,FileEvidence.match(alternate,"Example (2021)",TorBoxFile(8,"S15E23.mkv",15)))
    }

    @Test fun correctionsAndLocalProgressStayWithinExplicitEpisodeBoundaries() {
        val season = (1..4).map { tv.copy(season=2,episode=it) }
        fun span(rows: List<PlaybackTitle>,last: Int=542) = AnimeSpan.map(21,539,1,4,last,rows,true,"fix")
        val result = span(season)
        assertEquals(listOf(539,540,541,542),result.map { it.title.absolute })
        assertEquals(listOf(1,2,3,4),result.map { it.title.lookupEpisode })
        assertTrue(result.all { it.correction && it.title.mapping=="fix" && it.title.season==2 })
        assertTrue(span(season,541).isEmpty())
        assertTrue(span(season.drop(1)).isEmpty())
        assertTrue(span(season+season.first()).isEmpty())
        assertTrue(span(season.dropLast(1)+season.last().copy(released=false)).isEmpty())
        assertEquals(541,contiguousEpisode(539,545) { it in setOf(539,540,542) })
        assertNull(contiguousEpisode(539,540) { true })
        assertNull(contiguousEpisode(539,545) { it>539 })
    }
}
