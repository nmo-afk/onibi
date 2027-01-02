package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class CatalogueRecoveryTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val backend="https://metadata.example.org/api/tmdb"
    private fun tile(id: String,label: String)=MediaItem(id,label,"","",ItemKind.CATEGORY)
    private fun show(id: Int)=MediaItem("show/$id","Series $id","","",ItemKind.SHOW)

    @Test fun networkIdsSurviveDuplicateNamesAndCountriesWithoutAConnection() {
        val all=NetworkDirectory.load(app)
        assertEquals(41,all.size)
        assertEquals(all.size,all.distinctBy { it.id }.size)
        assertEquals(all.size,all.distinctBy { it.title.lowercase() }.size)
        assertTrue("network/tmdb/2" in all.single { it.title=="Disney & Hulu" }.catalogueRoutes)
        assertEquals("network/tmdb/18",all.single { it.title=="Australia" }.id)
        assertTrue("network/tmdb/1024" in all.single { it.title=="Amazon" }.catalogueRoutes)
        val hbo=all.single { it.title=="Warner" }.catalogueRoutes
        assertTrue(listOf(49,3186,6783).all { "network/tmdb/$it" in hbo })
        val routes=all.flatMap { it.catalogueRoutes }
        assertEquals(routes.size,routes.distinct().size)
        assertTrue(all.all { it.catalogueRoutes.isNotEmpty() && it.id in it.catalogueRoutes })
        assertEquals(all.size,all.map { NetworkDirectory.brand(it)?.network }.toSet().size)
        val ids=NetworkDirectory.parsePage(JSONArray("""[{"name":"","ids":{"trakt":1,"tmdb":11}},
            {"name":"ABC","country":"au","ids":{"trakt":2,"tmdb":18}}]"""))
        assertEquals(listOf(11,18),ids.map { it.tmdb })
        assertEquals("AU",ids.last().country)
    }

    @Test fun liveDirectoryIncludesBundledServicesAndBothHboMaxMarkets() {
        val live=JSONObject("""{"results":[{"provider_name":"Fixture","provider_id":99991,
            "display_priorities":{"GB":0}}]}""")
        for (tv in listOf(true,false)) {
            val list=Directory.parseProviders(live,app,tv)
            assertEquals(if (tv) 32 else 263,list.size)
            assertEquals(!tv,list.any { it.id=="provider/GB/99991" })
            assertEquals(listOf("provider/US/1899|384|1825","provider/GB/1899|1825"),
                list.single { it.title==(if (tv) "Paramount & Warner" else "HBO") }.catalogueRoutes.filter { it.contains("1899") })
        }
    }

    @Test fun capabilityProbeRoutesTypedSearchNetworksAndLanguageThroughTheProxy() {
        val urls=mutableListOf<String>()
        val client=TmdbClient({ null },{},{ url,headers ->
            assertTrue(headers.isEmpty())
            urls+=url
            if ("onibi%2Fcatalogue" in url) OnibiHttp.Response(200,"""{"version":1}""")
            else OnibiHttp.Response(200,"""{"page":1,"total_pages":2,"results":[
                {"id":1,"name":"First","original_language":"en"},
                {"id":2,"name":"Second","original_language":"es"}]}""")
        },backend)
        val abc=NetworkDirectory.load(app).single { it.id=="network/tmdb/18" }
        client.browse(true,1,category=abc,provider=NetworkDirectory.brand(abc))
        assertTrue(urls.last().contains("with_networks=18&"))
        val es=client.browse(true,1,category=tile("language/Spanish","Spanish"))
        assertTrue("with_original_language=es" in urls.last())
        assertEquals(listOf(2),es.items.map { it.tmdbId })
        for ((label,code) in listOf("Yiddish" to "yi","Hebrew" to "he","Indonesian" to "id")) {
            val language=tile("language/$label",label)
            assertEquals("languages=$code",traktFilter(language))
            for (tv in listOf(true,false)) {
                client.browse(tv,1,category=language)
                assertTrue("with_original_language=$code" in urls.last())
            }
        }
        client.browse(true,1,query="One")
        assertTrue("%2Fsearch%2Ftv" in urls.last())
        client.browse(false,1,query="One")
        assertTrue("%2Fsearch%2Fmovie" in urls.last())
        assertEquals(1,urls.count { "onibi%2Fcatalogue" in it })
    }

    @Test fun oldProxyCannotSilentlyServeAnUnfilteredNetworkOrLanguage() {
        val client=TmdbClient({null},{},{ url,_ ->
            assertTrue("onibi%2Fcatalogue" in url)
            OnibiHttp.Response(400,"{}")
        },backend)
        assertFalse(client.supportsFilters())
        assertThrows(ServiceError::class.java) {
            client.browse(true,1,category=tile("network/ABC","ABC"),provider=CatalogueBrands.find("ABC"))
        }
        val trakt=TraktClient(app) { url ->
            if ("languages" in url) OnibiHttp.Response(200,"""[
                {"title":"One","language":"en","ids":{"tmdb":1}},
                {"title":"Dos","language":"es","ids":{"tmdb":2}},
                {"title":"Unknown","ids":{"tmdb":3}}]""",pageNumber=1,pageCount=3)
            else OnibiHttp.Response(200,"""[{"title":"Popular","network":"Other","ids":{"tmdb":123}}]""",
                pageNumber=1,pageCount=669,itemCount=32767)
        }
        val filtered=trakt.filterPage(true,tile("language/Spanish","Spanish"),1)
        assertTrue(filtered.more)
        assertEquals("Dos",filtered.items.single().title.title)
        assertThrows(NetworkUnavailable::class.java) { trakt.networkPage("Unknown",1) }
    }

    @Test fun entireLeapYearSurvivesNestedOverflowAndRetry() {
        val cursor=DiscoverPages(years=2024..2024) { true }
        val intervals=mutableListOf<DiscoverWindow>()
        var failed=false
        val pager=CataloguePager {
            cursor.read { page,part ->
                assertEquals(1,page)
                assertEquals(2024,part.year)
                val start=part.start
                val end=part.end
                if (start==null || end==null || end.dayOfYear-start.dayOfYear>100) {
                    CatalogueBatch(listOf(show(1)),true,"TMDb",numbered=true,oversized=true)
                } else {
                    intervals+=part
                    if (start.dayOfYear>1 && !failed) {
                        failed=true
                        throw java.io.IOException()
                    }
                    CatalogueBatch((start.dayOfYear..end.dayOfYear).map(::show),false,"TMDb",numbered=true)
                }
            }
        }
        val results=mutableListOf<MediaItem>()
        var n=0
        while (true) {
            val page=pager.page(n)
            if (page.retry) continue
            results+=page.items
            if (!page.more) break
            assertEquals(49,page.items.size)
            n++
        }
        assertTrue(failed)
        assertEquals(intervals[1],intervals[2])
        assertEquals((1..366).map(::show),results)
        assertEquals(results.take(49),pager.page(0).items)
    }

    @Test fun aLargeYearWithinADecadeStillFinishesBeforeThePreviousYear() {
        val years=DiscoverPages.decade(2020,2021)
        val calls=mutableListOf<DiscoverWindow>()
        repeat(6) {
            years.read { _,part ->
                calls+=part
                CatalogueBatch(emptyList(),false,"Test",overflow=calls.size==1)
            }
        }
        assertEquals(listOf(2021,2021,2021,2021,2021,2020),calls.map { it.year })
        assertEquals(listOf(null,0,1,30,90,null),calls.map { it.minRuntime })
        val spans=calls[2].split(false)
        assertEquals((1..29).toList(),spans.flatMap { it.minRuntime!!..it.maxRuntime!! })
    }

    @Test fun networkFiltersStayOnDateSlicesAndOldBackendsKeepYearAndRuntime() {
        val urls=mutableListOf<String>()
        val client=TmdbClient({null},{},{ url,_ ->
            urls+=url
            if ("onibi%2Fcatalogue" in url) OnibiHttp.Response(200,"""{"version":1}""")
            else OnibiHttp.Response(200,"""{"page":1,"total_pages":812,"results":[]}""")
        },backend)
        val part=DiscoverWindow(2024,LocalDate.of(2024,2,1),LocalDate.of(2024,2,29))
        val abc=CatalogueBrands.find("ABC")!!
        assertTrue(client.browse(true,1,category=abc.tile(true),provider=abc,window=part).oversized)
        assertTrue(urls.last().contains("with_networks=2&first_air_date.gte=2024-02-01&first_air_date.lte=2024-02-29"))
        client.browse(false,1,category=tile("decade/2020s","2020s"),window=part)
        assertTrue("primary_release_date.lte=2024-02-29" in urls.last())
        client.browse(false,1,category=tile("year/2024","2024"),window=DiscoverWindow(2024,minRuntime=0,maxRuntime=0))
        assertTrue("primary_release_year=2024&with_runtime.gte=0&with_runtime.lte=0" in urls.last())
    }

    @Test fun certificationAliasesAndChannelSearchUseTheFullDirectory() {
        val ratings=Directory.filters("""{"us":[{"name":"Not Rated","slug":"nr"}]}""",false)
        val data=ConnectedShelves(rows=mapOf(HomeCollections.RATINGS to ratings))
        val row=data.homeRow(MediaRow(HomeCollections.RATINGS,RowStyle.TILE,emptyList()),"movies")!!
        assertEquals(1,row.items.count { traktFilter(it)=="certifications=nr" })
        val stations=(1..650).map { XtreamChannel("$it","Sports $it",null) }
        assertEquals(stations,stationMatches(stations,"sports"))
    }
}
