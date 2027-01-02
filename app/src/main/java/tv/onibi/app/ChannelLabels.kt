package tv.onibi.app

/** Interpret playlist labels locally. These hints never replace a channel, EPG ID or display name. */
internal object ChannelLabels {
    private val provider=Regex("""(?i)^(?:en\s*:\s*)?oneplay\s*(?:[-:–]\s*|\s+)""")
    private val dates=Regex("""^(.+?)\s+((?:19|20)\d{2})(?:\s*[-–]\s*(?:19|20)\d{2})?$""")
    private val lineup=Regex("""^(?:(?:netflix|hbo max|hulu|showtime|discovery plus|disney plus|superstar|flo|floracing|at and t|prime|rk|tubi|tv dateline|met gala|movie 20\d\d channel|best christmas movie s|classic war movies|war movies|mafia and gangster|marvel \d+|western \d+|jackie chan action movie|jackie chan classic kungfu|tom cruise \d+)(?: .*|$)|(?:mon|tue|wed|thu|fri|sat|sun) \d+ .*)$""")
    private val service=setOf("amc plus","anime tv","cartoon box","family movies","horror movies","gangster movie s",
        "reality","sci fi 2021","scifi","scifi movies","sports movies","stand up comedy","superhero movies",
        "thriller movies","top movies","horror2021","dekkoo","dirtvision now","epix","eros","fite tv",
        "hallmark channel","hbo channel","life time","pixar channel","revry","the horror channel",
        "one of","car bass bound","the teenage witch","this is","golden buzzer","alvin","zombie","nxt",
        "santa claus","family 2021","border security")
    private val oneplayLineup=Regex("""(?:\d+|90s|abc|action(?: plus ?1)?|adventure|anime|marvel|bestoff|classics|comedy|disney plus|extra|family|fantasy|horror|premiere|romance|thriller|warzone|western|babytv|vlad challenge|pets|sonic|prophet stories|nastya)(?: info| \d+)?""")
    private val aliases=mapOf(
        "adamsandler" to "Adam Sandler", "aliciavikander" to "Alicia Vikander",
        "arnold schwarznegger" to "Arnold Schwarzenegger", "eddy murphy" to "Eddie Murphy",
        "bruce willis movie" to "Bruce Willis","elvis presley movie s" to "Elvis Presley",
        "guy richie" to "Guy Ritchie","steven segal" to "Steven Seagal","liam nesson" to "Liam Neeson",
        "van damme" to "Jean-Claude Van Damme","kungfu" to "Kung Fu","bernie mac" to "The Bernie Mac Show",
        "baek hee has returned" to "Baek-hee is Back","bj and the bear" to "B.J. and the Bear",
        "bridget jones diary" to "Bridget Jones's Diary","cagney and lacey" to "Cagney & Lacey",
        "chappelles show" to "Chappelle's Show","charlies angels" to "Charlie's Angels",
        "doogie howser" to "Doogie Howser, M.D.","gardians of the galaxy" to "Guardians of the Galaxy",
        "harlan cobens shelter" to "Harlan Coben's Shelter","hey arnold" to "Hey Arnold!",
        "how its made" to "How It's Made","im a virgo" to "I'm a Virgo","james bonds 007" to "James Bond 007",
        "jill and jessa counting on" to "Counting On","kotter" to "Welcome Back, Kotter",
        "mash" to "M*A*S*H","mission impossible" to "Mission: Impossible",
        "one more happy ending" to "Happy Once Again","one punch man wanpanman" to "One-Punch Man",
        "quanzhi fashi" to "Full-Time Magister","reatcher" to "Reacher","road to a million" to "007: Road to a Million",
        "the devils hour" to "The Devil's Hour","the fresh ptince of bel air" to "The Fresh Prince of Bel-Air",
        "tmud mountain haulers" to "Mud Mountain Haulers","tom clancys jack ryan" to "Tom Clancy's Jack Ryan",
        "tyler perry s love thy neighbor" to "Love Thy Neighbor","tyler perry s the paynes" to "The Paynes",
        "wagon train season" to "Wagon Train","wayans bros" to "The Wayans Bros.",
        "stargirl" to "DC's Stargirl","the expanding universe of ashley garcia" to "Ashley Garcia: Genius in Love"
    )
    private val joined=mapOf(
        "007" to "James Bond 007","007classic" to "James Bond 007","alvinn chipmunks" to "ALVINNN!!! and The Chipmunks",
        "angrybirds blue" to "Angry Birds Blues","babyshark" to "Baby Shark","boss baby" to "The Boss Baby",
        "cupheadshow" to "The Cuphead Show!","curiousgeorge" to "Curious George","diana show" to "Kids Diana Show",
        "fast and furious" to "Fast & Furious","finaldestination" to "Final Destination",
        "garfield show" to "The Garfield Show","godoggo" to "Go, Dog. Go!","grizzy" to "Grizzy & the Lemmings",
        "harrypotter" to "Harry Potter","little pony" to "My Little Pony","masha and bear" to "Masha and the Bear",
        "mightylittlebheem" to "Mighty Little Bheem","missionimpossible" to "Mission: Impossible","mrbean" to "Mr. Bean",
        "oggy" to "Oggy and the Cockroaches","piratescaribbean" to "Pirates of the Caribbean",
        "planet of apes" to "Planet of the Apes","spiderman" to "Spider-Man","spidey" to "Spidey and His Amazing Friends",
        "spongebob" to "SpongeBob SquarePants","superwings" to "Super Wings","the twilight" to "Twilight",
        "wolfo" to "Wolfoo","zig sharko" to "Zig & Sharko"
    )

    // Match homonyms by the person's catalogue ID and department, never by popularity.
    private val people=mapOf("amy adams" to 9273,"ben foster" to 11107,"brad pitt" to 287,"christopher nolan" to 525,
        "gina rodriguez" to 180486,"jeffrey wright" to 2954,"jennifer lawrence" to 72129,"matthew rhys" to 29528,
        "michael keaton" to 2232,"michael shannon" to 335,"robin williams" to 2157,"robin wright" to 32,
        "sylvester stallone" to 16483,"tom hardy" to 2524,"will smith" to 2888,"jean claude van damme" to 15111,
        "adam sandler" to 19292,"alicia vikander" to 227454,"arnold schwarzenegger" to 1100,"eddie murphy" to 776,
        "quentin tarantino" to 138,"guy ritchie" to 956,"liam neeson" to 3896,"steven seagal" to 23880,
        "bruce willis" to 62,"elvis presley" to 5469,"tom cruise" to 500,"jackie chan" to 18897)
    private val directors=setOf("christopher nolan","quentin tarantino","guy ritchie")

    // These titles are seeds for a separately verified collection, never substitute posters.
    private val anchors=mapOf("fast and furious" to "The Fast and the Furious","james bond" to "Dr. No",
        "james bond 007" to "Dr. No","pirates of the caribbean" to "Pirates of the Caribbean: The Curse of the Black Pearl",
        "indiana jones" to "Raiders of the Lost Ark","harry potter" to "Harry Potter and the Philosopher's Stone",
        "captain america" to "Captain America: The First Avenger","fifty shades" to "Fifty Shades of Grey",
        "ocean s" to "Ocean's Eleven","texas chainsaw" to "The Texas Chain Saw Massacre")
    private val collectionNames=mapOf("james bond 007" to "james bond","texas chainsaw" to "texas chainsaw massacre",
        "avengers" to "the avengers","the wolverine" to "wolverine","twilight" to "the twilight saga")
    private val franchises=setOf("american pie","annabelle","bad boys","doctor strange","friday the 13th",
        "ghostbusters","grease","halloween","jeepers creepers","men in black","mission impossible",
        "mortal kombat","paranormal activity","pitch perfect","rambo","rocky","saw","scary movie","spy kids",
        "step up","the expendables","the hangover","the matrix","the wolverine","x men","bridget jones s diary",
        "back to the future","the godfather","iron man","rush hour","die hard")

    data class Hint(val name:String, val year:String?, val profile:Int?, val director:Boolean,
                    val franchise:String?, val film:Boolean)
    fun service(raw:String)=LiveDirectory.nameKey(raw.replace("+"," plus ")) in service

    fun parse(raw:String,year:String?,folderIsMovie:Boolean,folderIsShow:Boolean,explicit:Boolean):Hint? {
        val one=provider.containsMatchIn(raw)
        val body=raw.replaceFirst(provider,"").trim()
        val whole=LiveDirectory.nameKey(body.replace("+"," plus "))
        if (!explicit && (body.startsWith("##") || lineup.matches(whole) || whole in service ||
            one && whole !in joined && oneplayLineup.matches(whole))) return null
        val date=dates.matchEntire(body)?.takeIf { year==null && it.groupValues[1].any(Char::isLetter) }
        val stamp=year ?: date?.groupValues?.get(2)
        val base=date?.groupValues?.get(1) ?: body
        val key=LiveDirectory.nameKey(base)
        val name=(if (one) joined[key] else null) ?: aliases[key] ?: base
        val canonical=LiveDirectory.nameKey(name)
        val person=people[canonical].takeIf { stamp==null && !explicit }
        val movie=one && raw.contains(Regex("""(?i)oneplay\s*[-–]"""))
        val franchise=if (explicit || stamp!=null || person!=null) null else when {
            canonical in anchors -> collectionNames[canonical] ?: canonical
            movie || canonical in franchises && (!folderIsShow || folderIsMovie) -> collectionNames[canonical] ?: canonical
            else -> null
        }
        return Hint(if (franchise!=null) anchors[canonical] ?: name else name,stamp,person,
            canonical in directors,franchise,movie || franchise!=null || canonical=="bridget jones s diary")
    }

    fun brand(title:String):String? {
        val text=LiveDirectory.nameKey(title.replace("+"," plus ")).removePrefix("oneplay ")
        val key=listOf("netflix","disney plus","discovery plus","hbo max","hbo","hulu","showtime",
            "prime video","amc plus","tubi").firstOrNull { text==it || text.startsWith("$it ") }
        return key?.let { CatalogueBrands.find(it)?.image }
    }
}
