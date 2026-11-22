package tv.onibi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectedMetadataTest {
    private val metadata = TmdbTitle(
        id = 123,
        title = "Signal at Dusk",
        overview = "The series overview.",
        year = "2026",
        rating = 8.1,
        imdbId = "tt1234567",
        posterUrl = "https://image.tmdb.org/t/p/w342/poster.jpg",
        backdropUrl = "https://image.tmdb.org/t/p/w780/backdrop.jpg",
        genres = listOf("Mystery")
    )

    @Test
    fun traktsEpisodeKeepsItsOwnDescriptionAndPlaybackIdentity() {
        val entry = MediaItem(
            id = "tt9876543:2:8", title = "The quiet shore",
            subtitle = "Signal at Dusk  ·  S2 E8", description = "A clue is found by the shore.",
            kind = ItemKind.EPISODE, imdbId = "tt9876543", season = 2, episode = 8,
            fromAccount = true, progressPercent = 24.5
        )

        val enriched = entry.withTmdbDetails(metadata)

        assertEquals(entry.id, enriched.id)
        assertEquals(entry.title, enriched.title)
        assertEquals(entry.description, enriched.description)
        assertEquals(entry.subtitle, enriched.subtitle)
        assertEquals(entry.imdbId, enriched.imdbId)
        assertEquals(entry.season, enriched.season)
        assertEquals(entry.episode, enriched.episode)
        assertEquals(entry.progressPercent, enriched.progressPercent)
        assertEquals(metadata.backdropUrl, enriched.backdropUrl)
        assertNull(enriched.rating)
    }

    @Test
    fun showGetsEnrichedWithoutChangingItsStableRowIdentity() {
        val entry = MediaItem("tv-fixture", "Signal at Dusk", "", "", ItemKind.SHOW, fromAccount = true)

        val enriched = entry.withTmdbDetails(metadata)

        assertEquals(entry.id, enriched.id)
        assertEquals(ItemKind.SHOW, enriched.kind)
        assertEquals("2026  ·  Mystery", enriched.subtitle)
        assertEquals(metadata.overview, enriched.description)
        assertEquals(metadata.imdbId, enriched.imdbId)
        assertEquals(metadata.posterUrl, enriched.posterUrl)
        assertEquals(metadata.rating, enriched.rating)
        assertEquals(listOf("Mystery"), enriched.tags)
    }
}
