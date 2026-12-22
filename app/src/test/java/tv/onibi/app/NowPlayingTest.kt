package tv.onibi.app

import android.content.Context
import android.content.Intent
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Bookmark-only fixtures. Never open a media source or contact a service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class NowPlayingTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private fun bookmark(token: String): PausedPlayback {
        val request=Intent().putExtra("play_token",token).putExtra(PreviewActivity.EXTRA_LIVE,true)
        return PausedPlayback(request,PlaybackOwner(app,request,false,null),false,null,"Station","",
            0,0,0,false,false,0,false,null,SubtitleAccess(),PlaybackStats(0),0,null,null,-1)
    }

    @After fun release() {
        NowPlaying.stop()
    }

    @Test fun staleLaunchCannotTakeOrReleaseTheCurrentSelection() {
        val one=PlaySession.claim("https://one.invalid/")
        val two=PlaySession.claim("https://two.invalid/")
        val old=bookmark(one)
        val current=bookmark(two)
        NowPlaying.park(app,old)
        NowPlaying.park(app,current)
        assertNull(PlaySession.read(one))
        assertNull(NowPlaying.take(app,old.id))
        assertEquals(current.id,NowPlaying.summary?.id)
        assertSame(current,NowPlaying.take(app,current.id))
        assertNull(NowPlaying.take(app,current.id))
        assertNull(NowPlaying.summary)
        assertNotNull(PlaySession.read(two))
        PlaySession.release(two)
    }

    @Test fun discardInvalidatesBothShortcutAndToken() {
        val token=PlaySession.claim("https://example.invalid/")
        val item=bookmark(token)
        NowPlaying.park(app,item)
        NowPlaying.onLowMemory()
        assertNull(PlaySession.read(token))
        assertNull(NowPlaying.take(app,item.id))
    }
}
