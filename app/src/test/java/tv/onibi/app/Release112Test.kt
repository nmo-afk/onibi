package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class Release112Test {
    private fun hint(title:String,kind:String="TV")=
        LiveDirectory.poster(XtreamChannel("123","US| 24/7 $title RAW 60fps",null,groupName="US| 24/7 $kind"))
    private fun api(get:(String)->String)=TmdbClient({null},{},{ url,_ ->
        OnibiHttp.Response(200,get(url))
    },"https://metadata.example.org/api/tmdb")
    private fun rows(body:String)="""{"results":[$body]}"""
    private fun tv(name:String,id:Int,path:String,year:Int=2011,genres:String="[]")=
        """{"media_type":"tv","name":"$name","id":$id,"poster_path":$path,"genre_ids":$genres,"first_air_date":"$year-01-01"}"""

    @Test fun validPunctuationAndAliasesAreEncodedAsTitleText() {
        for (text in listOf("Drake & Josh","Austin and Ally","Daisy Jones and the Six","Are You Afraid of the Dark?")) {
            val query=requireNotNull(hint(text))
            val client=api { url ->
                assertEquals(1,url.count { it=='&' })
                assertEquals(1,url.count { it=='?' })
                rows(tv(query.title,1,"\"/ok.jpg\""))
            }
            assertTrue(requireNotNull(client.channelPoster(query)).endsWith("/ok.jpg"))
        }
        for (text in listOf("title?a=1","user@site","https://secret.invalid/a","www.example.test",
            "foo%3Fpass","foo&secret=bar","US|Ａ＝Ｂ","A/B","Box Office 2022 3","### DISNEY+ ###")) {
            assertNull(text,hint(text))
        }
        assertEquals("Austin & Ally",hint("Austin and Ally")?.title)
        assertEquals("CoComelon",hint("Cocomelon Popular Songs")?.title)
        assertEquals("All Elite Wrestling: Dynamite",hint("AEW Dynamite")?.title)
        assertEquals("The Crossover",hint("Crossover","Disney+")?.title)
    }

    @Test fun ambiguousRemakesNeedEvidenceAndInertRecordsCannotBlockGoodArt() {
        val client=api { rows(tv("DuckTales",7,"\"/old.jpg\"",1987)+","+tv("DuckTales",8,"\"/new.jpg\"",2017)) }
        assertNull(client.channelPoster(requireNotNull(hint("DuckTales"))))
        assertTrue(client.channelPoster(requireNotNull(hint("DuckTales (1987)")))!!.endsWith("/old.jpg"))
        val animated=api { rows(tv("Archer",7,"\"/cartoon.jpg\"",2009,"[16]")+","+tv("Archer",8,"\"/old.jpg\"",1975)) }
        assertTrue(animated.channelPoster(requireNotNull(hint("Archer","CARTOON")))!!.endsWith("/cartoon.jpg"))
        val empty=api { rows(tv("Arrow",7,"\"/valid.jpg\"")+","+tv("Arrow",8,"null")) }
        assertTrue(empty.channelPoster(requireNotNull(hint("Arrow")))!!.endsWith("/valid.jpg"))
        assertNull(empty.channelPoster(requireNotNull(hint("Arrow (1991)"))))
    }

    @Test fun exactActorAndMovieCollectionImagesNeverUseUnrelatedResults() {
        val actor=api { rows("""{"id":15,"media_type":"person","name":"Al Pacino","known_for_department":"Acting","profile_path":"/actor.jpg"}""") }
        assertTrue(actor.channelPoster(requireNotNull(hint("Al Pacino","MOVIES")))!!.endsWith("/actor.jpg"))
        assertNull(actor.channelPoster(requireNotNull(hint("Al"))))
        val franchise=api { url ->
            if ("search" in url) rows("""{"media_type":"movie","id":1,"title":"Blade","poster_path":"/film.jpg","backdrop_path":"/scene.jpg"}""")
            else """{"id":1,"belongs_to_collection":{"poster_path":"/series.jpg"},"images":{"posters":[{"file_path":"/alt.jpg","iso_639_1":"en"}]}}"""
        }
        val q=requireNotNull(hint("Blade Movies"))
        assertEquals(listOf("series.jpg","film.jpg","alt.jpg","scene.jpg"),franchise.channelArtwork(q).map { it.substringAfterLast('/') })
        assertEquals("film.jpg",franchise.channelArtwork(q,"https://image.tmdb.org/t/p/w342/series.jpg").first().substringAfterLast('/'))
    }

    @Test fun remakesCanShareACollectionButNeverSelectAnArbitraryFilm() {
        fun movies(title:String)=api { url ->
            if ("search" in url) rows((1..2).joinToString(",") {
                """{"media_type":"movie","id":$it,"title":"Batman","poster_path":"/film$it.jpg"}"""
            }) else {
                val id=if (url.contains("movie%2F1")) 1 else 2
                """{"id":$id,"belongs_to_collection":{"name":"$title","poster_path":"/series.jpg"}}"""
            }
        }
        val q=requireNotNull(hint("Batman Movies"))
        assertTrue(movies("Batman Collection").channelPoster(q)!!.endsWith("/series.jpg"))
        assertNull(movies("Different Collection").channelPoster(q))
        assertNull(movies("Batman Collection").channelPoster(requireNotNull(hint("Batman","MOVIES"))))
    }

    @Test fun onlyRepeatedArtworkAcrossDifferentTitlesIsSuppressed() {
        val item=XtreamChannel("1","US| 24/7 Show HD",null,logo="poster",guideLogo="poster")
        val items=listOf(item,item.copy(id="2",name="UK| Show 4K",guideLogo="badge"),
            item.copy(id="3",name="Other show",logo="other",guideLogo="badge"))
        assertEquals(setOf("badge"),LiveDirectory.sharedArtwork(items))
    }

    @Test fun missingPosterChecksAlternativeBeforeBackdrop() {
        val client=api { url ->
            if ("search" in url) rows("""{"media_type":"tv","id":42,"name":"Wonder","backdrop_path":"/wide.jpg"}""")
            else """{"id":42,"images":{"posters":[{"file_path":"/second.jpg","iso_639_1":"en"}]}}"""
        }
        assertEquals(listOf("second.jpg","wide.jpg"),client.channelArtwork(requireNotNull(hint("Wonder"))).map { it.substringAfterLast('/') })
    }
}
