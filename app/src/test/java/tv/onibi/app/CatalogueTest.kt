package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class CatalogueTest {
    private fun title(n: Int)=MediaItem("$n","Film $n","","",ItemKind.MOVIE)

    @Test fun fullPagesCarryOverBetweenRemoteBatchesWithoutSkippingOrRepeating() {
        val calls=mutableListOf<Int>()
        val pager=CataloguePager { n ->
            calls+=n
            val first=(n-1)*19+1
            CatalogueBatch((first..minOf(114,first+19)).map(::title),n<6,"Test")
        }
        val first=pager.page(0)
        assertEquals(listOf(1,2,3),calls)
        val second=pager.page(1)
        val third=pager.page(2)
        assertEquals(listOf(49,49,16),listOf(first,second,third).map { it.items.size })
        assertFalse(third.more)
        assertEquals((1..114).map(::title),first.items+second.items+third.items)
        assertSame(first,pager.page(0))
        assertSame(second,pager.page(1))
        assertEquals((1..6).toList(),calls)
        assertFalse(CataloguePager.local((1..49).map(::title)).page(0).more)
    }

    @Test fun interruptedPageCanRetryWithoutDroppingTheBufferOrRestarting() {
        var fail=true
        val pager=CataloguePager { page ->
            if (page==2 && fail) { fail=false; throw java.io.IOException() }
            CatalogueBatch(((page-1)*20+1..page*20).map(::title),page<3,"Test")
        }
        val first=pager.page(0)
        assertTrue(first.retry)
        assertEquals(20,first.items.size)
        assertEquals((1..49).map(::title),pager.page(0).items)
        assertEquals((50..60).map(::title),pager.page(1).items)
    }

    @Test fun handlesFilteredEmptyResultsAndProvidersThatRepeatTheSamePage() {
        val pager=CataloguePager { n -> CatalogueBatch(if (n<3) emptyList() else listOf(title(1)),true,"Test") }
        assertEquals(PosterPage(0,listOf(title(1)),false,"Test"),pager.page(0))
        val exact=CataloguePager { n -> CatalogueBatch(if (n==1) (1..49).map(::title) else emptyList(),n==1,"Test") }
        assertTrue(exact.page(0).more)
        assertFalse(exact.page(1).more)
        assertEquals(0,exact.page(0).index)
    }

    @Test fun discoverUsesTheRightGenreNamespaceAndCarriesPosters() {
        val urls=mutableListOf<String>()
        val client=TmdbClient({null},{},{ url,headers ->
            assertTrue(headers.isEmpty())
            urls+=url
            OnibiHttp.Response(200,"""{"page":3,"total_pages":5,"results":[
                {"id":21,"name":"The Pilot","first_air_date":"2024-02-01","poster_path":"/pilot.jpg"},
                {"id":22,"adult":true,"name":"Excluded"},{"id":23,"media_type":"movie","title":"Film"}]}""")
        },"https://metadata.example.org/api/tmdb")
        val result=client.browse(true,3,category=title(1),genre=CatalogueBrands.genre("Action",true))
        assertTrue(result.more)
        assertEquals("The Pilot",result.items.single().title)
        assertTrue(result.items.single().posterUrl!!.endsWith("/pilot.jpg"))
        assertTrue("with_genres=10759" in urls.last() && "page=3" in urls.last())
        assertEquals(28,CatalogueBrands.genre("Action",false))
        val abc=CatalogueBrands.networks(emptySequence()).first { it.title=="ABC" }
        assertNotNull(Artwork.address(abc.logoUrl))
        // An unsupported network lookup must never change to a provider filter.
        assertThrows(ServiceError::class.java) {
            client.browse(true,3,category=abc,provider=CatalogueBrands.find("ABC"))
        }
        val provider=requireNotNull(CatalogueBrands.find("ABC"))
        val availability=client.browse(true,3,category=provider.tile(false),provider=provider)
        assertTrue("watch_region=US" in urls.last() && "with_watch_providers=148" in urls.last())
        assertTrue("JustWatch" in availability.source)
        assertFalse("with_networks=" in urls.last())
        val search=client.browse(true,3,"Pilot & Co.")
        assertTrue("query=Pilot" in urls.last() && "%26" in urls.last())
        assertEquals(21,search.items.single().tmdbId)
    }

    @Test fun sparseResultsKeepTheSamePageUntilFullAndStillReachTheEnd() {
        val pager=CataloguePager { n -> CatalogueBatch(if (n<=13) emptyList() else (1..55).map(::title),n<=13,"Multi") }
        assertTrue(pager.page(0).retry)
        assertEquals((1..49).map(::title),pager.page(0).items)
        assertEquals((50..55).map(::title),pager.page(1).items)
        assertFalse(pager.page(1).more)
    }

    @Test fun decadesPageAcrossYearsAndResumeAtTheExactYearAfterFailure() {
        val years=DiscoverPages.decade(2020,2022)
        var failed=false
        val pager=CataloguePager {
            years.read { page,part ->
                val year=requireNotNull(part.year)
                if (year==2021 && !failed) { failed=true; throw java.io.IOException() }
                CatalogueBatch((1..15).map { title(year*100+(page-1)*15+it) },page<2,"Year")
            }
        }
        val first=pager.page(0)
        assertTrue(first.retry)
        assertEquals(30,first.items.size)
        val complete=pager.page(0)
        assertEquals(49,complete.items.size)
        assertEquals((2022 downTo 2020).flatMap { year -> (1..30).map { title(year*100+it) } },
            complete.items+pager.page(1).items)
    }

    @Test fun everyCatalogueFilterUsesItsOwnParametersAndKeepsThePage() {
        val urls=mutableListOf<String>()
        val client=TmdbClient({null},{},{ url,_ ->
            urls+=url
            OnibiHttp.Response(200,"""{"page":2,"total_pages":22,"results":[]}""")
        },"https://metadata.example.org/api/tmdb")
        fun category(key: String,label: String)=title(1).copy(id="$key/$label",title=label,kind=ItemKind.CATEGORY)
        for (tv in listOf(true,false)) {
            client.browse(tv,2,category=category("year","1999"))
            assertTrue((if (tv) "first_air_date_year=1999" else "primary_release_year=1999") in urls.last())
            for (name in CatalogueBrands.genres(tv)) {
                val id=requireNotNull(CatalogueBrands.genre(name,tv)) { name }
                client.browse(tv,2,category=category("genre",name),genre=id)
                assertTrue("with_genres=$id" in urls.last())
            }
            for (tile in CatalogueBrands.providerTiles(emptyList())) {
                val brand=requireNotNull(CatalogueBrands.find(tile.title))
                client.browse(tv,2,category=tile,provider=brand)
                assertTrue("with_watch_providers=${brand.provider}" in urls.last())
            }
            for (list in listOf("name","year","rating")) {
                client.browse(tv,2,category=category("sort",list))
                assertTrue("sort_by=" in urls.last())
            }
        }
        assertTrue(urls.all { "page=2" in it })
        assertEquals("languages=es",traktFilter(category("language","Spanish")))
        assertEquals("certifications=tv-14",traktFilter(category("certificate","TV-14")))
        assertEquals("studios=456",traktFilter(category("studio","456")))
        assertEquals("genres=crime",traktFilter(category("genre","Crime")))
    }

    @Test fun catalogueRetainsEveryTitleWhenTheBackendReturnsLargerBatches() {
        val rows=(1..60).joinToString(",") { """{"id":$it,"title":"Film $it"}""" }
        val client=TmdbClient({null},{},{ _,_ ->
            OnibiHttp.Response(200,"""{"page":1,"total_pages":1,"results":[$rows]}""")
        },"https://metadata.example.org/api/tmdb")
        val pager=CataloguePager { n -> client.browse(false,n,category=title(1),genre=28) }
        assertEquals((1..49).toList(),pager.page(0).items.map { it.tmdbId })
        assertEquals((50..60).toList(),pager.page(1).items.map { it.tmdbId })
        assertFalse(pager.page(1).more)
    }

    @Test fun viewAllUsesOriginalSlotAndCorrectCatalogueEvenIfLabelChanges() {
        val row=MediaRow("Title",RowStyle.POSTER,listOf(title(1)))
        fun open(section: String,slot: String,label: String?=null)=row.withCatalogue(section,slot,label).items.last().id
        assertEquals("trakt/watchlist",open("tv","TV Shows Watchlist"))
        assertEquals("trakt/list:12",open("movies","list:12","Custom"))
        assertEquals("chart/trending",open("tv","TV Shows Recommended","Trending This Week"))
        assertEquals("chart/Top Rated",open("anime-otaku","Current","Top Rated"))
        assertEquals("chart/Trending",open("anime-otaku","Anime Trending"))
        val items=listOf(title(1).copy(studios=mapOf(37 to "Studio")))
        assertEquals("studio/37",HomeCollections.row(HomeCollections.STUDIOS,items)!!.single().id)
        assertTrue(HomeCollections.row(HomeCollections.YEARS,items)!!.any { it.title=="1990" })
        assertTrue(HomeCollections.row(HomeCollections.DECADES,items)!!.any { it.title=="1940s" })
    }

    @Test fun channelNamesKeepRegionAndOnlyKnownIconsAreRequested() {
        val bbc=XtreamChannel("1","UK | BBC One FHD","1","BBC1.uk")
        assertTrue(ChannelBrand.lookup(bbc)!!.endsWith("/united-kingdom/bbc-one-uk.png"))
        assertNull(ChannelBrand.lookup(bbc.copy(name="CO | BBC One",guideId="BBC1.co")))
        assertNull(ChannelBrand.lookup(bbc.copy(name="UK | Unlisted subscriber 238",guideId="")))
        assertEquals(listOf(bbc),stationMatches(listOf(bbc),"bbcone"))
        assertEquals(listOf(bbc),stationMatches(listOf(bbc),"1"))
    }
}
