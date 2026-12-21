package tv.onibi.app

import org.json.JSONObject
import java.net.URI

/** These providers return a title or episode page. A page must never enter the media player. */
internal enum class AnimeSite(val label: String,val base: String) {
    PAHE("AnimePahe","https://animepahe.pw"),
    WORLD("AnimeWorld","https://www.animeworld.ac"),
    HI("HiAnime","https://hianime.ms"),
    MIX("AniMixPlay","https://animixplay.la"),
    WCO("WatchNixtoons2","https://www.wcostream.tv");

    val key get() = "site/${name.lowercase()}"
    fun supports(t: PlaybackTitle) = (t.anime ?: 0)>0 && (!t.mapping.isNullOrBlank() || t.animeOnly) && t.released!=false &&
        (!t.animeEpisode || (t.absolute ?: 0) in 1..10000)

    fun search(t: PlaybackTitle,group: RequestGroup): SourceResult {
        if (!supports(t)) return SourceResult(DiscoveryState.RESTRICTED)
        val text = when (this) {
            WORLD,PAHE -> t.animeAlias ?: t.animeName
            else -> t.animeName ?: t.animeAlias
        } ?: Edition.name(t)
        if (text.isBlank()) return SourceResult(DiscoveryState.EMPTY)
        val q = OnibiHttp.encode(text.trim().take(180))
        val (path,post) = when (this) {
            PAHE -> "/api?m=search&q=$q" to null
            WORLD -> "/filter?keyword=$q" to null
            HI -> "/search?q=$q" to null
            MIX -> "/api/search" to "qfast=$q"
            WCO -> "/search" to "catara=$q&konuara=series"
        }
        val body = request("$base$path",group,post)
        return SourceResult(DiscoveryState.EMPTY,parse(t,body))
    }

    internal fun request(url: String,group: RequestGroup,post: String?=null): String {
        if (address(url,true)!=url) throw UnsupportedStreams()
        val headers = mutableMapOf("Accept" to "text/html, application/json","Referer" to "$base/")
        if (post!=null) headers["Content-Type"]="application/x-www-form-urlencoded"
        val response = StreamSources.fetch(url,group,headers,followRedirects=false,postBody=post,indexSearch=true)
        if (response.cloudflareChallenge) throw ProviderAccess()
        return response.body
    }

    /** No foreign origins, credentials, redirects, script URLs or parameters carried from a result. */
    internal fun address(raw: String,ownQuery: Boolean=false): String? {
        if (raw.isBlank() || raw.length>1000 || raw.startsWith("//") || '\\' in raw ||
            encodedPath.containsMatchIn(raw.substringBefore('?')) || raw.substringBefore('?').split('/').any { it==".." || it=="." }) return null
        val uri = runCatching { OnibiHttp.parseUrl(URI("$base/").resolve(raw).toString()) }.getOrNull() ?: return null
        if (uri.scheme!="https" || uri.rawAuthority!=URI(base).rawAuthority ||
            (uri.rawQuery!=null && !ownQuery) || uri.normalize()!=uri || uri.rawPath=="/") return null
        return uri.toString()
    }

    internal fun parse(t: PlaybackTitle,body: String): List<StreamChoice> {
        if (!supports(t)) return emptyList()
        val hits = linkedMapOf<String,StreamChoice>()
        // A sequel or split cour can share the parent series title and restart at episode one.
        val names = listOfNotNull(t.animeName,t.animeAlias).map(::searchText).filter { it.isNotEmpty() }
            .ifEmpty { listOf(searchText(Edition.name(t))) }.filter { it.isNotBlank() }.toSet()
        fun add(raw: String, alternatives: List<String>) {
            if (hits.size>=8) return
            val url = address(raw) ?: return
            val path = URI(url).rawPath
            val known = when (this) {
                PAHE -> path.startsWith("/anime/") && slug.matches(path.removePrefix("/anime/"))
                WORLD -> path.startsWith("/play/") && path.count { it=='/' }==2
                HI -> hiDetails.matches(path)
                MIX -> mixPath.matches(path)
                WCO -> wcoPath.matches(path)
            }
            if (!known) return
            // Prefer the entry's English name, then an exact romaji alias. Strip only
            // audio suffixes, never sequel, season or part numbers.
            val label = alternatives.asSequence().map { plain(it) }.filter { value ->
                val normal = searchText(value)
                normal in names || normal.replace(audioSuffix,"") in names
            }.minByOrNull { value ->
                if (searchText(value).replace(audioSuffix,"")==names.firstOrNull()) 0 else 1
            } ?: return
            val pick = AnimePage(this,url,t.anime ?: return,t.absolute)
            hits[url] = StreamChoice(this.label,label,null,null,null,providerId=key,
                match=Match.UNKNOWN,animePage=pick)
        }
        if (this==PAHE) {
            val rows = JSONObject(body).optJSONArray("data") ?: throw UnsupportedStreams()
            for (i in 0 until minOf(rows.length(),60)) {
                val row = rows.optJSONObject(i) ?: continue
                val session = (row.opt("session") as? String)?.takeIf { slug.matches(it) } ?: continue
                val type = row.optString("type")
                if (type.equals("movie",true) && t.animeEpisode || type.equals("tv",true) && !t.animeEpisode) continue
                val year = row.optInt("year",0)
                val expected = if (t.animeOnly) t.releaseYear else t.animeYear
                if (year in 1900..2200 && expected!=null && year!=expected) continue
                if (differentId(t,row.optString("anilist_id"),row.optString("mal_id"))) continue
                add("/anime/$session",listOf(row.optString("title_english"),row.optString("title")))
            }
        } else {
            val html = if (this==MIX) JSONObject(body).optString("result") else body
            if (html.isBlank()) return emptyList()
            val clean = MagnetPage.markup(html)
            for (hit in anchors.findAll(clean).take(1000)) {
                val meta = hit.groupValues[1]
                if (differentId(t,attr(meta,"data-anilist-id"),attr(meta,"data-mal-id"))) continue
                val href = attr(meta,"href") ?: continue
                val text = hit.groupValues[2]
                val named = nameBlock.find(text)?.groupValues?.get(1)
                add(href,listOfNotNull(attr(meta,"title"),attr(meta,"data-jtitle"),attr(meta,"data-jname"),
                    attr(meta,"data-name"),named,attr(text,"alt"),text))
            }
        }
        return hits.values.toList()
    }

    companion object {
        private val audioSuffix = Regex(" (?:english (?:dub(?:bed)?|sub(?:bed|s)?)|dub(?:bed)?|sub(?:bed|s)?|ita)$")
        private fun differentId(t: PlaybackTitle,anime: String?,mal: String?): Boolean =
            anime?.toIntOrNull()?.let { it>0 && it!=t.anime }==true ||
                (t.malId!=null && mal?.toIntOrNull()?.let { it>0 && it!=t.malId }==true)
        private val encodedPath = Regex("""(?i)%(2e|2f|5c|00|25|3f|23|0a|0d)""")
        internal val slug = Regex("""[a-zA-Z0-9_-]{2,140}""")
        internal val hiDetails = Regex("""/details/([a-zA-Z0-9_-]{1,220})-([a-z0-9]{4,8})/?""")
        private val wcoPath = Regex("""/(?:anime|cartoon|dubbed-anime|subbed-anime)/[a-zA-Z0-9_-]+/?""")
        private val mixPath = Regex("""/(?:v[0-9]+|anime|watch)/[a-zA-Z0-9_.-]+/?""")
        internal val anchors = Regex("""(?is)<a\b([^<>]{1,1200})>(.{0,1600}?)</a\s*>""")
        private val attribute = Regex("""(?is)(?:^|\s)([a-z_-]+)\s*=\s*["']([^"'<>]{1,950})["']""")
        private val nameBlock = Regex("""(?is)<(?:p|h[1-5])\b[^>]{0,150}class=["'][^"']*name[^"']*["'][^>]*>(.{1,260}?)</""")
        private val tag = Regex("""<[^<>]{1,900}>""")
        internal fun attr(raw: String,name: String) = attribute.findAll(raw).firstOrNull {
            it.groupValues[1].equals(name,true)
        }?.groupValues?.get(2)?.let(MagnetPage::entities)
        internal fun plain(raw: String) = MagnetPage.entities(tag.replace(raw," ")).cleanLabel(300)
    }
}

internal class AnimeDestination(val url: String,val episode: Boolean,val label: String)

internal class AnimePage(val site: AnimeSite,val titleUrl: String,private val anime: Int,private val number: Int?) {
    val identity get() = "anime/${site.key}/$anime/$number/$titleUrl"
    fun belongs(t: PlaybackTitle) = site.supports(t) && anime==t.anime && number==t.absolute &&
        site.address(titleUrl)==titleUrl

    /** A single explicit request for a selected series. Never probe a video or follow an embed. */
    fun inspect(t: PlaybackTitle,group: RequestGroup): List<AnimeDestination> {
        if (!belongs(t)) throw CatalogueConflict()
        val target = if (site==AnimeSite.PAHE) {
            val session = URI(titleUrl).rawPath.removePrefix("/anime/")
            if (!AnimeSite.slug.matches(session)) throw UnsupportedStreams()
            val page = ((number ?: 1)-1)/30+1
            "${site.base}/api?m=release&id=$session&sort=episode_asc&page=$page"
        } else titleUrl
        return destinations(t,site.request(target,group))
    }

    internal fun destinations(t: PlaybackTitle,body: String): List<AnimeDestination> {
        if (!belongs(t)) throw CatalogueConflict()
        val n = if (t.animeEpisode) number ?: throw CatalogueConflict() else 1
        val label = if (t.animeEpisode) "Episode $n" else "Film"
        val found = linkedMapOf<String,AnimeDestination>()
        fun add(raw: String, description: String=label) {
            val url = site.address(raw) ?: return
            if (url!=titleUrl && found.size<8) found[url]=AnimeDestination(url,true,description)
        }
        if (site==AnimeSite.PAHE) {
            val session = URI(titleUrl).rawPath.removePrefix("/anime/")
            val data = JSONObject(body).optJSONArray("data") ?: throw UnsupportedStreams()
            for (i in 0 until minOf(data.length(),60)) {
                val row = data.optJSONObject(i) ?: continue
                if (row.optString("episode").toDoubleOrNull()!=n.toDouble()) continue
                val video = (row.opt("session") as? String)?.takeIf { AnimeSite.slug.matches(it) } ?: continue
                add("/play/$session/$video")
            }
        } else {
            val html = MagnetPage.markup(body)
            val hi = AnimeSite.hiDetails.matchEntire(URI(titleUrl).rawPath)
            if (site==AnimeSite.HI) {
                // A mismatched external ID is a veto, even on a page with the correct title.
                val ani = aniId.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()
                val mal = malId.findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.toSet()
                if ((ani.isNotEmpty() && ani.singleOrNull()!=anime) ||
                    (t.malId!=null && mal.isNotEmpty() && mal.singleOrNull()!=t.malId)) throw CatalogueConflict()
                // A provider path derived from an external ID is still just a page, never a proven episode.
                if (hi!=null && (ani.singleOrNull()==anime || (t.malId!=null && mal.singleOrNull()==t.malId))) {
                    val path = "/watch-${hi.groupValues[1]}-episode-$n-${hi.groupValues[2]}"
                    add(path,"$label page · check episode")
                }
            }
            val series = URI(titleUrl).rawPath.trimEnd('/').substringAfterLast('/')
            for (a in AnimeSite.anchors.findAll(html).take(3000)) {
                val attrs = a.groupValues[1]
                val link = AnimeSite.attr(attrs,"href")?.let { site.address(it) } ?: continue
                val path = URI(link).rawPath
                val text = AnimeSite.plain(a.groupValues[2])
                val numbers = listOfNotNull(AnimeSite.attr(attrs,"data-episode-num"),AnimeSite.attr(attrs,"data-num"),
                    AnimeSite.attr(attrs,"data-episode-number"))
                if (numbers.any { it.toDoubleOrNull()!=n.toDouble() }) continue
                val explicit = numbers.firstOrNull()
                when (site) {
                    AnimeSite.WORLD -> {
                        val ep = (explicit ?: text).toDoubleOrNull()
                        if (ep==n.toDouble() && path.startsWith("/play/$series/")) add(link)
                    }
                    AnimeSite.HI -> if (hi!=null && path=="/watch-${hi.groupValues[1]}-episode-$n-${hi.groupValues[2]}") add(link)
                    AnimeSite.MIX -> if (path.startsWith("/${URI(titleUrl).rawPath.trim('/').substringBefore('/')}/$series/") &&
                        path.trimEnd('/').substringAfterLast('/')=="ep$n") add(link)
                    AnimeSite.WCO -> {
                        val ep = episode.find(text)?.groupValues?.get(1)?.toIntOrNull()
                        val suffix = path.lowercase().trim('/').removePrefix(series.lowercase()+"-")
                        if (ep==n && path.lowercase().startsWith("/${series.lowercase()}-") &&
                            episode.find(suffix)?.groupValues?.get(1)?.toIntOrNull()==n &&
                            !FileEvidence.multiple(text)) add(link,text)
                    }
                    AnimeSite.PAHE -> Unit
                }
            }
        }
        return found.values.toList()
    }

    /** Plain video sources only. A site which uses a protected player stays in its own browser. */
    fun direct(t: PlaybackTitle,selected: AnimeDestination,group: RequestGroup): List<StreamChoice> {
        if (!belongs(t) || !selected.episode || site.address(selected.url)!=selected.url) throw CatalogueConflict()
        return videos(t,selected,site.request(selected.url,group))
    }

    internal fun videos(t: PlaybackTitle,selected: AnimeDestination,body: String): List<StreamChoice> {
        if (!belongs(t) || !selected.episode || site.address(selected.url)!=selected.url) throw CatalogueConflict()
        val html = MagnetPage.markup(body)
        val choices = mutableListOf<StreamChoice>()
        // Accept a source only inside its video element. Ignore picture, audio, track and embed URLs.
        val attributes = mutableListOf<String>()
        for (video in videoTags.findAll(html).take(12)) {
            val attrs = video.groupValues[1]
            if (promo.containsMatchIn(attrs)) continue
            attributes.add(attrs)
            val begin = video.range.last+1
            val window = html.substring(begin,minOf(html.length,begin+16384))
            val end = window.indexOf("</video",ignoreCase=true)
            if (end<0) continue
            val children = window.substring(0,end)
            if (videoTags.containsMatchIn(children)) continue
            sourceTags.findAll(children).take(12).forEach { attributes.add(it.groupValues[1]) }
        }
        for (attrs in attributes) {
            val src = AnimeSite.attr(attrs,"src") ?: continue
            val url = site.address(src,ownQuery=true) ?: continue
            val path = URI(url).path
            if (path.substringAfterLast('.').lowercase() !in extensions) continue
            if (promo.containsMatchIn(path) || promo.containsMatchIn(attrs) || FileEvidence.multiple(path)) continue
            val quality = AnimeSite.attr(attrs,"label") ?: AnimeSite.attr(attrs,"data-resolution").orEmpty()
            val hls = isHls(url,null)
            val audio = AnimeSite.attr(attrs,"data-audio") ?: AnimeSite.attr(attrs,"data-audio-language")
            val description = "${site.label} · ${selected.label}" + (if (hls) " · HLS" else "") +
                when (AnimeAudio.code(audio)) {
                    "en" -> " · English audio"
                    "ja" -> " · Japanese audio"
                    else -> ""
                }
            val choice = StreamChoice(site.label,description,StreamSources.pixels("$quality $path"),url,null,
                providerId=site.key,hls=hls,match=Match.UNKNOWN)
            if (!FileEvidence.provider(t,choice,true).blocked) choices.add(choice)
        }
        return choices.distinctBy { it.url }.take(8)
    }

    companion object {
        private val episode = Regex("""(?i)\b(?:episode|ep)[\s._-]*0*(\d{1,4})(?!\d|\.\d|-\d)""")
        private val aniId = Regex("""anilist\.co/anime/(\d+)""",RegexOption.IGNORE_CASE)
        private val malId = Regex("""myanimelist\.net/anime/(\d+)""",RegexOption.IGNORE_CASE)
        private val videoTags = Regex("""(?is)<video\b([^<>]{0,1800})>""")
        private val sourceTags = Regex("""(?is)<source\b([^<>]{1,1800})>""")
        private val promo = Regex("""(?i)trailer|preview|sample|(?:^|[^a-z0-9])(?:ads?|promo)(?:[^a-z0-9]|$)""")
        private val extensions = setOf("mp4","mkv","webm","m4v","m3u8")
    }
}
