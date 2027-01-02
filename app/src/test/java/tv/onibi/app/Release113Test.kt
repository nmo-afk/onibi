package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

internal class Release113Test {
    private fun channel(title:String,id:String="feed")=XtreamChannel(id,title,null,groupName="24/7")
    private fun hint(title:String)=requireNotNull(LiveDirectory.poster(channel(title)))

    @Test fun ignoreOnlyOneInitialArticleAfterCleaningWithoutRewritingOrDroppingFeeds() {
        val names=listOf("US| 24/7 THE    Simpsons 4K","Spooks","24/7 The Office","Theory","The 100",
            "A Story","Seinfeld","UK| The Simpsons UHD","On the Road","The The Band")
        val rows=names.mapIndexed { i,s -> channel(s,"$i") }
        val result=LiveDirectory.sorted(rows)
        assertEquals(listOf(4,5,2,8,6,0,7,1,9,3),result.map { it.id.toInt() })
        assertSame(rows[0],result[5])
        assertEquals("The Office",hint(names[2]).title)
        assertEquals("THIS IS US",LiveDirectory.title("24/7 THIS IS US HD"))
    }

    @Test fun guideFormattingDoesNotMergeRegionsShiftsOrAmbiguousChannels() {
        val matcher=GuideMatcher()
        matcher.station("a","4K | UK | BBC One UHD 3840x2160","","4K | UHD 3840p")
        matcher.station("a2","4K | UK | BBC One 3840 × 2160","","")
        matcher.station("b","4K | UK | BBC One +1 UHD","","")
        matcher.station("c","UK | News 4K","","")
        matcher.station("d","UK | Local HD","official.uk","")
        matcher.feed("bbc1.us","BBC One HD")
        matcher.feed("bbc1.uk","BBC One FHD")
        matcher.feed("north.uk","News")
        matcher.feed("south.uk","News")
        matcher.feed("wrong.uk","Local HD")
        matcher.feed("official.uk","Local")
        val out=mutableMapOf<String,String>()
        matcher.save { k,v -> out[k]=v }
        assertEquals(mapOf("a" to "bbc1.uk","a2" to "bbc1.uk"),out)
    }

    @Test fun targetsAndProviderLabelsAreSeparateFromDatesAndLineups() {
        assertEquals("Bluey",hint("EN: ONEPLAY Bluey").title)
        assertEquals("Masha and the Bear",hint("ONEPLAY Masha&Bear").title)
        assertEquals("Chappelle's Show",hint("CHAPPELLES SHOW").title)
        assertEquals("Adam Sandler",hint("ADAMSANDLER").title)
        assertEquals("1982",hint("Knight Rider 1982-1986").year)
        assertEquals("The Bernie Mac Show",hint("Bernie Mac 2001").title)
        assertNull(hint("The 100").year)
        for (label in listOf("ONEPLAY Adventure 12","Netflix Action 2","Disney+ Marvel",
            "## MOVIES ##","Family Movies","ONEPLAY https://example.invalid/x","ONEPLAY Name?token=1")) {
            assertNull(label,LiveDirectory.poster(channel(label)))
        }
        assertNotNull(ChannelLabels.brand("Disney+ Marvel"))
        assertNull(LiveDirectory.programme(channel("Netflix 2"),"Netflix 2"))
        assertNull(LiveDirectory.programme(channel("Netflix 2"),"No information"))
        assertNull(LiveDirectory.programme(channel("Netflix 2"),"https://example.invalid/stream"))
        assertNull(LiveDirectory.programme(channel("The Office"),"Pilot",hint("The Office")))
        assertEquals("2005",LiveDirectory.programme(channel("The Office"),"The Office (2005)",hint("The Office"))?.year)
        assertEquals("The Office",LiveDirectory.programme(channel("Netflix 2"),"The Office (2005)")?.title)
        assertEquals("2005",LiveDirectory.programme(channel("Netflix 2"),"The Office (2005)")?.year)
    }

    @Test fun editionPickerOffersSeparateYearsAndRejectsUnsafeSearchText() {
        val api=TmdbClient({null},{},{ _,_ ->
            OnibiHttp.Response(200,"""{"results":[
                {"media_type":"tv","id":1,"name":"Crossing","first_air_date":"1990-03-01","poster_path":"/first.jpg"},
                {"media_type":"tv","id":2,"name":"Crossing","first_air_date":"2022-06-02","poster_path":"/second.jpg"},
                {"media_type":"tv","id":3,"name":"Crossing","poster_path":"/hidden.jpg","adult":true}
            ]}""")
        },"https://metadata.example.invalid/api/tmdb")
        assertNull(api.channelPoster(hint("Crossing")))
        val choices=api.coverChoices("Crossing")
        assertEquals(2,choices.size)
        assertTrue(choices[0].first.contains("1990"))
        assertTrue(choices[1].first.contains("2022"))
        assertTrue(choices[1].second.endsWith("/second.jpg"))
        assertTrue(runCatching { api.coverChoices("title?secret=1") }.isFailure)
    }

    @Test fun roleAndIdentityBeatPopularityAndNoUnrelatedCollectionIsUsed() {
        fun api(body:String,details:String="{}")=TmdbClient({null},{},{ url,_ ->
            OnibiHttp.Response(200,if ("multi" in url) """{"results":[$body]}""" else details)
        },"https://metadata.example.invalid/api/tmdb")
        fun person(id:Int,role:String)="""{"media_type":"person","id":$id,"name":"Christopher Nolan","known_for_department":"$role","profile_path":"/$id.jpg"}"""
        val director=hint("Christopher Nolan")
        assertNull(api(person(42,"Directing")).channelPoster(director))
        assertNull(api(person(525,"Acting")).channelPoster(director))
        assertTrue(api(person(42,"Directing")+","+person(525,"Directing")).channelPoster(director)!!.endsWith("/525.jpg"))
        val films=hint("Fast and Furious")
        assertEquals(films,hint("ONEPLAY - Fast&Furious"))
        val row="""{"media_type":"movie","id":1,"title":"The Fast and the Furious","poster_path":"/seed.jpg"}"""
        fun group(name:String) = """{"id":1,"belongs_to_collection":{"name":"$name Collection","poster_path":"/group.jpg"}}"""
        assertNull(api(row,group("Different")).channelPoster(films))
        assertTrue(api(row,group("Fast & Furious")).channelPoster(films)!!.endsWith("/group.jpg"))
    }
}
