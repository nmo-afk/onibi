package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Synthetic records for the deferred pass. Never call a provider or open media. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class AnimePlaybackTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val entry = PlaybackTitle("Example","AniList episode 2","",anime=91,absolute=2,
        animeName="Example",animeAlias="Rei",malId=14,released=true,releaseYear=2024,animeOnly=true)
    private val tv = PlaybackTitle("Episode","Original  ·  Season 3","tt1234567",3,15,releaseYear=2019,
        anime=91,mapping="confirmed",absolute=2,animeName="Example",animeAlias="Rei",animeYear=2024,
        animeFilm=false,released=true)
    private val hash = "a".repeat(40)
    private val file = "Example - 02 [English Dub] [1080p].mkv"
    private val magnet = "magnet:?xt=urn:btih:$hash"
    private fun choice(label: String,file: String="") = StreamChoice("Demo",label,1080,
        "https://example.invalid/video.mp4",null,fileName=file,match=Match.CHECKED)

    @Test fun animePlaybackIsAnExplicitDecisionForReleasedTitlesOnly() {
        for (t in listOf(entry,tv,entry.copy(absolute=null),tv.copy(season=null,episode=null,absolute=1,animeFilm=true))) {
            assertTrue(AnimeSources.autoplay(t,true,false))
            assertFalse(AnimeSources.autoplay(t,true,true))
            assertFalse(AnimeSources.autoplay(t,false,false))
            assertFalse(AnimeSources.autoplay(t.copy(released=null),true,false))
            assertFalse(AnimeSources.autoplay(t.copy(released=false),true,false))
        }
        assertFalse(AnimeSources.autoplay(tv.copy(absolute=null),true,false))
        assertFalse(AnimeSources.autoplay(tv.copy(mapping=null),true,false))
        val view = requireNotNull(AnimeSources.entry(tv))
        assertEquals("Example",view.title)
        assertEquals(2,view.absolute)
        assertEquals(2024,view.releaseYear)
        assertEquals("",view.imdbId)
        assertEquals("tt1234567:3:15",tv.providerId)
        assertEquals(2019,tv.releaseYear)
        assertNull(AnimeSources.entry(tv.copy(animeFilm=true)))
    }

    @Test fun distinguishDubFromSubtitleAndUnknownLanguages() {
        fun accepts(text: String) = AnimeAudio.read(choice(text)).allows("en")
        for (label in listOf("English Dub","ENG.DUBBED","eng_audio","Audio: English",
                "Dual Audio [ENG/JPN]","Example [English Audio] [English Subs]")) assertTrue(label,accepts(label))
        for (label in listOf("Subbed","English subtitles","English CC","Dub","Dual Audio","MULTI AUDIO",
                "Japanese audio English subs","English audio commentary","Spanish dubbed","ENG SUB","No dub"))
            assertFalse(label,accepts(label))
        assertFalse(AnimeAudio.read(choice("English Dub").copy(audioLanguages=setOf("ja"))).allows("en"))
        assertFalse(AnimeAudio.read(choice("English sub").copy(language="en")).allows("en"))
        assertTrue(AnimeAudio.read(choice("English Dub").copy(language="en-US")).allows("en"))
        assertEquals(setOf("ja","en"),AnimeAudio.declared(JSONObject("""{"audioLanguages":["jpn","eng"]}""")))
        assertTrue(AnimeAudio.declared(JSONObject("""{"subtitles":[{"language":"en"}]}""")).isEmpty())
    }

    @Test fun trackLanguageMustBeUsableAndNonCommentary() {
        assertEquals("en",AnimeAudio.track("eng",null))
        assertEquals("en",AnimeAudio.track("en-GB","English 5.1"))
        assertEquals("ja",AnimeAudio.track("und","Japanese"))
        assertNull(AnimeAudio.track("und","Main"))
        assertNull(AnimeAudio.track("und","English subtitles"))
        assertNull(AnimeAudio.code("en-sub"))
        assertNull(AnimeAudio.track("ja","English"))
        assertNull(AnimeAudio.track("en","Commentary"))
        assertNull(AnimeAudio.track("en","English",special=true))
    }

    @Test fun dubEligibilityPrecedesResolutionThenUseTheExistingSourceTiers() {
        val ranker = PlaybackRanking(app,entry,SourceMemory(app))
        val sub = choice("Japanese audio").copy(resolution=2160,match=Match.PACK)
        val dub = choice("English audio").copy(resolution=2160)
        val saved = choice("English dub").copy(url=null,libraryFile=1L to 2L)
        val pack = saved.copy(match=Match.PACK,libraryFile=3L to 4L,resolution=720)
        assertEquals("en",ranker.requiredAudio)
        assertFalse(ranker.audioAllowed(sub))
        assertTrue(ranker.audioAllowed(dub))
        assertEquals(listOf(pack,saved,dub,sub),ranker.order(listOf(sub,dub,saved,pack),
            emptyMap(),SourceSort.RECOMMENDED,emptySet(),true))
        val ordinary = PlaybackRanking(app,tv.copy(anime=null,absolute=null,mapping=null),SourceMemory(app))
        assertNull(ordinary.requiredAudio)
        assertTrue(ordinary.audioAllowed(sub))
        app.getSharedPreferences("track_defaults",0).edit().putString("anime_audio","ja").apply()
        assertEquals("ja",PlaybackPreferences.requiredAudio(app))
        app.getSharedPreferences("track_defaults",0).edit().putString("anime_audio","default").apply()
        assertNull(PlaybackPreferences.requiredAudio(app))
    }

    @Test fun animeLookupNeedsNoInventedImdbOrSeason() {
        val registry = SourceRegistry(app)
        for (format in listOf(IndexFormat.SEADEX,IndexFormat.ANIMETOSHO,IndexFormat.NYAA,
            IndexFormat.SUBSPLEASE,IndexFormat.NEKOBT,IndexFormat.TSUKIHIME)) {
            val index = IndexProfile(format)
            val source = Origin(index.id,index.label,SourceKind.INDEX,true,DiscoveryState.READY,index=index)
            assertTrue(registry.permitted(source,entry))
            assertFalse(registry.permitted(source,entry.copy(released=null)))
            assertFalse(index.endpoint(entry).contains("null"))
        }
        assertTrue(IndexProfile(IndexFormat.NYAA).endpoint(entry).contains("q=Rei"))
        assertTrue(IndexProfile(IndexFormat.ANIMETOSHO).endpoint(entry).contains("q=Example"))
        // A TV library needs an episode mapping. Local files support direct AniList matching.
        assertFalse(AnimeSources.supports(Origin(SourceRegistry.JELLY,"Jellyfin",SourceKind.JELLYFIN,true,DiscoveryState.READY),entry))
        assertTrue(AnimeSources.supports(Origin(SourceRegistry.DEVICE,"Files",SourceKind.DEVICE,true,DiscoveryState.READY),entry))
    }

    @Test fun animeIndexListingsRequireSelectionAndStillCheckCachedEpisodes() {
        val index=IndexProfile(IndexFormat.ANIMETOSHO)
        val response="""[{"torrent_name":"Rei - 02 [English Dub]","info_hash":"$hash"}]"""
        val hit=IndexResults.read(index,entry,response).single()
        assertEquals(Match.UNKNOWN,hit.match)
        assertTrue(IndexResults.read(index,entry,response.replace("02","03")).isEmpty())
        val pack=TorBoxItem(101,"Rei",listOf(TorBoxFile(1,"Rei - 03.mkv",10),TorBoxFile(2,file,20)))
        assertNull(TorBoxClient.selectCachedFile(pack,entry,hit,true,true))
        assertEquals(2L,TorBoxClient.selectCachedFile(pack,entry,hit,false,true)?.id)
        assertNull(TorBoxClient.selectCachedFile(pack.copy(files=pack.files.take(1)),entry,hit,false,true))
        assertNull(TorBoxClient.selectCachedFile(pack.copy(files=pack.files+TorBoxFile(4,file,40)),entry,hit,false,true))
    }

    @Test fun idBoundReleaseRequiresOneNamedFileInBothRecords() {
        val body = """{"items":[{"alID":91,"expand":{"trs":[{"infoHash":"$hash","files":[
            {"name":"$file","length":2000},{"name":"Example - 03.mkv","length":2500}]}]}}]}"""
        val source=IndexProfile(IndexFormat.SEADEX)
        val hit=IndexResults.read(source,entry,body).single()
        assertTrue(hit.verified && hit.animeFile && hit.animeIdBound)
        assertEquals(magnet,hit.magnet)
        assertTrue(IndexResults.read(source,entry.copy(anime=92),body).isEmpty())
        assertTrue(IndexResults.read(source,entry,body.replace("03.mkv","02.mkv")).isEmpty())
        val pack=TorBoxItem(11,"Example",listOf(TorBoxFile(4,file,2000,3)))
        assertEquals(4L,TorBoxClient.selectCachedFile(pack,tv,hit,true,true)?.id)
        assertNull(TorBoxClient.selectCachedFile(pack,entry,hit.copy(bytes=3000),true,true))
        assertNull(TorBoxClient.selectCachedFile(pack,entry,hit.copy(fileIndex=2),true,true))
        assertNull(TorBoxClient.selectCachedFile(pack,entry.copy(absolute=3),hit,true,true))
        assertNull(TorBoxClient.selectCachedFile(pack.copy(name="[MAL:15] Example"),entry,hit,true,true))
    }

    @Test fun pagesRemainManualAndHonorEntryIdsAndEpisodeAttributes() {
        val body="""{"data":[
            {"title":"Rei","title_english":"Example (English Dub)","session":"correct","year":2024,"mal_id":14},
            {"title":"Example","session":"another","year":2021},
            {"title":"Example","session":"wrongid","anilist_id":92}]}"""
        val result=AnimeSite.PAHE.parse(entry,body).single()
        assertEquals("Example (English Dub)",result.label)
        assertFalse(result.verified)
        assertFalse(SourceAttempt(true).available(result,true))
        val page=AnimeSite.WORLD.parse(entry,"""<a href="/play/example">Example</a>""").single().animePage
        val links="""<a href="/play/example/valid" data-episode-number="2">2</a>
            <a href="/play/example/other" data-episode-number="3" data-num="2">2</a>"""
        val target=requireNotNull(page).destinations(entry,links).single()
        assertTrue(target.url.endsWith("/valid"))
    }

    @Test fun nativeManifestsKeepOnlyUsableLinksAndNamedCachedFiles() {
        val raw = choice("English dub",file)
        assertTrue(requireNotNull(AnimeSources.manifest(entry,raw)).verified)
        assertNull(AnimeSources.manifest(entry,raw.copy(url="https://api.torbox.app/test")))
        assertNull(AnimeSources.manifest(entry,raw.copy(pending=true)))
        val release = raw.copy(url=null,magnet="$magnet&tr=ignored")
        assertEquals(magnet,AnimeSources.manifest(entry,release)?.magnet)
        assertNull(AnimeSources.manifest(entry,release.copy(fileName="")))
        assertNull(AnimeSources.manifest(entry,release.copy(fileName="Rei - 03.mkv")))
        assertNull(AnimeSources.manifest(entry.copy(released=null),release))
    }

    @Test fun libraryMatchesKeepAliasesAndScopeWorkingPacksToAnEntry() {
        val item=TorBoxItem(200,"Rei [2024] [English Dub]",listOf(
            TorBoxFile(1,"Rei - 02.mkv",1000),TorBoxFile(2,"Rei - 03.mkv",2000)))
        val saved=libraryMatches(entry,listOf(item),0).single()
        assertTrue(saved.verified && saved.seasonFiles)
        assertTrue(AnimeAudio.read(saved).allows("en"))
        assertTrue(libraryMatches(tv,listOf(item),0).single().verified)
        assertTrue(libraryMatches(entry,listOf(item.copy(name="[AniList:92] Rei")),0).isEmpty())
        val memory=SourceMemory(app)
        memory.rememberAnimePack(91,SeasonPack("opaque"))
        assertEquals("opaque",memory.preference(entry.copy(absolute=3))?.key)
        assertNull(memory.preference(entry.copy(anime=92)))
        assertNull(memory.preference(entry.copy(absolute=null)))
    }
}
