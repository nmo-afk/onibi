package tv.onibi.app

import java.net.URI
import java.net.URLDecoder

/** An unresolved result has no playable URL and no magnet. Only a deliberate selection reads this page. */
internal class ReleasePage private constructor(
    private val format: IndexFormat, private val address: String, private val listedTitle: String
) {
    val identity get() = "detail/${format.key}/$address"

    fun inspect(t: PlaybackTitle, choice: StreamChoice, requests: RequestGroup): List<StreamChoice> {
        if (choice.releasePage!==this || choice.label!=listedTitle) throw UnsupportedStreams()
        val binary = format==IndexFormat.NNMCLUB
        val type = if (binary) "application/x-bittorrent, application/octet-stream" else "text/html"
        val response = StreamSources.fetch(address,requests,mapOf("Accept" to type),
            followRedirects=false,indexSearch=true,metadataOnly=binary)
        if (response.cloudflareChallenge) throw ProviderAccess()
        if (binary) {
            if (response.contentType?.contains("html",true)==true) throw ProviderAccess()
            return listOf(TorrentMetadata(response.metadata ?: throw UnsupportedStreams()).offer(t,choice))
        }
        return options(t,choice,response.body)
    }

    internal fun options(t: PlaybackTitle,choice: StreamChoice,body: String): List<StreamChoice> {
        if (format!=IndexFormat.APACHE && format!=IndexFormat.ZOOQLE) return listOf(resolve(t,choice,body))
        if (choice.releasePage!==this || choice.label!=listedTitle) throw UnsupportedStreams()
        val page = MagnetPage.markup(body)
        val names = linkedMapOf<String,MutableSet<String>>()
        if (format==IndexFormat.ZOOQLE) {
            // Read the BTIH from the advertised path. No torrent or download link is fetched.
            for (row in anchor.findAll(page).take(1200)) {
                val raw = href.find(row.groupValues[1])?.groupValues?.get(1) ?: continue
                val target = runCatching { URI(address).resolve(raw) }.getOrNull() ?: continue
                if (target.scheme!="https" || target.host==null || target.rawUserInfo!=null ||
                    target.rawQuery!=null || target.rawFragment!=null || target.normalize()!=target) continue
                val hash = zooPath.matchEntire(target.rawPath)?.groupValues?.get(1)?.lowercase() ?: continue
                val label = MagnetPage.entities(tags.replace(row.groupValues[2]," ")).cleanLabel(130)
                if (label.isNotBlank()) names.getOrPut(hash) { mutableSetOf() }.add(label)
            }
        } else {
            for (raw in MagnetPage.links(page)) {
                val hash = IndexResults.btih(raw) ?: continue
                val display = MagnetPage.displayName(raw) ?: continue
                names.getOrPut(hash) { mutableSetOf() }.add(display)
            }
        }
        val releases = mutableListOf<StreamChoice>()
        for ((hash,labels) in names) {
            if (hash.all { it=='0' }) continue
            val detail = labels.singleOrNull() ?: continue
            if (format==IndexFormat.APACHE && !matches(t,detail)) continue
            val label = if (format==IndexFormat.ZOOQLE) "$listedTitle · $detail" else detail
            if (!matches(t,label) || FileEvidence.multiple(label) ||
                FileEvidence.evidence(t,"$listedTitle $label",label,true).blocked) continue
            releases.add(choice.copy(label=label,magnet="magnet:?xt=urn:btih:$hash",releasePage=null,
                resolution=StreamSources.pixels(detail) ?: choice.resolution,match=Match.UNKNOWN))
            if (releases.size>=20) break
        }
        if (releases.isEmpty()) throw UnsupportedStreams()
        return releases
    }

    internal fun resolve(t: PlaybackTitle, choice: StreamChoice, body: String): StreamChoice {
        if (choice.releasePage!==this || choice.label!=listedTitle) throw UnsupportedStreams()
        val page = MagnetPage.markup(body)
        val candidates = linkedMapOf<String,MutableSet<String>>()
        for (link in MagnetPage.links(page)) {
            val hash = IndexResults.btih(link) ?: continue
            val titles = candidates.getOrPut(hash) { mutableSetOf() }
            MagnetPage.displayName(link)?.let { titles.add(it) }
        }
        if (format==IndexFormat.TORRENTPROJECT) {
            for (hit in explicitHash.findAll(page).take(10))
                candidates.getOrPut(hit.groupValues[1].lowercase()) { mutableSetOf() }
        }
        val result = candidates.entries.singleOrNull()
            ?: throw ServiceError("This page does not identify a single release.")
        if (result.key.all { it=='0' }) throw UnsupportedStreams()
        val names = result.value
        if (names.size>1) throw UnsupportedStreams()
        val name = names.singleOrNull() ?: listedTitle
        if (!matches(t,name) || FileEvidence.evidence(t,"$listedTitle $name",name,true).blocked ||
            FileEvidence.multiple(name)) throw CatalogueConflict()
        val label = if (name==listedTitle) name else "$name  ·  Listed as $listedTitle"
        return choice.copy(label=label,magnet="magnet:?xt=urn:btih:${result.key}",
            resolution=StreamSources.pixels(name) ?: choice.resolution,releasePage=null,match=Match.UNKNOWN)
    }

    companion object {
        private val anchor = Regex("""(?is)<a\b([^<>]{1,1500})>(.{0,1100}?)</a\s*>""")
        private val href = Regex("""(?i)(?:^|\s)href\s*=\s*["']([^"'<>]{1,940})["']""")
        private val titleAttribute = Regex("""(?i)(?:^|\s)title\s*=\s*["']([^"'<>]{1,500})["']""")
        private val tags = Regex("""<[^<>]{1,350}>""")
        private val explicitHash = Regex("""(?i)\btitle\s*=\s*["']hash:\s*([a-f0-9]{40})\s+torrent\b""")
        private val escapedPath = Regex("""(?i)%(2e|2f|5c|00|25|3f|23|0a|0d)""")
        private val forumTopic = Regex("""viewtopic\.php\?t=[1-9][0-9]{0,11}""")
        private val forumFile = Regex("""download\.php\?id=[1-9][0-9]{0,11}""")
        private val forumRow = Regex("""(?i)<tr(?:\s|>)""")
        private val zooPath = Regex("""/torrent/download/([a-fA-F0-9]{40})/?""")
        private val zooTitle = Regex("""/movies/[a-z0-9-]{2,320}/?""")
        private val apacheTitle = Regex("""/(?:[a-zA-Z0-9_-]{1,80}/){0,3}[a-zA-Z0-9_-]{3,360}/?""")
        private val numeric = Regex("""^/torrent/\d+/[^?#]+$""")
        private val post = Regex("""^/post-detail/[A-Za-z0-9]+/[^?#]+$""")
        private val hexPath = Regex("""^/torrent/[0-9a-fA-F]{4,128}/?$""")
        private val nine = Regex("""^/detail/\d+/?$""")
        private val project = Regex("""^/[^?#]{1,850}torrent\.html$""",RegexOption.IGNORE_CASE)

        private fun target(provider: IndexProfile,raw: String): URI? {
            if (raw.startsWith("//") || '\\' in raw || escapedPath.containsMatchIn(raw)) return null
            val base = OnibiHttp.parseUrl(provider.address.trimEnd('/')+"/")
            val uri = runCatching { OnibiHttp.parseUrl(base.resolve(raw).toString()) }.getOrNull() ?: return null
            if (uri.scheme!="https" || !uri.rawAuthority.equals(base.rawAuthority,true) ||
                uri.rawQuery!=null || uri.normalize()!=uri || uri.rawPath.length>900 ||
                !uri.rawPath.startsWith(base.rawPath)) return null
            val path = "/"+uri.rawPath.removePrefix(base.rawPath)
            val valid = when (provider.format) {
                IndexFormat.APACHE -> apacheTitle.matches(path)
                IndexFormat.ZOOQLE -> zooTitle.matches(path)
                IndexFormat.X1337, IndexFormat.TORLOCK -> numeric.matches(path)
                IndexFormat.THERARBG, IndexFormat.TORRENTGALAXY -> post.matches(path)
                IndexFormat.TORRENTZ2 -> hexPath.matches(path)
                IndexFormat.TORRENT9 -> nine.matches(path)
                IndexFormat.TORRENTPROJECT -> project.matches(path)
                IndexFormat.YOURBITTORRENT -> path.startsWith("/torrent/") && path.length>10
                else -> false
            }
            return uri.takeIf { valid }
        }

        private fun matches(t: PlaybackTitle, text: String): Boolean {
            val words = " ${searchText(text)} "
            val name = searchText(Edition.name(t))
            if (name.isBlank() || " $name " !in words) return false
            return !FileEvidence.evidence(t,text,text,true).blocked
        }

        // Both a title and a metadata link must appear in the very same table row.
        private fun forum(source: IndexProfile,t: PlaybackTitle,page: String): List<StreamChoice> {
            source.validate()
            if (t.anime==null || t.mapping==null) return emptyList()
            val names = listOfNotNull(Edition.name(t),t.animeAlias,t.animeName)
                .map(::searchText).filter { it.isNotBlank() }
            val choices = linkedMapOf<String,StreamChoice>()
            var recognized = false
            for (open in forumRow.findAll(page).take(1200)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val start = open.range.last+1
                val window = page.substring(start,minOf(page.length,start+16384))
                val close = window.indexOf("</tr>",ignoreCase=true)
                if (close<=0) continue
                val row = window.substring(0,close)
                if (forumRow.containsMatchIn(row)) continue
                val links = anchor.findAll(row).take(60).mapNotNull { hit ->
                    val raw = href.find(hit.groupValues[1])?.groupValues?.get(1) ?: return@mapNotNull null
                    raw to hit.groupValues[2]
                }.toList()
                val topic = links.singleOrNull { forumTopic.matches(it.first) } ?: continue
                val file = links.singleOrNull { forumFile.matches(it.first) }?.first ?: continue
                recognized = true
                val label = MagnetPage.entities(tags.replace(topic.second," ")).cleanLabel(420)
                val normalized = " ${searchText(label)} "
                if (names.none { " $it " in normalized } || Edition.evaluate(t,label,true).blocked) continue
                val item = ReleasePage(source.format,source.address.trimEnd('/')+"/"+file,label)
                choices[item.identity] = StreamChoice(source.label,label,StreamSources.pixels(label),null,null,
                    providerId=source.id,match=Match.UNKNOWN,releasePage=item)
                if (choices.size>=40) break
            }
            if (!recognized && !page.contains("ничего не найдено",true) && !page.contains("no results",true))
                throw UnsupportedStreams()
            return choices.values.toList()
        }

        fun search(source: IndexProfile,t: PlaybackTitle,body: String): List<StreamChoice> {
            val page = MagnetPage.markup(body)
            if (source.format==IndexFormat.NNMCLUB) return forum(source,t,page)
            val choices = linkedMapOf<String,StreamChoice>()
            var recognized = false
            for (entry in anchor.findAll(page).take(1500)) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val attributes = entry.groupValues[1]
                val raw = href.find(attributes)?.groupValues?.get(1) ?: continue
                val uri = target(source,MagnetPage.entities(raw)) ?: continue
                if (source.format==IndexFormat.APACHE && !entry.groupValues[2].contains("<br",true)) continue
                recognized = true
                val text = tags.replace(entry.groupValues[2]," ")
                val titleHint = titleAttribute.find(attributes)?.groupValues?.get(1).orEmpty()
                val slug = runCatching { URLDecoder.decode(uri.rawPath.trimEnd('/').substringAfterLast('/'),"UTF-8") }
                    .getOrDefault("").removeSuffix(".html").replace('-',' ')
                val name = listOf(text,titleHint,slug).map { MagnetPage.entities(it).cleanLabel(420) }
                    .firstOrNull { matches(t,it) } ?: continue
                if (listOf(text,titleHint).any { it.isNotBlank() && FileEvidence.evidence(t,it,it,true).blocked }) continue
                val item = ReleasePage(source.format,uri.toString(),name)
                choices[item.identity] = StreamChoice(source.label,name,StreamSources.pixels(name),null,null,
                    providerId=source.id,match=Match.UNKNOWN,releasePage=item)
                if (choices.size>=40) break
            }
            if (!recognized && !page.contains("no results",true) && !page.contains("nothing found",true))
                throw UnsupportedStreams()
            return choices.values.toList()
        }
    }
}
