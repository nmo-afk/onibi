package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class EditionTest {
    private val us = PlaybackTitle("Pilot", "Ghosts  ·  S1 E1", "tt11379026", 1, 1)
    private val uk = us.copy(imdbId = "tt8594324")
    private val animated = PlaybackTitle("The Boy in the Iceberg", "Avatar: The Last Airbender  ·  S1 E1", "tt0417299", 1, 1)
    private val live = animated.copy(imdbId = "tt9018736")

    @Test fun protectsBothGhostsWithoutDependingOnEpisodeNames() {
        assertEquals(Match.CHECKED, Edition.evaluate(us, "Ghosts.US.S01E01.1080p"))
        assertEquals(Match.CHECKED, Edition.evaluate(us, "Ghosts (2021) 1x01"))
        assertEquals(Match.CONFLICT, Edition.evaluate(us, "Ghosts.UK.S01E01"))
        assertEquals(Match.CONFLICT, Edition.evaluate(us, "Ghosts.2019.S01E01"))
        assertEquals(Match.CHECKED, Edition.evaluate(uk, "Ghosts (UK) 1x01"))
        assertEquals(Match.CONFLICT, Edition.evaluate(uk, "Ghosts US S01E01"))
        assertEquals(Match.UNKNOWN, Edition.evaluate(us, "Ghosts.S01E01"))
        assertFalse(Edition.evaluate(us, "Ghosts of Christmas 2021 S01E01").auto)
        assertFalse(Edition.evaluate(us, "Ghosts.2021.S01E010").auto)
    }

    @Test fun separatesAnimationAndLiveActionWithoutAssumingStreamingServiceIsEdition() {
        assertEquals(Match.CHECKED, Edition.evaluate(animated, "Avatar.The.Last.Airbender.2005.S01E01.mkv"))
        assertEquals(Match.CONFLICT, Edition.evaluate(animated, "Avatar The Last Airbender 2024 S01E01"))
        assertEquals(Match.CONFLICT, Edition.evaluate(live, "Avatar.The.Last.Airbender.Animated.S01E01"))
        assertEquals(Match.CHECKED, Edition.evaluate(live, "Avatar The Last Airbender Live-Action S1E1"))
        assertEquals(Match.UNKNOWN, Edition.evaluate(live, "Avatar The Last Airbender Netflix S1E1"))
    }

    @Test fun savedPackCannotOverrideExplicitConflicts() {
        assertEquals(Match.PACK, Edition.evaluate(us, "S1E1", saved = true))
        assertEquals(Match.WRONG_EPISODE, Edition.evaluate(us, "S1E2", saved = true))
        assertEquals(Match.CONFLICT, Edition.evaluate(us, "Ghosts.2019.S1E1", saved = true))
        assertEquals(Match.CONFLICT, Edition.evaluate(us, "tt8594324 S1E1", saved = true))
    }

    @Test fun strictModeAndAutoplayNeverForceAnUncertainPick() {
        val movie = PlaybackTitle("Dune", "", "tt1160419", releaseYear = 2021)
        assertEquals(Match.CONFLICT, Edition.evaluate(movie, "Dune.1984.1080p"))
        assertEquals(Match.CHECKED, Edition.evaluate(movie, "Dune.2021.1080p", strict = true))
        assertEquals(Match.UNKNOWN, Edition.evaluate(movie, "Dune.1080p", strict = true))
        val stream = StreamChoice("sample", "Ghosts", 720, "https://example.org", null, match = Match.UNKNOWN)
        val attempt = SourceAttempt(false)
        assertNull(attempt.next(listOf(stream), true))
        assertNotNull(attempt.next(listOf(stream.copy(match = Match.CHECKED)), true))
    }

    @Test fun manualLibraryHintsUseThePackAndFileTogether() {
        val pack = TorBoxItem(1, "Ghosts 2019", listOf(TorBoxFile(1, "Ghosts.S01E01.mkv", 10)))
        assertTrue(libraryMatches(us, listOf(pack), 0).isEmpty())
        assertEquals(Match.CHECKED, libraryMatches(uk, listOf(pack), 0).single().match)
    }
}
