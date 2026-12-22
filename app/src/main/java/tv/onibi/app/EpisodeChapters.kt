package tv.onibi.app

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

internal data class VideoChapter(val name: String,val start: Long,val end: Long?=null)

/** Small, bounded chapter reader for the beginning of a progressive MKV or MP4.
 * A missing, truncated or ambiguous chapter is never treated as permission to skip. */
internal object EpisodeChapters {
    private val opening=Regex("""^(?:op|intro|opening)(?:\s*(?:theme|song|sequence|credits|\d+))?$""")
    private val ending=Regex("""^(?:ed|outro|ending|end credits|credits|closing)(?:\s*(?:theme|song|sequence|credits|\d+))?$""")

    fun segments(chapters: List<VideoChapter>,duration: Long): EpisodeSegments {
        val ordered=chapters.sortedBy { it.start }
        fun chapter(match: Regex,allowLast: Boolean): Segment? {
            val index=ordered.indices.singleOrNull {
                match.matches(ordered[it].name.trim().lowercase().replace('_',' '))
            } ?: return null
            val current=ordered[index]
            val next=ordered.getOrNull(index+1)?.start
            val end=current.end?.let { minOf(it,next ?: it) } ?: next ?: if (allowLast) duration else return null
            return Segment(current.start,end)
        }
        return EpisodeSegments(chapter(opening,false),chapter(ending,true)).checked(duration)
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 255
    private fun ByteArray.number(start: Int,count: Int): Long {
        require(count in 1..8 && start>=0 && start+count<=size)
        var n=0L
        for (i in start until start+count) n=(n shl 8) or u(i).toLong()
        require(n>=0)
        return n
    }

    private fun width(value: Int) = Integer.numberOfLeadingZeros(value)-23
    private fun ByteArray.elements(from: Int,to: Int,visit: (Int,Int,Int)->Unit) {
        var i=from
        var count=0
        while (i<to) {
            require(++count<=1024)
            val bytes=width(u(i))
            require(bytes in 1..4)
            val id=number(i,bytes).toInt()
            i+=bytes
            val n=width(u(i))
            require(n in 1..8)
            val len=number(i,n) and ((1L shl (7*n))-1)
            i+=n
            require(len<=to-i)
            visit(id,i,i+len.toInt())
            i+=len.toInt()
        }
    }

    private fun matroska(data: ByteArray): List<VideoChapter> {
        val editions=mutableListOf<List<VideoChapter>>()
        data.elements(0,data.size) { kind,a,b ->
            if (kind==0x45b9) {
                val entries=mutableListOf<VideoChapter>()
                var ordered=false
                data.elements(a,b) { child,c,d ->
                    if (child==0x45dd && data.number(c,d-c)!=0L) ordered=true
                    if (child==0xb6) {
                        var start: Long?=null
                        var end: Long?=null
                        var name=""
                        data.elements(c,d) { field,e,f ->
                            when (field) {
                                0x91 -> start=data.number(e,f-e)/1_000_000
                                0x92 -> end=data.number(e,f-e)/1_000_000
                                0x80 -> data.elements(e,f) { key,g,h ->
                                    if (key==0x85 && h-g in 1..128 && name.isBlank())
                                        name=String(data,g,h-g,Charsets.UTF_8)
                                }
                            }
                        }
                        start?.let { entries+=VideoChapter(name,it,end) }
                    }
                }
                if (!ordered && entries.isNotEmpty()) editions+=entries
            }
        }
        return editions.singleOrNull().orEmpty()
    }

    private fun nero(data: ByteArray): List<VideoChapter> {
        var i=if (data.u(0)==0) 4 else 8
        return List(data.u(i++)) {
            val start=data.number(i,8)/10_000
            i+=8
            val length=data.u(i++)
            val title=String(data,i,length,Charsets.UTF_8)
            i+=length
            VideoChapter(title,start)
        }
    }

    /** Search a bounded prefix once. Ignore Matroska SeekID references and require a complete block. */
    fun read(bytes: ByteArray,limit: Int,from: Int=0): List<VideoChapter> {
        val mkv=limit>=4 && bytes.number(0,4)==0x1a45dfa3L
        val mp4=limit>=8 && bytes.number(4,4)==0x66747970L
        if (!mkv && !mp4) return emptyList()
        for (i in maxOf(from,4) until limit-4) {
            if (mkv && bytes.u(i)==0x10 && bytes.number(i,4)==0x1043a770L && bytes.number(i-3,3)!=0x53ab84L) {
                val n=width(bytes.u(i+4))
                if (n !in 1..8 || i+4+n>limit) continue
                val size=bytes.number(i+4,n) and ((1L shl (7*n))-1)
                val pos=i+4+n
                if (size in 1L..131072L && pos+size<=limit)
                    return matroska(bytes.copyOfRange(pos,pos+size.toInt()))
            }
            if (mp4 && bytes.u(i)==0x63 && bytes.number(i,4)==0x6368706cL) {
                val size=bytes.number(i-4,4)
                if (size in 13L..131072L && i-4+size<=limit)
                    return nero(bytes.copyOfRange(i+4,i-4+size.toInt()))
            }
        }
        return emptyList()
    }
}

/** Passive copy only. Never open another connection, seek, change headers or consume extra bytes. */
@OptIn(UnstableApi::class)
internal class ChapterSource(private val source: DataSource,private val video: Uri,
                             private val found: (List<VideoChapter>)->Unit): DataSource by source {
    private var prefix: ByteArray?=null
    private var used=0
    private var scanned=0

    override fun open(dataSpec: DataSpec): Long {
        val length=source.open(dataSpec)
        used=0
        scanned=0
        prefix=if (dataSpec.uri==video && dataSpec.position==0L) ByteArray(32*1024) else null
        return length
    }

    override fun read(buffer: ByteArray,offset: Int,length: Int): Int {
        val n=source.read(buffer,offset,length)
        val bytes=prefix ?: return n
        try {
            if (n>0) {
                val copied=minOf(n,MAX-used)
                val target=if (used+copied<=bytes.size) bytes else bytes.copyOf(minOf(MAX,maxOf(used+copied,bytes.size*2)))
                prefix=target
                buffer.copyInto(target,used,offset,offset+copied)
                used+=copied
            }
            if (n<0 || used>=MAX || used-scanned>=32*1024) {
                val chapters=EpisodeChapters.read(requireNotNull(prefix),used,scanned-131_084)
                scanned=used
                if (chapters.isNotEmpty()) found(chapters)
                if (chapters.isNotEmpty() || n<0 || used>=MAX) prefix=null
            }
        } catch (_: Exception) {
            prefix=null
        }
        return n
    }

    override fun close() {
        prefix=null
        source.close()
    }

    private companion object { const val MAX=1024*1024 }
}
