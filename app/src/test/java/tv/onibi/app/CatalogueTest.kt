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
        val fallback=client.browse(true,3,category=abc,provider=CatalogueBrands.find("ABC"),useProvider=true)
        assertTrue("watch_region=US" in urls.last() && "with_watch_providers=148" in urls.last())
        assertTrue("JustWatch" in fallback.source)
        assertFalse("with_networks=" in urls.last())
        val search=client.browse(true,3,"Pilot & Co.")
        assertTrue("query=Pilot" in urls.last() && "%26" in urls.last())
        assertEquals(21,search.items.single().tmdbId)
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
