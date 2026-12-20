package tv.onibi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoCatalogTest {
    @Test
    fun savedWidgetsAreInTheirOriginalSectionsAndOrder() {
        val expected = linkedMapOf(
            "tv" to listOf(
                "Networks", "TV Shows Recommended", "Random Because You Watched TV Shows", "Genres",
                "In Progress Episodes", "Next Episodes", "In Progress", "TV Shows Watchlist", "Search TV Shows"
            ),
            "movies" to listOf(
                "Trending Recent", "Providers", "Movies Recommended", "Genres",
                "Random Because You Watched Movies", "In Progress", "Movies Watchlist", "Search Movies"
            ),
            "anime-otaku" to listOf(
                "Airing This Season", "Next Up", "Current", "Rewatching", "Plan to Watch", "Genres & Tags"
            ),
            "anime-lists" to listOf("Anime Trending","Anime In Progress Episodes","Anime Next Episodes",
                "Anime Watchlist","Anime Genres","Anime Most Watched","Search Anime")
        )
        val actual = DemoCatalog.sections.associate { it.id to it.rows.map(MediaRow::title) }
        assertEquals(expected.keys.toList(), actual.keys.toList())
        assertEquals(expected, actual)
        assertEquals(
            listOf("Trakt Trending Recent", "Trakt Top 10 Box Office", "Trending This Year", "Anime Trending"),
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
