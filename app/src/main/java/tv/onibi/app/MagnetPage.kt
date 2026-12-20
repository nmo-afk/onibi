package tv.onibi.app

import java.net.URLDecoder

/** Extract a named magnet from a single response. Never load page resources or follow a detail link. */
internal object MagnetPage {
    private val magnet = Regex("""(?i)\bhref\s*=\s*["'](magnet:\?[^"'<>\s]{1,8192})["']""")
    private val tag = Regex("""<[^<>]{1,1024}>""")
    private val namedCell = Regex("""(?is)<td\b[^>]{0,256}class=["']name["'][^>]{0,256}>(.{1,700}?)</td>""")
    private val detail = Regex("""(?is)<a\b[^>]{0,400}href=["'][^"']{0,240}/(?:torrent|details)/[^"']{1,350}["'][^>]{0,160}>(.{1,700}?)</a>""")
    private val namedAnchor = Regex("""(?is)<a\b[^>]{0,500}\btitle=["']([^"']{4,480})["']""")
    private val btdig = Regex("""(?is)class=["']torrent_name["'][^>]{0,100}>\s*<a\b[^>]{1,640}>(.{1,700}?)</a>""")
    private val hashPath = Regex("""(?i)\bhref\s*=\s*["']/([a-f0-9]{40})/([^/"'<>?#]{2,640})/?["']""")
    private val documentPath = Regex("""(?is)<a\b[^>]{0,200}href=["']/[^"'<>]{1,600}-([a-f0-9]{40})\.html["'][^>]{0,250}>(.{1,720}?)</a>""")
    private val torrentPath = Regex("""(?is)\bhref=["'][^"'<>\s]{0,300}/torrent/([a-f0-9]{40})/?["'][^>]{0,256}>\s*</a>\s*<a\b[^>]{1,700}>(.{1,700}?)</a>""")
    private val disabled = Regex("""(?i)<(script|style|template)\b|<!--""")

    internal fun entities(value: String) = value.replace("&amp;","&",true)
        .replace("&#38;","&").replace("&#x26;","&",true).replace("&#39;","'")
        .replace("&quot;","\"",true).replace("&nbsp;"," ",true)

    internal fun displayName(raw: String): String? {
        val name = raw.substringAfter('?').split('&').singleOrNull { it.startsWith("dn=",true) }
            ?.substringAfter('=') ?: return null
        return runCatching { URLDecoder.decode(name,"UTF-8") }.getOrNull()?.cleanLabel(450)?.takeIf { it.isNotBlank() }
    }

    private fun adjacentName(page: String, start: Int, end: Int): String? {
        val prefix = page.substring(maxOf(0,start-8192),start)
        val suffix = page.substring(end,minOf(page.length,end+8192))
        val left = prefix.lastIndexOf("<tr",ignoreCase=true)
        val right = suffix.indexOf("</tr",ignoreCase=true)
        val label = if (left>=0 && right>=0 && left>prefix.lastIndexOf("</tr",ignoreCase=true)) {
            val row = prefix.substring(left)+suffix.substring(0,right)
            if (magnet.containsMatchIn(row) || row.indexOf("<tr",3,true)>=0) return null
            (namedCell.find(row) ?: detail.find(row) ?: namedAnchor.find(row))?.groupValues?.get(1)
        } else {
            val slice = prefix.substringAfterLast("magnet:?")
            btdig.findAll(slice).lastOrNull()?.groupValues?.get(1)
        } ?: return null
        return entities(tag.replace(label," ")).cleanLabel(450).takeIf { it.isNotBlank() }
    }

    internal fun markup(body: String): String {
        if (!body.contains('<')) throw UnsupportedStreams()
        // Keep markup positions intact and ignore URLs embedded in scripts, templates and comments.
        val buffer = StringBuilder(body)
        var cursor = 0
        while (cursor<body.length) {
            val open = disabled.find(body,cursor) ?: break
            val close = if (open.value=="<!--") "-->" else "</${open.groupValues[1]}>"
            val stop = body.indexOf(close,open.range.last+1,true)
            cursor = if (stop<0) body.length else stop+close.length
            for (i in open.range.first until cursor) buffer[i]=' '
        }
        return buffer.toString()
    }

    internal fun links(page: String) = magnet.findAll(page).take(50).map { entities(it.groupValues[1]) }

    fun read(body: String,format: IndexFormat): List<Pair<String,String>> {
        val page = markup(body)
        val results = mutableListOf<Pair<String,String>>()
        // These sites expose the BTIH in a result URL. Extract the text without visiting that URL.
        val path = when (format) {
            IndexFormat.MAGNETDL, IndexFormat.TORRENTDOWNLOAD -> hashPath
            IndexFormat.FILEMOOD -> documentPath
            IndexFormat.LIMETORRENTS -> torrentPath
            else -> null
        }
        if (path!=null) for (hit in path.findAll(page).take(200)) {
            val raw = hit.groupValues[2]
            val title = if (path===hashPath) runCatching { URLDecoder.decode(raw,"UTF-8") }.getOrNull() ?: continue
                else tag.replace(raw," ")
            val name = entities(title).cleanLabel(450)
            if (name.isNotBlank()) results.add(name to hit.groupValues[1].lowercase())
        }
        for (hit in magnet.findAll(page).take(200-results.size)) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val uri = entities(hit.groupValues[1])
            val hash = IndexResults.btih(uri) ?: continue
            val title = displayName(uri) ?: adjacentName(page,hit.range.first,hit.range.last+1) ?: continue
            results.add(title to hash)
        }
        if (results.isEmpty() && !page.contains("no results",true) && !page.contains("nothing found",true))
            throw UnsupportedStreams()
        return results
    }
}
