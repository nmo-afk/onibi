package tv.onibi.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Public roots are from the reference add-ons, never the viewer's Kodi settings.
 * Only metadata is read. These sources have no access to credentials from other profiles. */
internal enum class IndexFormat(val label: String, val root: String = "", val animeOnly: Boolean = false) {
    PROWLARR("Prowlarr"),
    ZILEAN("Zilean"),
    TORZNAB("Torznab · Jackett / Bitmagnet"),
    RSS("RSS search"),
    AIO("AIOStreams search API"),
    TORZ("Torz · StremThru"),
    METEOR("Meteor"),
    BITLORD("BitLord-compatible HTTPS search"),
    TORRENTIO("Torrentio","https://torrentio.strem.fun"),
    COMET("Comet","https://comet.feels.legal"),
    TORRENTSDB("TorrentsDB","https://torrentsdb.com"),
    PEERFLIX("Peerflix","https://peerflix.mov"),
    SEADEX("SeaDex","https://seadex.moe",true),
    ANIMETOSHO("AnimeTosho","https://feed.animetosho.org",true),
    NYAA("Nyaa","https://nyaa.si",true),
    NNMCLUB("NNMClub","https://nnmclub.to/forum",true),
    NEKOBT("NekoBT","https://nekobt.to",true),
    TSUKIHIME("Tsukihime","https://api.tsukihime.org",true),
    SUBSPLEASE("SubsPlease","https://subsplease.org",true),
    YTS("YTS","https://yts.mx"),
    CSV("Torrents.csv","https://torrents-csv.com"),
    TORRENTDOWNLOADS("TorrentDownloads","https://www.torrentdownloads.pro"),
    PIRATEBAY("The Pirate Bay","https://apibay.org"),
    TORRENTFUNK("TorrentFunk","https://www.torrentfunk.com"),
    YOUPLEX("YouPlex","https://youplex.cc"),
    RARBGDUMP("RARBG Dump","https://rarbgdump.com"),
    CLEANBAY("CleanBay","https://testbay.onrender.com"),
    BITSEARCH("BitSearch","https://bitsearch.to"),
    KNABEN("Knaben","https://knaben.org"),
    BITTORRENTED("BitTorrented","https://bittorrented.com"),
    BITCQ("BitCQ","https://bitcq.com"),
    GLODLS("GloDLS","https://glodls.club"),
    RUTOR("Rutor","https://rutor.info"),
    TORRENTKITTY("TorrentKitty","https://www.torrentkitty.tv"),
    ZEROMAG("ZeroMag","https://0mag.net"),
    KICKASS("Kickass2","https://kickasst.net"),
    BTDIG("BTDig","https://btdig.com"),
    KONTRAST("Kontrast","https://kontrast.top"),
    FILEMOOD("FileMood","https://filemood.com"),
    MAGNETDL("MagnetDL","https://www.magnetdl.hair"),
    TORRENTDOWNLOAD("TorrentDownload","https://www.torrentdownload.info"),
    LIMETORRENTS("LimeTorrents","https://limetorrents.fun"),
    APACHE("ApacheTorrent","https://apachetorrent.com"),
    ZOOQLE("Zooqle","https://zooqle.app"),
    X1337("1337x","https://www.1337x.to"),
    THERARBG("TheRARBG","https://therarbg.com"),
    TORLOCK("Torlock","https://www.torlock.com"),
    TORRENT9("Torrent9","https://www.torrent9.bid"),
    TORRENTGALAXY("TorrentGalaxy","https://torrentgalaxy.one"),
    TORRENTZ2("Torrentz2","https://torrentz2.nz"),
    TORRENTPROJECT("TorrentProject2","https://torrentproject2.org"),
    YOURBITTORRENT("YourBittorrent","https://yourbittorrent.com");

    val key get() = "index/${name.lowercase()}"
    val usesKey get() = this==PROWLARR || this==TORZNAB
    val streams get() = this in listOf(TORRENTIO,COMET,TORRENTSDB,PEERFLIX,METEOR)
    val xml get() = this==TORZNAB || this==RSS || this==NYAA || this==TORRENTDOWNLOADS || this==KONTRAST
    val detail get() = this in listOf(NNMCLUB,APACHE,ZOOQLE,X1337,THERARBG,TORLOCK,TORRENT9,TORRENTGALAXY,TORRENTZ2,TORRENTPROJECT,YOURBITTORRENT)
    val page get() = this in listOf(BITLORD,BITSEARCH,KNABEN,BITTORRENTED,BITCQ,GLODLS,RUTOR,TORRENTKITTY,ZEROMAG,KICKASS,BTDIG,FILEMOOD,MAGNETDL,TORRENTDOWNLOAD,LIMETORRENTS)
    fun accepts(category: VideoCategory) = when {
        animeOnly -> category==VideoCategory.ANIME
        this==YTS || this==ZOOQLE -> category==VideoCategory.MOVIES
        else -> true
    }
    val help get() = when (this) {
        NNMCLUB -> "Searches the anime index. Inspect one result to read its public file list. Only one matching video can be offered for confirmation, with no transfer or tracker requests."
        BITLORD -> "Use a trusted HTTPS server with the BitLord search format. The old plain HTTP address is excluded. Results must include a named magnet."
        SEADEX -> "Looks up the AniList ID and reads the file names and sizes in matching releases. Only a single matching video in a public entry can be offered."
        PROWLARR -> "Use the HTTPS server base and API key. A search includes the indexers enabled on that server. Only torrent matches with a hash are usable."
        ZILEAN -> "Use your Zilean HTTPS base. Searches the filtered release index by title and episode."
        TORZNAB -> "Use the full HTTPS Torznab API address, including /api. Put any key in the separate field. One Jackett aggregate endpoint can cover several indexers."
        RSS -> "Use an HTTPS RSS address with {query} in a query value. Items need a title and info hash or magnet. Onibi never follows enclosure links."
        AIO -> "Use an authorised HTTPS server offering the AIOStreams /api/v1/search interface. For a personal manifest, use Add a compatible stream manifest."
        TORZ -> "Use the HTTPS base for a StremThru server offering /v0/torrents."
        else -> when {
            this==KONTRAST -> "Matches titles against one recent RSS feed. No search term is sent."
            detail -> "Search reads one list. Select an entry to inspect its release page, then confirm the result before any cached file request."
            page -> "Reads named hashes and magnets from one search page. No scripts, second pages, file downloads or sign-in challenges are followed."
            streams -> "Searches the public stream interface by IMDb ID and episode. Only torrent metadata is used here. For direct streams install your own compatible manifest."
            animeOnly -> "Searches the English or romaji title and checks the AniList number. Title-only listings require manual selection. A cached file must match the episode."
            this==YTS -> "Searches the movie catalogue by IMDb ID."
            else -> "Searches the release index by title."
        }
    }
}

internal class IndexProfile(
    val format: IndexFormat,
    val id: String = format.key,
    val label: String = format.label,
    val address: String = format.root,
    private val token: String = "",
    val custom: Boolean = false
) {
    val authority get() = OnibiHttp.parseUrl(address.replace("{query}","sample")).rawAuthority
    fun validate() {
        if (address.isBlank() || address.length>4096) throw ServiceError("Enter the HTTPS address of your index.")
        val uri = OnibiHttp.parseUrl(address.replace("{query}","sample"))
        val host = uri.host.trimEnd('.').lowercase()
        if (SourceSafety.blockedHost(host) || SourceSafety.blocked(label)) throw ServiceError("This source is blocked.")
        if (uri.scheme!="https" || uri.port==0 || host=="torbox.app" || host.endsWith(".torbox.app") ||
            host.isBlank() || '\\' in address)
            throw ServiceError("Use a trusted HTTPS index address outside TorBox.")
        if (format==IndexFormat.RSS) {
            if (address.split("{query}").size!=2 ||
                !Regex("""(?:^|&)[^=&]+=[^&]*\{query\}""").containsMatchIn(address.substringAfter('?',"")))
                throw ServiceError("Include {query} once in the RSS query, such as ?q={query}.")
        } else if (uri.rawQuery!=null || "{query}" in address) {
            throw ServiceError("Enter the base address without query parameters.")
        }
        if (format==IndexFormat.PROWLARR && token.isBlank()) throw ServiceError("Enter the Prowlarr API key.")
        if (token.length>512 || token.any { it.code !in 33..126 } || (!format.usesKey && token.isNotEmpty()))
            throw ServiceError("Check the API key.")
    }

    fun encode(): JSONObject = JSONObject().put("type",format.name).put("id",id).put("label",label)
        .put("address",address).put("token",token)

    private fun queryText(t: PlaybackTitle): String {
        val title = Edition.name(t).trim().take(200)
        if (title.isBlank()) throw ServiceError("This title needs a name for search.")
        val season = t.lookupSeason ?: t.season
        val episode = t.lookupEpisode ?: t.episode
        // Include season packs without sending a second request for any index.
        val seasonOnly = format in listOf(IndexFormat.BITSEARCH,IndexFormat.KNABEN,IndexFormat.PIRATEBAY,
            IndexFormat.TORRENTDOWNLOADS,IndexFormat.TORRENTDOWNLOAD,IndexFormat.RARBGDUMP)
        val number = if (t.series && t.anime==null)
            " S"+season.toString().padStart(2,'0')+(if (seasonOnly) "" else "E"+episode.toString().padStart(2,'0'))
            else ""
        return title+number
    }
    fun endpoint(t: PlaybackTitle): String {
        validate()
        val season = t.lookupSeason ?: t.season
        val episode = t.lookupEpisode ?: t.episode
        val query = OnibiHttp.encode(queryText(t))
        // Split a single search per anime index across translated and romanized names.
        val alias = t.animeAlias?.takeIf { t.anime!=null && (t.mapping!=null || t.animeOnly) && it.isNotBlank() &&
            format in listOf(IndexFormat.NYAA,IndexFormat.NNMCLUB,IndexFormat.TSUKIHIME,IndexFormat.SUBSPLEASE) }
        val english = t.animeName?.takeIf { format.animeOnly && it.isNotBlank() }
        val name = OnibiHttp.encode((alias ?: english ?: Edition.name(t)).trim().take(200))
        val imdb = t.imdbId.takeIf { it.matches(Regex("""tt\d{6,12}""")) }
        fun imdbId() = imdb ?: throw ServiceError("This source needs an IMDb ID.")
        fun lookup(): String {
            imdbId()
            return OnibiHttp.encode(t.lookupId)
        }
        val base = address.trimEnd('/')
        return when (format) {
            IndexFormat.PROWLARR -> "$base/api/v1/search?query=$query&type=search&limit=60"
            IndexFormat.ZILEAN -> "$base/dmm/filtered?Query=$name"+when {
                t.series && t.anime==null -> "&Season=$season&Episode=$episode"
                !t.series && t.releaseYear!=null -> "&Year=${t.releaseYear}"
                else -> ""
            }
            IndexFormat.TORZNAB -> "$base?t=search&q=$query&limit=60"+
                if (token.isEmpty()) "" else "&apikey=${OnibiHttp.encode(token)}"
            IndexFormat.RSS -> address.replace("{query}",query)
            IndexFormat.AIO -> "$base/api/v1/search?type=${t.providerType}&id=${lookup()}"
            IndexFormat.TORZ -> "$base/v0/torrents?sid=${lookup()}"
            IndexFormat.SEADEX -> {
                val anime = t.anime?.takeIf { it>0 && (t.mapping!=null || t.animeOnly) } ?: throw ServiceError("Choose an AniList title.")
                "$base/api/collections/entries/records?filter=alID%3D$anime&expand=trs"
            }
            IndexFormat.ANIMETOSHO -> "$base/json?q=$name"
            IndexFormat.NNMCLUB -> "$base/tracker.php?nm=$name"
            IndexFormat.NYAA -> "$base/?page=rss&c=1_0&f=0&q=$name"
            IndexFormat.NEKOBT -> "$base/api/v1/torrents/search?query=$name"
            IndexFormat.TSUKIHIME -> "$base/v1/search/torrents?q=$name&limit=60"
            IndexFormat.SUBSPLEASE -> "$base/api/?f=search&tz=UTC&s=$name"
            IndexFormat.YTS -> "$base/api/v2/list_movies.json?query_term=${imdbId()}"
            IndexFormat.CSV -> "$base/service/search?size=50&q=$query"
            IndexFormat.TORRENTDOWNLOADS -> "$base/rss.xml?new=1&type=search&cid=${if (t.series) 8 else 4}&search=$query"
            IndexFormat.PIRATEBAY -> "$base/q.php?q=$query&cat=0"
            IndexFormat.TORRENTFUNK -> "$base/api/search.json?q=$query&limit=20&sort=seeds&order=desc&category=${if (t.series) 3 else 1}"
            IndexFormat.YOUPLEX -> "$base/api/torrents?q=$query&category=all&limit=60"
            IndexFormat.RARBGDUMP -> "$base/api/search"
            IndexFormat.CLEANBAY -> "$base/api/v1/search"
            IndexFormat.X1337 -> "$base/sort-category-search/$query/${if (t.series) "TV" else "Movies"}/size/desc/1/"
            IndexFormat.THERARBG -> "$base/get-posts/keywords:$query:category:${if (t.series) "TV" else "Movies"}/"
            IndexFormat.TORLOCK -> "$base/${if (t.series) "television" else "movie"}/torrents/${name.replace("%20","-")}.html?sort=seeds&page=1"
            IndexFormat.TORRENT9 -> "$base/recherche/$query"
            IndexFormat.TORRENTGALAXY -> "$base/get-posts/keywords:$query"
            IndexFormat.TORRENTZ2 -> "$base/search?q=$query"
            IndexFormat.TORRENTPROJECT -> "$base/?t=$query&orderby=seeders"
            IndexFormat.YOURBITTORRENT -> "$base/?q=${query.replace("%20","-")}"
            IndexFormat.KONTRAST -> "$base/feed/rss"
            IndexFormat.FILEMOOD -> "$base/result?q=$query"
            IndexFormat.MAGNETDL -> {
                val slug = searchText(queryText(t)).replace(' ','-')
                if (slug.isBlank()) throw ServiceError("This search needs a title.")
                "$base/${OnibiHttp.encode(slug.take(1))}/${OnibiHttp.encode(slug)}/"
            }
            IndexFormat.TORRENTDOWNLOAD -> "$base/search?q=$query"
            IndexFormat.LIMETORRENTS -> "$base/search/all/$query/seeds/1/"
            IndexFormat.BITSEARCH -> "$base/search?limit=100&q=$query"
            IndexFormat.KNABEN -> "$base/search/index.php?cat=${if (t.series) "003000000" else "002000000"}&q=$query&search=fast"
            IndexFormat.BITTORRENTED -> "$base/search/?q=$query&category=0"
            IndexFormat.APACHE -> "$base/?s=$name"
            IndexFormat.ZOOQLE -> "$base/?keyword=$name"
            IndexFormat.BITLORD,IndexFormat.BITCQ,IndexFormat.BTDIG -> "$base/search?q=$query"
            IndexFormat.GLODLS -> "$base/search_results.php?search=$query&cat=${if (t.series) 41 else 1}&incldead=0&inclexternal=0&lang=1&sort=seeders&order=desc"
            IndexFormat.RUTOR -> "$base/search/0/0/0/8/$query"
            IndexFormat.TORRENTKITTY -> "$base/search/$query/"
            IndexFormat.ZEROMAG -> "$base/search?q=$query&sort=relevance"
            IndexFormat.KICKASS -> "$base/usearch/$query%20category:${if (t.series) "tv" else "movies"}/?field=size&sorder=desc"
            IndexFormat.METEOR, IndexFormat.TORRENTIO, IndexFormat.COMET, IndexFormat.TORRENTSDB, IndexFormat.PEERFLIX ->
                "$base/stream/${t.providerType}/${lookup()}.json"
        }
    }

    fun lookup(t: PlaybackTitle, requests: RequestGroup): SourceResult {
        val url = endpoint(t)
        val headers = when {
            format==IndexFormat.PROWLARR -> mapOf("X-Api-Key" to token)
            format.page || format.detail -> mapOf("Accept" to "text/html")
            format.xml -> mapOf("Accept" to "application/rss+xml, application/xml, text/xml")
            else -> emptyMap()
        }
        val post = when (format) {
            IndexFormat.RARBGDUMP -> JSONObject().put("query",queryText(t)).toString()
            IndexFormat.CLEANBAY -> JSONObject().put("search_term",queryText(t))
                .put("include_categories",JSONArray()).put("exclude_categories",JSONArray())
                .put("include_sites",JSONArray()).put("exclude_sites",JSONArray()).toString()
            else -> null
        }
        val response = StreamSources.fetch(url,requests,headers,followRedirects=false,postBody=post,indexSearch=true)
        if (response.cloudflareChallenge) throw ProviderAccess()
        val offers = IndexResults.read(this,t,response.body)
        return SourceResult(DiscoveryState.EMPTY,offers)
    }
}

/** A missing server is shown as setup. Unreadable settings must never be replaced with an empty list. */
internal class IndexProfiles(app: Context) {
    private val secrets = OnibiSecrets(app)
    private val prefs = app.getSharedPreferences("onibi_accounts",Context.MODE_PRIVATE)
    private val key = "source_indexes_103"

    fun read(): List<IndexProfile> {
        val text = secrets.read(key) ?: if (prefs.contains(key))
            throw ServiceError("Unable to read saved index settings.") else return emptyList()
        return decode(text)
    }

    companion object {
        private val lock = Any()

        internal fun decode(text: String): List<IndexProfile> {
            val values = JSONArray(text)
            return (0 until values.length()).mapNotNull { i ->
                val item = values.getJSONObject(i)
                if (item.optString("type").equals("EZTV",true) || item.optString("id").equals("index/eztv",true) ||
                    SourceSafety.blockedUrl(item.optString("address").replace("{query}","sample")) ||
                    SourceSafety.blocked(item.optString("label"))) return@mapNotNull null
                IndexProfile(IndexFormat.valueOf(item.getString("type")),item.getString("id"),item.getString("label"),
                    item.getString("address"),item.getString("token"),true).also { it.validate() }
            }
        }
    }

    fun origins(enabled: (String)->Boolean, installed: List<SourceProvider>): List<Origin> {
        val saved = runCatching { read() }.getOrElse {
            // Do not silently route custom searches to a public default on decryption failure.
            return IndexFormat.values().map { f ->
                Origin(f.key,f.label,SourceKind.INDEX,enabled(f.key),DiscoveryState.ACCESS,index=IndexProfile(f))
            }
        }
        val hosts = installed.mapNotNull { provider ->
            runCatching { OnibiHttp.parseUrl(provider.manifest).host.trimEnd('.').lowercase() }.getOrNull()
        }.toSet()
        val profiles = IndexFormat.values().map { f -> saved.firstOrNull { it.id==f.key } ?: IndexProfile(f) } +
            saved.filter { it.id!=it.format.key }
        return profiles.filterNot { p ->
            !p.custom && p.format.streams && p.address.isNotEmpty() && OnibiHttp.parseUrl(p.address).host.trimEnd('.').lowercase() in hosts
        }.map { p ->
            Origin(p.id,p.label,SourceKind.INDEX,enabled(p.id),
                if (p.address.isBlank()) DiscoveryState.SETUP else DiscoveryState.READY,index=p)
        }.sortedBy { origin ->
            val profile = requireNotNull(origin.index)
            when {
                origin.state==DiscoveryState.SETUP -> 5
                profile.format.detail && !profile.custom -> 4
                profile.custom -> 0
                profile.format.animeOnly -> 1
                profile.format.page -> 3
                else -> 2
            }
        }
    }

    fun prepare(base: IndexProfile, another: Boolean, label: String, address: String, token: String): IndexProfile {
        val id = if (another) "index/${UUID.randomUUID()}" else base.id
        val url = address.trim().let { if (base.format==IndexFormat.RSS) it else it.trimEnd('/') }
        val name = label.cleanLabel(48).ifBlank { base.format.label }
        return IndexProfile(base.format,id,name,url,token.trim(),true).also { it.validate() }
    }

    fun save(id: String, next: IndexProfile?) = synchronized(lock) {
        val rest = read().filterNot { it.id==id }.toMutableList()
        if (next!=null) {
            next.validate()
            if (next.id!=id || rest.any { it.address==next.address && it.format==next.format })
                throw ServiceError("This index is already saved.")
            if (rest.size>=32) throw ServiceError("Remove a saved index before adding another.")
            rest.add(next)
        }
        val rows = JSONArray()
        rest.forEach { rows.put(it.encode()) }
        secrets.write(key,rows.toString())
    }
}
