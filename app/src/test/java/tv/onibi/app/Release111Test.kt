package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class Release111Test {
    private fun channel(raw:String,folder:String="US| 24/7 TV",id:String="1")=
        XtreamChannel(id,raw,null,groupName=folder,groupId=folder)

    @Test fun normalizesProviderDecorationsBeforeSearchAndSort() {
        val variants=listOf("Breaking Bad","US| 24/7 Breaking Bad RAW 60fps","UK| 24/7 | Breaking Bad FHD",
            "24/7 Breaking Bad ᴿᴬᵂ ⁶⁰ᶠᵖˢ","US| 24/7 Breaking Bad ᴴᴰ/ᴿᴬᵂ ⁶⁰ᶠᵖˢ","US| 24/7 Breaking Bad HD/RAW 60fps",
            "24/7 | Breaking Bad | HD","24/7 | Breaking Bad [1080p]","24/7 | Breaking Bad (HD)",
            "24/7 | 034: Breaking Bad","24/7 | Breaking Bad S02E05","24/7 | Breaking Bad (2008)",
            "24/7 | Breaking Bad [US]","24/7 | Breaking Bad 1080p","UK| Breaking Bad 24/7 HD",
            "US: 24/7 Breaking Bad HEVC","24/7 Breaking Bad • EN","24/7 Breaking Bad +1","24/7 | Breaking Bad - Season 2",
            "24/7 Breaking Bad ᴴᴰ","24/7 Breaking Bad ᴿᴬᵂ","24/7 Breaking Bad 60ᶠᵖˢ")
        variants.forEach { assertEquals(it,"Breaking Bad",LiveDirectory.poster(channel(it))?.title) }
        assertEquals("The Last of Us",LiveDirectory.poster(channel("US| 24/7 The Last of Us"))?.title)
        assertEquals("2008",LiveDirectory.poster(channel("24/7 | Breaking Bad (2008) HD"))?.year)
        assertEquals("Brooklyn Nine-Nine",LiveDirectory.poster(channel("24/7 | Brooklyn Nine-Nine"))?.title)
        for (raw in listOf("24/7 | https://example.invalid/key","24/7 | title?a=1","US| 24/7 name@example.test"))
            assertNull(LiveDirectory.poster(channel(raw)))
    }

    @Test fun sortedAcrossAllAndIndividualFoldersWithVariantsIntact() {
        val a="US| 24/7 Animation ᴿᴬᵂ"; val b="UK| 24/7 Comedy ᴴᴰ/ᴿᴬᵂ"
        val index=LiveDirectory.Index(emptyMap())
        listOf(channel("24/7 The Simpsons",a,"x"),channel("US| Ghosts",b,"c"),channel("UK | Friends ᴴᴰ",b,"a"),
            channel("UK| 24/7 Friends 4K",b,"b"),channel("US| 24/7 Ávatar",a,"d")).forEach(index::add)
        val ordered=index.nonstop
        assertEquals(listOf("d","a","b","c","x"),ordered.map { it.id })
        assertEquals(listOf("a","b","c"),ordered.filter { it.groupId==b }.map { it.id })
        assertEquals(listOf(a,b),index.folders().getValue("24/7").map { it.name })
        assertEquals("UK| 24/7 Friends 4K",ordered[2].name)
    }

    private val results="""{"results":[
      {"media_type":"tv","id":1,"name":"Ghosts","origin_country":["GB"],"first_air_date":"2019-01-01","poster_path":"/uk.jpg"},
      {"media_type":"tv","id":2,"name":"Ghosts","origin_country":["US"],"first_air_date":"2021-01-01","poster_path":"/us.jpg"},
      {"media_type":"movie","id":3,"title":"Ghosts","release_date":"1997-01-01","poster_path":"/film.jpg"},
      {"media_type":"person","id":4,"name":"Ghosts","poster_path":"/wrong.jpg"},
      {"media_type":"tv","id":5,"name":"Ghosts","origin_country":["GB"],"first_air_date":"1995-01-01","poster_path":"/old.jpg"}]}"""

    @Test fun matchUsesYearCountryAndExplicitIdsWithoutCrossingTypes() {
        var calls=0
        val client=TmdbClient({null},{},{url,headers ->
            calls++
            assertTrue(headers.isEmpty())
            assertEquals("https://onibi-metadata.vercel.app/api/tmdb?path=%2Fsearch%2Fmulti&query=Ghosts",url)
            OnibiHttp.Response(200,results)
        },"https://onibi-metadata.vercel.app/api/tmdb")
        fun resolve(c:XtreamChannel)=client.channelPoster(requireNotNull(LiveDirectory.poster(c)))?.substringAfterLast('/')
        assertEquals("us.jpg",resolve(channel("US| 24/7 Ghosts HD/RAW")))
        assertEquals("uk.jpg",resolve(channel("US| 24/7 Ghosts (2019)")))
        assertEquals("film.jpg",resolve(channel("24/7 Ghosts","UK| 24/7 MOVIES")))
        assertNull(resolve(channel("UK| 24/7 Ghosts")))
        assertNull(resolve(channel("24/7 Ghosts","24/7 Drama")))
        assertNull(resolve(channel("24/7 Ghosts (1997)","US| 24/7 TV")))
        assertEquals("old.jpg",resolve(channel("24/7 Ghosts").copy(guideId="tmdb:tv:5")))
        assertEquals(7,calls)
    }

    @Test fun staleMissExpiresSoonerThanResolvedArtwork() {
        assertFalse(LiveDirectory.fresh(0,false,500))
        assertTrue(LiveDirectory.fresh(50,false,1849))
        assertFalse(LiveDirectory.fresh(50,false,1850))
        assertTrue(LiveDirectory.fresh(50,true,1850))
        assertFalse(LiveDirectory.fresh(50,true,604850))
        assertFalse(LiveDirectory.fresh(90,true,30))
    }

    @Test fun weatherRequiresRecentPlausibleDataAndUsesCelsius() {
        val now=1800000000000L
        val data=JSONObject("""{"schema":1,"observed_at":1800000000,"temperature_c":5.8,"weather_code":61,"is_day":0}""")
        val reading=Weather.parse(data,now)
        assertEquals("6°C · Rain",reading.text)
        assertFalse(reading.day)
        assertTrue(reading.fresh(now+Weather.STALE-1))
        assertFalse(reading.fresh(now+Weather.STALE))
        assertFalse(reading.fresh(now-Weather.REFRESH-1))
        listOf("temperature_c" to 400,"weather_code" to 700,"schema" to 2,"is_day" to -1).forEach { (k,v) ->
            assertTrue(runCatching { Weather.parse(JSONObject(data.toString()).put(k,v),now) }.isFailure)
        }
    }
}
