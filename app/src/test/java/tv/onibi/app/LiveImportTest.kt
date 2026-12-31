package tv.onibi.app

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class LiveImportTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val account=XtreamAccount.create("https://example.invalid","viewer","password")
    private val selected=LiveSelection()
    private val time=GuideStore.xmlTime("20261226120000 +0000",ZoneOffset.UTC)
    private val first=XtreamChannel("7","Local",null,"one",groupId="2")
    private fun guide(title: String,id: String="one")=
        """<programme start="20261226120000 +0000" stop="20261226130000 +0000" channel="$id"><title>$title</title></programme>"""
    private fun GuideStore.update(body: String,ids: Set<String>?=null)=replaceGuide(now=time) {
        it.parse(body.byteInputStream(),ZoneOffset.UTC,account.base,ids)
    }

    @Test fun backupGuideRequiresAnExactGapAndNeverReplacesAManualOrProviderListing() {
        GuideStore(app,"extra-test").use { db ->
            db.clear()
            val groups=listOf("US","UK","LA Colombia","8K","4K","CS","Unknown")
            val stations=groups.mapIndexed { i,g -> first.copy(id="$i",groupId=g,guideId="test$i.us") }
            db.replaceChannels { batch -> stations.forEach { batch.add(it) } }
            db.update("<tv>"+guide("Original","test0.us")+"</tv>")
            db.rules.setSource(stations[1],"manual.uk")
            val known=stations.mapTo(mutableSetOf()) { it.guideId }
            known.remove("test2.us")
            known.add("TEST2.us")
            val expected=stations.drop(3).map { it.guideId }.toSet()
            assertEquals(expected,db.guideGaps(time,known))
            val xml="<tv>"+stations.joinToString("") { guide("Extra",it.guideId) }+"</tv>"
            val added=db.supplement(time,{ true },known) { batch,ids ->
                batch.parse(xml.byteInputStream(),ZoneOffset.UTC,account.base,ids)
            }
            assertEquals(4,added)
            val audit=db.coverage(time)
            assertEquals(groups.size,audit.size)
            assertEquals(5,audit.sumOf { it.now })
            assertEquals(setOf("UK","LA Colombia"),audit.filter { it.day==0 }.map { it.group }.toSet())
            db.rules.shift(stations[0],120)
            assertEquals(0,db.coverage(time).first { it.group=="US" }.now)
            assertEquals(1,db.coverage(time).first { it.group=="US" }.day)
            assertEquals("Original",db.window(stations[0],time,time+100).single().title)
            assertTrue(db.window(stations[1],time,time+100).isEmpty())
            for (c in stations.drop(3)) assertEquals("Extra",db.window(c,time,time+100).single().title)
            assertEquals(0,db.supplement(time,{ true },known) { _,_ -> error("duplicate download") })
            db.clear()
        }
    }

    @Test fun githubLogosUsePublicImageContentAndRejectUnrelatedParameters() {
        val address="https://github.com/abc/live-images/blob/main/Icons/National%20TV.png"
        assertEquals("https://raw.githubusercontent.com/abc/live-images/main/Icons/National%20TV.png",
            StationLogos.candidate(account.base,"$address?raw=true"))
        assertNull(StationLogos.candidate(account.base,"$address?token=sensitive"))
    }

    @Test fun uhdFavouriteUsesTheOnlyMatchingProgrammeAfterImportAndKeepsItsChannel() {
        val scope="m3u_4ktest"
        val name="4K | UHD 3840p"
        GuideStore(app,scope).use { db ->
            db.clear()
            db.saveGroups(listOf(XtreamGroup("2",name)))
            db.replaceChannels { batch ->
                batch.add(first.copy(name="4K | City News UHD 3840p",guideId=""))
                batch.add(first.copy(id="8",name="4K | City News +1 UHD",guideId=""))
            }
            val xml="""<tv><channel id="main.gb"><display-name>City News FHD</display-name></channel>${guide("Headlines","main.gb")}</tv>"""
            db.replaceGuide(now=time) { it.parse(xml.byteInputStream(),ZoneOffset.UTC,account.base,it.matchStations()) }
            val channels=mutableListOf<XtreamChannel>()
            db.eachEnabledChannel { channels.add(it) }
            assertEquals(listOf("main.gb",""),channels.map { it.guideId })
            LiveFavourites.set(app,scope,channels.first(),true)
            val selected=db.favouriteChannels().single()
            assertEquals(first.id,selected.id)
            assertEquals(name,selected.groupName)
            assertEquals("Headlines",db.window(selected,time,time+100).single().title)
            LiveFavourites.set(app,scope,selected,false)
        }
    }

    @Test fun missingIdsUseUnambiguousNamesForListingsAndArtworkAndRespectCorrections() {
        GuideStore(app,"matching").use { db ->
            db.replaceChannels {
                it.add(first.copy(name="UK | City News FHD",guideId=""))
                it.add(first.copy(id="8",name="City News +1",guideId=""))
                it.add(first.copy(id="9",name="Regional",guideId=""))
                it.add(first.copy(id="10",name="City News",guideId="OTHER.GB"))
            }
            fun import(body: String)=db.replaceGuide(now=time) {
                it.parse(body.byteInputStream(),ZoneOffset.UTC,account.base,it.matchStations())
            }
            val xml="""<tv>
                <channel id="main.gb"><display-name>City News</display-name><icon src="http://cdn.example.com/TV@2x.png"/></channel>
                <channel id="main.us"><display-name>City News</display-name></channel>
                <channel id="a"><display-name>Regional</display-name></channel>
                <channel id="b"><display-name>Regional</display-name></channel>
                ${guide("News","main.gb")}${guide("Other","other.gb")}${guide("Region","a")}
                </tv>"""
            import(xml)
            val channels=db.channels()
            assertEquals(listOf("main.gb","","","other.gb"),channels.map { it.guideId })
            assertEquals("https://cdn.example.com/TV@2x.png",channels.first().logo)
            assertEquals("News",db.window(channels.first(),time,time+100).single().title)
            db.rules.setSource(channels.first(),"other.gb")
            assertEquals("Other",db.window(channels.first(),time,time+100).single().title)
            assertTrue(runCatching { import(xml.removeSuffix("</tv>")) }.isFailure)
            assertEquals(channels,db.channels())
        }
    }

    @Test fun regionalGroupResolvesUnlabelledChannelsWithIdenticalNames() {
        GuideStore(app,"regional").use { db ->
            db.saveGroups(listOf(XtreamGroup("1","UK | General"),XtreamGroup("2","US | TV")))
            db.replaceChannels {
                it.add(first.copy(name="Local",guideId="",groupId="1"))
                it.add(first.copy(id="8",name="Local",guideId="",groupId="2"))
            }
            val xml="""<tv>
                <channel id="north.us"><display-name>Local</display-name><icon src="/us.png"/></channel>
                <channel id="north.uk"><display-name>Local</display-name><icon src="/uk.png"/></channel>
                ${guide("UK news","north.uk")}${guide("US news","north.us")}
                </tv>"""
            db.replaceGuide(now=time) { it.parse(xml.byteInputStream(),ZoneOffset.UTC,account.base,it.matchStations()) }
            val channels=db.channels()
            assertEquals(listOf("UK news","US news"),channels.map { db.nowNext(it,time).current?.title })
            assertTrue(channels.first().logo!!.endsWith("/uk.png"))
            assertTrue(channels.last().logo!!.endsWith("/us.png"))
        }
    }

    @Test fun acceptsProviderTimesAndFillsAGapBeforeTheNextXmlListing() {
        assertEquals(time,GuideStore.xmlTime("202612261300 +0100",ZoneOffset.UTC))
        val response=org.json.JSONObject("""{"epg_listings":[{"title":"Bulletin","start":"2026-12-26 12:00:00","end_timestamp":${(time+3600)*1000}}]}""")
        val listing=XtreamClient().parseGuide(response,"UTC").single()
        assertEquals(time,listing.start)
        assertEquals(time+3600,listing.end)
        GuideStore(app,"gaps").use { db ->
            db.update("<tv>"+guide("Later").replace("130000","140000").replace("120000","130000")+"</tv>")
            val rows=db.listings(first,time) { listOf(listing) }
            assertEquals(listOf(time,time+3600),rows.map { it.start })
        }
    }

    @Test fun alternateArtworkFieldsAndPlaylistHeaderAreImported() {
        val profile=M3uProfile("https://example.invalid/list","")
        val text="""#EXTM3U x-tvg-url='/xmltv.php'
            #EXTINF:-1 tvg-id=one group-title='UK | TV' tvg-logo='https://images.example.org/Test TV.png',Station
            https://example.invalid/1.ts""".trimIndent()
        GuideStore(app,profile.scope).use { db ->
            db.replaceChannels(writeLinks={_,_->}) { profile.parse(text.byteInputStream(),selected,it) }
            assertEquals("https://example.invalid/xmltv.php",profile.xml)
            assertEquals("https://images.example.org/Test%20TV.png",db.channels().single().logo)
            assertEquals("one",db.channels().single().guideId)
        }
        val input="""[{"stream_id":11,"name":"Sports","stream_icon":"null","logo":"/team.png","tvg_id":"sports.uk"}]"""
        val stations=mutableListOf<XtreamChannel>()
        XtreamClient().readChannels(input.byteInputStream(),account,XtreamGroup(null,"All channels"),emptyMap(),selected) { stations.add(it) }
        assertEquals("sports.uk",stations.single().guideId)
        assertEquals("https://example.invalid/team.png",stations.single().logo)
    }

    @Test fun filtersKnownLabelsWithoutRejectingNewGroups() {
        assertEquals(selected,LiveSelection.current(app,"test"))
        for (name in listOf("UK| GENERAL ᴴᴰ/ᴿᴬᵂ","US| PEACOCK PPV","LA| COLOMBIA","TS| TENNIS LIVE",
                "4K| RELAX","8K Sports","CS| CHRISTMAS","HR| HORSE RACING","New group","Prime","24/7")) {
            assertTrue(name,selected.accepts(name,"Channel 1"))
        }
        assertTrue(selected.accepts("LA| COLOMBIA","Regional",language="Spanish"))
        for (name in listOf("CA| NEWS EN","AU| SPORT","IE| LOI PPV","NZ| SKY","FR | A new service",
                "HR| CROATIA","LA| ARGENTINA","UK| UKRAINE HD/4K","DE| 4K","ZA| SPORTS"))
            assertFalse(name,selected.accepts(name,"Channel 1"))
    }

    @Test fun upgradeKeepsLiveStationsAndListingsAndRemovesTheOldVideoCatalogue() {
        app.deleteDatabase("guide.db")
        app.openOrCreateDatabase("guide.db",0,null).use { db ->
            db.execSQL("CREATE TABLE stations(owner TEXT,id TEXT,name TEXT,num TEXT,guide TEXT,archive INTEGER,category TEXT,logo TEXT, PRIMARY KEY(owner,id))")
            db.execSQL("CREATE TABLE feeds(owner TEXT,id TEXT,name TEXT,PRIMARY KEY(owner,id))")
            db.execSQL("CREATE TABLE programmes(owner TEXT,feed TEXT,start INTEGER,end_time INTEGER,title TEXT,PRIMARY KEY(owner,feed,start))")
            db.execSQL("CREATE TABLE freshness(owner TEXT,id TEXT,at_time INTEGER, PRIMARY KEY(owner,id))")
            db.execSQL("CREATE TABLE catalog(owner TEXT,kind TEXT,id TEXT)")
            db.execSQL("INSERT INTO stations VALUES('old','7','Local','','one',0,'2','')")
            db.execSQL("INSERT INTO programmes VALUES('old','xone',100,200,'Bulletin')")
            db.execSQL("INSERT INTO freshness VALUES('old','catalog:movie',1)")
            db.version=3
        }
        GuideStore(app,"old").use { db ->
            assertEquals(first,db.channels().single())
            assertEquals("Bulletin",db.window(first,100,200).single().title)
            assertEquals(0L,db.stamp("catalog:movie"))
            db.readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE name='catalog'",null).use {
                assertFalse(it.moveToFirst())
            }
            db.saveGroups(listOf(XtreamGroup("2","UK| NEWS")))
            assertEquals("2",db.savedGroups(enabledOnly=true).last().id)
        }
    }

    @Test fun changesApplyToOneConnectionAndSurviveTheNextChannelDownload() {
        val items=listOf(XtreamGroup("2","UK| GENERAL"),XtreamGroup("3","IE| CHANNELS"),XtreamGroup("4","ASIA| UK"))
        assertTrue(selected.save(app,"primary",items,setOf("3","4")))
        val settings=LiveSelection.current(app,"primary")
        assertEquals(selected,LiveSelection.current(app,"second"))
        assertTrue(LiveRefresh.due(time,time+10,selected.code,settings))
        assertFalse(settings.groupEnabled("ASIA| UK","4"))
        val input="""[{"stream_id":1,"category_id":2,"name":"London"},
            {"stream_id":2,"category_id":3,"name":"Dublin"},{"stream_id":3,"category_id":4,"name":"Excluded"}]"""
        val kept=mutableListOf<String>()
        XtreamClient().readChannels(input.byteInputStream(),account,XtreamGroup(null,"All channels"),
            items.associate { it.id!! to it.name },settings) { kept+=it.name }
        assertEquals(listOf("Dublin"),kept)
        assertTrue(settings.save(app,"primary",items,setOf("2"),reset=true))
        val reset=LiveSelection.current(app,"primary")
        assertTrue(reset.groupEnabled("UK| GENERAL","2"))
        assertFalse(reset.groupEnabled("IE| CHANNELS","3"))
    }

    @Test fun disabledM3uGroupsCanBeEnabledLaterWithoutKeepingTheirLinks() {
        val groups=linkedSetOf<String>()
        val body="""#EXTM3U
#EXTINF:-1 group-title="IE| TV",One
https://example.invalid/live/1.ts
#EXTINF:-1 group-title="CS| Christmas",Two
https://example.invalid/live/2.ts
#EXTINF:-1 group-title="VOD",Three
https://example.invalid/movie/3.mp4"""
        val profile=M3uProfile("https://example.invalid/list","")
        GuideStore(app,"m3u_sample").use { db ->
            val selection=LiveSelection(included=setOf("IE| TV"),excluded=setOf("CS| Christmas"))
            db.replaceChannels(writeLinks={_,s->assertFalse(s.contains("2.ts"))}) {
                profile.parse(body.byteInputStream(),selection,it,groups)
            }
            assertEquals(listOf("IE| TV","CS| Christmas"),groups.toList())
            assertEquals(listOf("One"),db.channels().map { it.name })
        }
    }

    @Test fun noAsiaEvenIfLabelledEnglishOrAbsentFromReference() {
        for (selection in listOf(selected,LiveSelection(included=setOf("ASIA| UK","VOD")))) {
            for (group in listOf("ASIA| UK","ASIA| ENGLISH","US| SLING ASIA ᴿᴬᵂ","Asia: New","[ASIAN] Sports",
                    "South Asia / 8K","ＡＳＩＡ | USA","ASIA| UK HEVC")) {
                assertFalse(group,selection.groupEnabled(group))
                assertFalse(group,selection.accepts(group,"BBC",language="en"))
            }
        }
    }

    @Test fun mixedSportsKeepEnglishAndUnmarkedChannels() {
        assertTrue(selected.accepts("8K Sports","Sky Sports"))
        assertTrue(selected.accepts("8K Sports","Feed 1"))
        assertTrue(selected.accepts("8K Sports","Regional",country="CO",language="es"))
        assertFalse(selected.accepts("8K Sports","DE | Bundesliga"))
        assertFalse(selected.accepts("8K Sports","Feed 2",language="es"))
        assertFalse(selected.accepts("8K Sports","ESPN Deportes"))
        assertFalse(selected.accepts("8K Sports","Feed 3",guide="sports.fr"))
    }

    @Test fun playerSourcesDoNotIncludeIptvCatalogues() {
        val entries=SourceRegistry(app).entries()
        assertFalse(entries.any { it.key=="builtin/xtream" || it.key=="builtin/m3u" })
        assertTrue(entries.any { it.key==SourceRegistry.CLOUD })
        assertTrue(entries.any { it.key==SourceRegistry.JELLY })
    }

    @Test fun groupOrderSurvivesReopenAndFiltersAlsoApplyToAllChannels() {
        val labels=mapOf("2" to "LA| COLOMBIA","4" to "UK| GENERAL ᴴᴰ/ᴿᴬᵂ","6" to "ASIA| UK","8" to "CA| KIDS FR")
        val input="""[{"stream_id":1,"category_id":4,"name":"BBC One","epg_channel_id":"a"},
            {"stream_id":2,"category_id":6,"name":"BBC Two"},{"stream_id":3,"category_id":2,"name":"Canal"},
            {"stream_id":4,"category_id":8,"name":"Programme"},{"stream_id":5,"stream_type":"movie","name":"File"},
            {"stream_id":6,"name":"Unknown category","category_id":15}]"""
        GuideStore(app,"test").use { db ->
            db.saveGroups(labels.map { XtreamGroup(it.key,it.value) })
            db.replaceChannels { batch ->
                XtreamClient().readChannels(input.byteInputStream(),account,XtreamGroup(null,"All channels"),labels,selected) { batch.add(it) }
            }
        }
        GuideStore(app,"test").use { db ->
            assertEquals(listOf(null,"2","4"),db.savedGroups(true).map { it.id })
            assertEquals(listOf("1","3","6"),db.channels().map { it.id })
            assertEquals("3",db.channels("2").single().id)
            assertEquals(setOf("a"),db.guideIds())
        }
    }

    @Test fun m3uKeepsLinearChannelsAndSkipsVodEvenWithExplicitIncludes() {
        val text="""#EXTM3U
#EXTINF:-1 group-title="US| 24/7 MOVIES/ACTORS ᴿᴬᵂ" tvg-id="one",Linear
https://example.invalid/live/stream.ts
#EXTINF:-1 group-title="ASIA| UK",Not wanted
https://example.invalid/live/second.ts
#EXTINF:-1 group-title="VOD",Not live
https://example.invalid/file
#EXTINF:-1 group-title="New",Film
https://example.invalid/movie/a/b/2
#EXTINF:-1 group-title="New",Show
https://example.invalid/series/a/b/3
#EXTINF:5400 group-title="New",Long file
https://example.invalid/example
#EXTINF:-1 group-title="New",File
https://example.invalid/file.mkv
#EXTINF:-1 group-title="New",Channel
https://example.invalid/live/5.m3u8"""
        val playlist=M3uProfile("https://example.invalid/list","")
        GuideStore(app,"sample").use { db ->
            val chunks=mutableListOf<String>()
            for (selection in listOf(selected,LiveSelection(included=setOf("ASIA| UK","VOD")))) {
                db.replaceChannels(writeLinks={_,s->chunks.add(s)}) { playlist.parse(text.byteInputStream(),selection,it) }
                assertEquals(listOf("Linear","Channel"),db.channels().map { it.name })
                assertFalse(chunks.last().contains("movie/"))
                assertFalse(chunks.last().contains("series/"))
            }
            assertTrue(runCatching {
                db.replaceChannels(writeLinks={_,_->}) { playlist.parse("$text\n#EXTINF:-1,Missing".byteInputStream(),selected,it) }
            }.isFailure)
            assertEquals(2,db.channelCount())
        }
    }

    @Test fun favouritesSurviveDisablingTheirGroupAndAreScopedToThePlaylist() {
        val profile=M3uProfile("https://example.invalid/channels","")
        val body="""#EXTM3U
#EXTINF:-1 group-title="UK| NEWS" tvg-id="a",Regional
https://example.invalid/live/1.ts
#EXTINF:-1 group-title="UK| NEWS" tvg-id="b",Neighbour
https://example.invalid/live/2.ts
#EXTINF:-1 group-title="US| SPORTS" tvg-id="c",Sport
https://example.invalid/live/3.ts"""
        GuideStore(app,profile.scope).use { db ->
            db.replaceChannels(writeLinks={_,_->}) { profile.parse(body.byteInputStream(),selected,it) }
            val favourite=db.channels().first()
            val ids=LiveFavourites.set(app,profile.scope,favourite,true)
            assertEquals(setOf(favourite.id),ids)
            assertTrue(LiveFavourites.ids(app,"m3u_other").isEmpty())
            db.replaceChannels(writeLinks={_,data->assertFalse(data.contains("/2.ts"))}) {
                profile.parse(body.byteInputStream(),LiveSelection(excluded=setOf("UK| NEWS")),it,favourites=ids)
            }
            assertEquals(listOf("Sport"),db.channels().map { it.name })
            assertEquals(listOf(favourite),db.favouriteChannels())
            assertEquals(setOf("a","c"),db.guideIds())
            LiveFavourites.set(app,profile.scope,favourite,false)
            assertTrue(db.favouriteChannels().isEmpty())
        }
    }

    @Test fun readersKeepOldChannelsDuringPartialFailedAndCancelledRefresh() {
        GuideStore(app,"test").use { db ->
            db.replaceChannels { it.add(first) }
            for (cancel in listOf(true,false)) {
                val result=runCatching {
                    db.replaceChannels { batch ->
                        repeat(513) { batch.add(first.copy(id="$it",name="Replacement")) }
                        GuideStore(app,"test").use { viewer -> assertEquals(listOf(first),viewer.channels()) }
                        if (cancel) throw InterruptedException() else error("dropped connection")
                    }
                }
                assertTrue(result.isFailure)
                assertEquals(listOf(first),db.channels())
            }
            assertTrue(runCatching { db.replaceChannels { } }.isFailure)
            assertEquals(listOf(first),db.channels())
        }
    }

    @Test fun xmlOnlyKeepsSelectedStationsAndSurvivesAnIncompleteRefresh() {
        GuideStore(app,"test").use { db ->
            db.replaceChannels { it.add(first) }
            val channel="""<channel id="one"><display-name>Local</display-name><icon src="/logos/one.png"/></channel>"""
            assertEquals(1,db.update("<tv>$channel${guide("News")}${guide("Other","two")}</tv>",db.guideIds()))
            assertEquals("https://example.invalid/logos/one.png",db.channels().single().logo)
            assertEquals("News",db.nowNext(first,time).current?.title)
            assertTrue(db.window(first.copy(guideId="two"),time,time+300).isEmpty())
            val bad="<tv>"+(1..530).joinToString("") { guide("Broken","$it") }
            assertTrue(runCatching { db.update(bad) }.isFailure)
            assertTrue(runCatching { db.update("<tv/>") }.isFailure)
            assertEquals("News",db.nowNext(first,time).current?.title)
            db.update("<tv>${guide("Afternoon")}</tv>")
            assertEquals("Afternoon",db.findProgrammes(db.channels(),"afternoon",time).single().programme.title)
            assertTrue(db.findProgrammes(db.channels(),"news",time).isEmpty())
            assertEquals(1,db.update("<tv>${guide("Evening")}</tv>"))
            assertEquals("Evening",db.nowNext(first,time).current?.title)
        }
    }

    @Test fun freshnessDoesNotFetchAgainOnEachLaunch() {
        assertTrue(LiveRefresh.due(0,time,0,selected))
        assertFalse(LiveRefresh.due(time,time+2,selected.code,selected))
        assertTrue(LiveRefresh.due(time,time+86400,selected.code,selected))
        assertTrue(LiveRefresh.due(time,time+120,selected.code,selected.copy(code=2)))
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun logoSurvivesMemoryEvictionAndBlocksStreamPaths() {
        val channel=first.copy(logo="https://static.example.org/one.png")
        val data=ByteArrayOutputStream().also { bytes ->
            Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,bytes)
        }.toByteArray()
        StationLogos.clear(app,"a")
        assertTrue(StationLogos.load(app,"a",channel,account.base) { _,_->data })
        StationLogos.clear(app,"different")
        assertNull(StationLogos.cached(channel))
        assertTrue(StationLogos.load(app,"a",channel,account.base) { _,_->error("must use disk") })
        val guide=channel.copy(logo="https://static.example.org/missing.png",guideLogo="https://static.example.org/xml.png?w=128")
        val calls=mutableListOf<String>()
        assertTrue(StationLogos.load(app,"a",guide,account.base) { url,_->
            calls+=url
            if (url==guide.logo) null else data
        })
        assertEquals(listOf(guide.logo,guide.guideLogo),calls)
        assertNotNull(StationLogos.cached(guide))
        assertNull(StationLogos.address(account.base,"/live/a/b/1.png"))
        assertNull(StationLogos.address("http://play.example.org","http://other.example.org/go.png"))
        assertNotNull(StationLogos.address("http://play.example.org:8080","/logos/Station One.png"))
        assertNull(StationLogos.address("http://play.example.org:8080","/logos/secret/abc.png","secret"))
        assertNull(StationLogos.address(account.base,"https://127.0.0.1/picture.png"))
        assertNull(StationLogos.address(account.base,"https://images.example.org/a.png?token=value"))
        StationLogos.clear(app,"a")
    }
}
