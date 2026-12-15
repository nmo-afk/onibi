package tv.onibi.app

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException

internal class LivePlaylist : IOException("Live playlist")

/** Observe the original response only. Never open a probe or consume additional bytes. */
@OptIn(UnstableApi::class)
internal class LiveFormat(private val upstream: DataSource, private val candidate: () -> String?) : DataSource by upstream {
    private val prefix = ByteArray(10)
    private var count = 0
    private var inspect = false

    override fun open(dataSpec: DataSpec): Long {
        inspect = dataSpec.position == 0L && dataSpec.uri.toString() == candidate()
        count = 0
        val size = upstream.open(dataSpec)
        if (inspect && upstream.responseHeaders.any { (key,values) ->
                key.equals("Content-Type",true) && values.any { isHls("",it) }
            }) throw LivePlaylist()
        return size
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = upstream.read(buffer,offset,length)
        if (inspect && read > 0) {
            val n = minOf(read,prefix.size-count)
            buffer.copyInto(prefix,count,offset,offset+n)
            count += n
            if (count >= 7 && String(prefix,0,count,Charsets.UTF_8).removePrefix("\uFEFF").startsWith("#EXTM3U")) throw LivePlaylist()
            if (count == prefix.size) inspect = false
        }
        return read
    }
}
