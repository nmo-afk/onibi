package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSourcesTest {
    @Test
    fun torBoxAcceptsTheDeviceGrantTokenFormats() {
        assertEquals("fixture", TorBoxClient.deviceToken(JSONObject().put("auth_token", "fixture")))
        assertEquals("fixture", TorBoxClient.deviceToken("fixture"))
        assertNull(TorBoxClient.deviceToken(JSONObject().put("auth_token", JSONObject.NULL)))
    }

    @Test
    fun providerStreamsDistinguishHttpsAndCachedTorBoxCandidates() {
        val hash = "a".repeat(40)
        val body = """
            {
              "streams": [
                {"name": "4K", "title": "Feature", "url": "https://media.example/title.m3u8"},
                {"title": "1080p episode", "infoHash": "$hash"},
                {"title": "insecure", "url": "http://media.example/title.m3u8"},
                {"title": "invalid", "infoHash": "wrong"},
                {"title": "external browser only", "externalUrl": "https://media.example/"}
              ]
            }
        """.trimIndent()

        val found = StreamSources.parse("Example", body)
        assertEquals(2, found.size)
        assertEquals(2160, found[0].resolution)
        assertEquals("https://media.example/title.m3u8", found[0].url)
        assertNull(found[0].magnet)
        assertEquals(1080, found[1].resolution)
        assertEquals("magnet:?xt=urn:btih:$hash", found[1].magnet)
    }

    @Test
    fun torBoxFileSelectionUsesEpisodeAndAvoidsSamples() {
        val files = listOf(
            TorBoxFile(10, "Show.S01E020.mkv", 60),
            TorBoxFile(11, "Show.S01E02.sample.mkv", 9),
            TorBoxFile(21, "Show.S01E02.mkv", 48),
            TorBoxFile(44, "Show.S01E03.mkv", 52)
        )
        assertEquals(21L, TorBoxClient.chooseFile(files, 1, 2)?.id)
        assertEquals(10L, TorBoxClient.chooseFile(files, null, null)?.id)
        assertNull(TorBoxClient.chooseFile(files, 1, 9))
    }

    @Test
    fun providerEpisodeIdsIncludeSeasonAndEpisode() {
        val title = PlaybackTitle("Episode", "Show", "tt1234567", 2, 5)
        assertEquals("series", title.providerType)
        assertEquals("tt1234567:2:5", title.providerId)
    }

    @Test
    fun xtreamNormalisesTheServerAndEncodesLoginForTheProvider() {
        val account = XtreamAccount.create("https://iptv.example/test/player_api.php", "a user", "a/b?")
            .withFormats(listOf("m3u8", "ts"))
        assertEquals("https://iptv.example/test", account.base)
        assertFalse(account.cleartext)
        assertEquals("https://iptv.example/test/live/a%20user/a%2Fb%3F/12.m3u8", account.playbackUrl("12"))
        assertTrue(account.apiUrl("get_live_categories").startsWith("https://iptv.example/test/player_api.php?"))
        assertEquals("Evening News", XtreamClient.decodeEpgTitle("RXZlbmluZyBOZXdz"))
    }
}
