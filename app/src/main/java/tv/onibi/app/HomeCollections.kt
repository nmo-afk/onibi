package tv.onibi.app

import java.util.Locale

/** Build navigable shelves from the catalogues already in memory. No title-by-title requests. */
internal object HomeCollections {
    const val SHORTCUTS="Shortcuts"
    const val YEARS="Years"
    const val STUDIOS="Studios"
    const val DECADES="Decades"
    const val LANGUAGES="Original languages"
    const val RATINGS="Content ratings"
    const val SEASONS="Anime seasons and charts"
    const val CALENDAR="Airing next"
    private const val BROWSE="Browse this catalogue"
    private val charts=listOf("Airing Last Season","Airing This Season","Airing Next Season",
        "Trending This Year","Popular","Top Rated","Favourites")

    fun templates(section: String): List<MediaRow> {
        val names=if (section.startsWith("anime-")) listOf(SEASONS,CALENDAR,DECADES)
            else listOf(BROWSE,DECADES,LANGUAGES,RATINGS)
        return (names+SHORTCUTS).map { MediaRow(it,if (it==CALENDAR) RowStyle.LANDSCAPE else RowStyle.TILE,emptyList()) }
    }

    fun years(decade: MediaItem): List<MediaItem> {
        val start=decade.title.removeSuffix("s").toInt()
        val end=minOf(start+9,java.time.LocalDate.now().year)
        return listOf(decade.copy(title="All "+decade.title)) + (end downTo start).map {
            MediaItem("year/$it",it.toString(),"Year","Browse $it titles",ItemKind.CATEGORY)
        }
    }

    private val knownLanguages by lazy {
        Locale.getISOLanguages().mapTo(hashSetOf()) { Locale(it).getDisplayLanguage(Locale.ENGLISH) }
    }
    private fun language(item: MediaItem) = item.language?.let { code ->
        Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() }
    }
    private fun titleKey(item: MediaItem) = when {
        item.id.startsWith("anilist:") -> item.id
        item.tmdbId!=null -> "tmdb/${item.kind}/${item.tmdbId}"
        else -> item.imdbId ?: item.id
    }

    fun titles(items: Sequence<MediaItem>): List<MediaItem> {
        val result=linkedMapOf<String,MediaItem>()
        for (item in items) {
            if (item.kind!=ItemKind.MOVIE && item.kind!=ItemKind.SHOW) continue
            val key=titleKey(item)
            val first=result[key]
            if (first==null) result[key]=item
            else if (first.imdbId==null || item.imdbId==null || first.imdbId==item.imdbId) {
                // A catalogue image and a Trakt certificate often arrive on different shelves.
                result[key]=first.copy(language=first.language ?: item.language,certificate=first.certificate ?: item.certificate,
                    rating=first.rating ?: item.rating,year=first.year ?: item.year,network=first.network ?: item.network,
                    posterUrl=first.posterUrl ?: item.posterUrl,backdropUrl=first.backdropUrl ?: item.backdropUrl,
                    tags=(first.tags+item.tags).distinct(),airingAt=first.airingAt ?: item.airingAt,
                    unaired=first.unaired ?: item.unaired,next=first.next ?: item.next)
            }
        }
        return result.values.toList()
    }

    fun row(name: String,items: List<MediaItem>,section: String?=null): List<MediaItem>? {
        fun tile(id: String,text: String,description: String) =
            MediaItem(id,text,"",description,ItemKind.CATEGORY)
        fun choices(key: String,values: List<String>)=values.distinct().map { label ->
            tile("$key/$label",label,"Browse the catalogue · $label")
        }
        val year=java.time.LocalDate.now().year
        return when (name) {
            BROWSE -> if (items.isEmpty()) emptyList() else buildList {
                add(tile("sort/name","A to Z","Browse the catalogue in alphabetical order"))
                if (items.any { it.year!=null }) add(tile("sort/year","Newest first","Titles with a release year, newest first"))
                if (items.any { it.rating!=null }) add(tile("sort/rating","Highest rated","Browse by audience rating"))
            }
            SEASONS -> charts.map { tile("chart/$it",it,"Browse this AniList collection") }
            CALENDAR -> {
                val now=epochNow()
                val format=java.text.SimpleDateFormat("EEE d MMM  HH:mm",Locale.getDefault())
                items.filter { (it.airingAt ?: 0L)>now && it.unaired!=null }.sortedBy { it.airingAt }.map {
                    val label="Ep ${it.unaired}  ·  ${format.format(java.util.Date(requireNotNull(it.airingAt)*1000))}"
                    it.copy(subtitle=label,reason=label)
                }
            }
            LANGUAGES -> choices("language",knownLanguages.sorted())
            RATINGS -> choices("certificate",if (section=="movies" || section==null && items.any { it.kind==ItemKind.MOVIE })
                listOf("G","PG","PG-13","R","NC-17","NR") else listOf("TV-Y","TV-Y7","TV-G","TV-PG","TV-14","TV-MA"))
            DECADES -> choices("decade",(year/10*10 downTo 1900 step 10).map { "${it}s" })
            YEARS -> choices("year",(year downTo 1900).map { it.toString() })
            STUDIOS -> items.flatMap { it.studios.entries }.distinctBy { it.key }.sortedBy { it.value }.map {
                tile("studio/${it.key}",it.value,"Browse anime by ${it.value}")
            }
            else -> null
        }
    }

    fun matching(category: MediaItem,all: List<MediaItem>): List<MediaItem> {
        val items=titles(all.asSequence())
        return when (category.id.substringBefore('/')) {
            "year" -> items.filter { it.year==category.title.toIntOrNull() }
            "studio" -> items.filter { category.id.substringAfter('/').toIntOrNull() in it.studios.keys }
            "decade" -> items.filter { item -> item.year?.let { "${it/10*10}s" }==category.title }
            "certificate" -> items.filter { it.certificate==category.title }
            "language" -> items.filter { language(it)==category.title }
            "sort" -> when (category.id) {
                "sort/year" -> items.filter { it.year!=null }.sortedByDescending { it.year }
                "sort/rating" -> items.filter { it.rating!=null }.sortedByDescending { it.rating }
                else -> items.sortedBy { it.title.lowercase() }
            }
            "network" -> items.filter { it.network==category.title }
            else -> all.filter { item -> item.tags.any { tag -> category.tags.any { it.equals(tag,true) } } }
        }
    }
}
