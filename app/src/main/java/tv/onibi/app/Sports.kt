package tv.onibi.app

import java.text.Normalizer

internal enum class Sport(val label: String) {
    MINE("My Sports"), NFL("NFL"), NBA("NBA"), MLB("MLB"), UFC("UFC"), BOXING("Boxing"),
    TOP_FIVE("Top 5"), EUROPE("European competitions"), INTERNATIONAL("International games"),
    F1("Formula 1"), OTHER_COMBAT("Other combat sports"),
    ENGLAND("Premier League"), SPAIN("La Liga"), GERMANY("Bundesliga"), ITALY("Serie A"), FRANCE("Ligue 1");

    val league get() = this in listOf(ENGLAND, SPAIN, GERMANY, ITALY, FRANCE)
}

internal object Sports {
    private val marks = Regex("\\p{M}+")
    private val punctuation = Regex("[^a-z0-9]+")
    fun normalize(value: String): String = Normalizer.normalize(value.take(500), Normalizer.Form.NFD)
        .replace(marks, "").lowercase().replace(punctuation, " ").trim()

    private fun rule(pattern: String) = Regex("""\b(?:$pattern)\b""")
    private val replay = rule("highlights?|replay|repeat|classic|recap|review|documentary|resumen|repeticion|diferido|rediffusion|wiederholung|compacto|previa|pre game|post game|countdown|weigh in|press conference|pesaje")
    private val junior = rule("u ?(?:1[5-9]|2[013])|youth|academy|sub ?(?:1[5-9]|2[013])")
    private val otherTeam = rule("women s?|women|femenin[ao]|femeni|frauen|castilla|legends|veteranos|liverpool (?:fc )?(?:montevideo|uruguay)|columbia university")
    private val club = rule("liverpool|l f c|lfc|49 ?ers|forty ?niners|niners|sf 49|san francisco 49|red ?sox|bo ?sox|boston red socks|lakers|real ?madrid|r madrid|real mad|r madrid cf|rmcf|r m cf|atletico nacional|athletico nacional|atl nacional medellin|atl nacional|atl nal|at nacional|a nacional|atletico nal|nacional de medellin|borussia dortmund|borusia dortmund|borussia dortmund 09|b dortmund|bor dortmund|dortmund|b v b|bvb(?: ?09)?")
    private val colombia = rule("colombia|seleccion colombiana|los cafeteros|seleccion de colombia")
    private val alternateColombia = rule("columbia|colombien|colombie|kolumbien|colombia nt")
    private val fixture = rule("v|vs|versus|contra|at|gegen|x")
    private val abbreviations = rule("liv|rma|atn|lal|sfo|col")
    private val countries = rule("argentina|brasil|brazil|ecuador|peru|venezuela|paraguay|bolivia|chile|uruguay|mexico|england|inglaterra|france|francia|germany|alemania|italy|italia|spain|espana|portugal|netherlands|paises bajos|holland|usa|ee uu|estados unidos|canada|japan|japon|croatia|belgium|scotland|wales|switzerland|morocco|senegal|south korea|australia|denmark|norway|sweden|poland|turkey|nigeria|ghana|costa rica|panama|honduras|jamaica|colombia")
    private val nfl = rule("n ?f ?l|national football league|super ?bowl|monday night football|sunday night football|thursday night football|49 ?ers|chiefs|packers|patriots|seahawks|buccaneers|ravens|steelers|bengals|vikings|cowboys|broncos|dolphins|eagles|raiders|commanders|chargers|saints|falcons|colts|jaguars|texans|titans|panthers|cardinals|bills|browns|jets|rams|lions|bears|giants")
    private val nba = rule("n ?b ?a|national basketball association|lakers|celtics|warriors|knicks|clippers|cavaliers|cavs|76ers|sixers|mavericks|mavs|timberwolves|nuggets|bucks|raptors|grizzlies|pacers|pistons|trail blazers|pelicans|rockets|nets|bulls|suns|thunder|wizards|hornets|hawks|miami heat|utah jazz|orlando magic|sacramento kings|san antonio spurs")
    private val mlb = rule("m ?l ?b|major league baseball|grandes ligas|world series|red ?sox|bo ?sox|boston red socks|yankees|dodgers|mets|padres|phillies|braves|astros|orioles|mariners|cubs|white sox|blue jays|reds|pirates|diamondbacks|brewers|rays|rockies|guardians|marlins|royals|angels|athletics|twins|nationals|texas rangers|detroit tigers|san francisco giants|st louis cardinals")
    private val ufc = rule("u ?f ?c(?: ?[0-9]+)?|ultimate fighting championship|ufc fight night")
    private val boxing = rule("boxing|boxeo|boxe anglaise|boxe|boxen|pugilismo|top rank|matchroom|premier boxing champions|golden boy promotions|wbc|wba|wbo|ibf")
    private val other = rule("mma|mixed martial arts|artes marciales mixtas|kickboxing|muay thai|one championship|one fight night|pfl|bellator|glory [0-9]+|bkfc|rizin")
    private val headline = rule("world (?:title|championship)|titulo mundial|campeonato mundial|world heavyweight|world welterweight|world middleweight|undisputed|unification|main event|pelea estelar|pay per view|ppv|title (?:fight|bout)|championship bout|heavyweight championship|world title fight|title match|canelo|fury|usyk|inoue|crawford|anthony joshua|benavidez")
    private val numbered = rule("u ?f ?c ?[0-9]{2,3}|one championship [0-9]{2,3}|glory [0-9]{2,3}")
    private val fighterPair = rule("canelo|saul alvarez|tyson fury|oleksandr usyk|naoya inoue|terence crawford|anthony joshua|dmitry bivol|david benavidez|artur beterbiev")
    private val f1 = rule("f ?1|formula ?(?:one|1|uno|eins|un|um)")
    private val europe = rule("champions league|liga de campeones|liga de europa|europa conference|copa de campeones|liga dos campeoes|europa league|conference league|uefa super cup|supercopa de europa|ucl|uel|uecl|ligue des champions|champions ligue")
    private val nonEuropean = rule("afc|caf|concacaf|ofc|asian champions")
    private val international = rule("world cup|copa (?:del mundo|america|oro)|mundial de futbol|mundial 20[0-9]{2}|euro ?20[0-9]{2}|eurocopa|nations league|liga de naciones|international (?:friendly|friendlies|football)|amistoso internacional|eliminatorias|conmebol qualifiers|afcon|africa cup of nations|copa africana de naciones|asian cup|gold cup|fifa qualifiers|wm qualifikation")
    private val nonNational = rule("club world cup|mundial de clubes|rugby|cricket|futsal|basketball|baseball|hockey|esports|fiba|ski")
    private val leagues = mapOf(
        Sport.ENGLAND to rule("premier league|premiership inglesa|epl|liga inglesa"),
        Sport.SPAIN to rule("la ?liga|liga espanola|primera division de espana"),
        Sport.GERMANY to rule("bundesliga|liga alemana"),
        Sport.ITALY to rule("serie ?a|calcio italiano|liga italiana"),
        Sport.FRANCE to rule("ligue ?1|ligue un|liga francesa")
    )
    private val wrongLeague = rule("2 bundesliga|bundesliga 2|la liga 2|laliga 2|laliga hypermotion|austrian|austria|brasileirao|brasileiro|brazilian|ecuador|colombia|scottish|indian|saudi|russian|ukrainian|canadian|south african|women s super league|premier league darts")
    private val baseball = rule("mlb|baseball|beisbol|grandes ligas")
    private val basketball = rule("nba|euroleague|baloncesto|basketball|basquetbol")
    private val football = rule("nfl|american football|futbol americano")

    fun exhibition(title: String): Boolean = normalize(title).let {
        replay.containsMatchIn(it) || junior.containsMatchIn(it) || otherTeam.containsMatchIn(it)
    }

    fun categories(title: String): Set<Sport> {
        val s = normalize(title)
        if (replay.containsMatchIn(s)) return emptySet()
        fun has(pattern: Regex) = pattern.containsMatchIn(s)
        val game = has(fixture) || title.contains(" - ") || title.contains(" – ") || '@' in title
        val result = mutableSetOf<Sport>()
        val colombianSide = has(colombia) || (game && has(alternateColombia) && has(countries))
        val national = !has(boxing) && !has(ufc) && !has(other) && !has(f1) && !has(nonNational) && !has(domestic) && (has(international) || has(colCode) ||
            (game && (countries.findAll(s).take(2).count() == 2 || colombianSide)))
        if (national) result.add(Sport.INTERNATIONAL)
        if (has(europe) && !has(nonEuropean) && !has(nonNational)) result.add(Sport.EUROPE)
        if (!has(wrongLeague) && !has(nonNational) && Sport.EUROPE !in result && !national) {
            leagues.forEach { (league, pattern) -> if (has(pattern)) {
                result.add(league)
                result.add(Sport.TOP_FIVE)
            } }
        }
        if (has(football) || has(ruleNflEvent) || (has(nfl) && !has(mlbContext) && !has(baseball) && !has(basketball) && game)) result.add(Sport.NFL)
        if (has(nba) && !has(baseball) && !has(football) && (game || has(basketball))) result.add(Sport.NBA)
        if (has(baseball) || has(ruleMlbEvent) || (has(mlb) && !has(nflContext) && !has(football) && game)) result.add(Sport.MLB)
        if (has(ufc)) result.add(Sport.UFC)
        val boxingCard = has(boxing) || (game && has(fighterPair) && !has(ufc) && !has(other))
        if (boxingCard) result.add(Sport.BOXING)
        if (has(other) && !has(ufc)) result.add(Sport.OTHER_COMBAT)
        if (has(f1)) result.add(Sport.F1)
        val major = has(numbered) || ((has(ufc) || boxingCard || has(other)) && (has(headline) || has(fighterPair)))
        val team = has(club) || (colombianSide && !has(nonNational) && !has(domestic)) ||
            (has(teamCode) && game) ||
            (game && has(abbreviations) && (national || has(football) || has(basketball) ||
                Sport.TOP_FIVE in result || Sport.EUROPE in result || has(colCode)))
        if (major || has(f1) || (team && !has(otherTeam) && !has(junior))) result.add(Sport.MINE)
        return result
    }

    private val domestic = rule("liga bet ?play|primera a|liga colombia|colombia liga|copa colombia|liga colombiana|colombia primera|torneo betplay")
    private val mlbContext = rule("san francisco giants|sf giants|st louis cardinals|arizona diamondbacks|red ?sox|yankees|dodgers|cubs")
    private val nflContext = rule("new york giants|ny giants|arizona cardinals|49 ?ers|cowboys|jets|eagles")
    private val teamCode = rule("lal (?:vs?|at) (?:bos|gsw|den|lac|mia|nyk|dal|phx)|(?:bos|gsw|den|lac|mia|nyk|dal|phx) (?:vs?|at) lal|(?:rma|liv|atn|bvb) (?:vs?|x) [a-z]{3}|[a-z]{3} (?:vs?|x) (?:rma|liv|atn|bvb)")
    private val ruleNflEvent = rule("super ?bowl|national football league|(?:monday|thursday|sunday) night football")
    private val ruleMlbEvent = rule("major league baseball|world series")
    private val colCode = rule("col (?:v|vs|x) (?:arg|bra|ecu|ven|per|uru|par|bol|chi|mex|usa)|(?:arg|bra|ecu|ven|per|uru|par|bol|chi|mex|usa) (?:v|vs|x) col")
}
