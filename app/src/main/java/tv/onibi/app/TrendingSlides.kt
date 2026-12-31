package tv.onibi.app

import android.content.Context
import android.graphics.Bitmap
import java.net.URI

/** Only public, weekly trending movies and series with a landscape and a plot. */
internal data class TrendingTitle(
    val title: String, val tv: Boolean, val year: String, val plot: List<String>, val file: String,val rating: Double?=null
) {
    fun images(fullHd: Boolean): List<URI> {
        val large=URI.create("https://image.tmdb.org/t/p/w1280/$file")
        return if (fullHd) listOf(URI.create("https://image.tmdb.org/t/p/original/$file"),large) else listOf(large)
    }

    companion object {
        private val scene=Regex("""/t/p/(?:w\d+|original)/([a-zA-Z0-9_-]{1,150}\.(?:jpg|jpeg|png|webp))""")
        private val spacing=Regex("""\s+""")

        fun from(item: TmdbTitle,tv: Boolean): TrendingTitle? {
            val uri=Artwork.address(item.backdropUrl)?.takeIf { it.host=="image.tmdb.org" } ?: return null
            val file=scene.matchEntire(uri.path)?.groupValues?.get(1) ?: return null
            val title=item.title.trim().replace(spacing," ")
            val text=item.overview.trim().replace(spacing," ")
            if (title.isBlank() || text.isBlank()) return null
            return TrendingTitle(title,tv,item.year,paragraphs(text),file,item.rating?.takeIf { it in 0.01..10.0 })
        }

        // Do not ellipsize a plot. For a long description keep the same photo and
        // move through shorter passages, preferring complete sentences.
        private fun paragraphs(text: String): List<String> = buildList {
            var rest=text
            while (rest.length>300) {
                val end=rest.lastIndexOfAny(charArrayOf('.','?','!'),298)
                val cut=if (end>=145 && rest[end+1]==' ') end+1
                    else rest.lastIndexOf(' ',300).takeIf { it>0 } ?: 300
                add(rest.substring(0,cut))
                rest=rest.substring(cut).trimStart()
            }
            if (rest.isNotEmpty()) add(rest)
        }

        // Allow a moment to take in the title, then about four words per second.
        fun readingMs(text: String): Long {
            val words=text.count { it==' ' }+1
            return (1800L+maxOf(words*255L,text.length*43L)).coerceIn(7_000L,19_000L)
        }

        fun alternate(movies: List<TrendingTitle>,shows: List<TrendingTitle>): List<TrendingTitle> = buildList {
            for (i in 0 until maxOf(movies.size,shows.size)) {
                movies.getOrNull(i)?.let(::add)
                shows.getOrNull(i)?.let(::add)
            }
        }.distinctBy { it.file }
    }
}

internal class ScreensaverFrame(val story: TrendingTitle,val photo: Bitmap) {
    // Sample once on the slide worker. Favor a region with edges near a third of the frame.
    val target=runCatching {
        require(photo.width>=36 && photo.height>=24)
        fun light(x:Int,y:Int):Int {
            val c=photo.getPixel(x*photo.width/36,y*photo.height/24)
            return (c shr 16 and 255)+2*(c shr 8 and 255)+(c and 255)
        }
        val weights=IntArray(9)
        for (y in 2..21) for (x in 2..33) {
            val diff=kotlin.math.abs(light(x+1,y)-light(x-1,y))+kotlin.math.abs(light(x,y+1)-light(x,y-1))
            weights[y/8*3+x/12]+=diff
        }
        val best=weights.indices.maxByOrNull { weights[it] } ?: 4
        .28f+.22f*(best%3) to .28f+.22f*(best/3)
    }.getOrDefault(.68f to .42f)
}

internal fun interface SlideSource {
    fun next(): ScreensaverFrame?
}

/** A single worker advances the queue. No lookups per episode or playback requests. */
internal class TrendingSlides(
    private val client: TmdbClient, private val fullHd: Boolean,
    private val photo: (URI,Boolean)->Bitmap?
) : SlideSource {
    private var history:SlideHistory?=null
    constructor(app: Context,fullHd: Boolean):this(TmdbClient(app),fullHd,
        { uri,offline -> TmdbArtworkView.backdrop(app,uri,offline) }) { history=SlideHistory(app) }

    private fun feed(tv: Boolean): List<TrendingTitle> {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        return try {
            val cached=client.cachedDiscovery(tv,true)
            val records=cached.ifEmpty { client.discovery(tv,true) }
            if (records.isEmpty()) return emptyList()
            val hidden=history?.filter(tv)
            records.filterNot { hidden?.invoke(it)==true }.mapNotNull { TrendingTitle.from(it,tv) }.shuffled()
        } catch (e: InterruptedException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private val queue by lazy {
        val movies=feed(false)
        val shows=feed(true)
        ArrayDeque(TrendingTitle.alternate(movies,shows))
    }
    private var previous: TrendingTitle?=null

    override fun next(): ScreensaverFrame? {
        val entries=queue
        val last=previous
        val candidates=entries.filter { it!=last }.sortedBy { it.tv==last?.tv }
        // Start with the next title, including its disk cache. If the CDN fails, look
        // for any saved slides before trying more downloads. Cached pairs must not
        // crowd out the rest of the queue when the device is online.
        fun load(story: TrendingTitle,offline: Boolean): ScreensaverFrame? {
            for (uri in story.images(fullHd)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val image=photo(uri,offline) ?: continue
                entries.remove(story)
                entries.addLast(story)
                previous=story
                return ScreensaverFrame(story,image)
            }
            return null
        }
        for ((i,story) in candidates.take(4).withIndex()) {
            load(story,false)?.let { return it }
            entries.remove(story)
            if (i==0) for (other in candidates.drop(1)) load(other,true)?.let { return it }
        }
        return null
    }
}

/** One account-scoped snapshot for a rotation. Never send a trending title to a tracker. */
private class SlideHistory(private val app:Context) {
    private val marks by lazy { CardMarks(app) }
    private val anime by lazy { AnimeIdentities(app) }
    private val animeProgress by lazy { AnimeProgress(app).recent(true).filter { it.percent==null } }
    private val completed by lazy { runCatching { AniListClient(app).completedAnime() }.getOrDefault(emptyMap()) }
    private val animeIds by lazy { completed.keys+animeProgress.map { it.id } }
    private val names by lazy { completed.values.flatten().toSet()+animeProgress.map { searchText(it.title) } }
    fun filter(tv:Boolean):(TmdbTitle)->Boolean {
        val client=TraktClient(app)
        val watched=runCatching { client.watchedIds(tv) }.getOrDefault(emptySet())
        val progress=LocalProgress(app)
        val done=progress.latest(tv).filter { it.anime==null && progress.finished(it) }
        val local=done.mapNotNull { it.tmdbId }.toSet()
        val imdb=done.map { it.imdbId }.toSet()
        return { m ->
            val mapping=anime.mapped(m.imdbId,m.id,tv)
            if (mapping.isNotEmpty()) mapping.any { it in animeIds }
            else if (searchText(m.title) in names) true
            else m.id in watched || m.id in local || m.imdbId in imdb ||
                marks.state(discoveryItem(m,tv))?.watched==true
        }
    }
}
