package tv.onibi.app

enum class ItemKind { MOVIE, EPISODE, SHOW, CATEGORY, SEARCH }

enum class RowStyle { POSTER, LANDSCAPE, TILE }

data class MediaItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val description: String,
    val kind: ItemKind,
    val tags: List<String> = emptyList(),
    val imdbId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val fromAccount: Boolean = false,
    val progressPercent: Double? = null,
    val tmdbId: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val rating: Double? = null,
    val logoUrl: String? = null,
    val year: Int? = null,
    val progressTime: Long? = null,
    val released: Boolean? = null,
    val network: String? = null,
    val total: Int? = null,
    val next: Int? = null,
    val unaired: Int? = null,
    val mapping: String? = null,
    val anime: Int? = null,
    val lookupSeason: Int? = null,
    val lookupEpisode: Int? = null,
    val reason: String? = null,
    val absolute: Int? = null,
    val tvdbSeason: Int? = null,
    val tvdbEpisode: Int? = null,
    val romaji: String? = null,
    val malId: Int? = null,
    val language: String? = null,
    val certificate: String? = null,
    val airingAt: Long? = null,
    val animeFormat: String? = null,
    val animeStatus: String? = null,
)

data class MediaRow(val title: String, val style: RowStyle, val items: List<MediaItem>)

data class Section(
    val id: String,
    val label: String,
    val spotlight: MediaItem,
    val spotlightSource: String,
    val rows: List<MediaRow>,
)

data class Programme(val title: String, val durationMinutes: Int)

data class Channel(
    val id: String,
    val name: String,
    val number: Int,
    val group: String,
    val programmes: List<Programme>,
)

object DemoCatalog {
    val sections: List<Section> = listOf(tvShows(), movies(), otakuAnime(), animeLists())

    val channels: List<Channel> = listOf(
        Channel(
            "harbour-news", "Harbour News", 101, "News",
            listOf(Programme("Evening Brief", 30), Programme("The Local Desk", 30),
                Programme("Weather Across the Coast", 30), Programme("Late Headlines", 60)),
        ),
        Channel(
            "world-window", "World Window", 102, "News",
            listOf(Programme("Across the Meridian", 60), Programme("The Open Press", 30),
                Programme("World in Review", 60)),
        ),
        Channel(
            "field-notes", "Field Notes", 201, "Documentary",
            listOf(Programme("Tidal Forests", 60), Programme("Among the Dunes", 30),
                Programme("Under Night Skies", 60)),
        ),
        Channel(
            "frame-by-frame", "Frame by Frame", 202, "Documentary",
            listOf(Programme("The Making of a Miniature", 30), Programme("Workshop Stories", 60),
                Programme("A Lens on the City", 60)),
        ),
        Channel(
            "summit-arena", "Summit Arena", 301, "Sport",
            listOf(Programme("Trail Circuit", 60), Programme("From the Sidelines", 30),
                Programme("The Climbing Roundup", 60)),
        ),
        Channel(
            "night-frequency", "Night Frequency", 401, "Music",
            listOf(Programme("Studio Sessions", 30), Programme("Midnight Selects", 60),
                Programme("Live from the Listening Room", 60)),
        ),
    )

    private fun tvShows(): Section {
        val signal = MediaItem(
            "tv-signal-at-dusk", "Signal at Dusk", "2026 • Mystery",
            "A lighthouse technician hears a distress call from a ferry that vanished twenty years ago.",
            ItemKind.SHOW, listOf("Mystery", "Coastline"),
        )
        val water = MediaItem(
            "tv-stillwater-dispatch", "Stillwater Dispatch", "2025 • Drama",
            "After the last paper in a river town closes, its night editor starts a newsroom on a boat.",
            ItemKind.SHOW, listOf("Drama", "Coastline"),
        )
        val valley = MediaItem(
            "tv-valley-of-aerials", "Valley of Aerials", "2025 • Science Fiction",
            "Engineers in a mountain observatory receive a message timed to arrive before it was sent.",
            ItemKind.SHOW, listOf("Science Fiction", "Meridian"),
        )
        val town = MediaItem(
            "tv-lantern-local", "The Lantern Local", "2026 • Documentary",
            "An overnight train makes its final journey through five villages and their winter festivals.",
            ItemKind.SHOW, listOf("Documentary", "Fieldwork"),
        )
        val signalEpisode = MediaItem(
            "tv-signal-ep03", "Under the Lamps", "Signal at Dusk • S1 E3",
            "The crew takes a tape recorder into the sealed lantern room. Demo progress: 24 of 47 minutes.",
            ItemKind.EPISODE, signal.tags,
        )
        val valleyEpisode = MediaItem(
            "tv-valley-ep02", "The Return Pulse", "Valley of Aerials • S1 E2",
            "Nora adjusts the array in time to hear a second warning. Demo progress: 12 of 45 minutes.",
            ItemKind.EPISODE, valley.tags,
        )
        val waterNext = MediaItem(
            "tv-stillwater-ep04", "A Boat Full of Type", "Stillwater Dispatch • S1 E4",
            "A vanished printing press leaves a trail of handbills along the riverbank.",
            ItemKind.EPISODE, water.tags,
        )
        val signalNext = MediaItem(
            "tv-signal-ep04", "The Weather Ledger", "Signal at Dusk • S1 E4",
            "A missing page in the pier's weather ledger dates the call to the night of the storm.",
            ItemKind.EPISODE, signal.tags,
        )
        return Section(
            id = "tv",
            label = "TV Shows · Red Light",
            spotlight = signal,
            spotlightSource = "Trakt Trending Recent",
            rows = listOf(
                tile("Networks", category("tv", "Coastline"), category("tv", "Meridian"), category("tv", "Fieldwork")),
                poster("TV Shows Recommended", signal, water, valley, town),
                poster("Random Because You Watched TV Shows", town, valley, water),
                tile("Genres", category("tv", "Mystery"), category("tv", "Drama"),
                    category("tv", "Science Fiction"), category("tv", "Documentary")),
                landscape("In Progress Episodes", signalEpisode, valleyEpisode),
                landscape("Next Episodes", waterNext, signalNext),
                poster("In Progress", signal, valley, water),
                poster("TV Shows Watchlist", town, water, valley),
                tile("Search TV Shows", search("tv", "Search TV Shows")),
            ),
        )
    }

    private fun movies(): Section {
        val sky = MediaItem(
            "film-sky-of-tin", "A Sky Made of Tin", "2026 • Adventure • 118 min",
            "A mechanic flies her grandfather's unfinished glider to carry a letter across a stormbound valley.",
            ItemKind.MOVIE, listOf("Adventure", "Silver Screen"),
        )
        val rain = MediaItem(
            "film-archive-of-rain", "The Archive of Rain", "2026 • Mystery • 104 min",
            "A restoration artist discovers the same stranger in a century of photographs taken on rainy days.",
            ItemKind.MOVIE, listOf("Mystery", "Picture House"),
        )
        val parade = MediaItem(
            "film-paper-boat-parade", "Paper Boat Parade", "2025 • Drama • 97 min",
            "Two siblings return to their island home and rebuild the lantern festival their parents started.",
            ItemKind.MOVIE, listOf("Drama", "Picture House"),
        )
        val sun = MediaItem(
            "film-second-sun-letter", "Letter to the Second Sun", "2025 • Science Fiction • 111 min",
            "The first long-distance courier between two moons is asked to deliver her own undeliverable reply.",
            ItemKind.MOVIE, listOf("Science Fiction", "Silver Screen"),
        )
        val hour = MediaItem(
            "film-copper-hour", "The Copper Hour", "2024 • Mystery • 102 min",
            "A watchmaker searches for everyone who attended a dinner that appears to have lasted one minute.",
            ItemKind.MOVIE, listOf("Mystery", "Open Reel"),
        )
        return Section(
            id = "movies",
            label = "Movies · Red Light",
            spotlight = sky,
            spotlightSource = "Trakt Top 10 Box Office",
            rows = listOf(
                poster("Trending Recent", sky, rain, parade, sun),
                tile("Providers", category("movies", "Silver Screen"), category("movies", "Picture House"),
                    category("movies", "Open Reel")),
                poster("Movies Recommended", rain, hour, sky, sun),
                tile("Genres", category("movies", "Adventure"), category("movies", "Mystery"),
                    category("movies", "Drama"), category("movies", "Science Fiction")),
                poster("Random Because You Watched Movies", hour, parade, sun),
                landscape("In Progress", rain, sky),
                poster("Movies Watchlist", parade, sun, hour, rain),
                tile("Search Movies", search("movies", "Search Movies")),
            ),
        )
    }

    private fun otakuAnime(): Section {
        val trains = MediaItem(
            "otaku-starlit-timetable", "The Starlit Timetable", "2026 • Fantasy",
            "An apprentice conductor follows a railway map that redraws itself with the changing constellations.",
            ItemKind.SHOW, listOf("Fantasy", "Coming of Age"),
        )
        val garden = MediaItem(
            "otaku-rooftop-gardens", "Rooftop Gardens Club", "2026 • Slice of Life",
            "Four students look after a neglected rooftop greenhouse and learn its plants have regular visitors.",
            ItemKind.SHOW, listOf("Slice of Life", "Coming of Age"),
        )
        val atlas = MediaItem(
            "otaku-tidebird-atlas", "The Tidebird Atlas", "2025 • Adventure",
            "An illustrator travels with migratory birds to finish the maps left by her mother.",
            ItemKind.SHOW, listOf("Adventure", "Fantasy"),
        )
        val radio = MediaItem(
            "otaku-paper-moon-radio", "Paper Moon Radio", "2026 • Slice of Life",
            "A student-run radio station starts receiving song requests mailed from an empty hillside.",
            ItemKind.SHOW, listOf("Slice of Life", "Fantasy"),
        )
        val trainsNext = MediaItem(
            "otaku-trains-ep07", "The Platform Beyond Dawn", "The Starlit Timetable • S1 E7",
            "Aya has until first light to find the return platform and get her passengers home.",
            ItemKind.EPISODE, trains.tags,
        )
        val gardenNext = MediaItem(
            "otaku-garden-ep05", "A Seed for the Rain", "Rooftop Gardens Club • S1 E5",
            "The club has a single seed packet left when a late storm sends everyone back indoors.",
            ItemKind.EPISODE, garden.tags,
        )
        return Section(
            id = "anime-otaku",
            label = "Anime",
            spotlight = trains,
            spotlightSource = "Trending This Year",
            rows = listOf(
                poster("Airing This Season", trains, garden, radio),
                landscape("Next Up", trainsNext, gardenNext),
                poster("Current", garden, trains, radio),
                poster("Rewatching", atlas, garden),
                poster("Plan to Watch", radio, atlas, trains),
                tile("Genres & Tags", category("otaku", "Fantasy"), category("otaku", "Adventure"),
                    category("otaku", "Slice of Life"), category("otaku", "Coming of Age")),
            ),
        )
    }

    private fun animeLists(): Section {
        val original = otakuAnime()
        fun row(label: String,slot: String) = original.rows.first { it.title==slot }.copy(title=label)
        return Section("anime-lists","Anime Lists",original.spotlight,"Anime Trending",listOf(
            row("Anime Trending","Airing This Season"),
            row("Anime In Progress Episodes","Next Up"),
            row("Anime Next Episodes","Next Up"),
            row("Anime Watchlist","Plan to Watch"),
            row("Anime Genres","Genres & Tags"),
            row("Anime Most Watched","Current"),
            tile("Search Anime",search("anime-lists","Search Anime"))
        ))
    }

    private fun poster(title: String, vararg items: MediaItem) = MediaRow(title, RowStyle.POSTER, items.toList())

    private fun landscape(title: String, vararg items: MediaItem) = MediaRow(title, RowStyle.LANDSCAPE, items.toList())

    private fun tile(title: String, vararg items: MediaItem) = MediaRow(title, RowStyle.TILE, items.toList())

    private fun category(section: String, tag: String) = MediaItem(
        "$section-category-$tag", tag, "Browse collection",
        "Explore demo titles in $tag.", ItemKind.CATEGORY, listOf(tag),
    )

    private fun search(section: String, title: String) = MediaItem(
        "$section-search", title, "Find a title",
        "Search titles in this section.", ItemKind.SEARCH,
    )
}
