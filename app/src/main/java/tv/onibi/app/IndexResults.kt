package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

/** Release metadata is never a file link. Keep just the BTIH, never tracker, installer or download URLs. */
internal object IndexResults {
    private const val MAX_ROWS = 200
    private const val MAX_OFFERS = 60
    private val hex = Regex("[a-f0-9]{40}")
    private val base32 = Regex("[a-z2-7]{32}")
    private val id = Regex("""(?:tt)?0*(\d{1,12})""")
    private val seasonTag = Regex("""(?i)(?:^|[. _\[(\-])(?:s|season[. _-]*)0*(\d{1,3})(?!\d|[. _-]*(?:e\d|[-+&]\D?\d))""")
    private val unsafeXml = Regex("<!\\s*(?:DOCTYPE|ENTITY)",RegexOption.IGNORE_CASE)

    internal fun btih(value: String): String? {
        val raw = value.trim().lowercase()
        if (raw.startsWith("magnet:?")) {
            val xt = raw.substringAfter('?').split('&').filter { it.startsWith("xt=urn:btih:") }.singleOrNull()
                ?: return null
            return canonical(xt.removePrefix("xt=urn:btih:"))
        }
        return canonical(raw)
    }
    private fun canonical(raw: String): String? {
        if (hex.matches(raw)) return raw
        if (!base32.matches(raw)) return null
        // Normalize the two BTIH representations before deduplicating across indexes.
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        val digits = "0123456789abcdef"
        return buildString {
            var value = 0
            var bits = 0
            for (c in raw) {
                value = (value shl 5) or alphabet.indexOf(c)
                bits += 5
                while (bits>=4) {
                    bits -= 4
                    append(digits[(value ushr bits) and 15])
                }
            }
        }
    }

    private class Release(
        val title: String,
        val hashes: List<String>,
        val imdb: String = "",
        val tmdb: String = "",
        val indexer: String = "",
        val stream: StreamChoice? = null
    )

    fun read(source: IndexProfile, t: PlaybackTitle, body: String): List<StreamChoice> {
        if (body.length>3_000_000) throw ServiceError("Index response too large.")
        if (body.isBlank()) return emptyList()
        if (source.format==IndexFormat.SEADEX) return seaDex(source,t,body)
        if (source.format.detail) return ReleasePage.search(source,t,body)
        val rows = when {
            source.format.xml -> feed(body)
            source.format.page -> MagnetPage.read(body,source.format).map { Release(it.first,listOf(it.second)) }
            source.format.streams -> StreamSources.parse(source.label,body).map {
                Release(it.label,listOfNotNull(it.magnet),stream=it)
            }
            else -> json(source.format,body)
        }
        val expected = searchText(Edition.name(t))
        val alias = t.animeAlias?.takeIf { t.anime!=null && (t.animeOnly || t.mapping!=null) }?.let(::searchText).orEmpty()
        val anime = if (source.format.animeOnly || t.animeOnly) AnimeSources.entry(t) else null
        val unique = linkedMapOf<String,StreamChoice>()
        var supported = false
        for (r in rows) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val hashes = r.hashes.filter { it.isNotBlank() }
            if (hashes.isEmpty()) continue
            val hash = hashes.map { btih(it) }.distinct().singleOrNull() ?: continue
            if (hash.all { it=='0' }) continue
            supported = true
            if (SourceSafety.blocked(source.label,r.title,r.indexer) || hashes.any(SourceSafety::blockedMagnet)) continue
            val title = r.title.cleanLabel(450)
            val file = r.stream?.fileName.orEmpty()
            val description = "$file $title".trim()
            if (description.isBlank()) continue
            val imdb = number(r.imdb)
            val tmdb = number(r.tmdb)
            val conflict = (imdb!=null && imdb!=number(t.imdbId)) ||
                (tmdb!=null && t.tmdbId!=null && tmdb!=t.tmdbId.toLong())
            // Title feeds never prove a specific cached file, even for a perfect
            // name and number. Require a manual decision and recheck the cache.
            if (anime!=null && anime.released==true && file.isBlank() && !conflict &&
                AnimeEvidence.library(anime,"",TorBoxFile(0,title,0))!=null) {
                val listing = StreamChoice(source.label,title,StreamSources.pixels(title),null,
                    "magnet:?xt=urn:btih:$hash",providerId=source.id,match=Match.UNKNOWN,animeFile=true)
                unique.putIfAbsent(listing.identity,listing)
                continue
            }
            if (t.animeOnly) continue
            val exactId = imdb!=null && imdb==number(t.imdbId)
            val words = " ${searchText(description)} "
            val primary = expected.isNotBlank() && " $expected " in words
            val alternative = alias.isNotBlank() && " $alias " in words
            if (!exactId && !primary && !alternative) continue
            val aliasTitle = if (!primary && alternative)
                t.copy(title=alias,subtitle=alias) else t
            val evidence = FileEvidence.evidence(aliasTitle,description,file.ifBlank { title },strict=true)
            val taggedSeason = seasonTag.find(description)?.groupValues?.get(1)?.toIntOrNull()
            val match = when {
                conflict -> Match.CONFLICT
                evidence.blocked -> evidence
                taggedSeason!=null && (!t.series || taggedSeason!=(t.lookupSeason ?: t.season)) -> Match.WRONG_EPISODE
                // A listing can match a series without proving which file is in the cache.
                // Only explicit file evidence from the stream interface can qualify for automatic play.
                primary && file.isNotBlank() && evidence==Match.CHECKED &&
                    FileEvidence.evidence(t,file,file,strict=true)==Match.CHECKED -> Match.CHECKED
                else -> Match.UNKNOWN
            }
            val label = r.indexer.cleanLabel(48).let { if (it.isBlank()) source.label else "${source.label} · $it" }
            val item = StreamChoice(label,title,r.stream?.resolution ?: StreamSources.pixels(description),
                null,"magnet:?xt=urn:btih:$hash",providerId=source.id,fileName=file,match=match,
                fileIndex=r.stream?.fileIndex,bytes=r.stream?.bytes,pending=r.stream?.pending==true,language=r.stream?.language,
                audioLanguages=r.stream?.audioLanguages.orEmpty())
            val previous = unique[item.identity]
            if (previous==null || (previous.match.blocked && !match.blocked) ||
                (!match.blocked && item.betterThan(previous,emptyList()))) unique[item.identity]=item
        }
        if (!supported && rows.isNotEmpty()) throw UnsupportedStreams()
        val order = compareBy<StreamChoice> { when {
            it.match.blocked -> 3
            it.pending -> 2
            it.match==Match.CHECKED -> 0
            else -> 1
        } }.then(SourcePriority.quality)
        return unique.values.sortedWith(order).take(MAX_OFFERS)
    }

    private fun seaDex(source: IndexProfile,t: PlaybackTitle,body: String): List<StreamChoice> {
        val anime = t.anime?.takeIf { it>0 && (t.mapping!=null || t.animeOnly) } ?: return emptyList()
        val native = AnimeSources.entry(t)?.takeIf { it.released==true }
        if (t.animeOnly && native==null) return emptyList()
        val releases = JSONObject(body).getJSONArray("items").rows().filter { it.optInt("alID",-1)==anime }
            .flatMap { entry ->
                entry.optJSONObject("expand")?.optJSONArray("trs")?.rows() ?: emptySequence()
            }.take(MAX_ROWS).sortedByDescending { it.optBoolean("isBest") }
        val seen = mutableSetOf<String>()
        val choices = mutableListOf<StreamChoice>()
        for (row in releases) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val hash = btih(row.text("infoHash")) ?: continue
            if (hash.all { it=='0' }) continue
            val files = row.optJSONArray("files") ?: continue
            if (files.length() !in 1..2500 || hash in seen) continue
            val candidates = mutableListOf<TorBoxFile>()
            for (i in 0 until files.length()) {
                val file = files.optJSONObject(i) ?: continue
                val name = file.text("name").substringAfterLast('/').substringAfterLast('\\')
                val size = file.optLong("length",0L)
                if (name.length !in 1..450 || size<=0 || name!=name.cleanLabel(450) ||
                    name.substringAfterLast('.').lowercase() !in setOf("mkv","mp4","avi","mov","webm","m4v","ts")) continue
                val video = TorBoxFile(i.toLong(),name,size)
                if (TorBoxClient.chooseFile(listOf(video),null,null)==null) continue
                val exact = native!=null && AnimeEvidence.match(native,name,"",true)==Match.CHECKED
                if (t.animeOnly && !exact) continue
                if (!exact && t.series && !FileEvidence.absoluteMatch(t,name) &&
                    TorBoxClient.chooseFile(listOf(video),t.lookupSeason ?: t.season,t.lookupEpisode ?: t.episode)==null) continue
                candidates.add(video)
                if (candidates.size>1) break
            }
            val video = candidates.singleOrNull() ?: continue
            val byId = native!=null && AnimeEvidence.match(native,video.name,"",true)==Match.CHECKED
            val match = if (byId) Match.CHECKED else FileEvidence.evidence(t,video.name,video.name,true)
            if (match.blocked || FileEvidence.multiple(video.name)) continue
            val group = row.text("releaseGroup").cleanLabel(45)
            val label = listOf(source.label,group,if (row.optBoolean("dualAudio")) "Dual audio" else "")
                .filter { it.isNotBlank() }.joinToString(" · ")
            choices.add(StreamChoice(label,video.name,StreamSources.pixels(video.name),null,
                "magnet:?xt=urn:btih:$hash",providerId=source.id,fileName=video.name,bytes=video.bytes,match=match,
                audioLanguages=AnimeAudio.declared(row),animeFile=byId,animeIdBound=byId))
            seen.add(hash)
            if (choices.size>=MAX_OFFERS) break
        }
        return choices
    }

    private fun number(value: String): Long? = id.matchEntire(value.trim().lowercase())
        ?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it>0 }
    private fun JSONObject.text(vararg names: String): String {
        for (n in names) if (!isNull(n)) {
            val value = opt(n)
            if ((value is String || value is Number) && value.toString().isNotBlank()) return value.toString()
        }
        return ""
    }
    private fun JSONArray.rows() = (0 until minOf(length(),MAX_ROWS)).asSequence().mapNotNull { optJSONObject(it) }

    private fun json(format: IndexFormat, body: String): List<Release> {
        if (format==IndexFormat.SUBSPLEASE) {
            if (body.trim()=="[]") return emptyList()
            val root = JSONObject(body)
            if (root.has("error")) throw ProviderAccess()
            return root.keys().asSequence().take(MAX_ROWS).mapNotNull { root.optJSONObject(it) }.flatMap { item ->
                val show = item.text("show")
                val episode = item.text("episode")
                val downloads = item.optJSONArray("downloads") ?: JSONArray()
                downloads.rows().map { d ->
                    val resolution = d.text("res").removeSuffix("p")
                    Release("$show - $episode [${resolution}p]",listOf(d.text("magnet")))
                }
            }.take(MAX_ROWS).toList()
        }
        if (format==IndexFormat.YTS) {
            val response = JSONObject(body).getJSONObject("data")
            val movies = response.optJSONArray("movies") ?: if (response.optInt("movie_count",-1)==0)
                return emptyList() else throw UnsupportedStreams()
            return movies.rows().flatMap { movie ->
                val entries = movie.optJSONArray("torrents") ?: JSONArray()
                entries.rows().map { release ->
                    Release(listOf(movie.text("title"),movie.text("year"),release.text("quality"),release.text("type")).joinToString(" "),
                        listOf(release.text("hash")),movie.text("imdb_code"))
                }
            }.take(MAX_ROWS).toList()
        }
        val entries = when (format) {
            IndexFormat.PROWLARR, IndexFormat.ZILEAN, IndexFormat.ANIMETOSHO, IndexFormat.PIRATEBAY -> JSONArray(body)
            IndexFormat.AIO, IndexFormat.NEKOBT -> JSONObject(body).getJSONObject("data").getJSONArray("results")
            IndexFormat.TORZ -> JSONObject(body).getJSONObject("data").getJSONArray("items")
            IndexFormat.CSV, IndexFormat.YOUPLEX -> JSONObject(body).getJSONArray("torrents")
            IndexFormat.TORRENTFUNK, IndexFormat.RARBGDUMP -> JSONObject(body).getJSONArray("results")
            IndexFormat.CLEANBAY -> JSONObject(body).getJSONArray("data")
            IndexFormat.TSUKIHIME -> JSONObject(body).getJSONArray("results")
            else -> throw UnsupportedStreams()
        }
        return entries.rows().mapNotNull { row ->
            if (row.optBoolean("deleted") || row.optBoolean("hidden") || row.optBoolean("trash") ||
                row.optBoolean("adult") || row.text("protocol").equals("usenet",true)) return@mapNotNull null
            if (SourceSafety.blocked(row.text("source"),row.text("provider"),row.text("tracker"),
                    row.text("filename"),row.text("fileName"))) return@mapNotNull null
            if (format==IndexFormat.PIRATEBAY && row.text("id")=="0") return@mapNotNull null
            val release = when (format) {
                IndexFormat.ANIMETOSHO -> row.text("torrent_name","title")
                IndexFormat.ZILEAN -> row.text("raw_title")
                IndexFormat.AIO -> listOf(row.text("folderName"),row.text("filename")).joinToString(" ")
                else -> row.text("title","name")
            }
            val hash = row.text("infoHash","info_hash","infohash","hash","btih").ifBlank {
                if (format==IndexFormat.YOUPLEX) row.text("id") else ""
            }
            Release(release,listOf(hash,
                row.text("magnetUrl","magnet_uri","magnet_url","magnet")),
                row.text("imdbId","imdb_id","imdb"),row.text("tmdbId","tmdb_id"),row.text("indexer"))
        }.toList()
    }

    private fun feed(body: String): List<Release> {
        if (unsafeXml.containsMatchIn(body)) throw UnsupportedStreams()
        val result = mutableListOf<Release>()
        val reader = object : DefaultHandler() {
            var rss = false
            var depth = 0
            var itemDepth = 0
            var values = mutableMapOf<String,String>()
            val text = StringBuilder()
            override fun resolveEntity(publicId: String?,systemId: String?): InputSource {
                throw SAXException("External entities disabled")
            }
            override fun startElement(uri: String?,local: String?,qName: String,attributes: Attributes) {
                if (++depth>32) throw SAXException("Excessive feed nesting")
                val tag = qName.substringAfter(':').lowercase()
                if (depth==1) rss = tag=="rss" || tag=="rdf"
                if (tag=="error") {
                    if (attributes.getValue("code") in listOf("100","101","102","403")) throw ProviderAccess()
                    throw ServiceError("The index reported a search error.")
                }
                if (tag=="item" && itemDepth==0) {
                    itemDepth=depth
                    values=mutableMapOf()
                }
                text.setLength(0)
                if (itemDepth==0 || depth!=itemDepth+1) return
                if (tag=="attr") {
                    val name = attributes.getValue("name")?.lowercase() ?: return
                    if (name in setOf("infohash","magneturl","imdbid","tmdbid"))
                        values[name] = attributes.getValue("value").orEmpty()
                }
                if (tag=="enclosure") attributes.getValue("url")?.takeIf { it.startsWith("magnet:?",true) }
                    ?.let { values["enclosure"]=it }
            }
            override fun characters(ch: CharArray,start: Int,length: Int) {
                if (itemDepth!=0 && depth==itemDepth+1 && text.length<8192)
                    text.append(ch,start,minOf(length,8192-text.length))
            }
            override fun endElement(uri: String?,local: String?,qName: String) {
                if (itemDepth>0) {
                    val tag = qName.substringAfter(':').lowercase().replace("info_hash","infohash")
                    if (depth==itemDepth+1) {
                        val value = text.toString().trim()
                        if (tag in setOf("title","infohash","magneturl","magneturi","imdbid","tmdbid","indexer"))
                            values[tag]=value
                        if (tag in setOf("link","guid") && value.startsWith("magnet:?",true)) values[tag]=value
                    }
                    if (depth==itemDepth) {
                        if (result.size<MAX_ROWS) result.add(Release(values["title"].orEmpty(),
                            listOfNotNull(values["infohash"],values["magneturl"],values["magneturi"],
                                values["link"],values["guid"],values["enclosure"]),
                            values["imdbid"].orEmpty(),values["tmdbid"].orEmpty(),values["indexer"].orEmpty()))
                        itemDepth=0
                    }
                }
                depth--
            }
        }
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware=false; isValidating=false }
        factory.newSAXParser().parse(InputSource(StringReader(body)),reader)
        if (!reader.rss) throw UnsupportedStreams()
        return result
    }
}
