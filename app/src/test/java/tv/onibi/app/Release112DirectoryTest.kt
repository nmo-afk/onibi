package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class Release112DirectoryTest {
    private val app get()=RuntimeEnvironment.getApplication()

    @Test fun measuredFamiliesAreSortedAndOriginalLanguagesAreRetired() {
        val tv=Directory.bundled(app,true)
        val networks=NetworkDirectory.load(app)
        assertEquals(32,tv.size)
        assertEquals(41,networks.size)
        for (list in listOf(tv,networks)) {
            val names=list.map { it.title.lowercase() }
            assertEquals(names.sorted().distinct(),names)
            val routes=list.flatMap { it.catalogueRoutes }
            assertEquals(routes.size,routes.distinct().size)
        }
        for (section in listOf("tv","movies")) {
            assertFalse(HomeCollections.templates(section).any { it.title=="Original languages" })
        }
        assertEquals(262,Directory.bundled(app,false).size)
        val services=CatalogueGroups.families(app,'t').flatMap { it.members }
        assertEquals(243,services.distinct().size)
        assertEquals(services.size,services.distinct().size)
        for (type in "nt") {
            val accepted=CatalogueGroups.families(app,type)
            val rows=app.resources.openRawResource(R.raw.tv_families).bufferedReader().use { it.readLines() }
            val names=rows.map { it.split('\t') }.filter { it[0].single()==type && it[2].toInt()>=100 &&
                (type=='t' || it[3].toInt()*4>=20*3 && it[4].toInt()>=40) }.map { it[1] }
            assertEquals(names,accepted.map { it.title })
        }
    }

    @Test fun originalNetworksAndProvidersRemainSearchableInsideAndOutsideTheShelves() {
        fun search(label:String)=CatalogueGroups.search(app,label).also { items ->
            assertEquals(label,items.distinctBy { it.directoryLabel() }.size,items.size)
        }
        for ((key,parent) in listOf("Nicktoons" to "Nickelodeon","TNT" to "Turner","Sky Living" to "Sky",
            "FX" to "Disney & Hulu","FOX One" to "FOX & Tubi","Max" to "Warner","HBO MAX" to "Paramount & Warner")) {
            val matches=search(key)
            val groups=matches.filter { it.title==parent }
            assertTrue(key,groups.isNotEmpty())
            for (family in groups) assertTrue(key,matches.any {
                it!=family && family.catalogueRoutes.containsAll(it.catalogueRoutes)
            })
        }
        assertTrue(search("Amazon").any { it.title=="Amazon only" })
        assertTrue(search("Netflix").any { it.id=="network/tmdb/213" })
        assertTrue(search("Netflix").any { it.id.startsWith("provider/") })
        assertTrue(search("N").none { it.title=="Netflix" })
    }

    @Test fun everyFamilyHasIndependentCursorsAndDeduplicatesOnPageTurns() {
        for (tile in NetworkDirectory.load(app)+Directory.bundled(app,true)) {
            val family=FamilyPages(tile) { true }
            val calls=mutableMapOf<String,Int>()
            val fixture=CataloguePager {
                family.read { brand,n,_ ->
                    val key=brand.network?.toString() ?: (brand.region+"/"+brand.providerIds.joinToString("|"))
                    val start=(calls.getOrPut(key) { calls.size }*120)+(n-1)*20
                    val rows=(0..19).map {
                        val id=if (it==0) "duplicate" else "s${start+it}"
                        MediaItem(id,id,"","",ItemKind.SHOW)
                    }
                    CatalogueBatch(rows,n<6,"Fixture")
                }
            }
            val pages=(0..2).map { fixture.page(it) }
            assertEquals(tile.title,listOf(49,49,if (tile.catalogueRoutes.size==1) 17 else 49),pages.map { it.items.size })
            val ids=pages.flatMap { p->p.items.map { it.id } }
            assertEquals(ids,ids.distinct())
            assertSame(pages[0],fixture.page(0))
            assertEquals(tile.title,minOf(tile.catalogueRoutes.size,8),calls.size)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun offlineCoversAreFullyDrawnAndStableForUnmatchedChannels() {
        val sheet=ContinuousCover.decode(app.resources)
        val examples=listOf("80s Movies","Box Office 2022 6","All Time Best 3","Comedy","Anime TV",
            "Cartoon Box","Holiday","Horror","Action","Wrestling","Movies")
        for ((i,title) in examples.withIndex()) assertEquals(i,ContinuousCover.theme(title,""))
        fun render(title:String): Bitmap {
            val view=ContinuousCover(sheet,title,"")
            return Bitmap.createBitmap(120,170,Bitmap.Config.ARGB_8888).also { bitmap ->
                view.setBounds(0,0,bitmap.width,bitmap.height)
                view.draw(Canvas(bitmap))
                val colors=(1..115 step 5).flatMap { x -> (1..165 step 5).map { y -> bitmap.getPixel(x,y) } }
                assertTrue(title,colors.all { Color.alpha(it)==255 } && colors.distinct().size>30)
            }
        }
        for (name in examples+"Previously unknown station") assertTrue(render(name).sameAs(render(name)))
        assertFalse(render("Box Office 2022 1").sameAs(render("Box Office 2023 2")))
    }
}
