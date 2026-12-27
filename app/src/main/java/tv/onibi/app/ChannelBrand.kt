package tv.onibi.app

/** Static filenames from tv-logo/tv-logos. A request uses only a known filename,
 * never a playlist name, guide ID, subscriber identifier or service credential. */
internal object ChannelBrand {
    private const val ROOT="https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/"
    private val quality=Regex("""\b(?:sd|hd|uhd|fhd|hevc|h265|h264|raw|4k|8k|720p|1080p|2160p|50fps|60fps|fps)\b""")
    private val aliases=mapOf("bbc1" to "bbcone","bbc2" to "bbctwo","bbc3" to "bbcthree","bbc4" to "bbcfour",
        "bbconehd" to "bbcone","itvone" to "itv1","c4" to "channel4","skyfootball" to "skysportsfootball",
        "skyf1" to "skysportsf1","skysportspl" to "skysportspremierleague","thecw" to "cw",
        "skysportsformula1" to "skysportsf1")
    private fun key(text: String): String {
        val clean=searchText(text.replace("+"," plus ").replace("&"," and "))
            .replace(quality,"").trim().replace(" ","")
        return aliases[clean] ?: clean
    }
    private fun catalog(data: String,region: String) = data.split(" ").filter { it.isNotEmpty() }
        .associateBy({ it.replace("-","") },{ "$it-$region.png" })
    private val uk=catalog(
        "4-more-plus 4-more 4-music 4-seven 5-action 5-select 5-star-plus 5-star 5-usa-plus 5-usa 92-news-uk "+
        "adult-channel aka alibi-plus alibi aljazeera all-4 amc animal-planet-plus animal-planet arise-news "+
        "arise-play ary-family b4u-movies b4u-music babes-tv-brazzers-tv-europe babestation baby-tv bbc-alba "+
        "bbc-cbbc bbc-cbeebies bbc-cymru-wales bbc-four-cbeebies bbc-four bbc-news bbc-northern-ireland "+
        "bbc-one-northern-ireland bbc-one-scotland bbc-one bbc-one-wales bbc-parliament bbc-red-button "+
        "bbc-scotland bbc-three-cbbc bbc-three bbc-two-northern-ireland bbc-two bbc-two-wales bbc-uhd "+
        "bbc-world-news bbc-world-service ben-tv best-direct bet blaze-plus blaze boomerang-plus boomerang "+
        "box-hits box-nation boxmas brit-asia-tv bt-sport-1 bt-sport-10 bt-sport-2 bt-sport-3 bt-sport-4 "+
        "bt-sport-4k-uhd bt-sport-5 bt-sport-6 bt-sport-7 bt-sport-8 bt-sport-9 bt-sport-box-office-2 "+
        "bt-sport-box-office bt-sport-box-office-wwe bt-sport-espn bt-sport-mosaic bt-sport bt-sport-ultimate "+
        "c-itv cartoon-network-plus cartoon-network cartoonito cbs-drama cbs-justice-plus cbs-justice "+
        "cbs-reality-plus cbs-reality ccx-tv challenge-plus challenge channel-4-plus channel-4 channel-5-plus "+
        "channel-5 channel7 chart-show-retro chelsea-tv-badge chelsea-tv christmas-24-plus christmas-24 "+
        "classic-hits clubland colors-cineplex colors-gujarati colors-rishtey colors comedy-central-extra-plus "+
        "comedy-central-extra comedy-central-plus comedy-central court-tv create-and-craft cricket-365 "+
        "crime-and-investigation-plus crime-and-investigation cruise-1st-tv cula-4 dave-ja-vu dave dazn-ppv "+
        "dazn1 direct-stortv discovery-channel-plus discovery-channel discovery-history-plus discovery-history "+
        "discovery-home-and-health-plus discovery-home-and-health discovery-science-plus discovery-science "+
        "discovery-shed discovery-turbo-plus discovery-turbo disney-channel-plus disney-channel disney-jr "+
        "disney-plus disney-xd-plus disney-xd dmax-plus dmax drama-plus drama e-4-extra e-4-plus e-4 "+
        "e-entertainment eden-plus eden emergency-24-7 eurosport-1 eurosport-2 eurosport-3 eurosport-4 "+
        "eurosport-4k eurosport-5 eurosport-6 eurosport-7 eurosport-8 eurosport-9 eva extreme-sports-channel "+
        "faith-uk fight-network film-4-plus film-4 food-network-plus food-network food-xp forces-tv fox-plus "+
        "fox free-sports gaa-go gb-news gemporia-craft gemporia get-lucky-tv gold-plus gold good-news-tv "+
        "great-action-plus great-action great-christmas-plus great-christmas great-movies great-mystery-plus "+
        "great-mystery great-romance great-tv-plus great-tv hgtv-plus hgtv hi-impact-tv high-street-tv hochanda "+
        "horror-channel-plus horror-channel horror-xtra-plus horror-xtra horse-and-country ideal-world "+
        "investigation-discovery-plus investigation-discovery islam-channel islam-tv itv-1-plus itv-1 "+
        "itv-2-plus itv-2 itv-3-plus itv-3 itv-4-plus itv-4 itv-be-plus itv-be itv-encore-plus itv-encore "+
        "itv-plus itv-quiz itv itvx-classic-comedy itvx-classic-movies itvx-comedy-24-7 itvx-crime-drama "+
        "itvx-essex-tv itvx-hells-kitchen itvx-itv-classics itvx-itv-signed itvx-kids itvx-lego-universe "+
        "itvx-love-island-international itvx-love-island itvx-loved-up itvx-massive-laughs "+
        "itvx-midsomer-murders itvx-out-of-this-world itvx-reality-24-7 itvx-saturday-night-every-night "+
        "itvx-the-chase itvx-the-real-housewives-uk itvx-true-crime-international itvx-unwind itvx-vera "+
        "itvx-world-of-morse itvx-xmas-movies jewellery-maker jml kerrang-tv ketchup-tv kicc-tv kiss-tv "+
        "laliga-tv legend legend-xtra-plus legend-xtra lfctv lifetime live-360 local-tv-birmingham "+
        "local-tv-bristol local-tv-cardiff local-tv-leeds local-tv-liverpool local-tv-manchester "+
        "local-tv-north-wales local-tv-teesside local-tv-tyne-and-wear local-tv london-live love-nature-4k "+
        "love-nature loveworld magic-tv meet-the-babes movies-24-plus movies-24 mtv-00s mtv-80s mtv-90s "+
        "mtv-base mtv-classic mtv-club mtv-hits mtv-love mtv-music-plus mtv-music mtv-omg mtv-plus mtv-pride "+
        "mtv-rocks mtv-summer mtv mtv-xmas mutv my-5 mytv national-geographic-plus national-geographic "+
        "national-geographic-wild nbc-news-now ndtv-24x7 new-media nick-2 nick-horrid-henry nick-jr-paw-patrol "+
        "nick-jr-peppa nick-jr-plus nick-jr-too nick-jr nick-spongebob nick-toons nick nickelodeon-plus "+
        "nickelodeon now-70s now-80s now-90s now-christmas now-rock paramount-network-plus paramount-network "+
        "pbs-america-plus pbs-america pick-monkey-rescue pick-paranormal pick-plus pick pitaara-movies "+
        "pop-max-plus pop-max pop-plus pop premier-sports-1 premier-sports-2 premier-sports psychic-today "+
        "pure-babes quest-plus quest-red-plus quest-red quest qvc-beauty qvc-extra qvc-style qvc racing-tv "+
        "reality-xtra really-plus really revelation-tv rewind-tv rok s4c-dau-two s4c shop-extra "+
        "shopping-quarter showcase sky-artist-of-the-year sky-arts sky-atlantic-plus sky-atlantic "+
        "sky-cinema-5-star-movies sky-cinema-action sky-cinema-adventure sky-cinema-animation "+
        "sky-cinema-assassins sky-cinema-back-to-school sky-cinema-batman sky-cinema-best-of-the-80s "+
        "sky-cinema-blockbusters sky-cinema-book-day sky-cinema-christmas sky-cinema-comedy "+
        "sky-cinema-cops-and-robbers sky-cinema-cornetto sky-cinema-divergent sky-cinema-drama sky-cinema-epic "+
        "sky-cinema-family sky-cinema-fast-and-furious sky-cinema-feel-good sky-cinema-gangsters "+
        "sky-cinema-godfather sky-cinema-greats sky-cinema-halloween sky-cinema-harry-potter sky-cinema-hits "+
        "sky-cinema-indiana-jones sky-cinema-jokers sky-cinema-kids-books sky-cinema-killer-movies "+
        "sky-cinema-lord-of-the-rings sky-cinema-magic sky-cinema-megahits sky-cinema-misfits "+
        "sky-cinema-monsters sky-cinema-music sky-cinema-musicals sky-cinema-must-see-movies "+
        "sky-cinema-original-vs-remake sky-cinema-oscars sky-cinema-premiere-plus sky-cinema-premiere "+
        "sky-cinema-race-against-time sky-cinema-road-movies sky-cinema-sci-fi-and-horror sky-cinema-select "+
        "sky-cinema-space-week sky-cinema-spies sky-cinema-spooky sky-cinema-star-wars sky-cinema-superheroes "+
        "sky-cinema-the-matrix sky-cinema-thriller sky-cinema-transformers-alt2 sky-cinema-transformers "+
        "sky-cinema sky-cinema-valentine sky-cinema-vengeance sky-cinema-villains sky-cinema-wizarding-world "+
        "sky-cinema-women-in-film sky-comedy-plus sky-comedy sky-crime-plus sky-crime sky-docs "+
        "sky-documentaries sky-history-2-mono sky-history-2 sky-history-mono sky-history-plus sky-history "+
        "sky-kids sky-max sky-mix sky-nature sky-news sky-one-plus sky-one sky-replay sky-sci-fi "+
        "sky-showcase-plus sky-showcase sky-sports-action sky-sports-arena sky-sports-box-office "+
        "sky-sports-cricket sky-sports-darts sky-sports-f1 sky-sports-football sky-sports-golf "+
        "sky-sports-main-event sky-sports-masters sky-sports-mix sky-sports-news sky-sports-nfl "+
        "sky-sports-premier-league sky-sports-racing sky-sports-red-button sky-sports-ryder-cup "+
        "sky-sports-tennis sky-sports-the-hundred sky-sports-the-lions sky-sports-the-open "+
        "sky-sports-the-players sky-sports-world-cup sky-store sky-two-plus sky-two sky-witness-plus "+
        "sky-witness smile-tv3 smithsonian-channel sony-entertainment-television sony-max-2 sony-max "+
        "sony-one-comedy-tv sony-sab sporty-stuff-tv spotlight starz studio-66 stv-plus stv syfy-plus syfy "+
        "talk-tv talking-pictures-tv tbn tcm-movies-plus tcm-movies television-x thane thats-60s thats-70s "+
        "thats-80s thats-90s thats-christmas thats-dance thats-fabulous thats-melody thats-memories thats-rock "+
        "thats-tv-2 thats-tv-christmas thats-tv-gold thats-tv the-box the-craft-store tiny-pop-plus tiny-pop "+
        "tjc-the-jewellery-channel tlc-plus tlc tnt-sports-1 tnt-sports-10 tnt-sports-2 tnt-sports-3 "+
        "tnt-sports-4 tnt-sports-5 tnt-sports-6 tnt-sports-7 tnt-sports-8 tnt-sports-9 tnt-sports-box-office-2 "+
        "tnt-sports-box-office tnt-sports-ultimate together-tv-plus together-tv trace-hits trace-latina "+
        "trace-urban trace-vault trace-xmas travel-channel tru-tv true-crime-plus true-crime-uk true-crime "+
        "true-crime-xtra tv-warehouse tvx-40-plus u-and-alibi u-and-creative u-and-dave-javu u-and-dave "+
        "u-and-drama-plus u-and-drama u-and-eden u-and-gold u-and-laughs u-and-real-heroes u-and-the-past "+
        "u-and-transport u-and-w-plus u-and-w u-and-yesterday-plus u-and-yesterday u-tv-plus u-tv universal "+
        "utsav-bharat utsav-gold utsav-plus vh1 viaplay-sports-1 viaplay-sports-2 viaplay-xtra viceland "+
        "voxafrica w-network-plus w-network watch-free-uk xpanded xxx-college xxx-girl-girl xxx-mums "+
        "xxx-public-pickups yanga yesterday-plus yesterday zee-punjabi ","uk")
    private val us=catalog(
        "3abn-dare-to-dream-network 3abn-kids-network 3abn-latino-network 3abn-praise-him-music-network "+
        "3abn-proclaim-network 3abn a-and-e abc-live-event abc-localish abc-news-live-event abc-news-live "+
        "abc-news-livestream-coverage abc-news abc acc-network-extra acc-network accuweather action-channel "+
        "adult-swim africa-channel afro akc-tv altitude-sports ambient-channel amc american-heroes-channel "+
        "animal-planet anime-network antenna aspire-tv at-and-t-sportsnet awe axs-tv azteca-america "+
        "baby-first-tv baby-tv bally-sports-arizona-extra bally-sports-arizona-plus bally-sports-arizona "+
        "bally-sports-detroit-plus bally-sports-detroit bally-sports-florida-plus bally-sports-florida "+
        "bally-sports-great-lakes bally-sports-indiana-plus bally-sports-indiana bally-sports-kansas-city-plus "+
        "bally-sports-kansas-city bally-sports-midwest-plus bally-sports-midwest bally-sports-new-orleans-plus "+
        "bally-sports-new-orleans bally-sports-north-extra bally-sports-north-plus bally-sports-north "+
        "bally-sports-ohio-plus bally-sports-ohio bally-sports-oklahoma-plus bally-sports-oklahoma "+
        "bally-sports-san-diego-plus bally-sports-san-diego bally-sports-socal-plus bally-sports-socal "+
        "bally-sports-south-plus bally-sports-south bally-sports-southeast-plus bally-sports-southeast "+
        "bally-sports-southwest-plus bally-sports-southwest bally-sports-sun-plus bally-sports-sun bally-sports "+
        "bally-sports-west-plus bally-sports-west bally-sports-wisconsin-plus bally-sports-wisconsin bangu "+
        "bbc-america beauty-channel bein-sports-2 bein-sports-3 bein-sports-4 bein-sports-5 bein-sports-6 "+
        "bein-sports-7 bein-sports-8 bein-sports-espanol bein-sports bein-sports-xtra-espanol bein-sports-xtra "+
        "bek-sports-plus bek-sports bet-gospel bet-her bet-jams bet-soul bet big-ten-network binge-tv "+
        "black-news-channel blaze-tv bloomberg-live-events bloomberg-quicktake bloomberg-television boomerang "+
        "bounce br-live bravo brazzers-tv btn busted buy-tv buzzr byu-tv c-span-1 c-span-2 c-span-3 c-span-live "+
        "cars-tv cartoon-network cartoonito catchy-comedy cbn-news cbn cbs-news-24-7 cbs-news-baltimore "+
        "cbs-news-bay-area cbs-news-boston cbs-news-chicago cbs-news-colorado cbs-news-detroit "+
        "cbs-news-dfw-dallas-fort-worth cbs-news-los-angeles cbs-news-miami cbs-news-minnesota "+
        "cbs-news-new-york cbs-news-philly cbs-news-pittsburgh cbs-news-sacramento cbs-news cbs-nfl "+
        "cbs-sports-golazo-network cbs-sports-hq cbs-sports-network cbs-sports charge cheddar-news cheddar "+
        "cine-latino cine-sony cinemax-action cinemax-classics cinemax-en-espanol cinemax-hits cinemax-max-go "+
        "cinemax-moviemax cinemax-outermax cinemax-thrillermax cinemax circle classic-arts-showcase cleo-tv cmc "+
        "cmt-color cmt-music cmt cnbc cnbc-world cnn-airport cnn-max cnn comedy-central comedy-tv comet "+
        "cooking-channel cornerstone-network court-tv cowboy-channel cowboy-way-channel cozi-tv create "+
        "crime-and-investigation cw-sports cw dabl daystar dazn defy destination-america discovery-channel "+
        "discovery-en-espanol discovery-familia discovery-family discovery-history discovery-life "+
        "discovery-science discovery-turbo disney-channel disney-jr disney-plus disney-xd dog-tv dove-channel "+
        "dove-kids e-entertainment ebony-tv el-rey epix-2 epix-drive-in epix-hits epix es-tv esne espn-2 espn-3 "+
        "espn-accn-extra espn-accn espn-bases-loaded espn-classic espn-college-extra espn-college-football "+
        "espn-deportes espn-goalline espn-monday-night-football espn-plus espn-saturday-night-football espn-sec "+
        "espn-u espn espnews et-live fanduel-racing fanduel-tv fave-tv fetv fight-network film-detective "+
        "filmrise-classics filmrise-crime filmrise-family filmrise-movies fite-tv flix fm "+
        "fmc-family-movie-classics fntsy-sports-network food-network fox-business fox-news-framed fox-news "+
        "fox-nfl fox-soccer-plus fox-soul fox-sports-1 fox-sports-2 fox-sports-deportes fox-sports-go "+
        "fox-sports fox fox-weather free-speech-tv freeform fubo-cycling fubo-sports-network funimation fuse "+
        "fusion fx fxm-movie-channel fxx fyi g4 gac-family gac-living gaiam-tv galavision game-show-network "+
        "gem-shopping-network get-tv gol-tv great-american-country great-american-faith-and-living "+
        "great-american-family grit hallmark-channel hallmark-family hallmark-movies-now hallmark-mystery "+
        "hallmark-tv hapa hbo-comedy hbo-drama hbo-family hbo-films hbo-hits hbo-latino hbo-max-color hbo-max "+
        "hbo-movies hbo-on-demand hbo hdnet-movies heartland her-sphere heroes-and-icons hgtv history-channel-2 "+
        "history-channel history-en-espanol hitz-2 hitz-3 hitz hln hogar-de-hgtv home hope-channel hsn-2 hsn "+
        "hunt-channel hustler-hd hustler-tv ifc info-wars insp inspiration-tv investigation-discovery "+
        "ion-mystery ion-plus ion-television jtv justice-central-tv kabillion-girls-rule kabillion key-tv "+
        "kids-street klife laff latv law-and-crime-network lifetime-movie-network lifetime-movies "+
        "lifetime-real-women lifetime light-tv live-now-fox live-well-network local-now logo longhorn-network "+
        "magnolia-network marquee-sports-network masn-2 masn me-tv-plus me-tv-toons me-tv mgm-plus-drive-in "+
        "mgm-plus-hits mgm-plus-marquee mgm-plus mgm-sci-fi military-history mlb-extra-innings "+
        "mlb-network-strike-zone mlb-network mls-direct-kick monumental-sports-network motor-trend movie-plex "+
        "movie-sphere-gold movie-sphere movies ms-now msg-2 msg-plus-2 msg-plus msg msgsn-2 msgsn mtv-2 "+
        "mtv-classic mtv-live mtv-u mtv music-choice my-destination my-network-tv nasa-tv-globe-color nasa-tv "+
        "nat-geo-mundo nat-geo-wild national-geographic nautical-channel nba-finals "+
        "nba-league-pass-mls-direct-kick-combo nba-league-pass nba-tv nbc-13-weau nbc-13-who nbc-14-wfie "+
        "nbc-15-wmtv nbc-18-wlex nbc-25-week nbc-26-wagt nbc-26-wgba nbc-29-wvir nbc-golf-3d nbc-golf-channel "+
        "nbc-golf nbc-lx nbc-nascar nbc-news-now nbc-news-online-only nbc-sports-chicago-plus-2 "+
        "nbc-sports-chicago-plus nbc-sports-chicago nbc-sports-engine nbc-sports-gold nbc-sports-live-extra "+
        "nbc-sports nbc-sunday-night-football nbc-true-crmz nbc-universo nbc nbcsn-bay-area nbcsn-boston "+
        "nbcsn-california nbcsn-chicago nbcsn-northwest nbcsn-philadelphia nbcsn-premier-league-extra-time "+
        "nbcsn-premier-league-live nbcsn nbcsn-washington necn nesn-plus nesn news-nation news-net "+
        "news12-brooklyn news12-connecticut news12-hudson-valley news12-long-island news12-new-jersey "+
        "news12-new-york news12-the-bronx news12-westchester newsmax-tv newsmax2 newsnet-northern-michigan "+
        "newsy next-level-sports nfl-game-pass nfl-network nfl-red-zone nfl-thursday-night-football "+
        "nhl-center-ice nhl-network nhl-on-espn nick-2 nick-jr nick-music nick-night nick-on-demand nick-toons "+
        "nick nickelodeon-en-espanol nickelodeon nyc-tv-life olympic-channel one-america-news-network one-tv "+
        "oprah-winfrey-network outdoor-channel-plus outdoor-channel outer-sphere outlaw outside-tv ovation "+
        "oxygen-true-crime oxygen pac-12-arizona pac-12-bay-area pac-12-los-angeles pac-12-mountain "+
        "pac-12-network pac-12-oregon pac-12-washington paramount-network paramount-plus "+
        "paramount-plus-with-showtime pbs peachtree-tv penthouse-gold penthouse-quickies penthouse-tv people-tv "+
        "pets-tv pga-tour-live pixl playboy-tv plex-indieplex plex-movieplex-on-demand plex-movieplex "+
        "plex-retroplex pop popstar positiv primo-tv pursuit qubo quest qvc-2 qvc-3 qvc racer-network "+
        "real-americas-voice recipe-tv reelz retro-tv revolt rfd-tv ride-tv roar root-sports sbn "+
        "screenpix-action screenpix screenpix-voices screenpix-westerns scripps-news sec-network sho-bet "+
        "shop-hq shop-lc shorts-tv showtime-2 showtime-anywhere showtime-beyond showtime-boxing "+
        "showtime-championship-boxing showtime-extreme showtime-family-zone showtime-next showtime-on-demand "+
        "showtime-ppv showtime-showcase showtime-sports showtime showtime-women shudder smile-tv "+
        "smithsonian-channel sny so-yummy sony-movie-channel sony-movies soul-of-the-south-network "+
        "space-city-home-network spectrum-news-1 spectrum-news-13 spectrum-originals spectrum-sports "+
        "spectrum-sportsnet-la spectrum-sportsnet sports-news-highlights sportskool sportsman-channel "+
        "sportsnet-pittsburgh stadium-college-sports-atlantic stadium-college-sports-central "+
        "stadium-college-sports-pacific stadium start-tv starz-cinema starz-comedy starz-edge "+
        "starz-encore-action starz-encore-classic starz-encore-espanol starz-encore-family "+
        "starz-encore-on-demand starz-encore-suspense starz-encore starz-encore-westerns starz-kids-and-family "+
        "starz-on-demand starz story-television sundance-tv syfy tastemade tbn tbs tcm teen-nick "+
        "telemundo-deportes telemundo telexitos tennis-channel tfc the-365 the-country-network the-cw the-first "+
        "the-movie-channel the-movie-channel-xtra the-nest the-u the-walk this-tv-network tlc tmz tnt toku "+
        "toonami travel-channel tres tru-tv true-crime-network tudn tv-k-pop tv-land tvg-2 tvg-network tvw "+
        "twist tyt ufc-fight-pass ufc unimas universal-kids-en-espanol universal-kids univision up-tv usa v-me "+
        "vh1 vice viceland viendo-movies vme-kids vsin waypoint-tv we-tv weather-channel weathernation "+
        "wgn-america willow willow-xtra wnba-league-pass world-fishing-network world-pbs wwe xcorps-tv "+
        "yes-network you-too-america z-living ","us")+mapOf("cbs" to "cbs-logo-white-us.png")
    private fun path(key: String,region: String): String? {
        val country=when(region) {
            "uk","gb" -> "uk"
            "us","usa" -> "us"
            "co","col","colombia" -> return null
            else -> when {
                (key in us)==(key in uk) -> return null
                key in us -> "us"
                else -> "uk"
            }
        }
        return if (country=="us") us[key]?.let { ROOT+"united-states/"+it }
            else uk[key]?.let { ROOT+"united-kingdom/"+it }
    }
    private val region=Regex("""^(us|usa|uk|gb|colombia|col|co)\b\s*""")
    fun lookup(c: XtreamChannel): String? {
        val suffix=c.guideId.substringAfterLast('.',"").lowercase()
        val name=searchText(c.name.replace("+"," plus ").replace("&"," and "))
        val code=region.find(name)?.groupValues?.get(1) ?: suffix.ifEmpty {
            region.find(searchText(c.groupName.ifBlank { c.groupId }).removePrefix("la "))?.groupValues?.get(1).orEmpty()
        }
        val actual=if (suffix.length==2 && suffix !in setOf("us","gb","uk")) return null else code
        val channel=key(name.replaceFirst(region,""))
        return path(channel,actual) ?: if (suffix in setOf("us","uk","gb"))
            path(key(c.guideId.substringBeforeLast('.')),suffix) else null
    }
}
