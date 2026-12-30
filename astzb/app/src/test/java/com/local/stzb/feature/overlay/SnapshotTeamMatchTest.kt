package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A team taken from battle reports may only be shown for an army whose troop kinds it reproduces.
 *
 * Battle reports carry no 兵种, so it comes from `herocfg.json`; before this check existed a 步弓步 scout
 * was shown wearing the player's 骑骑骑 main team (马岱/马谡/马腾) behind a ≈.
 */
class SnapshotTeamMatchTest {
    @Test
    fun theTroopCountsMustAgreeRegardlessOfTupleOrder() {
        assertTrue(snapshotTeamMatches(listOf(1, 2, 2), listOf(1, 2, 2)))
        assertFalse(snapshotTeamMatches(listOf(1, 2, 2), listOf(3, 3, 3)))
        assertTrue(snapshotTeamMatches(listOf(2, 1, 2), listOf(1, 2, 2)))
    }

    @Test
    fun theHeroCountMustAgree() {
        // 斯巴达 2 将 vs a three-hero main team.
        assertFalse(snapshotTeamMatches(listOf(3, 3), listOf(3, 3, 3)))
    }

    @Test
    fun anUnresolvedHeroMeansCannotVerifyNotAPass() {
        // 0 = herocfg has no 兵种 for that id, so nothing may be claimed about the row.
        assertFalse(snapshotTeamMatches(listOf(1, 2, 2), listOf(1, 0, 2)))
    }

    @Test
    fun anArmyWithNoKnownTroopsShowsNothing() {
        assertFalse(snapshotTeamMatches(emptyList(), listOf(1, 2, 2)))
        assertFalse(snapshotTeamMatches(emptyList(), emptyList()))
    }

    /**
     * The snapshot used to answer with the player's "best team" only, so a two-hero 斯巴达 could never be
     * identified even when the player's two-hero team was right there in his battle history.
     */
    @Test
    fun theTwoHeroTeamIsFoundAmongTheThreeHeroOnes() {
        val main = "主队" to listOf(3, 3, 3)
        val scout = "斯巴达" to listOf(2, 2)
        val picked = pickSnapshotTeam(
            teams = listOf(main, scout),
            packetTroops = listOf(2, 2),
            troopsOf = { it.second },
            scoreOf = { it.first.length },
        )
        assertEquals("斯巴达", picked?.first)
    }

    @Test
    fun theMostPlayedFitWinsAmongEquallyValidTeams() {
        val rare = "少见" to (listOf(2, 2) to 1)
        val common = "常见" to (listOf(2, 2) to 9)
        val picked = pickSnapshotTeam(
            teams = listOf(rare, common),
            packetTroops = listOf(2, 2),
            troopsOf = { it.second.first },
            scoreOf = { it.second.second },
        )
        assertEquals("常见", picked?.first)
    }

    @Test
    fun noStoredTeamFitsMeansNoLineup() {
        val picked = pickSnapshotTeam(
            teams = listOf("主队" to listOf(3, 3, 3)),
            packetTroops = listOf(2, 2),
            troopsOf = { it.second },
            scoreOf = { it.first.length },
        )
        assertEquals(null, picked)
    }
}
