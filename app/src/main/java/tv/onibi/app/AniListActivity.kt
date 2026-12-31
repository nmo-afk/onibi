package tv.onibi.app

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class AnimeTitle(val id: Int, val title: String, val description: String, val subtitle: String,
    val posterUrl: String?, val backdropUrl: String?, val genres: List<String>, val total: Int?=null, val next: Int?=null, val unaired: Int?=null, val romaji: String?=null, val malId: Int?=null,
    val year: Int?=null,val airingAt: Long?=null,val format: String?=null,val status: String?=null,val studios: Map<Int,String> = emptyMap(),val progressAt: Long?=null,val rating: Double?=null)

internal class AniListClient(context: Context,private val publicQuery: ((String,JSONObject)->JSONObject)?=null) {
    private val secrets = OnibiSecrets(context)
    val connected: Boolean get() = secrets.read(CONNECTION) != null

    fun connectionKey(): String? = secrets.read(CONNECTION)?.let {
        runCatching { JSONObject(it).getInt("id").toString() }.getOrNull()
    }

    fun connect(input: String) {
        val value = input.trim()
        if (value.isBlank() || value.length > 8_192 || value.any { it.isWhitespace() || it.isISOControl() }) {
            throw ServiceError("Enter an AniList OAuth access token.")
        }
        val viewer = query("query { Viewer { id } }", token = value).optJSONObject("Viewer")
        val id = viewer?.optInt("id", 0) ?: 0
        if (id <= 0) throw ServiceError("AniList could not verify this account.")
        secrets.write(CONNECTION, JSONObject().put("token", value).put("id", id).toString())
    }

    fun editor(owner:String)=AniListEditor(owner) { doc ->
        val profile=secrets.read(CONNECTION)?.let(::JSONObject)
        if (profile==null || profile.getInt("id").toString()!=owner) throw ServiceError("AniList account changed.")
        query(doc,token=profile.getString("token")).also {
            if(connectionKey()!=owner) throw ServiceError("AniList account changed.")
        }
    }

    fun plan(id: Int,owner: String,add: Boolean) {
        val profile=secrets.read(CONNECTION)?.let(::JSONObject)
        if (profile?.optInt("id")?.toString()!=owner || id<=0) throw ServiceError("AniList account changed.")
        val token=profile.getString("token")
        val data=query("query { Viewer { id } Media(id: $id,type: ANIME) { id mediaListEntry { id status progress repeat notes score private customLists startedAt { year } } } }",token=token)
        val media=data.optJSONObject("Media")
        if (connectionKey()!=owner || data.optJSONObject("Viewer")?.optInt("id")?.toString()!=owner || media?.optInt("id")!=id)
            throw ServiceError("Cannot verify this AniList entry.")
        val old=media.optJSONObject("mediaListEntry")
        if (old!=null && old.optString("status")!="PLANNING") throw ServiceError("Already on another AniList list. Your progress is unchanged.")
        if (add && old==null) {
            val result=query("mutation { SaveMediaListEntry(mediaId: $id,status: PLANNING) { status } }",token=token)
            if (result.optJSONObject("SaveMediaListEntry")?.optString("status")!="PLANNING") throw ServiceError("Check AniList Planning.")
        } else if (!add && old!=null) {
            val key=old.optInt("id")
            val custom=old.optJSONObject("customLists")
            if (key<=0 || old.optInt("progress")>0 || old.optInt("repeat")>0 || old.optDouble("score",0.0)>0 ||
                !((old.opt("notes") as? String).isNullOrBlank()) || old.optBoolean("private") ||
                (old.optJSONObject("startedAt")?.optInt("year") ?: 0)>0 ||
                custom?.keys()?.asSequence()?.any { custom.optBoolean(it) }==true)
                throw ServiceError("Edit this entry on AniList to preserve your history and notes.")
            val result=query("mutation { DeleteMediaListEntry(id: $key) { deleted } }",token=token)
            if (result.optJSONObject("DeleteMediaListEntry")?.optBoolean("deleted")!=true) throw ServiceError("Check AniList Planning.")
        }
    }

    fun completedAnime():Map<Int,Set<String>> {
        val profile=secrets.read(CONNECTION)?.let(::JSONObject) ?: return emptyMap()
        val viewer=profile.getInt("id")
        val data=query("""query { MediaListCollection(userId: $viewer,type: ANIME,status: COMPLETED) {
            lists { entries { media { id title { english romaji } } } }
        } }""",token=profile.getString("token"))
        val lists=data.optJSONObject("MediaListCollection")?.optJSONArray("lists") ?: return emptyMap()
        if (connectionKey()!=viewer.toString()) return emptyMap()
        return buildMap {
            for (i in 0 until lists.length()) {
                val entries=lists.optJSONObject(i)?.optJSONArray("entries") ?: continue
                for (j in 0 until entries.length()) {
                    val media=entries.optJSONObject(j)?.optJSONObject("media") ?: continue
                    val title=media.optJSONObject("title") ?: continue
                    put(media.getInt("id"),listOf("english","romaji").mapNotNull { title.opt(it) as? String }.map(::searchText).toSet())
                }
            }
        }
    }

    fun related(id: Int): List<AnimeTitle> {
        require(id>0)
        val nodes=query("""query { Media(id: $id,type: ANIME,isAdult: false) {
          relations { nodes { id idMal type averageScore format status episodes seasonYear isAdult title { english romaji }
          description(asHtml: false) coverImage { extraLarge large } bannerImage genres nextAiringEpisode { episode } } }
        } }""").optJSONObject("Media")?.optJSONObject("relations")?.optJSONArray("nodes") ?: return emptyList()
        return (0 until nodes.length()).mapNotNull { index ->
            val media=nodes.optJSONObject(index) ?: return@mapNotNull null
            if (media.optString("type")=="ANIME" && media.optInt("id")!=id) entry(media,"AniList") else null
        }.distinctBy { it.id }
    }

    fun disconnect() = secrets.write(CONNECTION, null)

    /** One lookup for the entry, numbered episode labels and (when signed in) list progress.
     * Browsing or moving the highlight never requests TV metadata or a stream. */
    fun guide(id: Int,viewer: String?): AnimeGuide {
        require(id>0)
        val profile = secrets.read(CONNECTION)?.let(::JSONObject)
        if (profile?.getInt("id")?.toString()!=viewer) throw ServiceError("AniList account changed.")
        val account = if (viewer==null) "" else "Viewer { id }"
        val progress = if (viewer==null) "" else "mediaListEntry { progress updatedAt }"
        val document = """
            query (${'$'}id: Int!) {
                $account
                Media(id: ${'$'}id, type: ANIME, isAdult: false) {
                    id idMal averageScore format status episodes seasonYear startDate { year } isAdult
                    title { english romaji } description(asHtml: false)
                    coverImage { large extraLarge } bannerImage genres
                    nextAiringEpisode { episode airingAt }
                    airingSchedule(notYetAired: true, perPage: 50) { nodes { episode airingAt } }
                    streamingEpisodes { title thumbnail }
                    $progress
                }
            }
        """.trimIndent()
        val data = query(document,JSONObject().put("id",id),profile?.getString("token"))
        val media = data.optJSONObject("Media") ?: throw ServiceError("AniList could not find this entry.")
        if (connectionKey()!=viewer || (viewer!=null && data.optJSONObject("Viewer")?.optInt("id")?.toString()!=viewer) ||
            media.optInt("id")!=id) throw ServiceError("Check your AniList account or entry.")
        val title = entry(media,"AniList") ?: throw ServiceError("Missing AniList title.")
        val watched = if (viewer!=null) media.optJSONObject("mediaListEntry")?.optInt("progress",-1)
            ?.takeIf { it in 0..10000 } else null
        val episodes=media.optJSONArray("streamingEpisodes")
        val names=AnimeGuide.labels(episodes)
        val at=media.optJSONObject("mediaListEntry")?.optLong("updatedAt")?.takeIf { it>0 }?.times(1000L)
        val schedule=media.optJSONObject("airingSchedule")?.optJSONArray("nodes") ?: JSONArray()
        val dates=(0 until schedule.length()).mapNotNull { i ->
            val slot=schedule.optJSONObject(i) ?: return@mapNotNull null
            val n=slot.optInt("episode").takeIf { it in 1..(title.total ?: 10000) } ?: return@mapNotNull null
            val atSeconds=slot.optLong("airingAt").takeIf { it in 1..7_258_118_400L } ?: return@mapNotNull null
            n to java.time.Instant.ofEpochSecond(atSeconds).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        }.groupBy({ it.first },{ it.second }).mapNotNull { (n,days) -> days.distinct().singleOrNull()?.let { n to it } }.toMap()
        return AnimeGuide(title.copy(next=watched?.plus(1),progressAt=at),names,true,AnimeGuide.thumbnails(episodes,names),airDates=dates)
    }

    fun markThrough(id: Int,episode: Int,owner: String) {
        syncEpisode(id,episode,owner,"watched")
        ShelfChanges.changed(true)
    }

    fun syncEpisode(id: Int,episode: Int,owner: String,operation: String): Int {
        val profile=secrets.read(CONNECTION)?.let(::JSONObject) ?: throw ServiceError("Connect AniList first.")
        if (profile.getInt("id").toString()!=owner) throw ServiceError("AniList account changed.")
        val token=profile.getString("token")
        return AnimeTracking(::connectionKey) { doc,args -> query(doc,args,token) }.sync(owner,id,episode,operation)
    }

    // Read each personal list once per refresh. Shuffle or sort only after all pages arrive.
    fun personal(row:String):List<AnimeTitle> {
        val owner=connectionKey() ?: throw ServiceError("Connect AniList first.")
        val all=linkedMapOf<Int,AnimeTitle>()
        val pages=mutableSetOf<List<Int>>()
        var page=1
        var more=false
        do {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val results=list(row,page++,50) { more=it }
            if (connectionKey()!=owner || (results.isNotEmpty() && !pages.add(results.map { it.id })))
                throw ServiceError("AniList changed during refresh. Try again.")
            for (entry in results) all[entry.id]=entry
        } while(more)
        return all.values.toList()
    }

    fun list(row: String,page: Int=1,limit: Int=20,more: (Boolean)->Unit={}): List<AnimeTitle> {
        val today = LocalDate.now()
        when (row) {
            "Airing This Season" -> return catalogue(today, status = "RELEASING",page=page,limit=limit,next=more)
            "Airing Last Season" -> return catalogue(today.minusMonths(3))
            "Airing Next Season" -> return catalogue(today.plusMonths(3))
            "Trending" -> return catalogue(sort = "TRENDING_DESC",page=page,limit=limit,next=more)
            "Trending This Year" -> return catalogue(year = today.year, sort = "TRENDING_DESC")
            "Popular" -> return catalogue(sort = "POPULARITY_DESC")
            "Top Rated" -> return catalogue(sort = "SCORE_DESC",page=page,limit=limit,next=more)
            "Favourites" -> return catalogue(sort = "FAVOURITES_DESC")
        }
        val profile = secrets.read(CONNECTION)?.let(::JSONObject)
            ?: throw ServiceError("Connect AniList to open your anime lists.")
        val status = when (row) {
            "Current", "Next Up" -> "CURRENT"
            "Rewatching" -> "REPEATING"
            "On Hold" -> "PAUSED"
            "Plan to Watch" -> "PLANNING"
            else -> return emptyList()
        }
        val variables = JSONObject().put("id", profile.getInt("id")).put("status", status)
        val result = query(
            """
            query (${'$'}id: Int!, ${'$'}status: MediaListStatus!) {
              Page(page: $page, perPage: $limit) {
                pageInfo { hasNextPage }
                mediaList(userId: ${'$'}id, type: ANIME, status: ${'$'}status, sort: UPDATED_TIME_DESC) {
                  progress updatedAt media {
                    id idMal averageScore format status title { english romaji } episodes seasonYear description(asHtml: false) coverImage { large extraLarge } bannerImage genres isAdult studios(isMain: true) { nodes { id name } }
                    nextAiringEpisode { episode airingAt }
                  }
                }
              }
            }
            """.trimIndent(), variables, profile.getString("token")
        ).optJSONObject("Page") ?: throw ServiceError("AniList catalogue unavailable.")
        more(result.optJSONObject("pageInfo")?.optBoolean("hasNextPage")==true)
        val records=result.optJSONArray("mediaList") ?: JSONArray()
        return (0 until records.length()).mapNotNull { index ->
            val record = records.optJSONObject(index) ?: return@mapNotNull null
            val media = record.optJSONObject("media") ?: return@mapNotNull null
            val progress = record.optInt("progress")
            val total = media.optInt("episodes", 0)
            val nextAiring = media.optJSONObject("nextAiringEpisode")?.optInt("episode", 0) ?: 0
            if (row == "Next Up" && ((total > 0 && progress >= total) ||
                    (nextAiring > 0 && progress + 1 >= nextAiring))
            ) return@mapNotNull null
            val detail = if (row == "Next Up") "Next episode ${progress + 1}"
                else if (total > 0) "$progress / $total episodes" else "$progress episodes watched"
            entry(media, detail)?.copy(next=progress+1,
                progressAt=record.optLong("updatedAt").takeIf { it>0 }?.times(1000L))
        }
    }

    fun search(term: String): List<AnimeTitle> = catalogue(term=term,limit=49)

    fun browse(page: Int,term: String?,label: String,genre: Boolean,media: (AnimeTitle)->MediaItem,
               category: MediaItem?=null): CatalogueBatch {
        val type=category?.id?.substringBefore('/')
        if ((type==null || type=="chart") && label in setOf("Current","Next Up","Plan to Watch","Rewatching","On Hold") && term==null && !genre) {
            var next=false
            val rows=list(label,page,CataloguePager.SIZE) { next=it }
            return CatalogueBatch(rows.map(media),next,"AniList",numbered=true)
        }
        if (type=="studio") return studio(requireNotNull(category).id.substringAfter('/').toInt(),page,media)
        val decade=if (type=="decade") label.removeSuffix("s").toInt() else null
        val today=LocalDate.now()
        val season=when (label) {
            "Airing This Season" -> today
            "Airing Last Season" -> today.minusMonths(3)
            "Airing Next Season" -> today.plusMonths(3)
            else -> null
        }
        val sort=when {
            term!=null -> "SEARCH_MATCH"
            label.startsWith("Trending") -> "TRENDING_DESC"
            label=="Top Rated" -> "SCORE_DESC"
            label=="Favourites" -> "FAVOURITES_DESC"
            else -> "POPULARITY_DESC"
        }
        var more=false
        val entries=catalogue(season,if (type=="year") label.toInt() else if (label=="Trending This Year") today.year else season?.year,sort,
            "RELEASING".takeIf { label=="Airing This Season" },label.takeIf { genre },term,page,CataloguePager.SIZE,decade,
            tag=label.takeIf { type=="tag" }) { more=it }
        return CatalogueBatch(entries.map(media),more,"AniList",numbered=true)
    }

    fun airing(page: Int,from: Long,media: (AnimeTitle)->MediaItem): CatalogueBatch {
        // Anchor the time for the whole browsing session so an airing cannot shift page two.
        require(page>0 && from in 1..Int.MAX_VALUE.toLong())
        val result=query("""
            query {
              Page(page: $page, perPage: 49) {
                pageInfo { hasNextPage }
                airingSchedules(airingAt_greater: $from, sort: [TIME]) {
                  airingAt episode
                  media {
                    id idMal type format status title { english romaji } episodes seasonYear
                    description(asHtml: false) coverImage { large extraLarge } bannerImage genres isAdult
                    studios(isMain: true) { nodes { id name } }
                  }
                }
              }
            }
        """.trimIndent()).optJSONObject("Page") ?: throw ServiceError("AniList schedule unavailable.")
        val data=result.optJSONArray("airingSchedules") ?: JSONArray()
        val format=java.text.SimpleDateFormat("EEE d MMM  HH:mm",java.util.Locale.getDefault())
        val items=(0 until data.length()).mapNotNull { i ->
            val row=data.optJSONObject(i) ?: return@mapNotNull null
            val title=row.optJSONObject("media") ?: return@mapNotNull null
            val episode=row.optInt("episode")
            val time=row.optLong("airingAt")
            if (episode<=0 || time<=from || title.optString("type")!="ANIME") return@mapNotNull null
            val label="Ep $episode  ·  ${format.format(java.util.Date(time*1000))}"
            val parsed=entry(title,label) ?: return@mapNotNull null
            media(parsed.copy(unaired=episode,airingAt=time)).copy(reason=label)
        }
        return CatalogueBatch(items,result.optJSONObject("pageInfo")?.optBoolean("hasNextPage")==true,"AniList",numbered=true)
    }

    // Studio.media is a MediaConnection, unlike the Page.media discovery query.
    fun studios(page: Int): CatalogueBatch {
        require(page>0)
        val data=query("""
            query {
              Page(page: $page, perPage: 49) {
                pageInfo { hasNextPage }
                studios(sort: [NAME]) { id name }
              }
            }
        """.trimIndent()).getJSONObject("Page")
        val records=data.getJSONArray("studios")
        val tiles=(0 until records.length()).mapNotNull { i ->
            val row=records.optJSONObject(i) ?: return@mapNotNull null
            val id=row.optInt("id").takeIf { it>0 } ?: return@mapNotNull null
            val name=(row.opt("name") as? String)?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            MediaItem("studio/$id",name,"Studio","Browse anime by $name",ItemKind.CATEGORY)
        }
        return CatalogueBatch(tiles,data.getJSONObject("pageInfo").getBoolean("hasNextPage"),"AniList",numbered=true)
    }

    fun directory(): List<MediaItem> {
        val response=query("query { GenreCollection MediaTagCollection { name isAdult isGeneralSpoiler } }")
        val genres=response.getJSONArray("GenreCollection")
        val tags=response.getJSONArray("MediaTagCollection")
        return buildList {
            for (i in 0 until genres.length()) {
                val name=genres.optString(i).takeIf(String::isNotBlank) ?: continue
                if (name.equals("Hentai",true)) continue
                add(MediaItem("genre:$name",name,"Genre","Browse $name titles",ItemKind.CATEGORY,listOf(name)))
            }
            for (i in 0 until tags.length()) {
                val tag=tags.optJSONObject(i) ?: continue
                if (tag.optBoolean("isAdult") || tag.optBoolean("isGeneralSpoiler")) continue
                val name=(tag.opt("name") as? String)?.trim()?.takeIf(String::isNotEmpty) ?: continue
                add(MediaItem("tag/$name",name,"Tag","Browse anime tagged $name",ItemKind.CATEGORY))
            }
        }.distinctBy { it.id }
    }

    private fun studio(id: Int,page: Int,media: (AnimeTitle)->MediaItem): CatalogueBatch {
        require(id>0 && page>0)
        val connection=query("""
            query {
              Studio(id: $id) {
                media(page: $page, perPage: 49, sort: [POPULARITY_DESC]) {
                  pageInfo { hasNextPage }
                  nodes { id idMal type format status title { english romaji } episodes
                    nextAiringEpisode { episode airingAt } seasonYear description(asHtml: false)
                    coverImage { large extraLarge } bannerImage genres isAdult }
                }
              }
            }
        """.trimIndent()).optJSONObject("Studio")?.optJSONObject("media")
            ?: throw ServiceError("AniList studio unavailable.")
        val nodes=connection.optJSONArray("nodes") ?: JSONArray()
        val items=(0 until nodes.length()).mapNotNull {
            val item=nodes.optJSONObject(it) ?: return@mapNotNull null
            if (item.optString("type")!="ANIME" || item.optBoolean("isAdult")) return@mapNotNull null
            entry(item,"AniList")?.let(media)
        }
        return CatalogueBatch(items,connection.optJSONObject("pageInfo")?.optBoolean("hasNextPage")==true,"AniList",numbered=true)
    }

    private fun catalogue(
        date: LocalDate? = null,
        year: Int? = date?.year,
        sort: String = "POPULARITY_DESC",
        status: String? = null,
        genre: String? = null,
        term: String? = null, page: Int = 1, limit: Int = 20, decade: Int?=null, tag: String?=null, next: (Boolean)->Unit = {}
    ): List<AnimeTitle> {
        val variables = JSONObject().put("sort", JSONArray().put(sort))
        if (date != null) {
            val season = listOf("WINTER", "SPRING", "SUMMER", "FALL")[(date.monthValue - 1) / 3]
            variables.put("season", season)
        }
        if (year != null) variables.put("year", year)
        if (status != null) variables.put("status", status)
        if (genre != null) variables.put("genre", genre)
        if (tag!=null) variables.put("tag",tag)
        if (term!=null) variables.put("term",term)
        val dates=if (decade==null) "" else {
            require(decade in 1800..2200)
            "startDate_greater: ${decade*10000-1}, startDate_lesser: ${(decade+10)*10000},"
        }
        val result = query(
            """
            query (${'$'}season: MediaSeason, ${'$'}year: Int, ${'$'}sort: [MediaSort],
                   ${'$'}status: MediaStatus, ${'$'}genre: String, ${'$'}term: String, ${'$'}tag: String) {
              Page(page: $page, perPage: $limit) {
                pageInfo { hasNextPage }
                media(type: ANIME, isAdult: false, $dates search: ${'$'}term, status: ${'$'}status, season: ${'$'}season, seasonYear: ${'$'}year,
                      sort: ${'$'}sort, genre: ${'$'}genre, tag: ${'$'}tag) {
                  id idMal averageScore format status title { english romaji } episodes nextAiringEpisode { episode airingAt } seasonYear description(asHtml: false) coverImage { large extraLarge } bannerImage genres isAdult studios(isMain: true) { nodes { id name } }
                }
              }
            }
            """.trimIndent(), variables
        ).optJSONObject("Page") ?: throw ServiceError("AniList catalogue unavailable.")
        next(result.optJSONObject("pageInfo")?.optBoolean("hasNextPage")==true)
        val data=result.optJSONArray("media") ?: JSONArray()
        return (0 until data.length()).mapNotNull { index ->
            val item = data.optJSONObject(index) ?: return@mapNotNull null
            val label = if (status == "RELEASING") "Airing now"
                else item.optInt("seasonYear", 0).takeIf { it > 0 }?.toString() ?: "AniList"
            entry(item, label)
        }
    }

    fun genres(): List<String> {
        val entries = query("query { GenreCollection }").optJSONArray("GenreCollection") ?: JSONArray()
        return (0 until entries.length()).mapNotNull { entries.optString(it).takeIf(String::isNotBlank) }
    }

    fun genre(name: String): List<AnimeTitle> = catalogue(genre = name)

    private fun entry(media: JSONObject, detail: String): AnimeTitle? {
        if (media.optBoolean("isAdult") || media.optInt("id") <= 0) return null
        val name = media.optJSONObject("title") ?: return null
        val title = listOf("english","romaji").firstNotNullOfOrNull { field ->
            (name.opt(field) as? String)?.cleanLabel(220)?.takeIf { it.isNotBlank() }
        } ?: return null
        val description = media.optString("description").takeUnless { it == "null" }.orEmpty()
            .replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(8000)
        return AnimeTitle(media.optInt("id"), title, description, detail,
            media.optJSONObject("coverImage")?.let {
                (it.opt("extraLarge") as? String)?.takeIf { url -> Artwork.address(url)!=null } ?: it.opt("large") as? String
            }, media.opt("bannerImage") as? String,
            media.optJSONArray("genres")?.let { list ->
                (0 until list.length()).mapNotNull { list.opt(it) as? String }
            }.orEmpty(), total=media.optInt("episodes").takeIf { it>0 },
            malId=media.optInt("idMal").takeIf { it>0 },
            romaji=(name.opt("romaji") as? String)?.trim()?.takeIf { it.isNotBlank() },
            unaired=media.optJSONObject("nextAiringEpisode")?.optInt("episode")?.takeIf { it>0 },
            studios=buildMap {
                val studios=media.optJSONObject("studios")?.optJSONArray("nodes") ?: JSONArray()
                for (i in 0 until studios.length()) {
                    val studio=studios.optJSONObject(i) ?: continue
                    val id=studio.optInt("id")
                    val label=studio.optString("name")
                    if (id>0 && label.isNotBlank()) put(id,label)
                }
            },
            rating=media.optInt("averageScore").takeIf { it in 1..100 }?.div(10.0),
            format=media.opt("format") as? String,status=media.opt("status") as? String,
            year=media.optInt("seasonYear").takeIf { it in 1900..2200 }
                ?: media.optJSONObject("startDate")?.optInt("year")?.takeIf { it in 1900..2200 },
            airingAt=media.optJSONObject("nextAiringEpisode")?.optLong("airingAt")?.takeIf { it in 1L..7_258_118_400L })
    }

    private fun query(source: String, variables: JSONObject = JSONObject(), token: String? = null): JSONObject {
        if (token==null) publicQuery?.let { return it(source,variables) }
        val headers = if (token == null) emptyMap() else mapOf("Authorization" to "Bearer $token")
        val response = OnibiHttp.request(
            "https://graphql.anilist.co", "POST", headers,
            JSONObject().put("query", source).put("variables", variables).toString()
        )
        if (response.code !in 200..299) throw ServiceError("AniList couldn’t complete the request.")
        val result=JSONObject(response.body)
        if ((result.optJSONArray("errors")?.length() ?: 0)>0)
            throw ServiceError("AniList rejected the request. Check your connection and access token.")
        return result.optJSONObject("data")
            ?: throw ServiceError("AniList didn’t return the requested list.")
    }

    companion object {
        private const val CONNECTION = "anilist_connection"
    }
}

internal class AniListActivity : ServiceScreen() {
    private val client by lazy { AniListClient(this) }
    private var chosenList: String? = null
    private var chosenTitle: AnimeTitle? = null
    private val loader by lazy { ConnectedShelfLoader(this) }
    private var pages: CataloguePager?=null
    private var results: PosterPage?=null
    private var genres: List<String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account()
    }

    private fun account() {
        connecting = false
        chosenList = null
        chosenTitle = null
        genres = null
        screen("Anime", "AniList and Otaku-style discovery") {
            if (client.connected) {
                listOf("Next Up", "Current", "Rewatching", "On Hold", "Plan to Watch").forEach { registerList(it) }
            }
            listOf("Airing This Season", "Airing Last Season", "Airing Next Season", "Trending This Year",
                "Popular", "Top Rated", "Favourites").forEach { registerList(it) }
            action("Genres") {
                load("Loading genres…", client::genres) {
                    genres = it
                    showGenres()
                }
            }
            if (client.connected) {
                action("Disconnect AniList") { load("Disconnecting…", client::disconnect) { account() } }
            } else action("Connect AniList") { connect() }
        }
    }

    private fun showGenres() {
        chosenList = null
        screen("Anime genres", "AniList") {
            for (name in genres.orEmpty()) {
                action(name) { openList(name,true) }
            }
            action("Back to Anime") { account() }
        }
    }

    private fun android.widget.LinearLayout.registerList(name: String) {
        action(name) { openList(name,false) }
    }

    private fun openList(name: String,genre: Boolean) {
        val category=MediaItem(if (genre) "genre:$name" else "chart/$name",name,"","",ItemKind.CATEGORY)
        val pager=loader.collection("anime-otaku",category,null)
        load("Loading AniList…",{ pager.page(0) }) {
            chosenList=name
            pages=pager
            results=it
            list(it.items.firstOrNull()?.id)
        }
    }

    private fun turnPage(index: Int) {
        val pager=pages ?: return
        load("Loading AniList…",{ pager.page(index) }) {
            results=it
            list(it.items.firstOrNull()?.id)
        }
    }

    private var connecting = false
    private fun connect(link: String?=null) {
        connecting = true
        screen("Connect AniList","Sign in on your phone. Keep your password and client secret off the TV.") {
            if (link==null) {
                note("For your own AniList app, open anilist.co/settings/developer and set the redirect to https://anilist.co/api/v2/oauth/pin")
                val idField = field("Public client ID  ·  numbers only").apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                }
                action("Show phone sign-in QR") {
                    val value = idField.text.toString().trim()
                    if (!value.matches(Regex("[1-9][0-9]{0,9}"))) message("Use the numeric client ID from AniList.")
                    else connect("https://anilist.co/api/v2/oauth/authorize?client_id=$value&response_type=token")
                }
            } else {
                PairingQr.bitmap(link,tv.dp(180).coerceIn(180,480))?.let { bitmap ->
                    addView(android.widget.ImageView(this@AniListActivity).apply {
                        setImageBitmap(bitmap)
                        contentDescription = "Scan with your phone to open AniList"
                    })
                }
                note("Scan or open $link")
                note("Check the app name, approve it, then copy the access token. If shown in the address, copy the value after access_token= up to the next &.")
            }
            note("Already have a token? Paste it below with the Fire TV remote keyboard. Onibi checks your account before saving it.")
            val token = field("AniList access token", privateValue = true)
            action("Check and connect") {
                val value = token.text.toString().trim()
                token.text.clear()
                if (value.contains("://") || '=' in value || value.all { it.isDigit() })
                    message("Enter only the access token, without the link, client ID or password.")
                else load("Checking AniList…", { client.connect(value) }) { account() }
            }
            if (link!=null) action("Change client ID") { connect() }
            action("Back to Anime") { if (genres == null) account() else showGenres() }
        }
    }

    private fun list(focus: String? = null) {
        chosenTitle = null
        val page=results ?: return account()
        screen(chosenList.orEmpty(),"AniList   ·   Page ${page.index+1}",focus) {
            catalogueWall(page,::turnPage) { m ->
                openTitlePage(m)
            }
            action("Back to AniList") { account() }
        }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            connecting -> account()
            chosenTitle != null -> list("anilist:${chosenTitle?.id}")
            chosenList != null -> if (genres == null) account() else showGenres()
            genres != null -> account()
            else -> finish()
        }
    }
}
