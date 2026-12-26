package tv.onibi.app

import java.io.File
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Generated fixtures, no provider connection. Files keep test input off the Java heap too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
internal class LargeGuideTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val account=XtreamAccount.create("https://example.invalid","example","fixture")
    private fun fixture(write: (java.io.BufferedWriter)->Unit,read: (java.io.InputStream)->Unit) {
        val path=File.createTempFile("guide",".fixture",app.cacheDir)
        try {
            path.bufferedWriter().use(write)
            path.inputStream().buffered().use(read)
        } finally { path.delete() }
    }
    @Test fun streamingXtreamBeyondFiftyThousandWithoutAnAllChannelsList() {
        GuideStore(app,"large").use { db ->
            fixture({ output ->
                output.write("[")
                for (n in 1..50001) {
                    if (n>1) output.write(",")
                    output.write("""{"stream_id":$n,"name":"Feed $n","category_id":"5","epg_channel_id":"ch$n"}""")
                }
                output.write("]")
            }) { input ->
                val total=db.replaceChannels { batch ->
                    XtreamClient().readChannels(input,account,XtreamGroup(null,"All channels"),mapOf("5" to "UK| PRIME ᴿᴬᵂ ⁶⁰ᶠᵖˢ"),
                        LiveSelection()) { batch.add(it) }
                }
                assertEquals(50001,total)
                assertEquals("50001",db.channels("5",50000,1).single().id)
            }
        }
    }
    @Test fun streamingM3uBeyondTwentyThousandInBoundedLinkPages() {
        GuideStore(app,"playlist").use { db ->
            fixture({ output ->
                output.write("#EXTM3U\n")
                for (n in 1..20001) output.write("#EXTINF:-1 group-title=\"8K Sports\",Feed $n\nhttps://example.invalid/live/$n.ts\n")
            }) { input ->
                var pages=0
                val total=db.replaceChannels(writeLinks={ _,links ->
                    pages++
                    assertTrue(org.json.JSONObject(links).length()<=256)
                }) { batch ->
                    M3uProfile(account.base,"").parse(input,LiveSelection(),batch)
                }
                assertEquals(20001,total)
                assertEquals(79,pages)
                assertEquals("Feed 20001",db.channels(offset=20000,limit=1).single().name)
            }
        }
    }
    @Test fun xmlGuideBeyondThreeHundredThousandListings() {
        val time=GuideStore.xmlTime("20261226120000 +0000",ZoneOffset.UTC)
        GuideStore(app,"xml").use { db ->
            fixture({ output ->
                output.write("<tv>")
                for (n in 1..300001) output.write("""<programme start="20261226120000 +0000" stop="20261226130000 +0000" channel="ch$n"><title>Feed $n</title></programme>""")
                output.write("</tv>")
            }) { input ->
                val total=db.replaceGuide(now=time) { it.parse(input,ZoneOffset.UTC,account.base) }
                assertEquals(300001,total)
                assertEquals("Feed 300001",db.nowNext(XtreamChannel("1","Test",null,"ch300001"),time).current?.title)
            }
        }
    }
}
