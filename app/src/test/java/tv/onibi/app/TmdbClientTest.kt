package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbClientTest {
    @Test
    fun unavailableServerDoesNotExposeTheUpstreamErrorOrClaimSupport() {
        val client = TestStore().client(backendUrl = BACKEND) { _, headers ->
            assertTrue(headers.isEmpty())
            OnibiHttp.Response(503, """{"error":"private diagnostic"}""")
        }
        assertFalse(client.supportsFilters())
        val failure = runCatching { client.verify() }.exceptionOrNull()
        assertTrue(failure is ServiceError)
        assertTrue(failure?.message.orEmpty().contains("on this device"))
        assertFalse(failure?.message.orEmpty().contains("private diagnostic"))
    }

    @Test
    fun connectionVerifiesBeforeReplacingTheSavedToken() {
        val store = TestStore()
        val attemptedUrls = mutableListOf<String>()
        val client = store.client { url, headers ->
            attemptedUrls += url
            when (headers["Authorization"]) {
                "Bearer connection-fixture" -> response(IMAGE_CONFIG)
                else -> OnibiHttp.Response(401, """{"status_message":"Do not surface this body"}""")
            }
        }
        assertFalse(client.connected)

        client.connect(" connection-fixture ")
        assertEquals("connection-fixture", store.token)
        assertTrue(client.connected)
        val connectedKey = client.connectionKey()
        assertNotEquals(store.token, connectedKey)
        client.verify()

        val error = assertThrows(ServiceError::class.java) { client.connect("rejected-fixture") }
        assertFalse(error.message.orEmpty().contains("Do not surface"))
        assertEquals(connectedKey, client.connectionKey())
        assertEquals(List(3) { "$API/configuration" }, attemptedUrls)

        client.disconnect()
        assertNull(store.token)
        assertNull(client.connectionKey())
        assertNull(client.title(42, null, false))
    }

    @Test
    fun imdbFallbackKeepsTheRequestedTypeAndReusesTheEnrichedDetails() {
        val store = TestStore()
        val calls = mutableListOf<String>()
        val request: (String, Map<String, String>) -> OnibiHttp.Response = { url, headers ->
            assertEquals("Bearer series-fixture", headers["Authorization"])
            calls += url
            when (url) {
                "$API/configuration" -> response(IMAGE_CONFIG)
                "$API/find/tt1234567?external_source=imdb_id" -> response(
                    """{"movie_results":[{"id":15}],"tv_results":[{"id":72}]}"""
                )
                "$API/tv/72?append_to_response=external_ids" -> response(
                    """
                    {
                      "id":72, "name":"Fixture series", "first_air_date":"2024-02-14",
                      "overview":"Fixture story", "vote_average":8.4, "vote_count":9,
                      "external_ids":{"imdb_id":"tt1234567"}, "genres":[{"name":"Drama"}],
                      "poster_path":"/cover.png", "backdrop_path":"https://example.invalid/unsafe.png"
                    }
                    """.trimIndent()
                )
                else -> error("Unexpected fixture request")
            }
        }
        val client = store.client(request = request)
        client.connect("series-fixture")

        val title = client.title(null, "tt1234567", true)
        assertEquals(
            TmdbTitle(72, "Fixture series", "Fixture story", "2024", 8.4, "tt1234567",
                "https://image.tmdb.org/t/p/w342/cover.png", null, listOf("Drama")),
            title
        )
        assertEquals(title, store.client(request = request).title(72, "tt1234567", true))
        assertEquals(3, calls.size)
        client.disconnect()
    }

    @Test
    fun movieSearchEscapesTheQueryAndReturnsAtMostTwentyTitles() {
        val store = TestStore()
        val client = store.client { url, _ ->
            if (url == "$API/configuration") {
                response(IMAGE_CONFIG)
            } else {
                assertEquals("$API/search/movie?query=A%20%26%20B&include_adult=false", url)
                val titles = JSONArray()
                repeat(25) { index ->
                    titles.put(JSONObject().put("id", index + 1).put("title", "Film $index").put("vote_count", 0))
                }
                response(JSONObject().put("results", titles).toString())
            }
        }
        client.connect("search-fixture")
        val titles = client.search(" A & B ", false)
        assertEquals(20, titles.size)
        assertEquals("Film 0", titles[0].title)
        assertNull(titles[0].rating)
        client.disconnect()
    }

    @Test
    fun backendVerifiesAndEnrichesTmdbIdsWithoutSendingCredentialsOrRequiringConfiguration() {
        val calls = mutableListOf<String>()
        val client = TestStore().client(backendUrl = BACKEND) { url, headers ->
            assertTrue(headers.isEmpty())
            calls += url
            when (url) {
                "$BACKEND?path=%2Fmovie%2F550" -> response(
                    """{"id":550,"title":"Verification movie"}"""
                )
                "$BACKEND?path=%2Ftv%2F87&append_to_response=external_ids" -> response(
                    """{"id":87,"name":"Backend series","poster_path":"/poster.jpg","backdrop_path":"/scene.jpg"}"""
                )
                else -> error("Unexpected backend request")
            }
        }
        assertTrue(client.connected)
        assertTrue(client.usingBackend)
        client.verify()

        val title = client.title(87, null, true) ?: error("Expected backend detail")
        assertEquals("https://image.tmdb.org/t/p/w342/poster.jpg", title.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/scene.jpg", title.backdropUrl)
        assertNull(client.title(null, "tt1234567", true))
        assertEquals(2, calls.size)
    }

    @Test
    fun manuallySavedTokenTakesPrecedenceAndClearingItRestoresBackend() {
        val store = TestStore()
        val client = store.client(backendUrl = BACKEND) { url, headers ->
            when (url) {
                "$API/configuration" -> {
                    assertEquals("Bearer manual-fixture", headers["Authorization"])
                    response(IMAGE_CONFIG)
                }
                "$API/movie/144?append_to_response=external_ids" -> {
                    assertEquals("Bearer manual-fixture", headers["Authorization"])
                    response("""{"id":144,"title":"Direct movie"}""")
                }
                "$BACKEND?path=%2Fmovie%2F144&append_to_response=external_ids" -> {
                    assertTrue(headers.isEmpty())
                    response("""{"id":144,"title":"Backend movie"}""")
                }
                else -> error("Unexpected fixture request")
            }
        }
        val backendKey = client.connectionKey()
        assertEquals("Backend movie", client.title(144, null, false)?.title)

        client.connect("manual-fixture")
        assertFalse(client.usingBackend)
        assertNotEquals(backendKey, client.connectionKey())
        assertEquals("Direct movie", client.title(144, null, false)?.title)

        client.disconnect()
        assertTrue(client.usingBackend)
        assertEquals(backendKey, client.connectionKey())
        assertEquals("Backend movie", client.title(144, null, false)?.title)
    }

    @Test
    fun backendSearchUsesMultiSearchAndFiltersPeopleOtherMediaAndAdultResults() {
        val client = TestStore().client(backendUrl = BACKEND) { url, headers ->
            assertEquals("$BACKEND?path=%2Fsearch%2Fmulti&query=Film%20%26%20TV", url)
            assertTrue(headers.isEmpty())
            response(
                """
                {"results":[
                  {"id":1,"media_type":"person","name":"A person"},
                  {"id":2,"media_type":"movie","title":"A film"},
                  {"id":3,"media_type":"tv","adult":true,"name":"Filtered series"},
                  {"id":4,"media_type":"tv","adult":false,"name":"Matched series"}
                ]}
                """.trimIndent()
            )
        }
        val titles = client.search("Film & TV", true)
        assertEquals(listOf("Matched series"), titles.map { it.title })
    }

    @Test
    fun backendRefusesNonHttpsUnexpectedPathsAndUrlsWithCredentials() {
        val invalidUrls = listOf(
            "http://metadata.example/api/tmdb",
            "https://metadata.example:444/api/tmdb",
            "https://metadata.example/other",
            "https://name@metadata.example/api/tmdb",
            "https://metadata.example/api/tmdb?path=x",
            "https://metadata.example/api/tmdb#fragment"
        )
        for (url in invalidUrls) {
            val client = TestStore().client(backendUrl = url) { _, _ -> error("Unexpected request") }
            assertFalse(client.connected)
            assertFalse(client.usingBackend)
            assertNull(client.connectionKey())
            assertThrows(ServiceError::class.java, client::verify)
        }
    }

    private class TestStore(var token: String? = null) {
        fun client(
            backendUrl: String = "",
            request: (String, Map<String, String>) -> OnibiHttp.Response
        ) = TmdbClient({ token }, { token = it }, request, backendUrl)
    }

    private companion object {
        const val API = "https://api.themoviedb.org/3"
        const val BACKEND = "https://metadata.example/api/tmdb"
        const val IMAGE_CONFIG = """{"images":{"secure_base_url":"https://image.tmdb.org/t/p/","poster_sizes":["w185","w342"],"backdrop_sizes":["w300","w780"]}}"""

        fun response(body: String) = OnibiHttp.Response(200, body)
    }
}
