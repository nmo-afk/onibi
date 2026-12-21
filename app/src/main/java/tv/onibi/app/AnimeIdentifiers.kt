package tv.onibi.app

import android.content.Context
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection

internal data class AnimeIds(val mal: Int?,val kitsu: Int?)

/** Title identifiers only. This table cannot choose a season, edition or episode. */
internal class AnimeIdentifiers(app: Context) {
    private val file = AtomicFile(File(app.filesDir,"anime-ids-v1.bin"))
    val installed get() = file.baseFile.isFile

    fun project(t: PlaybackTitle): PlaybackTitle {
        val anime = t.anime ?: return t
        if ((t.mapping==null && !t.animeOnly) || !installed) return t
        val ids = runCatching { read(anime) }.getOrNull() ?: return t
        if (t.malId!=null && ids.mal!=null && t.malId!=ids.mal) return t
        return t.copy(malId=t.malId ?: ids.mal,kitsuId=ids.kitsu)
    }

    private fun read(anime: Int): AnimeIds? = synchronized(lock) {
        file.openRead().use { stream ->
            val data = DataInputStream(stream)
            val count = data.readInt()
            if (count !in 1..MAX || stream.channel.size()!=4L+count*12L) return@synchronized null
            var low = 0
            var high = count-1
            while (low<=high) {
                val mid = (low+high) ushr 1
                stream.channel.position(4L+mid*12L)
                val id = data.readInt()
                when {
                    id<anime -> low=mid+1
                    id>anime -> high=mid-1
                    else -> return@synchronized AnimeIds(data.readInt().takeIf { it>0 },data.readInt().takeIf { it>0 })
                }
            }
            null
        }
    }

    fun forget() = synchronized(lock) { file.delete() }

    /** A user-initiated public dataset update. No search or viewer data is transmitted. */
    fun update(): Int {
        val connection = OnibiHttp.parseUrl(DATASET).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects=false
            connection.connectTimeout=8000
            connection.readTimeout=12000
            if (connection.responseCode!=200 || connection.contentLengthLong>LIMIT)
                throw ServiceError("The identifier list is unavailable. Your existing mappings are unchanged.")
            val rows = connection.inputStream.use { stream -> parse(Limited(stream)) }
            if (rows.size<1000 || rows.size>MAX) throw ServiceError("Incomplete anime ID list. Keeping the previous one.")
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            synchronized(lock) {
                val raw = file.startWrite()
                try {
                    val out = DataOutputStream(raw.buffered())
                    out.writeInt(rows.size)
                    for ((anime,ids) in rows.toSortedMap()) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        out.writeInt(anime)
                        out.writeInt(ids.mal ?: 0)
                        out.writeInt(ids.kitsu ?: 0)
                    }
                    out.flush()
                    file.finishWrite(raw)
                } catch (e: Exception) {
                    file.failWrite(raw)
                    throw e
                }
            }
            return rows.size
        } finally { connection.disconnect() }
    }

    private class Limited(input: InputStream) : FilterInputStream(input) {
        private val start = System.nanoTime()
        private var total = 0L
        private fun counted(n: Int): Int {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (n>0) total+=n
            if (total>LIMIT || System.nanoTime()-start>60_000_000_000L) throw ServiceError("The anime ID download exceeded its limit.")
            return n
        }
        override fun read(): Int = super.read().also { counted(if (it<0) 0 else 1) }
        override fun read(b: ByteArray,off: Int,len: Int) = counted(super.read(b,off,len))
    }

    companion object {
        private const val DATASET = "https://raw.githubusercontent.com/Fribb/anime-lists/master/anime-list-mini.json"
        private const val LIMIT = 16L*1024*1024
        private const val MAX = 100000
        private val lock = Any()

        // Multiple entries may share a key. Accept only one-to-one keys in each direction.
        internal fun parse(input: InputStream): Map<Int,AnimeIds> {
            val mal = HashMap<Int,Int>()
            val kitsu = HashMap<Int,Int>()
            val reverseMal = HashMap<Int,Int>()
            val reverseKitsu = HashMap<Int,Int>()
            fun add(map: MutableMap<Int,Int>,from: Int,to: Int) {
                if (from<=0 || to<=0) return
                val prior = map[from]
                map[from] = if (prior==null || prior==to) to else -1
            }
            JsonReader(input.reader(Charsets.UTF_8)).use { reader ->
                var records = 0
                reader.beginArray()
                while (reader.hasNext()) {
                    if (++records>MAX) throw ServiceError("Too many anime ID records.")
                    var a = 0
                    var m = 0
                    var k = 0
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        if (reader.peek()!=JsonToken.NUMBER) { reader.skipValue(); continue }
                        when (key) {
                            "anilist_id" -> a=reader.nextInt()
                            "mal_id" -> m=reader.nextInt()
                            "kitsu_id" -> k=reader.nextInt()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    add(mal,a,m)
                    add(reverseMal,m,a)
                    add(kitsu,a,k)
                    add(reverseKitsu,k,a)
                }
                reader.endArray()
                require(reader.peek()==JsonToken.END_DOCUMENT)
            }
            val rows = mutableMapOf<Int,AnimeIds>()
            for (anime in mal.keys+kitsu.keys) {
                val m = mal[anime]?.takeIf { reverseMal[it]==anime }
                val k = kitsu[anime]?.takeIf { reverseKitsu[it]==anime }
                if (m!=null || k!=null) rows[anime]=AnimeIds(m,k)
            }
            return rows
        }
    }
}
