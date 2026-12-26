package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Synthetic responses for the deferred offline pass. No network access or saved accounts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class ProviderContinuationTest {
    private val tv = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,releaseYear=2021,released=true)
    private val anime = tv.copy(anime=91,animeAlias="Rei",animeName="Example",malId=12,kitsuId=123,absolute=1,mapping="route")
    private val movie = PlaybackTitle("Example","2021","tt1234567",releaseYear=2021,released=true)
    private val hash = "ab".repeat(20)

    @Test fun memberVideoNeverNeedsTorBox() {
        val body = """{"downURL":"https://members.easynews.com/dl","dlFarm":"east","dlPort":443,
            "data":[{"0":"$hash","10":"Example.2021.S01E01","11":".mkv","type":"VIDEO","rawSize":1000}]}"""
        val entry = Easynews.parse("session",tv,body).single()
        assertFalse(entry.needsCloud)
        assertNull(entry.url)
        assertEquals("session",entry.easynews?.scope)
        assertTrue(Easynews.validDownload(requireNotNull(entry.easynews).address))
        assertTrue(Easynews.parse("session",tv,body.replace("E01","E02")).isEmpty())
        assertTrue(Easynews.parse("session",tv,body.replace("E01","E01E02")).isEmpty())
        assertTrue(Easynews.parse("session",tv,body.replace("VIDEO","AUDIO")).isEmpty())
        assertThrows(UnsupportedStreams::class.java) {
            Easynews.parse("session",tv,body.replace("members.easynews.com","other.example"))
        }
        assertNull(Easynews.mediaRedirect("https://members.easynews.com.example/x"))
        assertNull(Easynews.mediaRedirect("https://viewer@members.easynews.com/x"))
        assertNull(Easynews.mediaRedirect("http://members.easynews.com/x"))
        assertTrue(Easynews.searchUrl(tv).contains("Example%20S01E01"))
    }

    @Test fun manifestPrefersExistingRouteAndRequiresExplicitAnimePrefixes() {
        fun provider(type: String,prefixes: String) = ManifestRules.read(JSONObject(
            """{"resources":[{"name":"stream","types":["$type"],"idPrefixes":[$prefixes]}]}"""))
        assertEquals(ManifestRoute("series",tv.lookupId),provider("series","\"tt\",\"kitsu:\"").route(anime))
        val kitsu = provider("anime","\"kitsu:\"")
        assertEquals(ManifestRoute("anime","kitsu:123:1"),ManifestRules.restore(kitsu.encode()).route(anime))
        assertEquals("mal:12:1",provider("series","\"mal\"").route(anime)?.id)
        assertEquals("anilist:91:1",provider("series","\"anilist:\"").route(anime)?.id)
        assertNull(kitsu.route(tv))
        assertNull(kitsu.route(anime.copy(absolute=null)))
        assertNull(kitsu.route(anime.copy(mapping=null)))
        assertNull(provider("anime","\"k\"").route(anime))
        assertNull(provider("movie","\"mal:\"").route(anime))
    }

    @Test fun skipAmbiguousIdentifiersInEitherDirection() {
        val body = """[{"anilist_id":91,"mal_id":12,"kitsu_id":123},{"anilist_id":92,"mal_id":12,"kitsu_id":502},
            {"anilist_id":92,"mal_id":12,"kitsu_id":503},{"anilist_id":93,"mal_id":14,"kitsu_id":null}]"""
        val ids = AnimeIdentifiers.parse(body.byteInputStream())
        assertEquals(AnimeIds(null,123),ids[91])
        assertFalse(92 in ids)
        assertEquals(AnimeIds(14,null),ids[93])
    }

    @Test fun animePageRequiresAChoiceAndExactEpisode() {
        val response = """{"data":[{"title":"Rei","session":"series01"},{"title":"Rei 2","session":"other"}]}"""
        val row = AnimeSite.PAHE.parse(anime,response).single()
        val sequel = anime.copy(animeName="Example Second Season",animeAlias="Rei 3")
        assertTrue(AnimeSite.PAHE.parse(sequel,response).isEmpty())
        assertFalse(row.needsCloud)
        assertFalse(SourceAttempt(true).available(row,true))
        val page = requireNotNull(row.animePage)
        val episode = page.destinations(anime,"""{"data":[{"episode":2,"session":"wrong"},
            {"episode":1,"session":"right"},{"episode":1.5,"session":"special"}]}""").single()
        assertEquals("${AnimeSite.PAHE.base}/play/series01/right",episode.url)
        val html = """<video><source src="/episode-1.mp4" label="720p"></video>
            <source src="/outside.mp4"><script><video src="/script.mp4"></video></script>
            <video src="//other.example/foreign.mp4"></video><video src="/episode-2.mkv"></video>
            <video class="preview"><source src="/ad.mp4"></video><video src="/video.m3u8"></video>"""
        val videos=page.videos(anime,episode,html+
            """<video src="/episode-2.m3u8"></video><video src="https://other.example/video.m3u8"></video>""")
        // Both same-site direct files and HLS are supported since 1.0.5. Both require a choice.
        assertEquals(listOf("${AnimeSite.PAHE.base}/episode-1.mp4","${AnimeSite.PAHE.base}/video.m3u8"),
            videos.map { it.url })
        assertEquals(listOf(false,true),videos.map { it.hls })
        assertTrue(videos.all { !it.match.auto && !it.needsCloud })
        assertFalse(page.belongs(anime.copy(absolute=2)))
        assertNull(AnimeSite.PAHE.address("/play/%2e%2e/episode"))
    }

    @Test fun seriesLinksStayWithTheirSiteAndEdition() {
        fun page(site: AnimeSite,path: String): AnimePage {
            val html = """<a href="$path">Example</a>"""
            val response = if (site==AnimeSite.MIX) JSONObject().put("result",html).toString() else html
            return requireNotNull(site.parse(anime,response).single().animePage)
        }
        val world = page(AnimeSite.WORLD,"/play/example")
        assertEquals("${AnimeSite.WORLD.base}/play/example/abc",world.destinations(anime,
            """<a href="/play/example/abc" data-num="1">1</a><a href="/play/wrong/abc">1</a>""").single().url)
        val hi = page(AnimeSite.HI,"/details/example-abcd")
        assertThrows(CatalogueConflict::class.java) {
            hi.destinations(anime,"""<a href="https://anilist.co/anime/92">Wrong</a>""")
        }
        assertTrue(hi.destinations(anime,"""<a href="/watch-example-episode-2-abcd">2</a>""").isEmpty())
        val mix = page(AnimeSite.MIX,"/v1/example")
        assertEquals(1,mix.destinations(anime,"""<a href="/v1/example/ep1">1</a>""").size)
        val wco = page(AnimeSite.WCO,"/anime/example")
        assertTrue(wco.destinations(anime,"""<a href="/example-episode-2">Episode 1</a>""").isEmpty())
    }

    @Test fun releaseListNeedsManualFileSelection() {
        val provider = IndexProfile(IndexFormat.ZOOQLE,address="https://index.example")
        assertFalse(provider.format.accepts(VideoCategory.TV))
        val listing = ReleasePage.search(provider,movie,
            """<a href="/movies/example-2021" title="Example 2021">Example 2021</a>""").single()
        val other = "cb".repeat(20)
        val results = requireNotNull(listing.releasePage).options(movie,listing,
            """<a href="/torrent/download/$hash">1080p</a><a href="/torrent/download/$other">720p</a>""")
        assertEquals(2,results.size)
        assertTrue(results.all { it.releasePage==null && it.needsCloud && !it.match.auto })
        assertThrows(ServiceError::class.java) { IndexProfile(IndexFormat.BITLORD,address="http://index.example").validate() }
        assertTrue(IndexProfile(IndexFormat.BITLORD,address="https://index.example").endpoint(tv)
            .endsWith("/search?q=Example%20S01E01"))
    }

    @Test fun publicMetadataMustDescribeASingleMatchingFile() {
        val source = IndexProfile(IndexFormat.NNMCLUB,address="https://index.example/forum")
        val listing = ReleasePage.search(source,anime,
            """<tr><td><a href="viewtopic.php?t=12">Example 2021</a></td>
                <td><a href="download.php?id=45">File</a></td></tr>""").single()
        val name = "Example.2021.S01E01.mkv"
        val body = "d4:infod6:lengthi1000e4:name${name.length}:${name}12:piece lengthi1024e6:pieces20:"+"x".repeat(20)+"ee"
        fun offer(input: String) = TorrentMetadata(input.toByteArray()).offer(anime,listing)
        val entry = offer(body)
        assertEquals(name,entry.fileName)
        assertEquals(1000L,entry.bytes)
        assertFalse(entry.match.auto)
        assertEquals(40,IndexResults.btih(requireNotNull(entry.magnet))?.length)
        assertThrows(CatalogueConflict::class.java) { offer(body.replace("E01","E02")) }
        assertThrows(UnsupportedStreams::class.java) { offer(body.dropLast(2)+"7:privatei1eee") }
        assertThrows(UnsupportedStreams::class.java) { offer(body.dropLast(1)) }
        assertThrows(UnsupportedStreams::class.java) { offer(body+"x") }
    }
}
