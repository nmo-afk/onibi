package tv.onibi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoCatalogTest {
    @Test
    fun streamingShelvesStartWithProgressAndKeepOneAnimeSection() {
        val expected = linkedMapOf(
            "tv" to listOf(
                "In Progress Episodes", "Next Episodes", "In Progress",
                "TV Shows Watchlist", "Providers", "Networks", "Genres",
                "TV Shows Recommended", "Random Because You Watched TV Shows", "Search TV Shows"
            ),
            "movies" to listOf(
                "In Progress", "Movies Watchlist", "Trending Recent",
                "Genres", "Providers", "Movies Recommended",
                "Random Because You Watched Movies", "Search Movies"
            ),
            "anime-otaku" to listOf(
                "Anime In Progress Episodes", "Next Up", "Current",
                "Rewatching", "Plan to Watch", "Airing This Season",
                "Anime Trending", "Genres & Tags", "Anime Most Watched",
                "Search Anime"
            ),
        )
        assertEquals("anime-otaku",DemoCatalog.homeId("anime-lists"))
        val actual = DemoCatalog.sections.associate { it.id to it.rows.map(MediaRow::title) }
        assertEquals(expected.keys.toList(), actual.keys.toList())
        assertEquals(expected, actual)
        assertEquals(
            listOf("Trakt Trending Recent", "Trakt Top 10 Box Office", "Trending This Year"),
            DemoCatalog.sections.map(Section::spotlightSource)
        )
    }

    @Test
    fun everyCategoryLinksToPlayableDemoTitles() {
        for (section in DemoCatalog.sections) {
            val items = section.rows.flatMap(MediaRow::items) + section.spotlight
            val playable = items.filter { it.kind in listOf(ItemKind.MOVIE, ItemKind.SHOW, ItemKind.EPISODE) }
            val categories = items.filter { it.kind == ItemKind.CATEGORY }
            assertTrue(section.id, categories.isNotEmpty())
            for (category in categories) {
                assertTrue(category.id, playable.any { media -> media.tags.any(category.tags::contains) })
            }
            assertTrue(section.id, section.rows.all { it.items.isNotEmpty() })
        }
    }

    @Test
    fun guideChannelsHaveStableIdentityAndNowNextListings() {
        val channels = DemoCatalog.channels
        assertEquals(channels.size, channels.map(Channel::id).distinct().size)
        assertEquals(channels.size, channels.map(Channel::number).distinct().size)
        assertTrue(channels.map(Channel::group).distinct().size > 1)
        assertTrue(channels.all { channel ->
            channel.programmes.size >= 2 && channel.programmes.all { it.durationMinutes > 0 }
        })
    }
}
