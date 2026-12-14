package tv.onibi.app

import com.google.zxing.qrcode.decoder.Decoder
import org.junit.Assert.*
import org.junit.Test

class BrowsingTest {
    private val poster = "https://image.tmdb.org/t/p/w342/a.jpg"
    private val scene = "https://image.tmdb.org/t/p/w780/b.jpg"
    private val item = MediaItem("movie:4", "A film", "", "", ItemKind.MOVIE,
        posterUrl = poster, backdropUrl = scene)

    @Test fun anchorShowsOnePreviousCardAndStopsAtTheLastWindow() {
        assertEquals(0, shelfOffset(0, 160, 3200, 850))
        assertEquals(0, shelfOffset(160, 160, 3200, 850))
        assertEquals(800, shelfOffset(960, 160, 3200, 850))
        assertEquals(2350, shelfOffset(3040, 160, 3200, 850))
        assertEquals(0, shelfOffset(320, 160, 480, 850))
        assertEquals(720, shelfOffset(720, 240, 2400, 240))
    }

    @Test fun everyCardRemainsVisibleAcrossDifferentShelfShapes() {
        for (step in listOf(158, 171, 246)) for (count in 1..24) {
            for (width in listOf(300, 600, 880, 1220)) for (i in 0 until count) {
                val x = i * step - shelfOffset(i * step, step, count * step, width)
                assertTrue(x >= 0 && x + step <= width)
            }
        }
    }

    @Test fun browseModeCanOverrideDeviceDefaults() {
        assertTrue(BrowseMode.AUTO.light(false, 1800, 256))
        assertTrue(BrowseMode.AUTO.light(true, 4096, 512))
        assertTrue(BrowseMode.AUTO.light(false, 4096, 96))
        assertFalse(BrowseMode.AUTO.light(false, 4096, 256))
        assertTrue(BrowseMode.LIGHT.light(false, 4096, 512))
        assertFalse(BrowseMode.FULL.light(true, 1000, 64))
    }

    @Test fun aheadRespectsTheDirectionAndSkipsAbsentRows() {
        val sizes = listOf(6, 0, 0, 2)
        assertEquals(listOf(0 to 4, 0 to 5, 3 to 1), nearbyCards(sizes, 0, 3, 1))
        assertEquals(listOf(0 to 0, 3 to 1), nearbyCards(sizes, 0, 1, -1))
        assertTrue(nearbyCards(sizes, 3, 1, 1).isEmpty())
        assertTrue(nearbyCards(sizes, 1, 0, 1).isEmpty())
    }

    @Test fun artworkTriesTheOtherOrientationWithoutDuplicateRequests() {
        fun choices(entry: MediaItem, wide: Boolean) = Artwork.forItem(entry, wide).choices.map { it.toString() }
        assertEquals(listOf(scene, poster), choices(item, true))
        assertEquals(listOf(poster, scene), choices(item, false))
        assertEquals(listOf(poster), choices(item.copy(backdropUrl = poster), true))
        assertEquals(listOf(poster), choices(item.copy(backdropUrl = null), true))
        assertEquals(listOf(scene), choices(item.copy(posterUrl = "https://example.org/test.jpg"), false))
        assertTrue(choices(item.copy(posterUrl = null, backdropUrl = null), true).isEmpty())
    }

    @Test fun aFallbackCannotExpandTheTrustedImageHosts() {
        val url = "https://s4.anilist.co/file/anilistcdn/media/anime/cover/large/image.jpg"
        assertNotNull(Artwork.address(url))
        listOf("http://image.tmdb.org/t/p/scene.png", "https://image.tmdb.org.evil.test/t/p/z.jpg",
            "https://image.tmdb.org/t/p/../escape.jpg", "$poster?token=x", "$scene#fragment",
            "https://other@image.tmdb.org/t/p/a.png", "https://s4.anilist.co/file/a.png",
            "https://image.tmdb.org:9090/t/p/a.png", "https://image.tmdb.org/t/p/%2e/file.jpg"
        ).forEach { assertNull(it, Artwork.address(it)) }
    }

    @Test fun navigationCountersIgnoreIdleWorkAndKeepOnlyRecentFrames() {
        val samples = NavigationFrames(3)
        samples.record(100, 9_000_000)
        samples.press(200)
        samples.record(701, 60_000_000)
        assertTrue(samples.summary().startsWith("Move"))
        samples.press(800)
        listOf(170, 12, 16, 38).forEach { samples.record(810, it * 1_000_000L) }
        assertEquals("3 frames  ·  90% within 38 ms  ·  1 over 33 ms", samples.summary())
        samples.record(815, 33_100_000)
        assertTrue(samples.summary().endsWith("2 over 33 ms"))
        samples.reset()
        samples.record(820, 17_000_000)
        assertTrue(samples.summary().startsWith("Move"))
    }

    @Test fun logosAreOptionalAndOnlyRequestedForDetails() {
        val calls = mutableListOf<String>()
        val client = TmdbClient({ null }, {}, { url, headers ->
            assertTrue(headers.isEmpty())
            calls.add(url)
            val logos = if (url.endsWith("%2Cimages")) ""","images":{"logos":[
                {"file_path":"/japanese.png","iso_639_1":"ja","vote_average":10},
                {"file_path":"/english.png","iso_639_1":"en","aspect_ratio":4},
                {"file_path":"/unsafe.svg","iso_639_1":"en","vote_average":10},
                {"file_path":"https://example.com/evil.png","iso_639_1":"en","vote_average":10}
            ]}""" else ""
            OnibiHttp.Response(200, """{"id":170,"name":"A show","original_language":"ja"$logos}""")
        }, "https://onibi.test/api/tmdb")
        assertNull(client.title(170, null, true)?.logoUrl)
        val result = client.title(170, null, true, includeImages = true)!!
        assertEquals("https://image.tmdb.org/t/p/w500/english.png", result.logoUrl)
        assertEquals(result, client.title(170, null, true, includeImages = true))
        assertEquals(2, calls.size)
        assertNull(item.copy(kind = ItemKind.EPISODE).withTmdbDetails(result).logoUrl)
    }

    @Test fun aBackendThatRejectsLogosCanStillProvidePlaybackIds() {
        val queries = mutableListOf<String>()
        val client = TmdbClient({ null }, {}, { url, _ ->
            queries.add(url.substringAfter("append_to_response="))
            if (url.endsWith("images")) OnibiHttp.Response(400, "")
            else OnibiHttp.Response(200, """{"id":761,"name":"A show","external_ids":{"imdb_id":"tt1234567"}}""")
        }, "https://onibi.test/api/tmdb")
        val title = client.title(761, null, true, includeImages = true)
        assertEquals("tt1234567", title?.imdbId)
        assertNull(title?.logoUrl)
        assertEquals(listOf("external_ids%2Cimages", "external_ids"), queries)
    }

    @Test fun qrContainsOnlyTheExpectedPublicActivationAddress() {
        for (url in listOf("https://trakt.tv/activate", "https://torbox.app/oauth/device")) {
            val code = PairingQr.symbol(url, 220)!!
            // Read the QR back from the rendered pixels using the library's detector.
            val detected = com.google.zxing.qrcode.detector.Detector(code).detect()
            assertEquals(url, Decoder().decode(detected.bits).text)
        }
        listOf("file:///activation", "https://trakt.tv/activate?access_token=private",
            "https://trakt.tv.evil.example/activate", "https://torbox.app/oauth/device/private",
            "https://trakt.tv:9876/activate", "http://trakt.tv/activate").forEach {
            assertNull(PairingQr.page(it))
        }
    }
}
