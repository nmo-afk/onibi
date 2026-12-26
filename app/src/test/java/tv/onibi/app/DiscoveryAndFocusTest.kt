package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiscoveryAndFocusTest {
    private val backend = "https://example.org/api/tmdb"
    private fun client(response: (String) -> String) = TmdbClient({ null }, {}, { url, headers ->
        assertTrue(headers.isEmpty())
        OnibiHttp.Response(200, response(url))
    }, backend)

    @Test fun publicShelvesNeedNoAccountAndKeepArtAfterCardFour() {
        val movies = (1..20).joinToString(",") {
            """{"id":$it,"title":"Movie $it","poster_path":"/p$it.jpg","backdrop_path":"/b$it.jpg","genre_ids":[18]}"""
        }
        val data = client {
            assertEquals("$backend?path=%2Ftrending%2Fmovie%2Fweek", it)
            """{"results":[$movies]}"""
        }.discovery(isTv = false, trending = true).map { discoveryItem(it, false) }
        assertEquals(20, data.size)
        assertEquals("https://image.tmdb.org/t/p/w342/p20.jpg", data.last().posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/b20.jpg", data.last().backdropUrl)
        assertEquals("tmdb:MOVIE:20", data.last().id)
        assertEquals(listOf("Drama"), data.last().tags)
    }

    @Test fun typeAdultDuplicateAndInvalidImagesAreFiltered() {
        val result = client {
            assertEquals("$backend?path=%2Fdiscover%2Ftv&sort_by=popularity.desc&page=1", it)
            """{"results":[{"id":7,"name":"Valid","poster_path":"https://foreign.example/art.jpg"},
               {"id":7,"name":"Duplicate"},{"id":8,"adult":true,"name":"Excluded"},
               {"id":9,"media_type":"movie","name":"Wrong"},{"id":0,"name":"Missing ID"}]}"""
        }.discovery(isTv = true, trending = false)
        assertEquals("Valid", result.single().title)
        assertNull(result.single().posterUrl)
    }

    @Test fun connectedRowsNeverMixInDemoTitles() {
        val section = DemoCatalog.sections.first()
        val shelf = ConnectedShelves(rows = mapOf("TV Shows Watchlist" to emptyList()))
        assertNull(shelf.homeRow(section.rows.first { it.title == "TV Shows Recommended" }))
        val watchlist=section.rows.first { it.title=="TV Shows Watchlist" }
        assertNull(shelf.homeRow(watchlist)) // Empty rows are hidden on the streaming home.
        val item=watchlist.items.first().copy(id="connected",fromAccount=true)
        val populated=ConnectedShelves(rows=mapOf(watchlist.title to listOf(item)))
        assertEquals(listOf(item),populated.homeRow(watchlist)?.items)
        assertEquals(ItemKind.SEARCH, shelf.homeRow(section.rows.last())!!.items.single().kind)
    }

    @Test fun episodeLookupChecksSeriesSeasonAndNumber() {
        val client = client {
            when (it) {
                "$backend?path=%2Ftv%2F10" -> """{"id":10,"seasons":[{"season_number":0},{"season_number":2}]}"""
                "$backend?path=%2Ftv%2F10%2Fseason%2F2" -> """{"season_number":2,"episodes":[
                    {"show_id":10,"season_number":2,"episode_number":3,"name":"Episode three"},
                    {"show_id":11,"season_number":2,"episode_number":3},
                    {"show_id":10,"season_number":1,"episode_number":4},
                    {"show_id":10,"season_number":2,"episode_number":0}]}"""
                else -> error("Unexpected lookup")
            }
        }
        assertEquals(listOf(2, 0), client.seasons(10))
        val episode = client.episodes(10, PlaybackTitle("Show", "", "tt1234567"), 2).single()
        assertEquals("tt1234567:2:3", episode.providerId)
        assertEquals("Episode three", episode.title)
    }

    @Test fun restoreByKeyThenColumnThenNearestPopulatedRow() {
        val saved = ShelfFocus("original", 1, 3)
        assertEquals("original", saved.resolve(listOf(listOf("first"), listOf("original","next"))))
        assertEquals("last", saved.resolve(listOf(listOf("first"), listOf("one", "last"))))
        assertEquals("nearest", saved.resolve(listOf(emptyList(), emptyList(), listOf("nearest"))))
        assertNull(saved.resolve(emptyList()))
    }
}
