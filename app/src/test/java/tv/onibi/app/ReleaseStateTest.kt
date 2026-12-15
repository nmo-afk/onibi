package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class ReleaseStateTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val show = PlaybackTitle("Example","","tt1234567",tmdbId=33)
    private val first = PlaybackTitle("Return","Example  ·  S2 E13",show.imdbId,2,13,tmdbId=33,released=true)

    @Test fun partTwoKeepsItsCanonicalTraktCoordinate() {
        val binding = AnimeBinding(77,show,2,13,12,true)
        val part = requireNotNull(binding.map(first))
        assertNull(binding.map(first.copy(episode=12)))
        assertNull(binding.map(first.copy(episode=25)))
        assertEquals("tt1234567:2:13",part.providerId)
        assertEquals("tt1234567:1:1",part.lookupId)
        binding.save(context)
        assertTrue(AnimeBinding.permits(context,part))
        assertFalse(AnimeBinding.permits(context,part.copy(lookupEpisode=2)))
        assertEquals(part,part.encodeTitle().decodeTitle())
        AnimeBinding.remove(context,77)
        assertFalse(AnimeBinding.permits(context,part))
        val store = LocalProgress(context)
        store.save(part,50_000,100_000)
        assertNull(store.read(part))
    }

    @Test fun newerCheckpointsWinAndAnUnreleasedEpisodeIsNotOffered() {
        val store = LocalProgress(context)
        val paused = first.copy(progressPercent=30.0,updatedAt=10)
        store.importRemote(paused)
        assertEquals(30.0,store.resume(paused.copy(progressPercent=15.0,updatedAt=9)))
        assertEquals(75.0,store.resume(paused.copy(progressPercent=75.0,updatedAt=11)))
        store.importRemote(first.copy(updatedAt=12),true)
        assertNull(store.resume(paused))
        val next = first.copy(episode=14)
        store.remember(listOf(first,next.copy(released=false)))
        assertNull(store.nextAfter(first))
        store.remember(listOf(first,next))
        assertEquals(next,store.nextAfter(first))
        assertNull(LocalProgress(context,"another-login").read(first))
    }

    @Test fun stableHomeSlotsSurviveHidingAndMoving() {
        val section = DemoCatalog.sections.first()
        val layout = HomeLayout(context)
        layout.reset(section.id)
        val original = layout.rows(section)
        val key = original[1].title
        layout.move(section,key,-1)
        assertEquals(key,layout.rows(section).first().title)
        layout.toggle(section.id,key)
        assertFalse(layout.rows(section).any { it.title==key })
        layout.reset(section.id)
        assertEquals(original,layout.rows(section))
    }
}
