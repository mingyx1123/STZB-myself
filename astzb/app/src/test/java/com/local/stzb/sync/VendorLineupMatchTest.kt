package com.local.stzb.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

/**
 * The overlay shows a lineup only when the packet's troop kinds **and hero count** agree with it.
 *
 * Every name here is from a real capture. `-1,-1` in `army_hero_type` marks an empty hero slot: a
 * two-hero 斯巴达 sends `3,3;3,3;-1,-1;` and used to be shown wearing the player's three-hero main
 * lineup (chips 骑骑骑 beside 马岱/马谡/马腾).
 */
class VendorLineupMatchTest {
    private fun hero(name: String, troop: Int, slot: String = "main") =
        VendorHero(slot = slot, id = 0, name = name, level = 40, red = 0, troop = troop,
            country = "汉", tactic = "", treasure = "")

    private fun team(vararg troops: Int, exchange: Double = 1.0) = VendorTeam(
        heroes = troops.mapIndexed { index, troop ->
            hero("武将$index", troop, listOf("main", "middle", "front").getOrElse(index) { "front" })
        },
        red = 0, completeness = "", tacticLevel = 0.0, battles = 10, kills = 1, losses = 1, merit = 0,
        exchange = exchange, lastSeen = 0,
    )

    private fun player(name: String, vararg teams: VendorTeam) {
        VendorLineupCache.replace(
            VendorLineups(
                server = "X6271",
                teamCount = teams.size,
                fetchedAt = 0,
                players = listOf(VendorPlayer(name = name, alliance = "", teams = teams.toList())),
            ),
        )
    }

    @Before
    fun reset() {
        VendorLineupCache.replace(VendorLineups("", 0, 0, emptyList()))
    }

    @Test
    fun aTwoHeroScoutNeverWearsAThreeHeroMainLineup() {
        // 斯巴达: packet 骑骑(空), the only stored lineup is 马岱/马谡/马腾 = 骑骑骑.
        player("本人", team(3, 3, 3))
        assertNull(VendorLineupCache.teamFor("本人", listOf(3, 3, 0)))
        assertNull(VendorLineupCache.teamFor("本人", listOf(3, 3)))
    }

    @Test
    fun aTeamWhoseTroopsContradictThePacketIsNotShown() {
        // 李牧乄: the packet says 骑骑骑, the only stored team is 大乔/黄月英/乐进 = 步步步.
        player("李牧乄", team(2, 2, 2))
        assertNull(VendorLineupCache.teamFor("李牧乄", listOf(3, 3, 3)))
    }

    @Test
    fun theEmptyTrailingSlotIsIgnoredWhenBothSidesHaveThreeHeroes() {
        player("某人", team(2, 2, 2))
        // A three-hero army always sends three filled groups; the zeros only ever come from an empty slot.
        assertEquals(listOf(2, 2, 2), VendorLineupCache.teamFor("某人", listOf(2, 2, 2))?.slots)
    }

    @Test
    fun theOrderOfTheTroopKindsDoesNotMatter() {
        player("某人", team(2, 3, 1))
        assertEquals(listOf(2, 3, 1), VendorLineupCache.teamFor("某人", listOf(2, 1, 3))?.slots)
    }

    @Test
    fun twoArmiesOfOnePlayerNeverShareOneTeam() {
        val first = team(2, 2, 2, exchange = 3.0)
        val second = team(3, 3, 3, exchange = 1.0)
        player("同一人", first, second)
        val chosen = VendorLineupCache.teamFor("同一人", listOf(2, 2, 2))
        assertSame(first, chosen)
        assertSame(second, VendorLineupCache.teamFor("同一人", listOf(3, 3, 3), setOf(first)))
        assertNull(VendorLineupCache.teamFor("同一人", listOf(3, 3, 3), setOf(first, second)))
    }

    @Test
    fun theBestExchangeRatioWinsAmongTeamsThatFit() {
        val worse = team(2, 2, 2, exchange = 1.0)
        val better = team(2, 2, 2, exchange = 2.5)
        player("某人", worse, better)
        assertSame(better, VendorLineupCache.teamFor("某人", listOf(2, 2, 2)))
    }

    @Test
    fun aPacketWithNoFilledSlotMatchesNothing() {
        player("某人", team(2, 2, 2))
        assertNull(VendorLineupCache.teamFor("某人", listOf(0, 0, 0)))
        assertNull(VendorLineupCache.teamFor("某人", emptyList()))
    }

    @Test
    fun anUnknownPlayerIsSimplyMissing() {
        assertNull(VendorLineupCache.teamFor("查无此人", listOf(2, 2, 2)))
    }
}
