package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class GuideStoreTest {
    private val first = XtreamChannel("1", "One", null)
    private val second = XtreamChannel("2", "Two", null)
    private val match = XtreamProgramme("Liverpool vs Wolves", 900, 1800)

    @Test fun deviceResumeScreenCanOpenWithoutANetworkOrProvider() {
        val context = RuntimeEnvironment.getApplication()
        // Reproduce an empty, offline installation even though the public indexes now default on.
        SourceRegistry(context).pausePublicIndexes()
        val movie = PlaybackTitle("Film", "", "tt1234567")
        LocalProgress(context).save(movie, 50_000, 100_000)
        val request = TitleSourcesActivity.intent(context, movie, manual = true)
        val controller = org.robolectric.Robolectric.buildActivity(TitleSourcesActivity::class.java, request).setup()
        val activity = controller.get()
        val resume = activity.window.decorView.findViewWithTag<android.view.View>("Resume on this device · 50%")
        assertNotNull(resume)
        resume.performClick()
        assertNotNull(activity.window.decorView.findViewWithTag<android.view.View>("setup"))
        controller.pause().stop().destroy()
    }

    @Test fun favouritesKeepOrderGroupAndHiddenChannelsBeyondSqlParameterLimit() {
        val app: android.content.Context=RuntimeEnvironment.getApplication()
        val scope="m3u_starred"
        val saved=app.getSharedPreferences("favourites_$scope",0)
        saved.edit().clear().apply()
        GuideStore(app,scope).use { db ->
            db.replaceChannels { batch ->
                repeat(1050) { i -> batch.add(first.copy(id="$i",groupId="${i%2}"),enabled=i%2==0) }
            }
            saved.edit().putBoolean("1001",true).putBoolean("3",true).putBoolean("6",true).apply()
            assertEquals(listOf("3","1001"),db.favouriteChannels("1").map { it.id })
            assertEquals(listOf("3","6","1001"),db.favouriteChannels().map { it.id })
            saved.edit().apply { repeat(1050) { putBoolean("$it",true) } }.apply()
            assertEquals((0 until 1050).toList(),db.favouriteChannels().map { it.id.toInt() })
            saved.edit().clear().apply()
            db.clear()
        }
    }

    @Test fun cachesByChannelAndExpiresOldListings() {
        GuideStore(RuntimeEnvironment.getApplication()).use { store ->
            store.clear()
            assertEquals(listOf(match), store.listings(first, 1000) { listOf(match) })
            assertEquals(listOf(match), store.listings(first, 1100) { error("should hit cache") })
            assertTrue(store.listings(second, 1100) { emptyList() }.isEmpty())
            assertEquals(listOf(match), store.listings(first, 1601) { error("offline") })
            assertTrue(store.listings(first, 1800) { emptyList() }.isEmpty())
            store.clear()
        }
    }

    @Test fun mergesIdenticalBroadcastsAndSeparatesSessions() {
        val events = GuideWindow.group(sequenceOf(
            first to match, second to match.copy(title = "Liverpool v Wolves HD"),
            first to match.copy(title = "F1 Sprint", start = 1200),
            first to match.copy(title = "F1 Qualifying", start = 1300)
        ))
        assertEquals(3, events.size)
        assertEquals(listOf(first, second), events.first().channels)
        assertEquals(listOf("F1 Sprint","F1 Qualifying"), events.drop(1).map { it.programme.title })
    }

    @Test fun savedSearchMatchesAccentsWithoutMergingSeparateStartTimes() {
        val show = XtreamProgramme("Atlético Nacional vs Junior", 1000, 1900)
        GuideStore(RuntimeEnvironment.getApplication()).use { store ->
            store.clear()
            store.listings(first,900) { listOf(show) }
            store.listings(second,900) { listOf(show.copy(title="Atletico Nacional v Junior HD"),show.copy(start=2000,end=2900)) }
            val results=store.findProgrammes(listOf(first,second),"atletico",900)
            assertEquals(listOf(1000L,2000L),results.map { it.programme.start })
            assertEquals(setOf(first,second),results.first().channels.toSet())
            assertEquals(listOf("2 feeds","1 feed"),results.map { it.feedLabel })
            assertEquals(listOf(first),store.findProgrammes(listOf(first),"Atlético",1100,ListingRange.LIVE).single().channels)
            store.clear()
        }
    }

    @Test fun ordinarySearchIncludesHighlightsAndDoesNotRequireFavouriteTeams() {
        val list=listOf(first.copy(name="Sports Arena"),second)
        assertEquals(listOf(list.first()),stationMatches(list,"sports"))
        GuideStore(RuntimeEnvironment.getApplication()).use { store ->
            store.clear()
            val highlights=match.copy(title="Regional League Highlights")
            store.listings(first,1000) { listOf(highlights) }
            assertEquals(highlights,store.findProgrammes(list,"highlights",1000).single().programme)
            assertTrue(store.findProgrammes(list,"highlights",1800).isEmpty())
            store.clear()
        }
    }

    @Test fun simultaneousNonLatinListingsRemainDistinct() {
        val rows=GuideWindow.group(sequenceOf(
            first to match.copy(title="東京 HD"), second to match.copy(title="京都 HD")
        ))
        assertEquals(2,rows.size)
    }

    @Test fun ordinaryGuideRemindersCanStillBeSetAndRemoved() {
        val app=RuntimeEnvironment.getApplication()
        val show=XtreamProgramme("Evening news",epochNow()+600,epochNow()+1800)
        val prefs=app.getSharedPreferences("event_reminders",0)
        val count=prefs.all.size
        ProgrammeReminders.toggle(app,show,first)
        assertEquals(count+1,prefs.all.size)
        ProgrammeReminders.toggle(app,show,first)
        assertEquals(count,prefs.all.size)
    }

    @Test fun livePlaybackKeepsFullLineupAndSelectedChannelOnLaterPages() {
        val stations=(1..90).map { XtreamChannel(it.toString(),"Channel $it",null) }
        val app=RuntimeEnvironment.getApplication()
        val request=app.liveIntent(stations,stations[82])
        val token=requireNotNull(request.getStringExtra("lineup"))
        try {
            assertEquals(stations,LiveLineups.read(token))
            assertEquals("83",request.getStringExtra("tuned_id"))
            assertEquals(2,request.getIntExtra("channel_index",-1))
            assertEquals("83",request.getStringArrayExtra("channel_ids")!![2])
            assertTrue(request.getBooleanExtra(PreviewActivity.EXTRA_LIVE,false))
        } finally {
            LiveLineups.forget(token)
        }
    }

    @Test fun storesProgressSeparatelyAndNoRawSourceUrls() {
        val context = RuntimeEnvironment.getApplication()
        val memory = SourceMemory(context)
        val progress = LocalProgress(context)
        val a = PlaybackTitle("A", "", "tt1234567", 1, 1)
        val b = a.copy(episode = 2)
        val choice = StreamChoice("provider", "video", null, "https://example.org/?secret=abc", null)
        memory.remember(a, memory.fingerprint(choice))
        assertEquals(43, memory.preferred(a)?.length)
        assertNull(memory.preferred(b))
        memory.savePack(a, "season1")
        assertEquals("season1", memory.pack(b))
        assertNull(memory.pack(b.copy(season = 2)))
        assertNull(memory.pack(b.copy(imdbId = "tt7654321")))
        memory.savePack(b, null)
        assertNull(memory.pack(a))
        progress.save(a, 50_000, 100_000)
        assertEquals(50.0, progress.read(a))
        assertNull(progress.read(b))
        progress.save(a, 99_000, 100_000)
        assertNull(progress.read(a))
        assertEquals(b, progress.nextEpisode(listOf(b, a)))
        assertNull(progress.nextEpisode(listOf(a, b.copy(episode = 3))))
        assertNull(progress.nextEpisode(listOf(a, b.copy(season = 2))))
        progress.save(b, 50_000, 100_000)
        assertEquals(b, progress.nextEpisode(listOf(b, a)))
    }
}
