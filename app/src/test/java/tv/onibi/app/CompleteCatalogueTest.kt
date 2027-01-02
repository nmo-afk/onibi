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
internal class CompleteCatalogueTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private fun media(n: Int) = MediaItem("show$n","Series $n","","",ItemKind.SHOW)

    @Test fun everyBundledServiceKeepsItsMarketAndHboMaxPaginatesThroughTheLastTitle() {
        for (tv in listOf(true,false)) {
            val tiles=Directory.bundled(app,tv)
            assertEquals(if (tv) 32 else 262,tiles.size)
            assertEquals(tiles.size,tiles.distinctBy { it.id }.size)
            val ids=tiles.flatMap { it.catalogueRoutes }.map { media(0).copy(id=it) }.flatMap { tile ->
                val b=requireNotNull(CatalogueBrands.provider(tile))
                b.providerIds.map { b.region to it }
            }
            assertEquals(ids.distinct(),ids)
            val tile=if(tv) CatalogueGroups.search(app,"HBO").single { it.title=="HBO" && it.id.startsWith("provider/") } else tiles.single { it.title=="HBO" }
            val max=requireNotNull(CatalogueBrands.provider(tile))
            assertEquals(listOf(1899,384,1825),max.providerIds)
            assertEquals("US",max.region)
            assertEquals(3186,CatalogueBrands.find("Max")?.network)
            val client=TmdbClient({null},{},{ url,_ ->
                assertTrue(url,"with_watch_providers=1899%7C384%7C1825&watch_region=US" in url)
                assertFalse("with_networks=" in url)
                val page=url.substringAfter("page=").substringBefore('&').toInt()
                val first=(page-1)*20+1
                val rows=(first..minOf(first+19,151)).joinToString(",") {
                    """{"id":$it,"title":"Film $it","name":"Series $it"}"""
                }
                OnibiHttp.Response(200,"""{"page":$page,"total_pages":8,"results":[$rows]}""")
            },"https://metadata.example.org/api/tmdb")
            val pager=CataloguePager { client.browse(tv,it,category=tile,provider=max) }
            val pages=(0..3).map { pager.page(it) }
            assertEquals(listOf(49,49,49,4),pages.map { it.items.size })
            assertEquals((1..151).toList(),pages.flatMap { page -> page.items.map { it.tmdbId } })
            assertFalse(pages.last().more)
            assertSame(pages[1],pager.page(1))
        }
    }

    @Test fun mergedProviderKeepsEveryTitleAcrossMarketsAndBackNavigation() {
        val amazon=Directory.bundled(app,true).single { it.title=="Amazon" }
        assertTrue(amazon.catalogueRoutes.size>2)
        val family=FamilyPages(amazon.copy(catalogueRoutes=amazon.catalogueRoutes.filter { it.contains("2100") })) { true }
        val seen=mutableListOf<String>()
        val pager=CataloguePager {
            family.read { route,n,_ ->
                seen+=route.region+n
                val start=if (route.region=="US") 1 else 11
                val rows=(0..19).map { media(start+(n-1)*20+it) }
                CatalogueBatch(rows,n<5,"Fixture")
            }
        }
        val pages=(0..2).map { pager.page(it) }
        assertEquals(listOf(49,49,12),pages.map { it.items.size })
        assertEquals((1..110).map { media(it).id }.toSet(),pages.flatMap { it.items }.map { it.id }.toSet())
        assertSame(pages[0],pager.page(0))
        assertEquals((1..5).flatMap { listOf("US$it","GB$it") },seen)
        assertFalse(pages.last().more)
    }

    @Test fun liveDirectoriesIncludeNewNamesAfterTheFirstPageAndDoNotCrossRegions() {
        val services=Directory.parseProviders(JSONObject("""{"results":[
            {"provider_id":8991,"provider_name":"Fixture TV","display_priorities":{"GB":0,"US":3,"DE":4}},
            {"provider_id":8992,"provider_name":"Other","display_priorities":{"US":1}},
            {"provider_id":8993,"provider_name":"Fixture DE","display_priorities":{"DE":1}}]}"""))
        assertEquals(setOf("provider/GB/8991","provider/US/8991"),services.filter { it.title.startsWith("Fixture") }.map { it.id }.toSet())
        val service=TraktClient(app) { request ->
            assertTrue(request.startsWith("networks?page="))
            val page=request.substringAfter("page=").substringBefore('&').toInt()
            val first=(page-1)*100+1
            val data=(first..minOf(243,first+99)).joinToString(",","[","]") {
                if (it%2==0) """{"name":"Channel $it"}""" else """"Channel $it""""
            }
            OnibiHttp.Response(200,data,pageNumber=page,pageCount=3,pageLimit=100,itemCount=243)
        }
        val networks=CatalogueBrands.networks(service.networkDirectory().asSequence()+sequenceOf("Max","HBO Max"))
        assertEquals(243,networks.count { it.title.startsWith("Channel ") })
        assertTrue(networks.any { it.id=="network/Channel 243" })
        assertEquals(1,networks.count { it.title=="HBO Max" || it.title=="Max" })
    }

    @Test fun rowAppendSkipsEntireSeedPagesKeepsTheFooterAndRejectsStaleRows() {
        val seed=MediaRow("Recommended",RowStyle.POSTER,(1..101).map(::media))
            .withCatalogue("tv","TV Shows Recommended",null)
        val footer=requireNotNull(ShelfPages.link(seed,"TV Shows Recommended"))
        val pager=CataloguePager { n ->
            val start=(n-1)*17+1
            CatalogueBatch((start..minOf(370,start+16)).map(::media),start+16<370,"Service")
        }
        val shelf=ShelfPages(seed,"viewer",footer,pager)
        assertEquals("show102",shelf.append(shelf.read(0)))
        assertTrue(shelf.matches(seed,"viewer"))
        assertFalse(shelf.matches(seed,"other"))
        assertFalse(shelf.matches(seed.copy(items=seed.items.drop(1)),"viewer"))
        while (shelf.more) shelf.append(shelf.read(shelf.next))
        val result=shelf.display(seed).items
        assertEquals((1..370).map(::media)+footer,result)
    }

    @Test fun aLargeDiscoveryQueryContinuesByYearWithoutDroppingTheOriginalFilter() {
        val requests=mutableListOf<Pair<Int,Int?>>()
        val cursor=DiscoverPages(2026)
        repeat(503) {
            cursor.read { page,part ->
                val year=part.year
                requests.add(page to year)
                CatalogueBatch(emptyList(),page<(if (year==null) 500 else 2),"Source",
                    numbered=true,overflow=year==null && page==500)
            }
        }
        assertEquals(listOf(500 to null,1 to 2027,2 to 2027,1 to 2026),requests.takeLast(4))
        val brand=requireNotNull(CatalogueBrands.find("HBO Max"))
        val tmdb=TmdbClient({null},{},{ url,_ ->
            assertTrue(url,"with_watch_providers=1899%7C384&watch_region=US&first_air_date_year=2026" in url)
            OnibiHttp.Response(200,"""{"page":1,"total_pages":5,"results":[]}""")
        },"https://metadata.example.org/api/tmdb")
        tmdb.browse(true,1,category=brand.tile(false),provider=brand,discoverYear=2026)
    }

    @Test fun repeatedFilteredRowsAndSparsePagesDoNotHideLaterResults() {
        val pager=CataloguePager { n ->
            CatalogueBatch(if (n<14) listOf(media(1)) else (2..50).map(::media),n<14,"Numbered",numbered=true)
        }
        val partial=pager.page(0)
        assertTrue(partial.sparse && partial.more)
        assertEquals((1..49).map(::media),pager.page(0).items)
        assertEquals(listOf(media(50)),pager.page(1).items)
        assertFalse(pager.page(1).more)
    }

    @Test fun ratingAndGenreDirectoriesRetainServiceFiltersAndTmdbOnlyTitles() {
        for (tv in listOf(true,false)) {
            val type=if (tv) "shows" else "movies"
            val section=if (tv) "tv" else "movies"
            val client=TraktClient(app) { path ->
                when (path) {
                    "certifications/$type" -> OnibiHttp.Response(200,
                        """{"us":[{"name":"Extra rating","slug":"extra"}],"gb":[{"name":"Other","slug":"other"}]}""")
                    "genres/$type" -> OnibiHttp.Response(200,
                        """[{"name":"Long genre label","slug":"short"},{"name":"Drama","slug":"drama"}]""")
                    else -> {
                        assertTrue(path.startsWith("$type/watched/all?"))
                        assertTrue("genres=short&" in path || "certifications=extra&" in path)
                        val n=path.substringAfter("page=").substringBefore('&').toInt()
                        OnibiHttp.Response(200,"""[{"title":"Item","ids":{"tmdb":$n}}]""",
                            pageNumber=n,pageCount=3,pageLimit=1)
                    }
                }
            }
            val data=ConnectedShelves(rows=mapOf("Genres" to client.filterDirectory(tv,true),
                HomeCollections.RATINGS to client.filterDirectory(tv,false)))
            fun load(name: String)=data.homeRow(MediaRow(name,RowStyle.TILE,emptyList()),section)!!.items
            assertEquals(1,load("Genres").count { it.title=="Drama" })
            assertFalse(load(HomeCollections.RATINGS).any { it.title=="Other" })
            val loader=ConnectedShelfLoader(app)
            for (item in listOf(load("Genres").single { it.title=="Long genre label" },
                    load(HomeCollections.RATINGS).single { it.title=="Extra rating" })) {
                val pager=CataloguePager { page ->
                    val (titles,more,numbered)=client.filterPage(tv,item,page)
                    CatalogueBatch(titles.map(loader::media),more,"Trakt",numbered)
                }
                val result=pager.page(0)
                assertFalse(result.more)
                assertEquals(listOf(1,2,3),result.items.map { it.tmdbId })
                assertTrue(result.items.all { it.imdbId==null && it.id.startsWith("tmdb:") })
            }
        }
    }

    @Test fun aniListTagsAndStudiosUseTheirOwnPagedQueries() {
        val client=AniListClient(app) { query,args ->
            when {
                "MediaTagCollection" in query -> JSONObject("""{"GenreCollection":["Drama"],"MediaTagCollection":[
                    {"name":"Current"},{"name":"Hidden","isGeneralSpoiler":true},{"name":"Adult","isAdult":true}]}""")
                "studios(sort:" in query -> {
                    assertTrue("page: 4" in query)
                    JSONObject("""{"Page":{"pageInfo":{"hasNextPage":true},"studios":[{"name":"Studio X","id":374}]}}""")
                }
                else -> {
                    assertEquals("Current",args.getString("tag"))
                    assertFalse(args.has("genre"))
                    assertTrue("page: 3, perPage: 49" in query)
                    JSONObject("""{"Page":{"pageInfo":{"hasNextPage":true},"media":[]}}""")
                }
            }
        }
        val tags=client.directory()
        assertEquals(listOf("genre:Drama","tag/Current"),tags.map { it.id })
        assertTrue(client.browse(3,null,"Current",false,ConnectedShelfLoader(app)::media,tags.last()).more)
        assertEquals("studio/374",client.studios(4).items.single().id)
    }
}
