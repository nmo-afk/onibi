package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

/** Synthetic fixtures only, to be run in the approved test pass. */
class TorBoxFirstTest {
    private val outside = Adapter("other") { error("Planning cannot start a scraper") }
    private val cloud = Adapter(SourceRegistry.CLOUD) { error("Planning cannot read the library") }

    @Test fun libraryAloneRunsFirstRegardlessOfProviderOrder() {
        val last = Adapter("last") { error("Planning cannot start a scraper") }
        for (auto in listOf(false,true)) {
            for (state in listOf(DiscoveryState.CHECK,DiscoveryState.READY)) {
                val plan = TorBoxFirst(listOf(outside,cloud,last),state,auto)
                assertTrue(plan.showLibrary)
                assertEquals(listOf(cloud),plan.initial)
                assertEquals(listOf(outside,last),plan.remaining)
            }
        }
    }

    @Test fun cooldownAndOptOutNeverSubmitACloudRead() {
        for (auto in listOf(false,true)) {
            val paused = TorBoxFirst(listOf(outside),DiscoveryState.PAUSED,auto)
            assertTrue(paused.initial.isEmpty())
            assertEquals(listOf(outside),paused.remaining)
            val disabled = TorBoxFirst(listOf(outside),null,auto)
            assertEquals(listOf(outside),disabled.initial)
        }
        val manual = TorBoxFirst(listOf(outside),DiscoveryState.CHECK,false)
        assertTrue(manual.initial.isEmpty())
        assertEquals(listOf(outside),manual.remaining)
        val autoplay = TorBoxFirst(listOf(outside),DiscoveryState.CHECK,true)
        assertEquals(listOf(outside),autoplay.initial)
    }

    @Test fun incompleteChecksDoNotTriggerAutomaticScraping() {
        for (state in listOf(null,DiscoveryState.PAUSED,DiscoveryState.TIMEOUT,DiscoveryState.FAILED,
                DiscoveryState.QUEUED,DiscoveryState.SETUP,DiscoveryState.CHECK)) {
            assertFalse(TorBoxFirst.canExpand(state))
        }
        assertTrue(TorBoxFirst.canExpand(DiscoveryState.EMPTY))
        assertTrue(TorBoxFirst.canExpand(DiscoveryState.FILTERED))
        // FOUND may contain only unverified or unplayable files.
        assertTrue(TorBoxFirst.canExpand(DiscoveryState.FOUND))
    }

    @Test fun selectedPackAndVerifiedQualitySurviveLongLibraries() {
        val episode = PlaybackTitle("Pilot","Example  ·  S1 E1","tt1234567",1,1,releaseYear=2021)
        fun row(id: Long, pixels: Int, size: Long, code: String = "S01E01") =
            TorBoxItem(id,"Example 2021",listOf(TorBoxFile(1,"Example.2021.$code.${pixels}p.mkv",size)))
        val files = (1L..130L).map { row(it,720,50) } + listOf(
            row(131,2160,0), row(132,2160,500), row(133,2160,400),
            row(134,2160,350,"S01E02"), row(135,1080,500))
        val matches = libraryMatches(episode,files,0) {
            if (it.libraryFile?.first==135L && it.match==Match.CHECKED) it.copy(match=Match.PACK) else it
        }
        assertEquals(listOf(135L,133L,132L,131L),matches.take(4).map { it.libraryFile!!.first })
        assertTrue(matches.none { it.libraryFile?.first==134L })
    }
}
