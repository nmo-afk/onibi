package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class TrendingSlidesTest {
    private val title=TmdbTitle(1,"Night train","An overnight trip across the mountains.","2026",
        null,null,null,"https://image.tmdb.org/t/p/w780/Train1.jpg")

    @Test fun publicLandscapeOnlyWithHdVariantsAndARealPlot() {
        val story=requireNotNull(TrendingTitle.from(title,false))
        assertEquals(listOf("/t/p/original/Train1.jpg","/t/p/w1280/Train1.jpg"),story.images(true).map { it.path })
        assertEquals("/t/p/w1280/Train1.jpg",story.images(false).single().path)
        for (image in listOf(null,"http://image.tmdb.org/t/p/w780/a.jpg",
            "https://other.example/t/p/w1280/a.jpg","https://image.tmdb.org/t/p/original/a.jpg?token=9",
            "https://image.tmdb.org/t/p/w780/../a.jpg","https://image.tmdb.org/t/p/w780/film.mp4")) {
            assertNull(TrendingTitle.from(title.copy(posterUrl=title.backdropUrl,backdropUrl=image),true))
        }
        assertNull(TrendingTitle.from(title.copy(overview="  "),true))
        assertNull(TrendingTitle.from(title.copy(title=""),false))
    }

    @Test fun adaptiveReadingTimeAndLongPlotsKeepTheirEnding() {
        val short="A visitor boards the train."
        val long=("A stationmaster must decide which passenger to trust before the train reaches the valley. ".repeat(9)+
            "The signal turns green.")
        val paragraphs=requireNotNull(TrendingTitle.from(title.copy(overview=long),true)).plot
        assertEquals(long,paragraphs.joinToString(" "))
        assertTrue(paragraphs.size>=3)
        assertTrue(paragraphs.all { it.length<=300 })
        assertEquals(7000L,TrendingTitle.readingMs(short))
        assertTrue(TrendingTitle.readingMs(paragraphs.first())>TrendingTitle.readingMs(short))
        assertTrue(paragraphs.all { TrendingTitle.readingMs(it)<=19000L })
        assertEquals(19000L,TrendingTitle.readingMs("story ".repeat(100)))
    }

    @Test fun interleavesUnevenFeedsAndRemovesDuplicateArtwork() {
        val film=requireNotNull(TrendingTitle.from(title,false))
        val show=film.copy(tv=true,file="two.jpg")
        val third=film.copy(file="three.jpg")
        val fourth=film.copy(file="four.jpg")
        val movies=listOf(film,third,fourth)
        assertEquals(listOf(film,show,third,fourth),TrendingTitle.alternate(movies,listOf(show,film.copy(tv=true))))
        assertEquals(movies,TrendingTitle.alternate(movies,emptyList()))
        assertEquals(listOf(show),TrendingTitle.alternate(emptyList(),listOf(show)))
    }
}
