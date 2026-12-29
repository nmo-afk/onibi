package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class CatalogueProviderTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private fun tile(id: String,name: String)=MediaItem(id,name,"","",ItemKind.CATEGORY)

    @Test fun eachNetworkAndStudioUsesItsOwnTraktIdAndPaginationHeaders() {
        val names=CatalogueBrands.networks(emptySequence()).map { it.title }
        fun networkKey(name: String)=OnibiHttp.encode(when(name) { "ITV1" -> "ITV"; "Prime Video" -> "Amazon"; else -> name })
        val directory=names.mapIndexed { i,name -> """{"name":"$name","ids":{"trakt":${i+10}}}""" }.joinToString(",","[","]")
        val paths=mutableListOf<String>()
        val client=TraktClient(app) { request ->
            paths+=request
            when {
                request=="networks" -> OnibiHttp.Response(200,directory)
                request.endsWith("/studios") -> OnibiHttp.Response(200,"""[{"name":"Fixture","ids":{"trakt":117}}]""")
                else -> {
                    val name=names.firstOrNull { "networks=${networkKey(it)}&" in request }.orEmpty()
                    OnibiHttp.Response(200,"""[{"title":"Title","network":"$name","ids":{"imdb":"tt1234567","tmdb":28},
                        "images":{"poster":["image.tmdb.org/t/p/w500/test.jpg"]}}]""",
                        pageNumber=2,pageCount=3,pageLimit=49)
                }
            }
        }
        for (name in names) {
            val (items,more)=client.networkPage(name,2)
            assertTrue(paths.last().startsWith("shows/watched/all?networks=${networkKey(name)}&"))
            assertTrue("page=2&limit=49" in paths.last())
            assertEquals(name,items.single().network)
            assertEquals("https://image.tmdb.org/t/p/w500/test.jpg",items.single().poster)
            assertTrue(more)
        }
        assertEquals(0,paths.count { it=="networks" })
        for (show in listOf(true,false)) {
            val type=if (show) "shows" else "movies"
            val studio=client.studios("tt1234567",show).single()
            assertEquals("$type/tt1234567/studios",paths.last())
            val (items,more)=client.filterPage(show,studio,2)
            assertEquals(show,items.single().isShow)
            assertTrue(paths.last().startsWith("$type/watched/all?studios=fixture&"))
            assertTrue(more)
            assertTrue(runCatching { client.filterPage(show,studio,1) }.isFailure)
        }
    }

    @Test fun recommendedViewsCrossTheScreenAndProviderPageBoundaries() {
        for (tv in listOf(true,false)) for (headers in listOf(true,false)) {
            val service=TraktClient(app)
            val loader=ConnectedShelfLoader(app)
            val calls=mutableListOf<String>()
            val pager=CataloguePager { page ->
                val (items,more)=service.accountPage("recommended",tv,page) { request ->
                    calls+=request
                    val type=if (tv) "shows" else "movies"
                    assertTrue(request,request.startsWith("recommendations/$type?"))
                    assertTrue(request,"limit=100&page=$page" in request)
                    val start=if (!headers) 1 else (page-1)*100+1
                    val data=(start..minOf(151,start+99)).joinToString(",","[","]") { i ->
                        """{"title":"Title $i","ids":{"imdb":"tt${1000000+i}"}}"""
                    }
                    OnibiHttp.Response(200,data,pageNumber=page.takeIf { headers },pageCount=2.takeIf { headers })
                }
                CatalogueBatch(items.map(loader::media),more,"Trakt")
            }
            val pages=generateSequence(pager.page(0)) { if (it.more) pager.page(it.index+1) else null }.take(5).toList()
            assertEquals(if (headers) listOf(49,49,49,4) else listOf(49,49,2),pages.map { it.items.size })
            assertEquals(2,calls.size)
            assertEquals(if (headers) 151 else 100,pages.flatMap { it.items }.map { it.id }.toSet().size)
            assertFalse(pages.last().more)
        }
    }

    @Test fun aniListYearsDecadesStudiosChartsSearchAndGenresUseTheirPageAndKeepMediaIdentity() {
        val calls=mutableListOf<Pair<String,JSONObject>>()
        val row="""{"id":123,"type":"ANIME","title":{"english":"Title"},"studios":{"nodes":[{"id":97,"name":"Test"}]}}"""
        val more=""""pageInfo":{"hasNextPage":true}"""
        val client=AniListClient(app) { source,variables ->
            calls+=source to variables
            if ("Studio(id:" in source) JSONObject("""{"Studio":{"media":{$more,"nodes":[$row,{"type":"MANGA"}]}}}""")
            else JSONObject("""{"Page":{$more,"media":[$row]}}""")
        }
        val loader=ConnectedShelfLoader(app)
        fun browse(kind: String,label: String) {
            val id=if (kind=="studio") "studio/97" else "$kind/$label"
            val page=client.browse(2,label.takeIf { kind=="search" },label,kind=="genre",loader::media,tile(id,label))
            val item=page.items.single()
            assertEquals("anilist:123",item.id)
            assertEquals("Test",item.studios[97])
            assertTrue(page.more)
            assertTrue("page: 2, perPage: 49" in calls.last().first)
        }
        browse("year","2023")
        assertEquals(2023,calls.last().second.getInt("year"))
        browse("decade","2010s")
        assertTrue("startDate_lesser: 20200000" in calls.last().first)
        browse("genre","Drama")
        assertEquals("Drama",calls.last().second.getString("genre"))
        browse("studio","Test")
        assertTrue("Studio(id: 97)" in calls.last().first)
        browse("search","Title")
        assertEquals("Title",calls.last().second.getString("term"))
        for (chart in HomeCollections.row(HomeCollections.SEASONS,emptyList()).orEmpty()) browse("chart",chart.title)
    }

    @Test fun animeCalendarHasAStableStartAndOpensAsAPagedCatalogue() {
        val loader=ConnectedShelfLoader(app)
        val client=AniListClient(app) { source,_ ->
            assertTrue("page: 3, perPage: 49" in source)
            assertTrue("airingAt_greater: 1700000000" in source)
            JSONObject("""{"Page":{"pageInfo":{"hasNextPage":true},"airingSchedules":[
                {"episode":14,"airingAt":1700001000,"media":{"id":123,"type":"ANIME","title":{"english":"Show"}}}
            ]}}""")
        }
        val page=client.airing(3,1700000000L,loader::media)
        assertTrue(page.more)
        assertEquals(14,page.items.single().unaired)
        val slot=HomeCollections.CALENDAR
        assertEquals("calendar/airing",MediaRow(slot,RowStyle.LANDSCAPE,page.items)
            .withCatalogue("anime-otaku",slot,null).items.last().id)
    }

    @Test fun xmlRedirectsNeverForwardCredentialsAcrossHostsOrDowngrade() {
        val origin="https://tv.example.org/a?username=viewer&password=unused"
        assertEquals("https://tv.example.org/guide.xml.gz",ProviderData.guideRedirect(origin,"/guide.xml.gz"))
        assertNull(ProviderData.guideRedirect(origin,"//other.example.org/guide.xml"))
        assertNull(ProviderData.guideRedirect(origin,"http://tv.example.org/guide.xml"))
        assertNull(ProviderData.guideRedirect(origin,"https://tv.example.org:444/guide.xml"))
    }
}
