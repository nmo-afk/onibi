package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Offline acceptance cases for the release test pass. */
class ReleaseRulesTest {
    private val us = PlaybackTitle("Pilot","Ghosts  ·  S1 E1","tt11379026",1,1,releaseYear=2021)

    @Test fun aPreferredPackCannotOverrideAnotherEditionOrAnEpisodeRange() {
        assertEquals(Match.CONFLICT,Edition.evaluate(us,"Ghosts US 2021 tt8594324 S1E1",saved=true))
        assertFalse(Edition.evaluate(us,"Ghosts US 2021 S01E01E02",saved=true).auto)
        assertFalse(Edition.evaluate(us,"Ghosts US 2021 S01E01-S01E02",saved=true).auto)
        assertEquals(Match.WRONG_EPISODE,Edition.evaluate(us,"Ghosts US S1E10",saved=true))
        assertEquals(Match.PACK,Edition.evaluate(us,"S01E01.mkv",saved=true))
    }

    @Test fun finalCachedFilenameCanVetoAutoplayEvenWhenStrictModeIsOff() {
        val episode = PlaybackTitle("Pilot", "Example  ·  S1 E1", "tt1234567", 1, 1, releaseYear = 2021)
        val hint = StreamChoice("Provider", "S01E01", 1080, null, null, fileIndex = 0)
        val combined = TorBoxFile(42, "Example.S01E01E02.mkv", 800, sourceIndex = 0)
        val pack = TorBoxItem(7, "Example", listOf(combined))
        assertNull(TorBoxClient.selectCachedFile(pack, episode, hint, automatic = true, strict = false))
        assertNull(TorBoxClient.selectCachedFile(pack, episode, hint.copy(match = Match.PACK),
            automatic = true, strict = false))
        assertEquals(combined, TorBoxClient.selectCachedFile(pack, episode, hint, automatic = false, strict = false))

        val single = combined.copy(name = "Example.S01E01.mkv")
        val singlePack = pack.copy(files = listOf(single))
        assertEquals(single, TorBoxClient.selectCachedFile(singlePack, episode, hint, automatic = true, strict = false))
        assertNull(TorBoxClient.selectCachedFile(singlePack, episode, hint, automatic = true, strict = true))
        assertNull(TorBoxClient.selectCachedFile(singlePack, episode, hint.copy(match = Match.CHECKED),
            automatic = true, strict = false))
        assertNull(TorBoxClient.selectCachedFile(singlePack, episode.copy(episode = 2), hint,
            automatic = false, strict = false))
    }

    @Test fun aliasesAndPackFilesHaveDifferentResponsibilities() {
        val first = StreamChoice("A","Episode",1080,null,"magnet:?xt=urn:btih:abc",fileIndex=0,match=Match.CHECKED)
        val second = first.copy(fileIndex=1)
        assertEquals(first.packIdentity,second.packIdentity)
        assertNotEquals(first.identity,second.identity)
        val attempt = SourceAttempt(false)
        assertNull(attempt.next(listOf(first.copy(pending=true)),true))
        assertEquals(first,attempt.next(listOf(first),true))
        assertNull(attempt.next(listOf(second),true))
    }

    @Test fun clockChangesDoNotMoveTheProgrammeInTheArchive() {
        val london = ZoneId.of("Europe/London")
        val first = GuideStore.xmlTime("20261025013000 +0100",london)
        val second = GuideStore.xmlTime("20261025013000 +0000",london)
        assertEquals(3600L,second-first)
        assertEquals(Instant.parse("2026-10-25T00:30:00Z").epochSecond,first)
        val channel = XtreamChannel("8","Sports",null,archiveDays=1)
        val slot = XtreamProgramme("Match",first,second)
        val provider = XtreamAccount.create("https://example.invalid","sample","fixture").withFormats(listOf("ts"),"UTC")
        assertFalse(channel.canReplay(slot,second-1))
        assertTrue(channel.canReplay(slot,second))
        assertFalse(channel.copy(archiveDays=0).canReplay(slot,second))
        assertTrue(provider.replayUrl(channel,slot,second).endsWith("/60/2026-10-25:00-30/8.ts"))
        assertEquals(first+1800,slot.shift(1800).start)
        assertEquals(first,slot.start)
    }

    @Test fun backupFeedsKeepRegionalAndTimeShiftedChannelsSeparate() {
        val c = XtreamChannel("4","Channel 1 HD",null,"national")
        val same = c.copy(id="9",name="Channel 1 4K")
        val wrong = listOf(c.copy(id="2",name="Channel 1 +1"),c.copy(id="3",name="Channel 1 West"),
            c.copy(id="10",guideId="different"))
        assertEquals(listOf(same),AlternateFeeds.choices(c,wrong+same))
    }

    @Test fun searchPreservesNonLatinTitlesAndAccentVariants() {
        assertEquals(0,searchRank("atletico nacional","Atlético Nacional"))
        assertEquals(0,searchRank("鬼滅の刃","鬼滅の刃"))
        assertTrue(searchRank("Ghosts","Ghosts")<searchRank("Ghosts","Ghosts of Christmas"))
    }

    @Test fun countersIgnoreDeliberateSeeks() {
        val stats = PlaybackStats(10)
        stats.firstFrame(100)
        stats.state(true,false,true,100)
        stats.state(false,true,true,120)
        stats.state(false,true,true,150)
        stats.state(true,false,true,350)
        stats.seek()
        stats.state(false,true,true,360)
        stats.state(true,false,true,410)
        assertEquals(1,stats.stalls)
        assertTrue(stats.summary(410).contains("230 ms"))
    }

    @Test fun temporaryLocationsDieWithTheirSession() {
        val a = PlaySession.claim("https://example.invalid/a")
        val b = PlaySession.claim("https://example.invalid/b")
        PlaySession.release(a)
        assertNull(PlaySession.read(a))
        assertEquals("https://example.invalid/b",PlaySession.read(b))
        PlaySession.release(b)
    }
}
