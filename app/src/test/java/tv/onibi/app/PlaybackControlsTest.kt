package tv.onibi.app

import androidx.media3.common.PlaybackException
import org.junit.Assert.*
import org.junit.Test

class PlaybackControlsTest {
    @Test fun onlyParkVerifiedPlaybackAfterTheFirstPicture() {
        val ready=androidx.media3.common.Player.STATE_READY
        assertTrue(canParkPlayback(true,false,false,ready))
        assertTrue(canParkPlayback(true,false,false,androidx.media3.common.Player.STATE_BUFFERING))
        assertFalse(canParkPlayback(false,false,false,ready))
        assertFalse(canParkPlayback(true,true,false,ready))
        assertFalse(canParkPlayback(true,false,true,ready))
        assertFalse(canParkPlayback(true,false,false,androidx.media3.common.Player.STATE_ENDED))
        assertFalse(canParkPlayback(true,false,false,androidx.media3.common.Player.STATE_IDLE))
    }

    @Test fun sourceSwitchRespectsResumeThreshold() {
        assertNull(switchPosition(Double.NaN))
        assertNull(switchPosition(0.0))
        assertEquals(35.0,switchPosition(35.0))
        assertNull(switchPosition(95.0))
    }

    @Test fun holdIsThrottledButNewPressIsImmediate() {
        val steps = SeekSteps()
        fun press(ms: Long, held: Boolean, forward: Boolean = true, pos: Long = 3_000) =
            steps.position(ms, held, forward, pos, 60_000, true, false, false)
        assertEquals(13_000L, press(0, false))
        assertNull(press(150, true))
        assertEquals(13_000L, press(280, true))
        assertEquals(0L, press(300, false, forward = false))
        assertEquals(60_000L, press(330, false, pos = 59_000))
    }

    @Test fun liveAndUnknownTimelinesNeverSeek() {
        val steps = SeekSteps()
        assertNull(steps.position(0, false, true, 0, 60_000, true, true, false))
        assertNull(steps.position(0, false, true, 0, -1, true, false, false))
        assertNull(steps.position(0, false, true, 0, 60_000, false, false, false))
        assertEquals(2_000L, steps.position(0, false, true, 0, 6_000, true, false, true))
    }

    @Test fun timeIncludesHoursWhenNeeded() {
        assertEquals("0:00", playbackTime(-10))
        assertEquals("2:04", playbackTime(124_999))
        assertEquals("1:02:03", playbackTime(3_723_000))
    }

    @Test fun retryOnlyAppliesToTransientErrors() {
        fun issue(code: Int) = PlaybackIssue.classify(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, code)
        assertEquals(PlaybackIssue.EXPIRED, issue(403))
        assertFalse(issue(404).transient)
        assertTrue(issue(429).transient)
        assertTrue(issue(503).transient)
        assertTrue(PlaybackIssue.classify(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null).transient)
        assertFalse(PlaybackIssue.classify(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, null).transient)
    }

    @Test fun stallsExcludeInitialBufferingPauseAndSeek() {
        val stats = PlaybackStats(100)
        stats.state(false, true, true)
        stats.firstFrame(450)
        stats.firstFrame(500)
        stats.state(true, false, true)
        stats.seek()
        stats.state(false, true, true)
        stats.state(true, false, true)
        stats.state(false, true, false)
        assertEquals(0, stats.stalls)
        stats.state(true, false, true)
        repeat(3) { stats.state(false, true, true) }
        assertEquals(1, stats.stalls)
        assertEquals(350L, stats.firstFrameMs)
    }
}
