package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TraktProgressTest {
    private fun show(id: Int) = JSONObject().put("title","Show $id").put("year",2020)
        .put("ids",JSONObject().put("trakt",id).put("imdb","tt${1000000+id}").put("tmdb",id))

    private fun episode(number: Int) = JSONObject().put("season",2).put("number",number)
        .put("first_aired","2020-03-01T00:00:00Z")

    private fun record(id: Int) = JSONObject().put("show",show(id)).put("progress",
        JSONObject().put("aired",12).put("completed",3).put("next_episode",episode(4)))

    @Test fun pageHeadersWinOverRequestedSizeAndAllThreeShelvesCanExceedThirty() {
        val requests=mutableListOf<String>()
        val entries=traktPages("sync/progress/watched?extended=full",{ url ->
            requests+=url
            val page=requests.size
            val rows=JSONArray()
            for (i in 1..12) rows.put(record(12*(page-1)+i))
            OnibiHttp.Response(200,rows.toString(),pageNumber=page,pageCount=4,pageLimit=12,itemCount=48)
        }) { parseTvPage(it,TvFeed.WATCHED) }
        assertEquals(4,requests.size)
        assertTrue(requests.last().endsWith("&page=4&limit=100"))
        val remote=TraktTvProgress.from(entries,emptyList())
        val paused=remote.next.map { it.copy(progressPercent=25.0) }
        val rows=mutableMapOf("In Progress Episodes" to paused)
        tvRows(rows,remote,emptyList(),emptySet())
        for (name in listOf("In Progress","Next Episodes","In Progress Episodes")) assertEquals(48,rows.getValue(name).size)
        assertEquals("Show 48",rows.getValue("In Progress").last().title)
        assertEquals(25.0,rows.getValue("Next Episodes").last().progressPercent)
    }

    @Test fun wholeShowsAreNotLostBetweenEpisodesAndOldPausesDoNotHideTheNextEpisode() {
        val source=JSONArray().put(record(1)).put(record(2)).put(record(3))
        source.getJSONObject(2).getJSONObject("progress").put("completed",12)
        val paused=JSONArray().put(JSONObject().put("show",show(1)).put("episode",episode(1)).put("progress",12))
            .put(JSONObject().put("show",show(1)).put("episode",episode(2)).put("progress",16))
        val rows=mutableMapOf("In Progress Episodes" to parseTvPage(paused,TvFeed.PAUSED).mapNotNull { it.next })
        val remote=TraktTvProgress.from(parseTvPage(source,TvFeed.WATCHED),emptyList())
        tvRows(rows,remote,emptyList(),setOf("tt1000002:2:4"))
        assertEquals(2,rows.getValue("In Progress").size)
        assertEquals(2,rows.getValue("In Progress Episodes").size)
        assertEquals("tt1000001:2:4",rows.getValue("Next Episodes").single().id)
    }

    @Test fun missingImdbRequiresRecoveryAndFutureEpisodesRemainOutOfNext() {
        val a=record(1)
        val b=record(2)
        a.getJSONObject("show").getJSONObject("ids").remove("imdb")
        b.getJSONObject("progress").getJSONObject("next_episode").put("first_aired","2999-03-01T00:00:00Z")
        val result=parseTvPage(JSONArray().put(a).put(b),TvFeed.WATCHED)
        assertEquals(2,result.size)
        assertNotNull(result.first().next)
        assertNull(result.first().next?.playbackTitle())
        assertNull(result.last().next)
    }

    @Test(expected=ServiceError::class) fun repeatedServerPageIsNeverPublishedAsACompleteList() {
        traktPages("sync/progress/watched",{ OnibiHttp.Response(200,"[1]",pageCount=3) }) { listOf(1) }
    }

    @Test fun longShelfWindowsFollowTheRequestedTitleAndClampAfterRemoval() {
        assertEquals(0,shelfWindowStart(83,40,39))
        assertEquals(40,shelfWindowStart(83,0,40))
        assertEquals(80,shelfWindowStart(83,40,82))
        assertEquals(40,shelfWindowStart(55,80,-1))
        assertEquals(0,shelfWindowStart(0,40,-1))
    }
}
