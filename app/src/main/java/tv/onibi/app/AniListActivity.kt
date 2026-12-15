package tv.onibi.app

import android.content.Context
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class AnimeTitle(val id: Int, val title: String, val description: String, val subtitle: String,
    val posterUrl: String?, val backdropUrl: String?, val genres: List<String>, val total: Int?=null, val next: Int?=null, val unaired: Int?=null)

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

    fun list(row: String): List<AnimeTitle> {
        val today = LocalDate.now()
        when (row) {
            "Airing This Season" -> return catalogue(today, status = "RELEASING")
            "Airing Last Season" -> return catalogue(today.minusMonths(3))
            "Airing Next Season" -> return catalogue(today.plusMonths(3))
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
                    id title { english romaji } episodes seasonYear description(asHtml: false) coverImage { large } bannerImage genres isAdult
                    nextAiringEpisode { episode }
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

    fun search(term: String): List<AnimeTitle> {
        val results = query("""
            query (${'$'}term: String!) {
                Page(perPage: 15) {
                    media(type: ANIME, isAdult: false, search: ${'$'}term) {
                        id title { english romaji } episodes seasonYear genres isAdult nextAiringEpisode { episode }
                    }
                }
            }
        """.trimIndent(),JSONObject().put("term",term)).optJSONObject("Page")?.optJSONArray("media") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            results.optJSONObject(i)?.let { entry(it,it.optString("seasonYear","AniList")) }
        }
    }

    private fun catalogue(
        date: LocalDate? = null,
        year: Int? = date?.year,
        sort: String = "POPULARITY_DESC",
        status: String? = null,
        genre: String? = null
    ): List<AnimeTitle> {
        val variables = JSONObject().put("sort", JSONArray().put(sort))
        if (date != null) {
            val season = listOf("WINTER", "SPRING", "SUMMER", "FALL")[(date.monthValue - 1) / 3]
            variables.put("season", season)
        }
        if (year != null) variables.put("year", year)
        if (status != null) variables.put("status", status)
        if (genre != null) variables.put("genre", genre)
        val data = query(
            """
            query (${'$'}season: MediaSeason, ${'$'}year: Int, ${'$'}sort: [MediaSort],
                   ${'$'}status: MediaStatus, ${'$'}genre: String) {
              Page(perPage: 20) {
                media(type: ANIME, isAdult: false, status: ${'$'}status, season: ${'$'}season, seasonYear: ${'$'}year,
                      sort: ${'$'}sort, genre: ${'$'}genre) {
                  id title { english romaji } episodes nextAiringEpisode { episode } seasonYear description(asHtml: false) coverImage { large } bannerImage genres isAdult
                }
              }
            }
            """.trimIndent(), variables
        ).optJSONObject("Page")?.optJSONArray("media") ?: JSONArray()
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
        val title = name.optString("english").takeUnless { it.isBlank() || it == "null" }
            ?: name.optString("romaji").takeIf(String::isNotBlank) ?: return null
        val description = media.optString("description").takeUnless { it == "null" }.orEmpty()
            .replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(900)
        return AnimeTitle(media.optInt("id"), title, description, detail,
            media.optJSONObject("coverImage")?.opt("large") as? String, media.opt("bannerImage") as? String,
            media.optJSONArray("genres")?.let { list ->
                (0 until list.length()).mapNotNull { list.opt(it) as? String }
            }.orEmpty(), total=media.optInt("episodes").takeIf { it>0 },
            unaired=media.optJSONObject("nextAiringEpisode")?.optInt("episode")?.takeIf { it>0 })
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

    private fun connect() {
        screen("Connect AniList", "Enter the OAuth access token from your AniList application.") {
            val token = field("AniList access token", privateValue = true)
            action("Check and connect") {
                val value = token.text.toString()
                load("Checking AniList…", { client.connect(value) }) { account() }
            }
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
            action("Match series and choose episode") { startActivity(AnimeMappingActivity.request(this@AniListActivity,title)) }
            action("Back to list") { list("anime:${title.id}") }
        }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            chosenTitle != null -> list("anime:${chosenTitle?.id}")
            chosenList != null -> if (genres == null) account() else showGenres()
            genres != null -> account()
            else -> finish()
        }
    }
}
