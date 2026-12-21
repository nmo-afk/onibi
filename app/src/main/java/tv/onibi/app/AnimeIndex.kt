package tv.onibi.app

import android.content.Context
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.Writer
import java.net.HttpURLConnection

/** AniBridge v3 is directional. A source entry can cross several seasons and include specials. */
internal data class EpisodeTarget(val id: String,val season: Int?,val episode: Int)
internal data class AnimeCoordinates(val tmdb: EpisodeTarget,val imdb: EpisodeTarget?,val tvdb: EpisodeTarget?)

internal object EpisodeMap {
    private val span = Regex("""([1-9]\d{0,4})(?:-([1-9]\d{0,4})?)?""")
    private val descriptor = Regex("""(tmdb_show|tmdb_movie|tvdb_show|imdb_show|imdb_movie):((?:tt)?[1-9]\d*|tt0\d+)(?::s(\d+))?""")
    private fun range(value: String): IntRange? {
        val m = span.matchEntire(value) ?: return null
        val first = m.groupValues[1].toInt()
        val end = if (value.endsWith("-")) Int.MAX_VALUE else m.groups[2]?.value?.toInt() ?: first
        return (first..end).takeIf { end>=first }
    }

    /** Ratios require a decision about cuts, durations or combined files. Never guess one. */
    fun translate(source: String,target: String,n: Int): Int? {
        val input = range(source) ?: return null
        if (n !in input || '|' in target) return null
        val out = target.split(',').map { range(it) ?: return null }
        if (out.zipWithNext().any { (a,b) -> a.last>=b.first }) return null
        if ((input.last==Int.MAX_VALUE)!=(out.last().last==Int.MAX_VALUE)) return null
        if (input.last!=Int.MAX_VALUE && out.sumOf { it.last-it.first+1 }!=input.last-input.first+1) return null
        var offset = n-input.first
        for (part in out) {
            if (offset<=part.last-part.first) return (part.first+offset).takeIf { it<=10000 }
            offset -= part.last-part.first+1
        }
        return null
    }

    fun lookup(row: JSONObject,n: Int): AnimeCoordinates? {
        if (n !in 1..10000) return null
        val found = mutableMapOf<String,EpisodeTarget>()
        for (key in row.keys()) {
            if (key.substringBefore(':') !in families) continue
            val m = descriptor.matchEntire(key) ?: return null
            val family = m.groupValues[1]
            val id = m.groupValues[2]
            val season = m.groups[3]?.value?.toIntOrNull()
            if (family.endsWith("_show")!=(season!=null) || (season ?: 0)>999 ||
                (family.startsWith("imdb")!=id.startsWith("tt"))) return null
            val pairs = row.optJSONObject(key) ?: return null
            for (source in pairs.keys()) {
                if (n !in (range(source) ?: return null)) continue
                val episode = translate(source,pairs.optString(source),n) ?: return null
                if (season==null && episode!=1) return null
                if (found.put(family,EpisodeTarget(id,season,episode))!=null) return null
            }
        }
        val primary = listOfNotNull(found["tmdb_show"],found["tmdb_movie"]).singleOrNull() ?: return null
        val movie = primary.season==null
        if ((movie && ("imdb_show" in found || "tvdb_show" in found)) ||
            (!movie && "imdb_movie" in found)) return null
        val imdb = found[if (movie) "imdb_movie" else "imdb_show"]
        if (imdb!=null && !imdb.id.matches(Regex("tt[0-9]{6,12}"))) return null
        return AnimeCoordinates(primary,imdb,found["tvdb_show"])
    }

    val families = setOf("tmdb_show","tmdb_movie","tvdb_show","imdb_show","imdb_movie")
}

internal class AnimeIndex(private val context: Context) {
    private val store = AtomicFile(File(context.filesDir,"anibridge-v3.tsv"))
    val installed get() = store.baseFile.isFile
    // Read the revision with the row. An update during a TMDb lookup must not validate stale coordinates.
    val revision: String get() = if (installed) "v3/${store.baseFile.lastModified()}/${store.baseFile.length()}"
        else "bundled/1898-v1"

    private fun line(input: InputStream,id: Int): JSONObject? = input.bufferedReader().useLines { lines ->
        val key = "$id\t"
        lines.firstOrNull {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            it.startsWith(key)
        }?.let { JSONObject(it.substringAfter('\t')) }
    }

    private data class Entry(val id: Int,val revision: String,val origin: String,val row: JSONObject?)
    private var recent: Entry? = null

    fun find(id: Int,n: Int): Triple<AnimeCoordinates,String,String>? {
        if (id<=0 || n !in 1..10000) return null
        // Retain one title for the active resolver. An installed list supersedes even
        // a bundled entry that was removed. Never read the whole index per episode.
        val entry = synchronized(lock) {
            val version = revision
            recent?.takeIf { it.id==id && it.revision==version } ?: run {
                val current = if (installed) Entry(id,version,"AniBridge v3 · downloaded",line(store.openRead(),id))
                    else Entry(id,version,"AniBridge · bundled",line(context.assets.open("anicross.tsv"),id))
                recent=current
                current
            }
        }
        return EpisodeMap.lookup(entry.row ?: return null,n)?.let { Triple(it,entry.origin,entry.revision) }
    }

    /** User-initiated public dataset import. No tracking IDs, API keys, history or title in the request. */
    fun update(): Int {
        var location = OnibiHttp.parseUrl(RELEASE)
        val temp = File.createTempFile("ani-",".json",context.cacheDir)
        try {
            val start = android.os.SystemClock.elapsedRealtime()
            for (step in 0..2) {
                val connection = location.toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 8000
                    connection.readTimeout = 13000
                    connection.setRequestProperty("Accept-Encoding","identity")
                    val code = connection.responseCode
                    if (code in listOf(301,302,303,307,308)) {
                        val next = connection.getHeaderField("Location") ?: break
                        val url = OnibiHttp.parseUrl(location.resolve(next).toString())
                        if (url.scheme!="https" || url.port !in listOf(-1,443) ||
                            url.host !in setOf("release-assets.githubusercontent.com","objects.githubusercontent.com")) break
                        location = url
                        continue
                    }
                    if (code!=200 || connection.contentLengthLong>MAX_BYTES) break
                    connection.inputStream.use { input ->
                        temp.outputStream().use { out ->
                            val buffer = ByteArray(32768)
                            var sum = 0
                            while (true) {
                                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                                if (android.os.SystemClock.elapsedRealtime()-start>60000L) throw ServiceError("Download timed out.")
                                val size = input.read(buffer)
                                if (size<0) break
                                sum += size
                                if (sum>MAX_BYTES) throw ServiceError("Mapping file is larger than expected.")
                                out.write(buffer,0,size)
                            }
                        }
                    }
                    return install(temp)
                } finally { connection.disconnect() }
            }
            throw ServiceError("Unable to download the AniBridge list. Your current mappings are unchanged.")
        } finally { temp.delete() }
    }

    private fun install(temp: File): Int = synchronized(lock) {
        val file = store.startWrite()
        try {
            val out = file.bufferedWriter()
            val count = JsonReader(temp.bufferedReader()).use { readRows(it,out) }
            if (count<1000 || Thread.currentThread().isInterrupted) throw ServiceError("Incomplete list. Keeping the previous mappings.")
            out.flush()
            store.finishWrite(file)
            count
        } catch (e: Exception) {
            store.failWrite(file)
            throw e
        }
    }

    private fun readRows(reader: JsonReader,out: Writer): Int {
        val ids = mutableSetOf<Int>()
        reader.beginObject()
        while (reader.hasNext()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val id = reader.nextName().substringAfter("anilist:","").toIntOrNull()
            if (id==null || id<=0) { reader.skipValue(); continue }
            val row = JSONObject()
            reader.beginObject()
            while (reader.hasNext()) {
                val target = reader.nextName()
                if (target.substringBefore(':') !in EpisodeMap.families) { reader.skipValue(); continue }
                val pairs = JSONObject()
                reader.beginObject()
                while (reader.hasNext()) {
                    val span = reader.nextName()
                    require(!pairs.has(span) && span.length<=16 && pairs.length()<5000)
                    pairs.put(span,reader.nextString().also { require(it.length<=4096) })
                }
                reader.endObject()
                require(target.length<=80 && !row.has(target) && row.length()<1000)
                row.put(target,pairs)
            }
            reader.endObject()
            if (row.keys().asSequence().none { it.startsWith("tmdb_") }) continue
            require(ids.add(id))
            out.write("$id\t$row\n")
        }
        reader.endObject()
        require(reader.peek()==JsonToken.END_DOCUMENT)
        return ids.size
    }

    companion object {
        private val lock = Any()
        private const val MAX_BYTES = 24 * 1024 * 1024
        private const val RELEASE = "https://github.com/anibridge/anibridge-mappings/releases/download/v3/mappings.min.json"
    }
}
