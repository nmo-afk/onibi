package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Synthetic, offline inputs for the deferred test pass. No provider request or link resolution. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class IndexCoverageTest {
    private val tv = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,releaseYear=2021,tmdbId=77,released=true)
    private val anime = tv.copy(anime=91,mapping="route",absolute=1,animeAlias="Rei")
    private val hash = "ab".repeat(20)
    private val second = "cd".repeat(20)
    private val title = "Example.2021.S01E01.1080p"
    private val file = "$title.mkv"

    @Test fun retiredIndexDoesNotInvalidateOtherSavedSettings() {
        assertFalse(IndexFormat.values().any { it.name=="EZTV" })
        val safe=IndexProfile(IndexFormat.ZILEAN,address="https://index.example.org").encode()
        val old="""[{"type":"EZTV","id":"index/eztv"},$safe,
            {"type":"RSS","id":"other","address":"https://sub.eztvx.to/feed?q={query}"}]"""
        assertEquals(IndexFormat.ZILEAN,IndexProfiles.decode(old).single().format)
        assertTrue(SourceSafety.blockedHost("WWW.EZTV.re."))
        assertFalse(SourceSafety.blockedHost("noteztv.example.org"))
        assertThrows(ServiceError::class.java) {
            IndexProfile(IndexFormat.ZILEAN,address="https://eztvx.to").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            IndexProfiles.decode("""[{"type":"UNKNOWN","id":"other","address":"https://index.example.org"}]""")
        }
    }

    @Test fun externalResultsExcludeRetiredSourcesArchivesAndExecutablesBeforeRanking() {
        val body="""[{"title":"$title","infoHash":"$hash","indexer":"EZTV"},
            {"title":"$title","infoHash":"$hash","source":"feed.eztvx.to"},
            {"title":"$title.zip","infoHash":"$hash"},
            {"title":"$title","infoHash":"$second","indexer":"Other"}]"""
        assertEquals("magnet:?xt=urn:btih:$second",
            IndexResults.read(IndexProfile(IndexFormat.PROWLARR),tv,body).single().magnet)
        val offers=StreamSources.parse("Example","""{"streams":[
            {"name":"EZTV","title":"$title","infoHash":"$hash"},
            {"title":"$title","url":"https://example.org/test%2EZIP?key=1"},
            {"title":"$title","url":"https://example.org/file","behaviorHints":{"filename":"film.mkv.lnk"}},
            {"title":"$title","url":"https://example.org/file","filename":"movie.EXE"},
            {"title":"$title","url":"https://example.org/film.mkv"}]}""")
        assertEquals("https://example.org/film.mkv",offers.single().url)
        assertTrue(SourceSafety.blockedMagnet("magnet:?xt=urn:btih:$hash&dn=Example%2Ezip"))
    }

    @Test fun upgradeStartsOnButLaterChoicesStick() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("discovery_sources",0)
        prefs.edit().clear().putBoolean("active/${SourceRegistry.DEVICE}",false)
            .putBoolean("allow/${SourceRegistry.CLOUD}/TV",false)
            .putBoolean("tvdb/${SourceRegistry.JELLY}",true).commit()
        val registry = SourceRegistry(app)
        val all = registry.entries()
        assertTrue(all.all { it.enabled })
        assertTrue(registry.includes(SourceRegistry.CLOUD,VideoCategory.TV))
        assertEquals(all.size,all.map { it.key }.distinct().size)
        val index = all.single { it.index?.format==IndexFormat.NYAA }
        assertFalse(registry.permitted(index,tv))
        assertTrue(registry.permitted(index,anime))
        registry.change(index,false)
        registry.include(index.key,VideoCategory.ANIME,false)
        val reopened = SourceRegistry(app)
        assertFalse(reopened.entries().first { it.key==index.key }.enabled)
        assertFalse(reopened.includes(index.key,VideoCategory.ANIME))
        reopened.enableAll()
        assertTrue(reopened.entries().all { it.enabled })
        assertTrue(reopened.includes(index.key,VideoCategory.ANIME))
        assertTrue(reopened.includeCloud)
        reopened.autoCloud(false)
        reopened.enableAll()
        assertFalse(SourceRegistry(app).includeCloud)
        assertTrue(reopened.useTvdb(SourceRegistry.JELLY))
        reopened.pausePublicIndexes()
        assertFalse(reopened.entries().first { it.key==index.key }.enabled)
        assertTrue(reopened.entries().first { it.key==SourceRegistry.CLOUD }.enabled)
    }

    @Test fun formatsUseTheirOwnCoordinatesAndKeepKeysOutOfLabels() {
        val server = "https://search.example/base"
        val profile = IndexProfile(IndexFormat.PROWLARR,address=server,token="sample-token")
        assertTrue(profile.endpoint(tv).contains("query=Example%20S01E01"))
        assertFalse(profile.endpoint(tv).contains("sample-token"))
        assertEquals("search.example",profile.authority)
        assertTrue(IndexProfile(IndexFormat.ZILEAN,address=server).endpoint(tv).endsWith("&Season=1&Episode=1"))
        assertTrue(IndexProfile(IndexFormat.NYAA).endpoint(anime).contains("q=Rei"))
        assertTrue(IndexProfile(IndexFormat.ANIMETOSHO).endpoint(anime).contains("q=Example"))
        assertTrue(IndexProfile(IndexFormat.SEADEX).endpoint(anime).contains("alID%3D91"))
        assertThrows(ServiceError::class.java) { IndexProfile(IndexFormat.RSS,address="$server?x=1").validate() }
        assertThrows(ServiceError::class.java) { IndexProfile(IndexFormat.RSS,address="https://{query}.example/").validate() }
        assertThrows(ServiceError::class.java) { IndexProfile(IndexFormat.ZILEAN,address="https://api.torbox.app./base").validate() }
        assertThrows(ServiceError::class.java) { IndexProfile(IndexFormat.TORZNAB,address="http://search.example/api").validate() }
    }

    @Test fun indexReleasesStayManualAndRejectContradictoryMetadata() {
        val body = """[{"title":"$title","indexer":"Test","infoHash":"$hash","size":50000,"imdbId":1234567},
            {"title":"$title","magnetUrl":"magnet:?xt=urn:btih:$hash&tr=private"},
            {"title":"Other Title S01E01","infoHash":"$second"},
            {"title":"$title","infoHash":"$second","tmdbId":93}]"""
        val choices = IndexResults.read(IndexProfile(IndexFormat.PROWLARR),tv,body)
        assertEquals(2,choices.size)
        val first = choices.first()
        assertEquals(Match.UNKNOWN,first.match)
        assertTrue(first.needsCloud)
        assertEquals("magnet:?xt=urn:btih:$hash",first.magnet)
        assertTrue(first.fileName.isEmpty())
        assertNull(first.bytes)
        assertEquals(Match.CONFLICT,choices.last().match)
        assertThrows(UnsupportedStreams::class.java) {
            IndexResults.read(IndexProfile(IndexFormat.PROWLARR),tv,
                """[{"title":"$title","infoHash":"$hash","magnetUrl":"magnet:?xt=urn:btih:$second"}]""")
        }
        assertEquals("0".repeat(40),IndexResults.btih("A".repeat(32)))
        assertNull(IndexResults.btih("a".repeat(38)))
        assertEquals(Match.WRONG_EPISODE,IndexResults.read(IndexProfile(IndexFormat.ZILEAN),tv,
            """[{"raw_title":"Example.2021.S01E02","info_hash":"$hash"}]""").single().match)
    }

    @Test fun feedsDoNotFollowLinksOrExpandExternalEntities() {
        val profile = IndexProfile(IndexFormat.TORZNAB)
        val item = """<rss xmlns:torznab="urn:torznab"><channel><item><title>$title</title>
            <torznab:attr name="infohash" value="$hash"/><link>https://other.example/ignored</link>
            </item></channel></rss>"""
        assertNull(IndexResults.read(profile,tv,item).single().url)
        assertThrows(UnsupportedStreams::class.java) {
            IndexResults.read(profile,tv,"""<!DOCTYPE rss [<!ENTITY t SYSTEM "file:///unused">]>$item""")
        }
        val nyaa = """<rss xmlns:nyaa="urn:nyaa"><channel><item><title>Rei - 01 [1080p]</title>
            <nyaa:infoHash>$hash</nyaa:infoHash></item></channel></rss>"""
        assertEquals(Match.UNKNOWN,IndexResults.read(IndexProfile(IndexFormat.NYAA),anime,nyaa).single().match)
    }

    @Test fun pagesOnlySupplyNamedHashes() {
        val page = """<script><a href="magnet:?xt=urn:btih:$second&amp;dn=$title">x</a></script>
            <a href="magnet:?xt=urn:btih:$hash&amp;dn=$title&amp;tr=ignored">Result</a>"""
        val item = IndexResults.read(IndexProfile(IndexFormat.BITSEARCH),tv,page).single()
        assertEquals("magnet:?xt=urn:btih:$hash",item.magnet)
        assertNull(item.url)
        val row = """<a href="/$hash/$title">title</a>"""
        assertEquals(item.resultKey,IndexResults.read(IndexProfile(IndexFormat.TORRENTDOWNLOAD),tv,row).single().resultKey)
    }

    @Test fun seaDexMustIdentifyTheEntryAndOneEpisodeFile() {
        val body = """{"items":[{"alID":91,"expand":{"trs":[{"infoHash":"$hash","files":[
            {"name":"$file","length":2000},{"name":"Example.2021.S01E02.mkv","length":3000}]}]}}]}"""
        val source = IndexProfile(IndexFormat.SEADEX)
        val hit = IndexResults.read(source,anime,body).single()
        assertEquals(file,hit.fileName)
        assertEquals(2000L,hit.bytes)
        assertTrue(IndexResults.read(source,anime.copy(anime=92),body).isEmpty())
        assertTrue(IndexResults.read(source,anime,body.replace("E02","E01")).isEmpty())
    }

    @Test fun inspectOnlyASelectedSameHostRelease() {
        val provider = IndexProfile(IndexFormat.X1337,address="https://index.example")
        val listing = """<a href="//external.example/torrent/1/test">$title</a>
            <a href="/torrent/12/Example-2021-S01E01/">$title</a>
            <a href="/torrent/13/test">Example.2021.S01E02</a>"""
        val entry = ReleasePage.search(provider,tv,listing).single()
        val page = requireNotNull(entry.releasePage)
        assertNull(entry.magnet)
        assertNull(entry.url)
        assertFalse(SourceAttempt(true).available(entry,true))
        val detail = """<a href="magnet:?xt=urn:btih:$hash&amp;dn=$title">x</a>"""
        val resolved = page.resolve(tv,entry,detail)
        assertNull(resolved.releasePage)
        assertEquals(Match.UNKNOWN,resolved.match)
        assertEquals("magnet:?xt=urn:btih:$hash",resolved.magnet)
        assertFalse(SourceAttempt(true).available(resolved,true))
        assertThrows(ServiceError::class.java) { page.resolve(tv,entry,detail+detail.replace(hash,second)) }
        assertThrows(CatalogueConflict::class.java) { page.resolve(tv,entry,detail.replace("E01","E02")) }
        assertThrows(UnsupportedStreams::class.java) {
            ReleasePage.search(provider,tv,"""<a href="https://other.example/torrent/12/a/">$title</a>""")
        }
    }

    @Test fun onlyCompletedIndividualOffcloudFilesAreEligible() {
        val response = """[{"fileName":"$file","server":"edge1","requestId":"item1","status":"downloaded","isDirectory":false}]"""
        val item = SavedService.OFFCLOUD.matches(tv,"one",response).single()
        assertFalse(item.needsCloud)
        assertTrue(SavedService.OFFCLOUD.matches(tv,"one",response.replace("downloaded","queued")).isEmpty())
        assertTrue(SavedService.OFFCLOUD.matches(tv,"one",response.replace("edge1","other.example/")).isEmpty())
        assertTrue(SavedService.OFFCLOUD.matches(tv,"one",response.replace("false","true")).isEmpty())
    }

    @Test fun savedFilesUseIndependentCredentialsAndNoTorBoxRoute() {
        val response = """{"status":"success","data":{"links":[{"filename":"$file","link":"https://library.example/a","size":2000}]}}"""
        val link = SavedService.ALL.matches(tv,"one",response).single()
        assertEquals(Match.UNKNOWN,link.match)
        assertFalse(link.needsCloud)
        assertFalse(link.torBoxStream)
        assertNull(link.url)
        assertNotEquals(link.identity,SavedService.ALL.matches(tv,"two",response).single().identity)
        assertTrue(SavedService.ALL.matches(tv,"one",response.replace("library.example","api.torbox.app")).isEmpty())
        val files = """{"status":"success","files":[{"id":"f1","name":"$file","size":2000}]}"""
        assertEquals("f1",SavedService.PREMIUM.matches(tv,"one",files).single().saved?.reference)
        val downloads = """[{"filename":"$file","download":"https://library.example/test","filesize":2000}]"""
        assertFalse(SavedService.REAL.matches(tv,"one",downloads).single().needsCloud)
    }
}
