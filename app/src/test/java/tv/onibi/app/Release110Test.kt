package tv.onibi.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

internal class Release110Test {
    private fun media(n:Int)=MediaItem("anilist:$n","Example "+n.toString().padStart(3,'0'),"","",ItemKind.SHOW)
    @Test fun onlyTruncatedListsGetAViewAllTileAndItIsNeverCounted() {
        for ((name,n) in mapOf("Current" to 4,"Rewatching" to 2,"On Hold" to 12,"Plan to Watch" to 20)) {
            val row=MediaRow(name,RowStyle.POSTER,(1..n).map(::media))
            val data=ConnectedShelves(rows=mapOf(name to row.items))
            assertEquals(row,data.animePreview(row,name))
            assertEquals(n,data.animePreview(row,name).items.titleCount())
        }
        val row=MediaRow("Trending on AniList",RowStyle.POSTER,(1..20).map(::media))
        val data=ConnectedShelves(additionalAnime=setOf("Anime Trending"))
        assertEquals(21,data.animePreview(row,"Anime Trending").items.size)
        assertEquals(20,data.animePreview(row,"Anime Trending").items.titleCount())
        assertEquals(row,ConnectedShelves().animePreview(row,"Anime Trending"))
    }

    @Test fun planKeepsStableSampleAndSortsAcrossPageBoundaries() {
        val name="Plan to Watch"
        val all=(1..122).map(::media)
        val shuffled=all.shuffled(kotlin.random.Random(45))
        val data=ConnectedShelves(rows=mapOf(name to shuffled))
        val row=MediaRow(name,RowStyle.POSTER,shuffled)
        val first=data.animePreview(row,name)
        assertEquals(first,data.animePreview(row,name))
        assertTrue(first.items.take(20).any { it !in all.take(50) })
        assertEquals(20,first.items.titleCount())
        assertEquals("chart/Plan to Watch",first.items.last().id)
        assertNull(ShelfPages.link(first,name))
        val pages=CataloguePager.local(shuffled.alphabetical())
        val batch=(0..2).map { pages.page(it) }
        assertEquals(listOf(49,49,24),batch.map { it.items.size })
        assertEquals(all,batch.flatMap { it.items })
        assertFalse(batch.last().more)
    }

    @Test fun duplicateYearAndGenreAreDisplayedOnce() {
        val m=media(5).copy(subtitle="2022  ·  Mystery",year=2022,tags=listOf("Mystery","Drama","Mystery"))
        assertEquals("2022   ·   Mystery   ·   Drama",titleMetadata(m))
    }

    @Test fun statusEditsLeaveProgressAloneAndRejectStaleEntries() {
        val calls=mutableListOf<String>()
        val service=AniListEditor("123") { query ->
            calls+=query
            if ("mutation" in query) JSONObject("""{"SaveMediaListEntry":{"id":88,"mediaId":9,"status":"PAUSED","progress":5}}""")
            else JSONObject("""{"Viewer":{"id":123},"Media":{"id":9,"mediaListEntry":{"id":88,"status":"CURRENT","progress":5}}}""")
        }
        val old=service.read(9)
        assertEquals(ListEntry(88,"PAUSED",5),service.save(9,old,"PAUSED"))
        assertFalse(calls.last().contains("progress:"))
        assertThrows(ServiceError::class.java) { service.save(9,old?.copy(progress=3),null) }
        assertEquals(1,calls.count { "mutation" in it })
        assertEquals(6,aniStatuses.size)
    }

    @Test fun accountChangesAndUnverifiedRemovalCannotDeleteAnimeHistory() {
        val wrong=AniListEditor("5") { JSONObject("""{"Viewer":{"id":8},"Media":{"id":9,"mediaListEntry":null}}""") }
        assertThrows(ServiceError::class.java) { wrong.read(9) }
        val calls=mutableListOf<String>()
        val editor=AniListEditor("5") { q ->
            calls+=q
            if ("mutation" in q) JSONObject("""{"DeleteMediaListEntry":{"deleted":true}}""")
            else JSONObject("""{"Viewer":{"id":5},"Media":{"id":9,"mediaListEntry":{"id":12,"status":"PLANNING","progress":0}}}""")
        }
        assertNull(editor.save(9,ListEntry(12,"PLANNING",0),null))
        assertTrue(calls.last().contains("DeleteMediaListEntry(id:12)"))
    }

    @Test fun updateMustBeTheExactNewerPublicPlaybackAsset() {
        val tag="playback-10032-0123456789ab-3456789-1"
        val url="https://github.com/nmo-afk/onibi/releases/download/$tag/onibi.apk"
        val data=JSONObject("""{"tag_name":"$tag","draft":false,"prerelease":false,"assets":[{
            "name":"onibi.apk","size":5800000,"browser_download_url":"$url","digest":"sha256:${"a".repeat(64)}"}]}""")
        assertEquals(10032,PlaybackUpdates.parse(data,10031)?.code)
        assertNull(PlaybackUpdates.parse(data,10032))
        assertNull(PlaybackUpdates.parse(data,10033))
        for(field in listOf("draft","prerelease")) {
            assertTrue(runCatching { PlaybackUpdates.parse(JSONObject(data.toString()).put(field,true),10031) }.isFailure)
        }
        for((k,v) in mapOf("size" to 0,"name" to "other.apk","digest" to "sha256:bad",
            "browser_download_url" to url.replace("nmo-afk","test"))) {
            val bad=JSONObject(data.toString())
            bad.getJSONArray("assets").getJSONObject(0).put(k,v)
            assertTrue(runCatching { PlaybackUpdates.parse(bad,10031) }.isFailure)
        }
    }
}
