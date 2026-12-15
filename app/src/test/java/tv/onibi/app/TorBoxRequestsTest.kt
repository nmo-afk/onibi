package tv.onibi.app

import android.content.Context
import android.net.Uri
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class TorBoxRequestsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var now = 12_000L
    private fun client() = TorBoxRequests(context) { now }

    @Before fun clearTestData() {
        context.getSharedPreferences("torbox_requests", 0).edit().clear().commit()
    }

    @Test fun retryAfterSurvivesReopeningAndNeverSchedulesMoreCalls() {
        var calls = 0
        val request = client()
        assertThrows(TorBoxCooldown::class.java) {
            request.execute {
                calls++
                OnibiHttp.Response(429, "non-JSON", retryAfterSeconds = 180)
            }
        }
        now += 179_999L
        assertThrows(TorBoxCooldown::class.java) {
            client().execute { calls++; OnibiHttp.Response(200, "") }
        }
        assertEquals(1, calls)
        now++
        assertEquals(200, client().execute { calls++; OnibiHttp.Response(200, "") }.code)
        assertEquals(2, calls)
    }

    @Test fun first429WithoutHeaderBlocksQueuedCallFromAnotherScreen() {
        val pool = Executors.newFixedThreadPool(2)
        val calls = AtomicInteger()
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstClient = client()
        val secondClient = client()
        try {
            val first = pool.submit<Boolean> {
                runCatching {
                    firstClient.execute {
                        calls.incrementAndGet()
                        inside.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        OnibiHttp.Response(429, "")
                    }
                }.exceptionOrNull() is TorBoxCooldown
            }
            assertTrue(inside.await(5, TimeUnit.SECONDS))
            val second = pool.submit<Boolean> {
                runCatching {
                    secondClient.execute { calls.incrementAndGet(); OnibiHttp.Response(200, "") }
                }.exceptionOrNull() is TorBoxCooldown
            }
            release.countDown()
            assertTrue(first.get(5, TimeUnit.SECONDS))
            assertTrue(second.get(5, TimeUnit.SECONDS))
            assertEquals(1, calls.get())
            now += 59_999L
            assertThrows(TorBoxCooldown::class.java) { firstClient.execute { error("Too soon") } }
            now++
            assertEquals(200, secondClient.execute { OnibiHttp.Response(200, "") }.code)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @OptIn(UnstableApi::class)
    @Test fun mediaRateLimitStopsRetriesAndSourceSwitching() {
        val spec = DataSpec(Uri.parse("https://example.invalid/video"))
        val cause = HttpDataSource.InvalidResponseCodeException(429, "Too many requests", null,
            emptyMap(), spec, byteArrayOf())
        val failure = LoadErrorHandlingPolicy.LoadErrorInfo(LoadEventInfo(1L, spec, 0L),
            MediaLoadData(C.DATA_TYPE_MEDIA), IOException(cause), 1)
        assertEquals(C.TIME_UNSET, PlaybackLoadPolicy.getRetryDelayMsFor(failure))
        assertNull(PlaybackLoadPolicy.getFallbackSelectionFor(
            LoadErrorHandlingPolicy.FallbackOptions(2, 0, 2, 0), failure))
        val issue = PlaybackIssue.classify(0, PlaybackLoadPolicy.status(failure.exception))
        assertEquals(PlaybackIssue.RATE_LIMITED, issue)
        assertFalse(issue.canRetryNow)
        assertFalse(shouldSwitch(true, false, issue))
        assertTrue(PlaybackIssue.classify(0, 503).canRetryNow)
    }

    @Test fun freshInstallStartsWithFallbackOffButHonoursExplicitChoice() {
        val prefs = context.getSharedPreferences("onibi_settings", 0)
        prefs.edit().clear().commit()
        val screen = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        val root = screen.get().window.decorView
        fun button() = root.findViewWithTag<TextView>("autoplay_fallback")
        assertTrue(button().text.toString().contains("Off", ignoreCase = true))
        button().performClick()
        assertTrue(prefs.getBoolean("autoplay_fallback", false))
        assertTrue(button().text.toString().contains("On", ignoreCase = true))
        screen.pause().stop().destroy()
    }
}
