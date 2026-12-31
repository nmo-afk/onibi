package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class ReleaseNineTest {
    @Test fun favouritesSortByNameAndPreserveAllQualityVariants() {
        val names=listOf("UK · Sky Sports HD","UK · BBC Two HD","US · ESPN HD","US · ABC HD",
            "UK · BBC One 4K","4K · BBC One UHD","UK · BBC One 4K")
        val rows=names.mapIndexed { index,name -> XtreamChannel(index.toString(),name,null) }
        assertEquals(listOf("3","4","5","6","1","2","0"),LiveDirectory.sorted(rows).map { it.id })
        assertEquals("Sky Sports",LiveDirectory.title("4K | UK | Sky Sports UHD 3840p"))
    }

    @Test fun fullGroupNamesAndChannelOnlyNonstopMarkersAreSeparated() {
        assertEquals("UK",LiveDirectory.prefix(" UK | Sports | Local "))
        assertEquals("Sports | Local",LiveDirectory.category(" UK | Sports | Local "))
        assertEquals("4K",LiveDirectory.prefix("4K | UHD 3840p"))
        assertEquals("24/7",LiveDirectory.prefix("US | 24/7 English"))
        val c=XtreamChannel("1","24/7 | The Example (2022) FHD",null,groupName="UK | Movies")
        assertTrue(LiveDirectory.continuous(c))
        assertFalse(LiveDirectory.continuous("Channel 247"))
        val query=requireNotNull(LiveDirectory.poster(c))
        assertEquals("The Example",query.title)
        assertEquals("2022",query.year)
        assertFalse(query.tv)
        fun film(year:String)=TmdbTitle(1,"The Example","",year,8.0,null,"poster-$year","")
        assertEquals("poster-2022",query.match(listOf(film("2001"),film("2022"))))
        assertNull(query.copy(year=null).match(listOf(film("2001"),film("2022"))))
        assertNull(LiveDirectory.poster(c.copy(name="24/7 | https://invalid.example/key")))
    }

    @Test fun qualityLabelsDoNotBreakGuideIdentityOrCrossRegionalAndDelayedFeeds() {
        val matcher=GuideMatcher()
        matcher.station("uhd","4K | BBC One UHD 3840p","","4K | UHD 3840p")
        matcher.station("delayed","4K | BBC One +1 UHD","","4K")
        matcher.station("regional","US | BBC One 4K","","US")
        matcher.station("other","4K | BBC One Wales 2160p","","4K")
        matcher.station("exact","UK | BBC One","exact.uk","UK")
        matcher.feed("bbc1.uk","BBC One FHD")
        matcher.feed("exact.uk","Other")
        val saved=mutableMapOf<String,String>()
        matcher.save { station,feed -> saved[station]=feed }
        assertEquals(mapOf("uhd" to "bbc1.uk"),saved)
        matcher.feed("alternative.uk","BBC One HD")
        saved.clear()
        matcher.save { station,feed -> saved[station]=feed }
        assertTrue(saved.isEmpty())
    }

    @Test fun decadesExposeAllYearsAndFormerRowsDoNotReturn() {
        for (section in DemoCatalog.sections) {
            val rows=HomeCollections.templates(section.id)+section.rows
            assertFalse(rows.any { it.title in setOf("Years","Studios","Anime Most Watched","Most Watched on This Device") })
            assertTrue(rows.any { it.title=="Decades" })
        }
        val choices=HomeCollections.years(MediaItem("decade/1990","1990s","","",ItemKind.CATEGORY))
        assertEquals("All 1990s",choices.first().title)
        assertEquals((1999 downTo 1990).map { "year/$it" },choices.drop(1).map { it.id })
    }
}
