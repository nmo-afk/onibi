package tv.onibi.app

import org.junit.Assert.*
import org.junit.Test

class SportsTest {
    private fun check(title: String, vararg expected: Sport) {
        val found = Sports.categories(title)
        assertEquals(title, expected.toSet(), found)
    }

    @Test fun followsTeamsWithAccentsShortNamesAndRegionalSpelling() {
        check("LaLiga EA Sports · R. Madrid v Sevilla", Sport.MINE, Sport.SPAIN, Sport.TOP_FIVE)
        check("BUNDESLIGA: B.V.B. Dortmund – Bayern München", Sport.MINE, Sport.GERMANY, Sport.TOP_FIVE)
        check("BVB 09 vs Mainz", Sport.MINE)
        check("Liverpool v Arsenal | EPL", Sport.MINE, Sport.ENGLAND, Sport.TOP_FIVE)
        check("UCL • RMA vs LIV", Sport.MINE, Sport.EUROPE)
        check("Liga BetPlay: ATLÉTICO NACIONAL vs Millonarios", Sport.MINE)
        check("Atl. Nacional - Medellín", Sport.MINE)
        check("Boston RedSox @ NY Yankees", Sport.MINE, Sport.MLB)
        check("MLB - Boston Red Sox at San Francisco Giants", Sport.MINE, Sport.MLB)
        check("NBA: L.A. Lakers vs Boston Celtics", Sport.MINE, Sport.NBA)
        check("NBA: LAL v BOS", Sport.MINE, Sport.NBA)
        check("NFL: 49ers @ New York Giants", Sport.MINE, Sport.NFL)
        check("Fórmula 1 · Gran Premio de España", Sport.MINE, Sport.F1)
    }

    @Test fun classifiesInternationalFootballAndAvoidsDomesticFalsePositives() {
        check("Selección Colombia vs Perú", Sport.MINE, Sport.INTERNATIONAL)
        check("COL v ARG", Sport.MINE, Sport.INTERNATIONAL)
        check("Columbia v Argentina", Sport.MINE, Sport.INTERNATIONAL)
        check("England v Spain", Sport.INTERNATIONAL)
        check("UEFA Nations League", Sport.INTERNATIONAL)
        check("Colombia Primera A - Junior vs Tolima")
        check("Columbia University vs Yale")
        check("FIFA Club World Cup")
        check("Liverpool Women v Chelsea")
        check("Red Sox Highlights")
    }

    @Test fun distinguishesMajorFightsFromOtherCards() {
        check("UFC 312: Main Card", Sport.MINE, Sport.UFC)
        check("UFC Fight Night", Sport.UFC)
        check("Boxeo: Campeonato Mundial", Sport.MINE, Sport.BOXING)
        check("Canelo vs Smith", Sport.MINE, Sport.BOXING)
        check("Boxing: Top Rank", Sport.BOXING)
        check("PFL MMA Main Event", Sport.OTHER_COMBAT, Sport.MINE)
        check("UFC 312 Weigh-In")
        check("Repetición UFC 312")
    }

    @Test fun sortsCompetitionsByLeague() {
        check("Ligue 1 - PSG v Marseille", Sport.FRANCE, Sport.TOP_FIVE)
        check("Serie A - Roma vs Inter", Sport.ITALY, Sport.TOP_FIVE)
        check("2. Bundesliga")
        check("Europa League", Sport.EUROPE)
        check("UEFA Conference League", Sport.EUROPE)
        check("AFC Champions League")
        check("Euro 2028", Sport.INTERNATIONAL)
    }

    @Test fun combinesAccentVariantsWithoutCollapsingSeparateKickoffs() {
        val a = XtreamChannel("1", "First", null)
        val b = XtreamChannel("2", "Second", null)
        val p = XtreamProgramme("Atlético Nacional vs Junior", 1000, 1900)
        val rows = mapOf(a to listOf(p), b to listOf(p.copy(title = "Atletico Nacional vs Junior"), p.copy(start = 1200)))
        val games = GuideWindow.sports(rows, 900)
        assertEquals(2, games.size)
        assertEquals(2, games.first().channels.size)
        assertEquals("2 feeds", games.first().feedLabel)
        assertEquals("1 feed", games.last().feedLabel)
        assertTrue(GuideWindow.sports(rows, 900, Sport.NFL).isEmpty())
    }
}
