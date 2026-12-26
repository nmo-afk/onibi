package tv.onibi.app

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class AnimeTitle(val id: Int, val title: String, val description: String, val subtitle: String,
    val posterUrl: String?, val backdropUrl: String?, val genres: List<String>, val total: Int?=null, val next: Int?=null, val unaired: Int?=null, val romaji: String?=null, val malId: Int?=null,
    val year: Int?=null,val airingAt: Long?=null,val format: String?=null,val status: String?=null)

internal class AniListClient(context: Context) {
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

    fun disconnect() = secrets.write(CONNECTION, null)

    /** One lookup for the entry, numbered episode labels and (when signed in) list progress.
     * Browsing or moving the highlight never requests TV metadata or a stream. */
    fun guide(id: Int,viewer: String?): AnimeGuide {
        require(id>0)
        val profile = secrets.read(CONNECTION)?.let(::JSONObject)
        if (profile?.getInt("id")?.toString()!=viewer) throw ServiceError("AniList account changed.")
        val account = if (viewer==null) "" else "Viewer { id }"
        val progress = if (viewer==null) "" else "mediaListEntry { progress }"
        val document = """
            query (${'$'}id: Int!) {
                $account
                Media(id: ${'$'}id, type: ANIME, isAdult: false) {
                    id idMal format status episodes seasonYear startDate { year } isAdult
                    title { english romaji } description(asHtml: false)
                    coverImage { large extraLarge } bannerImage genres
                    nextAiringEpisode { episode airingAt }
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
        return AnimeGuide(title.copy(next=watched?.plus(1)),names,true,AnimeGuide.thumbnails(episodes,names))
    }

    /** Explicit action only. Re-read progress and numbering before writing to an existing list. */
    fun markThrough(id: Int,episode: Int,owner: String) {
        val profile = secrets.read(CONNECTION)?.let(::JSONObject) ?: throw ServiceError("Connect AniList first.")
        if (owner != profile.getInt("id").toString() || id<=0 || episode<=0) throw ServiceError("Review the AniList account and title.")
        val token = profile.getString("token")
        val document = "query(\$id:Int!){Viewer{id} Media(id:\$id,type:ANIME){id episodes nextAiringEpisode{episode} mediaListEntry{id status progress}}}"
        val data = query(document,JSONObject().put("id",id),token)
        val media = data.optJSONObject("Media") ?: throw ServiceError("AniList could not confirm the series.")
        val entry = media.optJSONObject("mediaListEntry") ?: throw ServiceError("Add this anime to your AniList list first.")
        val count = media.optInt("episodes")
        val next = media.optJSONObject("nextAiringEpisode")?.optInt("episode") ?: 0
        if (data.optJSONObject("Viewer")?.optInt("id")?.toString()!=owner || media.optInt("id")!=id ||
            (count>0 && episode>count) || (next>0 && episode>=next) || entry.optInt("id")<=0 || !entry.has("progress"))
            throw ServiceError("AniList could not confirm the account or episode.")
        if (entry.optInt("progress") >= episode) throw ServiceError("AniList is already at or beyond this episode.")
        if (entry.optString("status") in listOf("COMPLETED","DROPPED"))
            throw ServiceError("Review this list status on AniList before updating.")
        if (Thread.currentThread().isInterrupted || connectionKey()!=owner) throw ServiceError("Update cancelled.")
        val args = JSONObject().put("entry",entry.getInt("id")).put("n",episode)
        val mutation = "mutation(\$entry:Int!,\$n:Int!){SaveMediaListEntry(id:\$entry,progress:\$n){id progress}}"
        val saved = query(mutation,args,token).optJSONObject("SaveMediaListEntry")
        if (saved?.optInt("id")!=entry.getInt("id") || saved.optInt("progress")!=episode)
            throw ServiceError("Update unconfirmed. Check AniList before retrying.")
    }

    fun list(row: String): List<AnimeTitle> {
        val today = LocalDate.now()
        when (row) {
            "Airing This Season" -> return catalogue(today, status = "RELEASING")
            "Airing Last Season" -> return catalogue(today.minusMonths(3))
            "Airing Next Season" -> return catalogue(today.plusMonths(3))
            "Trending" -> return catalogue(sort = "TRENDING_DESC")
            "Trending This Year" -> return catalogue(year = today.year, sort = "TRENDING_DESC")
            "Popular" -> return catalogue(sort = "POPULARITY_DESC")
            "Top Rated" -> return catalogue(sort = "SCORE_DESC")
            "Favourites" -> return catalogue(sort = "FAVOURITES_DESC")
        }
        val profile = secrets.read(CONNECTION)?.let(::JSONObject)
            ?: throw ServiceError("Connect AniList to open your anime lists.")
        val status = when (row) {
            "Current", "Next Up" -> "CURRENT"
            "Rewatching" -> "REPEATING"
            "Plan to Watch" -> "PLANNING"
            else -> return emptyList()
        }
        val variables = JSONObject().put("id", profile.getInt("id")).put("status", status)
        val records = query(
            """
            query (${'$'}id: Int!, ${'$'}status: MediaListStatus!) {
              Page(perPage: 20) {
                mediaList(userId: ${'$'}id, type: ANIME, status: ${'$'}status, sort: UPDATED_TIME_DESC) {
                  progress media {
                    id idMal format status title { english romaji } episodes seasonYear description(asHtml: false) coverImage { large extraLarge } bannerImage genres isAdult
                    nextAiringEpisode { episode airingAt }
                  }
                }
              }
            }
            """.trimIndent(), variables, profile.getString("token")
        ).optJSONObject("Page")?.optJSONArray("mediaList") ?: JSONArray()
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
            entry(media, detail)?.copy(next=progress+1)
        }
    }

    fun search(term: String): List<AnimeTitle> = catalogue(term=term,limit=49)

    fun browse(page: Int,term: String?,label: String,genre: Boolean,media: (AnimeTitle)->MediaItem): CatalogueBatch {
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
        val entries=catalogue(season,if (label=="Trending This Year") today.year else season?.year,sort,
            "RELEASING".takeIf { label=="Airing This Season" },label.takeIf { genre },term,page,49) { more=it }
        return CatalogueBatch(entries.map(media),more,"AniList")
    }

    private fun catalogue(
        date: LocalDate? = null,
        year: Int? = date?.year,
        sort: String = "POPULARITY_DESC",
        status: String? = null,
        genre: String? = null,
        term: String? = null, page: Int = 1, limit: Int = 20, next: (Boolean)->Unit = {}
    ): List<AnimeTitle> {
        val variables = JSONObject().put("sort", JSONArray().put(sort))
        if (date != null) {
            val season = listOf("WINTER", "SPRING", "SUMMER", "FALL")[(date.monthValue - 1) / 3]
            variables.put("season", season)
        }
        if (year != null) variables.put("year", year)
        if (status != null) variables.put("status", status)
        if (genre != null) variables.put("genre", genre)
        if (term!=null) variables.put("term",term)
        val result = query(
            """
            query (${'$'}season: MediaSeason, ${'$'}year: Int, ${'$'}sort: [MediaSort],
                   ${'$'}status: MediaStatus, ${'$'}genre: String, ${'$'}term: String) {
              Page(page: $page, perPage: $limit) {
                pageInfo { hasNextPage }
                media(type: ANIME, isAdult: false, search: ${'$'}term, status: ${'$'}status, season: ${'$'}season, seasonYear: ${'$'}year,
                      sort: ${'$'}sort, genre: ${'$'}genre) {
                  id idMal format status title { english romaji } episodes nextAiringEpisode { episode airingAt } seasonYear description(asHtml: false) coverImage { large extraLarge } bannerImage genres isAdult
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
            format=media.opt("format") as? String,status=media.opt("status") as? String,
            year=media.optInt("seasonYear").takeIf { it in 1900..2200 }
                ?: media.optJSONObject("startDate")?.optInt("year")?.takeIf { it in 1900..2200 },
            airingAt=media.optJSONObject("nextAiringEpisode")?.optLong("airingAt")?.takeIf { it in 1L..7_258_118_400L })
    }

    private fun query(source: String, variables: JSONObject = JSONObject(), token: String? = null): JSONObject {
        val headers = if (token == null) emptyMap() else mapOf("Authorization" to "Bearer $token")
        val response = OnibiHttp.request(
            "https://graphql.anilist.co", "POST", headers,
            JSONObject().put("query", source).put("variables", variables).toString()
        )
        if (response.code !in 200..299) throw ServiceError("AniList couldn’t complete the request.")
        return JSONObject(response.body).optJSONObject("data")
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
    private var results = emptyList<AnimeTitle>()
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
                listOf("Next Up", "Current", "Rewatching", "Plan to Watch").forEach { registerList(it) }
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
                action(name) {
                    load("Loading $name…", { client.genre(name) }) {
                        chosenList = name
                        results = it
                        list()
                    }
                }
            }
            action("Back to Anime") { account() }
        }
    }

    private fun android.widget.LinearLayout.registerList(name: String) {
        action(name) {
            load("Loading AniList…", { client.list(name) }) {
                chosenList = name
                results = it
                list()
            }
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
        screen(chosenList.orEmpty(), "AniList", focus) {
            if (results.isEmpty()) note("This AniList list has no titles yet.")
            for (entry in results) {
                action("${entry.title}  ·  ${entry.subtitle}", "anime:${entry.id}") { detail(entry) }
            }
            action("Back to AniList") { account() }
        }
    }

    private fun detail(title: AnimeTitle) {
        chosenTitle = title
        screen(title.title, title.subtitle) {
            if (title.description.isNotBlank()) note(title.description)
            action(if (title.format=="MOVIE") "Open film" else "Browse AniList episodes") { startActivity(AnimeMappingActivity.request(this@AniListActivity,title)) }
            action("Back to list") { list("anime:${title.id}") }
        }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            connecting -> account()
            chosenTitle != null -> list("anime:${chosenTitle?.id}")
            chosenList != null -> if (genres == null) account() else showGenres()
            genres != null -> account()
            else -> finish()
        }
    }
}
