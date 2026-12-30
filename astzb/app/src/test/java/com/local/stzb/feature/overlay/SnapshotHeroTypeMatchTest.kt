package com.local.stzb.feature.overlay

import com.local.stzb.sync.SnapshotParser
import com.local.stzb.sync.SnapshotTeam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Team matching by order-independent troop counts from battle reports (same player only). */
class SnapshotHeroTypeMatchTest {


    private fun team(heroType: String, games: Int, red: Int = 5) = SnapshotTeam(
        heroes = emptyList(),
        skills = emptyList(),
        red = red,
        avgLevel = 45.0,
        games = games,
        win = games / 2,
        draw = 0,
        lose = games - games / 2,
        winRate = 50.0,
        isMain = true,
        heroType = heroType,
    )

    @Test
    fun anArmyKindStringConvertsToTheSameFormatAsTheServer() {
        // "2,2;2,2;2,2;" -> [2,2,2] -> "222"
        val kinds = "2,2;2,2;2,2;".troopSlots().takeWhile { it in 1..3 }.joinToString("")
        assertEquals("222", kinds)
    }

    @Test
    fun thePlayersOwnTeamWithThatKindIsFound() {
        val teams = listOf(team("223", 20), team("222", 5))
        assertEquals(5, matchSnapshotByHeroType(teams, "222")?.games)
        assertNull(matchSnapshotByHeroType(teams, "22"))
    }

    @Test
    fun theParserKeepsHeroTypesAndTwoHeroTeams() {
        val json = """
            {"ok":true,"generatedAt":1,"players":{"甲":{"union":"盟","lastSeen":2,"teams":[
              {"heroes":[{"id":1,"name":"A","level":45,"star":1},{"id":2,"name":"B","level":45,"star":1}],
               "skills":[["a"],["b"]],"red":2,"avgLevel":45,"games":3,"win":1,"draw":0,"lose":2,
               "winRate":33.3,"heroTypes":"22"},
              {"heroes":[{"id":1,"name":"A","level":45,"star":1},{"id":2,"name":"B","level":45,"star":1},
                         {"id":3,"name":"C","level":45,"star":1}],
               "skills":[["a"],["b"],["c"]],"red":3,"avgLevel":45,"games":9,"win":5,"draw":0,"lose":4,
               "winRate":55.6,"heroTypes":"223"}]}}}
        """.trimIndent()
        val (_, players) = SnapshotParser.parse(json)
        val teams = players.getValue("甲").teams
        assertEquals(2, teams.size)
        assertTrue(teams.any { it.heroType == "22" && it.heroes.size == 2 })
    }
}
