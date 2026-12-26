package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Offline examples for the deferred verification pass. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class Step10Test {
    private val episode=PlaybackTitle("Arrival","Example","tt1234567",1,3,tmdbId=12,
        releaseYear=2020,released=true,episodeTmdbId=150)
    private val seasons=listOf(SeasonDetails(0),SeasonDetails(2),SeasonDetails(1,count=3),SeasonDetails(2))

    @Test fun preferPauseThenNextWithoutFillingGaps() {
        val sorted=orderedSeasons(seasons,true)
        assertEquals(listOf(1,2,0),sorted.map { it.number })
        assertEquals(listOf(1,2),orderedSeasons(seasons,false).map { it.number })
        val history=SeriesHistory.parse(JSONObject("""{
            "seasons":[{"number":1,"completed":2,"episodes":[
                {"number":1,"completed":true},{"number":2,"completed":false},{"number":3,"completed":true}]}],
            "next_episode":{"season":2,"number":1}
        }"""))
        assertEquals(setOf(1 to 1,1 to 3),history.watched)
        assertEquals(2,startingSeason(sorted,null,history))
        assertEquals(1,startingSeason(sorted,episode.copy(progressPercent=28.0),history))
        assertEquals(2,startingSeason(sorted,episode,SeriesHistory()))
    }

    @Test fun artworkCannotChangeThePlaybackEntry() {
        val photo=episode.copy(still="image",overview="Details",released=false,title="Other language")
        fun join(vararg candidates: PlaybackTitle)=addEpisodeArt(listOf(episode),candidates.toList()).single()
        assertEquals(episode.copy(still="image",overview="Details"),join(photo))
        assertEquals(episode,join(photo.copy(episodeTmdbId=99)))
        assertEquals(episode,join(photo.copy(season=2)))
        assertEquals(episode,join(photo.copy(releaseYear=2023)))
        assertEquals(episode,join(photo.copy(tmdbId=13)))
        assertEquals(episode,join(photo,photo))
        assertEquals(episode,join(photo.copy(episodeTmdbId=null)))
    }

    @Test fun animeStillNeedsUnambiguousLabelAndPublicImage() {
        val url="https://img1.ak.crunchyroll.com/i/spire/abc.jpg"
        fun row(link: String)=JSONObject().put("title","Episode 3 - Arrival").put("thumbnail",link)
        val list=JSONArray().put(row(url))
        val names=AnimeGuide.labels(list)
        assertEquals(mapOf(3 to url),AnimeGuide.thumbnails(list,names))
        assertTrue(AnimeGuide.thumbnails(list.put(row(url.replace("abc","def"))),names).isEmpty())
        assertNull(animeStill("$url?signature=private"))
        assertNull(animeStill(url.replace("https","http")))
        assertNull(animeStill(url.replace("jpg","m3u8")))
    }

    @Test fun englishWhenUnsetAndExplicitOptOut() {
        val app=RuntimeEnvironment.getApplication()
        val settings=app.getSharedPreferences("track_defaults",0)
        settings.edit().clear().putString("audio","").apply()
        assertEquals(listOf("en"),PlaybackPreferences.audioOrder(app,false))
        settings.edit().putBoolean("player_audio_default",true).apply()
        assertTrue(PlaybackPreferences.audioOrder(app,false).isEmpty())
        settings.edit().putString("audio","es, en").apply()
        assertEquals(listOf("es","en"),PlaybackPreferences.audioOrder(app,false))
    }

    @Test fun taggedTracksOutrankGuessesAndCommentaryIsExcluded() {
        fun rank(language: String?,label: String?=null)=PreferredAudio.rank(listOf("en"),language,label,false)
        assertEquals(0,rank("eng"))
        assertEquals(0,rank("en-GB"))
        assertEquals(0,rank("und","English 5.1"))
        assertNull(rank("fra","English"))
        assertNull(rank("rus"))
        assertNull(rank("en","Director’s commentary"))
        assertNull(PreferredAudio.rank(listOf("en"),"en","Main",true))
        assertNull(rank(null,"Main"))
    }

    @Test fun manualExceptionsDoNotRelaxTheAutomaticFloor() {
        val settings=RuntimeEnvironment.getApplication().getSharedPreferences("onibi_settings",0)
        settings.edit().clear().apply()
        val policy=SourceLimits.read(settings)
        assertEquals(SourceLimits(1080,0,12),policy)
        assertFalse(policy.automatic(null))
        assertFalse(policy.automatic(720))
        assertTrue(policy.automatic(1080))
        assertTrue(policy.automatic(2160))
        assertFalse(policy.visible(StreamChoice("Demo","File",null,null,null)))
        settings.edit().putInt("max_resolution",720).putInt("scrape_seconds",5).apply()
        val capped=SourceLimits.read(settings)
        assertEquals(SourceLimits(720,720,5),capped)
        assertTrue(capped.automatic(720))
        assertFalse(capped.automatic(1080))
    }

    @Test fun promoteTorrentioWithoutChangingOtherProviderOrder() {
        fun origin(id: String,name: String,host: String)=Origin(id,name,SourceKind.MANIFEST,true,
            DiscoveryState.READY,manifest=SourceProvider(id,name,"https://$host/manifest.json",true))
        val comet=origin("a","Comet","example.org")
        val torrentio=origin("b","Custom","torrentio.strem.fun")
        val other=origin("c","Other","example.net")
        assertEquals(listOf(torrentio,comet,other),defaultOrigins(listOf(comet,other,torrentio)))
    }
}
