package tv.onibi.app

import java.security.MessageDigest

/**
 * One user-selected, public v1 metadata document. Never open paths, trackers or web seeds.
 * Keep the original info byte range because serializing a parsed object can change its BTIH.
 */
internal class TorrentMetadata(private val input: ByteArray) {
    private class Slice(val start: Int,val size: Int)
    private var cursor = 0
    private var budget = 30000
    private var infoStart = -1
    private var infoEnd = -1

    private fun invalid(): Nothing = throw UnsupportedStreams()
    private fun next(): Char = input.getOrNull(cursor)?.toInt()?.toChar() ?: invalid()
    private fun integer(end: Char): Long {
        val start = cursor
        while (next() in '0'..'9') if (++cursor-start>18) invalid()
        if (cursor==start || next()!=end || cursor-start>1 && input[start]=='0'.code.toByte()) invalid()
        val value = String(input,start,cursor-start,Charsets.US_ASCII).toLongOrNull() ?: invalid()
        cursor++
        return value
    }

    private fun slice(): Slice {
        val n = integer(':')
        if (n>input.size-cursor) invalid()
        val result = Slice(cursor,n.toInt())
        cursor+=result.size
        return result
    }

    private fun text(value: Any?): String {
        val chunk = value as? Slice ?: invalid()
        if (chunk.size !in 1..1024) invalid()
        val name = String(input,chunk.start,chunk.size,Charsets.UTF_8)
        if (name=="." || name==".." || name.isBlank() || name.any { it.isISOControl() ||
                it=='/' || it=='\\' || it=='\uFFFD' }) invalid()
        return name
    }

    private fun value(depth: Int): Any {
        if (depth>12 || --budget<0) invalid()
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        return when (next()) {
            'i' -> { cursor++; integer('e') }
            in '0'..'9' -> slice()
            'l' -> {
                cursor++
                val list = ArrayList<Any>()
                while (next()!='e') {
                    if (list.size>=2048) invalid()
                    list.add(value(depth+1))
                }
                cursor++
                list
            }
            'd' -> {
                cursor++
                val map = HashMap<String,Any>()
                while (next()!='e') {
                    if (map.size>=128) invalid()
                    val key = text(slice())
                    if (key in map) invalid()
                    val start = cursor
                    map[key] = value(depth+1)
                    if (key=="info" && depth==0) {
                        infoStart=start
                        infoEnd=cursor
                    }
                }
                cursor++
                map
            }
            else -> invalid()
        }
    }

    internal fun offer(t: PlaybackTitle,listing: StreamChoice): StreamChoice {
        if (t.anime==null || t.mapping==null || input.size !in 1..(2*1024*1024)) invalid()
        val metadata = value(0) as? Map<*,*> ?: invalid()
        val info = metadata["info"] as? Map<*,*> ?: invalid()
        if (cursor!=input.size || infoStart<0 || infoEnd<=infoStart || "meta version" in info ||
            ("private" in info && info["private"]!=0L)) invalid()
        val pieces = info["pieces"] as? Slice ?: invalid()
        val pieceSize = info["piece length"] as? Long ?: invalid()
        if (pieceSize<=0 || pieces.size==0 || pieces.size%20!=0) invalid()
        val pack = text(info["name.utf-8"] ?: info["name"])
        if (Edition.evaluate(t,pack,true).blocked) throw CatalogueConflict()
        val rows = if ("files" in info) {
            if ("length" in info) invalid()
            info["files"] as? List<*> ?: invalid()
        } else listOf(info)
        var total = 0L
        val matches = mutableListOf<TorBoxFile>()
        val names = listOfNotNull(Edition.name(t),t.animeName,t.animeAlias).map(::searchText).filter { it.isNotBlank() }
        for ((index,raw) in rows.withIndex()) {
            val row = raw as? Map<*,*> ?: invalid()
            val length = row["length"] as? Long ?: invalid()
            if (length<0 || length>Long.MAX_VALUE-total) invalid()
            total+=length
            val name = if (row===info) pack else {
                val path = (row["path.utf-8"] ?: row["path"]) as? List<*> ?: invalid()
                if (path.size !in 1..32) invalid()
                path.joinToString("/") { text(it) }
            }
            if (name.length>1024 || length==0L || "symlink path" in row ||
                name.substringAfterLast('.',"").lowercase() !in videos || FileEvidence.multiple(name)) continue
            val searchable = " ${searchText("$pack $name")} "
            if (names.none { " $it " in searchable }) continue
            val file = TorBoxFile(index.toLong(),name,length,index)
            if (FileEvidence.match(t,pack,file)==null) continue
            if (t.series && !FileEvidence.absoluteMatch(t,name) && TorBoxClient.chooseFile(
                    listOf(file.copy(name=name.substringAfterLast('/'))),t.lookupSeason ?: t.season,
                    t.lookupEpisode ?: t.episode)==null) continue
            matches.add(file)
        }
        if (total<1 || (total-1)/pieceSize+1 != (pieces.size/20).toLong()) invalid()
        val file = matches.singleOrNull() ?: throw CatalogueConflict()
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(input,infoStart,infoEnd-infoStart)
        val hash = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
        return listing.copy(magnet="magnet:?xt=urn:btih:$hash",releasePage=null,match=Match.UNKNOWN,
            fileName=file.name,fileIndex=file.sourceIndex,bytes=file.bytes,
            resolution=StreamSources.pixels(file.name) ?: listing.resolution)
    }

    companion object {
        private val videos = setOf("mkv","mp4","m4v","webm","avi","mov","ts")
    }
}
