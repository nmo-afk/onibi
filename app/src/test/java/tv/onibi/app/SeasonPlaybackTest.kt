package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Synthetic inputs for the deferred playback test pass. No TorBox or provider calls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class SeasonPlaybackTest {
    private val title = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,releaseYear=2021,released=true)
    private val pack = TorBoxItem(9,"Example.2021.S01",listOf(
        TorBoxFile(11,"Example.2021.S01E01.1080p.mkv",540),
        TorBoxFile(12,"Example.2021.S01E02.1080p.mkv",570)))
    private fun direct(key: String, quality: Int=2160, bytes: Long?=800L) =
        StreamChoice(key,key,quality,"https://example.invalid/$key",null,match=Match.CHECKED,bytes=bytes)

    @Test fun rankingComparesTiersBeforeQualityAndKnownSizeBeforeProviderOrder() {
        val app = RuntimeEnvironment.getApplication()
        val order = PlaybackRanking(app,title,SourceMemory(app))
        val saved = direct("pack",720).copy(match=Match.PACK,url=null,libraryFile=1L to 2L)
        val cloud = direct("library",1080).copy(url=null,libraryFile=2L to 4L)
        val small = direct("slow",2160,300)
        val large = direct("fast",2160,600)
        val unknown = direct("unknown",2160,null)
        val lower = direct("lower",1080,100)
        val failed = direct("failed",2160,40)
        val providers = mapOf("fast" to 0,"slow" to 1)
        val expected = listOf(saved,cloud,small,large,unknown,lower,failed)
        for (batch in listOf(expected,expected.reversed())) {
            assertEquals(expected,order.order(batch,providers,SourceSort.RECOMMENDED,setOf(failed.resultKey),true))
        }
        assertEquals(large,order.order(listOf(small,large),providers,SourceSort.PROVIDER,emptySet(),true).first())
        assertEquals(lower,order.order(listOf(cloud,lower,large),providers,SourceSort.SIZE,emptySet(),true).first())
    }

    @Test fun episodeAndAccountAreRecheckedAndExplicitPinsWin() {
        val app = RuntimeEnvironment.getApplication()
        val memory = SourceMemory(app)
        val first = libraryMatches(title,listOf(pack),0).single().copy(owner="owner")
        val next = title.copy(episode=2)
        val second = libraryMatches(next,listOf(pack),0).single().copy(owner="owner")
        val preferred = SeasonPack(requireNotNull(memory.packHash(first)))
        assertTrue(first.seasonFiles)
        memory.remember(title,memory.fingerprint(first),working=preferred)
        assertEquals(preferred,memory.preference(next))
        assertEquals(Match.PACK,memory.preferVerified(second,memory.preference(next),"owner").match)
        assertEquals(Match.CHECKED,memory.preferVerified(second.copy(owner="other"),preferred,"other").match)
        assertEquals(Match.UNKNOWN,memory.preferVerified(second.copy(match=Match.UNKNOWN),preferred,"owner").match)
        assertNull(memory.preference(next.copy(season=2)))
        assertTrue(libraryMatches(title.copy(episode=3),listOf(pack),0).isEmpty())
        memory.savePack(title,"pinned")
        memory.remember(next,memory.fingerprint(second),working=preferred)
        assertEquals("pinned",memory.pack(next))
        memory.savePack(title,null)
        assertNull(memory.pack(next))
        app.getSharedPreferences("onibi_settings",0).edit().putBoolean("remember_season_pack",false).apply()
        memory.remember(title,memory.fingerprint(first),working=preferred)
        assertNull(memory.pack(next))
    }

    @Test fun torrentAliasesStayScopedAndNeverVerifyAnUnmatchedFile() {
        val memory = SourceMemory(RuntimeEnvironment.getApplication())
        val item = direct("manifest").copy(url=null,magnet="magnet:?xt=urn:btih:"+"ab".repeat(20))
        val alias = requireNotNull(memory.torrentPack("owner",item))
        val working = SeasonPack("library",alias)
        assertEquals(working,SeasonPack.decode(working.encode()))
        assertEquals(Match.PACK,memory.preferVerified(item,working,"owner").match)
        assertEquals(Match.CHECKED,memory.preferVerified(item,working,"other").match)
        val uncertain = item.copy(match=Match.UNKNOWN)
        assertEquals(uncertain,memory.preferVerified(uncertain,working,"owner"))
        val vague = TorBoxItem(4,"Example",listOf(TorBoxFile(1,"S01E01.mkv",300)))
        assertNull(TorBoxClient.selectCachedFile(vague,title,item.copy(match=Match.PACK,bytes=null),true,false))
    }

    @Test fun extraFilesAndOtherSeasonsCannotInventAPack() {
        assertTrue(pack.containsSeason(title))
        assertEquals(pack.packFingerprint(),pack.copy(files=pack.files.reversed()).packFingerprint())
        for (name in listOf("S01E01.720p.mkv","S01E02.sample.mkv","S01E02E03.mkv","S02E01.mkv","S01E02/movie.mkv")) {
            assertFalse(pack.copy(files=listOf(pack.files.first(),TorBoxFile(13,name,500))).containsSeason(title))
        }
        assertFalse(pack.copy(kind=CloudKind.USENET).containsSeason(title))
    }

    @Test fun aSelectedPackCannotCreateOrCrossLibrarySnapshots() {
        CloudIndex.clear()
        try {
            CloudIndex.includeSelected("first",pack)
            assertNull(CloudIndex.read("first"))
            CloudIndex.store("first",emptyList())
            CloudIndex.includeSelected("second",pack)
            assertTrue(CloudIndex.read("first").orEmpty().isEmpty())
            CloudIndex.includeSelected("first",pack)
            CloudIndex.includeSelected("first",pack)
            assertEquals(listOf(pack),CloudIndex.read("first"))
            assertNull(CloudIndex.read("second"))
        } finally {
            CloudIndex.clear()
        }
    }

    @Test fun optInFallbackCountsDifferentVerifiedDirectFilesOnly() {
        val first = direct("one")
        val second = direct("two")
        val plan = SourceAttempt(true,2)
        assertEquals(first,plan.next(listOf(first),true))
        assertFalse(plan.canFollow(first.copy(url=first.url+"?signature=changed")))
        assertFalse(plan.canFollow(direct("torbox").copy(url="https://cdn.torbox.app/file")))
        assertFalse(plan.canFollow(second.copy(match=Match.PROVIDER)))
        assertFalse(plan.canFollow(second.copy(pending=true)))
        assertEquals(second,plan.next(listOf(first,second),true))
        assertFalse(plan.canAdvance)
        val cloud = first.copy(url=null,libraryFile=1L to 2L)
        val account = SourceAttempt(true)
        assertEquals(cloud,account.next(listOf(cloud),true))
        assertFalse(account.canAdvance)
        assertNull(account.next(listOf(second),true))
        assertFalse(shouldSwitch(true,false,PlaybackIssue.RATE_LIMITED))
    }

    @Test fun decoderCeilingsRequireConclusiveEvidence() {
        val codec = "video/hevc"
        assertNull(PlaybackRanking.decoderProblem(codec,2160,emptyMap()))
        assertNull(PlaybackRanking.decoderProblem(codec,2160,mapOf(codec to listOf(null,1080))))
        assertNull(PlaybackRanking.decoderProblem(codec,2160,mapOf(codec to listOf(1080,2160))))
        assertNotNull(PlaybackRanking.decoderProblem(codec,2160,mapOf(codec to listOf(1080))))
        assertEquals(2160,StreamSources.pixels("Example_3840x2160_HEVC"))
        assertEquals(1080,StreamSources.pixels("UHD source 1080p"))
        assertEquals(2160,StreamSources.pixels("Example_UHD"))
    }
}
