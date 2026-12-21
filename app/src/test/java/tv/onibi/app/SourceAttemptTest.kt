package tv.onibi.app

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class SourceAttemptTest {
    private fun stream(n: Int) = StreamChoice("test", "$n", n, "https://media.example/$n", null,match=Match.CHECKED)
    private val title = PlaybackTitle("Movie", "", "tt1234567")

    @Test fun returnsFastProviderWhileSlowOneWaitsAndFiltersDuplicates() {
        val release = CountDownLatch(1)
        val providers = listOf("slow", "broken", "fast").map { SourceProvider(it, it, "", true) }
        val batches = mutableListOf<List<StreamChoice>>()
        val sources = StreamSources(providers) { provider, _ ->
            when (provider.id) {
                "slow" -> {
                    check(release.await(3, TimeUnit.SECONDS))
                    listOf(stream(720), stream(480))
                }
                "broken" -> error("offline")
                else -> listOf(stream(720), stream(2160), stream(1080))
            }
        }
        val actual = sources.search(title, 1080) {
            batches.add(it)
            release.countDown()
        }
        assertEquals(listOf(listOf(stream(1080), stream(720)), listOf(stream(480))), batches)
        assertEquals(batches.flatten(), actual)
    }

    @Test fun unavailableTorBoxAndAliasesDoNotConsumeRetries() {
        val choices = listOf(StreamChoice("test", "magnet", null, null, "magnet:?xt=abc"),
            stream(1), stream(1).copy(provider = "alias")) + (2..6).map(::stream)
        val plan = SourceAttempt(true)
        for (i in 1..4) assertEquals(stream(i), plan.next(choices, false))
        assertNull(plan.next(choices, false))
        val single = SourceAttempt(false)
        assertEquals(stream(1), single.next(choices, false))
        assertNull(single.next(choices, false))
    }

    @Test fun onlySwitchAutomaticallyBeforeFirstFrameOnPermanentError() {
        assertTrue(shouldSwitch(true, false, PlaybackIssue.UNSUPPORTED))
        assertFalse(shouldSwitch(true, true, PlaybackIssue.UNSUPPORTED))
        assertFalse(shouldSwitch(false, false, PlaybackIssue.EXPIRED))
        assertFalse(shouldSwitch(true, false, PlaybackIssue.NETWORK))
    }

    @Test fun handlesSignedHlsAndHintedUrls() {
        assertTrue(isHls("https://cdn.example/path.M3U8?token=x", null))
        assertFalse(isHls("https://cdn.example/path?name=foo.m3u8", null))
        val json = """{"streams":[{"url":"https://cdn.example/play","mimeType":"application/vnd.apple.mpegurl"}]}"""
        assertTrue(StreamSources.parse("test", json).single().hls)
    }

    @Test fun skipUnknownDurationAndClearFinishedProgress() {
        assertNull(resumePoint(50_000, -1))
        assertEquals(50f, resumePoint(50_000, 100_000))
        assertEquals(0f, resumePoint(99_000, 100_000))
    }

    @Test fun libraryRequiresCorrectEpisodeAndSkipsSamplesAndHighResFiles() {
        val show = PlaybackTitle("Pilot", "The Show  ·  S1 E1", "tt1234567", 1, 1)
        val pack = TorBoxItem(21, "The.Show.S01", listOf(
            TorBoxFile(11, "The.Show.S01E01.sample.mkv", 2),
            TorBoxFile(12, "The.Show.S01E01.2160p.mkv", 200),
            TorBoxFile(13, "The.Show.S01E02.720p.mkv", 100),
            TorBoxFile(14, "The.Show.S01E01.720p.mkv", 100)
        ))
        assertEquals(21L to 14L, libraryMatches(show, listOf(pack), 1080).single().libraryFile)
        assertTrue(libraryMatches(show.copy(subtitle = "Other  ·  S1 E1"), listOf(pack), 0).isEmpty())
    }

    @Test fun personalRowsExcludeWatchedAndPreserveGenericLabelsWhenSparse() {
        val seen = Watched(1, "A", setOf("Drama", "Comedy"))
        val items = (1..4).map { MediaItem("$it", "Film $it", "", "", ItemKind.MOVIE,
            if (it == 4) listOf("Drama", "Comedy") else listOf("Drama"), tmdbId = it) }
        val row = MediaRow("Popular", RowStyle.POSTER, items)
        assertEquals(row, personalised(row, emptyList()))
        val ranked = personalised(row, listOf(seen))
        assertEquals(listOf(4, 2, 3), ranked.items.map { it.tmdbId })
        assertEquals("Because you watched A", ranked.title)
        val short = row.copy(items = items.take(2))
        assertEquals(short, personalised(short, listOf(seen)))
    }
}
