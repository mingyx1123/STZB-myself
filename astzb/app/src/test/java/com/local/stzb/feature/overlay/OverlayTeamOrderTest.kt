package com.local.stzb.feature.overlay

import com.example.myapplication.LocalTeamMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which armies land in which list.
 *
 *   来袭 — enemy, on the road, destination = centre, and not a 调动/返程
 *   驻守 — holders of the tile (state 6 and friends), newest arrival FIRST
 *   停留 — state 25 with stayWid set, centre cell only, longer-standing FIRST
 *   待命 — state 5, centre cell only, longer-standing FIRST
 *   调动 — state 4 is a march to another own tile; it must NOT count as a 3x3 defender
 *
 * State names come from the reference client's table, with 5 = 待命 and 6 = 驻守 taken from our own field check
 * (2026-12-10, tile 546,371).
 */
class OverlayTeamOrderTest {
    private val centre = 8221167
    private val now = System.currentTimeMillis() / 1000

    private fun move(
        teamId: Int,
        state: Int,
        wid: Int = centre,
        arrivedSecondsAgo: Long = 0,
        stayWid: Int = 0,
        heroType: String = "2,2;2,2;2,2;",
    ): LocalTeamMove = LocalTeamMove(
        teamId = teamId,
        moveType = state,
        subjectId = 1,
        ownerUid = 1,
        ownerName = "某人",
        ownerUnion = "",
        fromWid = wid,
        toWid = wid,
        currentWid = wid,
        fromXy = "822,1167",
        toXy = "822,1167",
        currentXy = "822,1167",
        startTime = now - arrivedSecondsAgo - 60,
        arriveTime = now - arrivedSecondsAgo,
        speed = 0,
        stayWid = stayWid,
        resideTime = now - arrivedSecondsAgo,
        armyHeroType = heroType,
    )

    /**
     * The panel only has a centre when the player gave it one 鈥?there is deliberately no viewport fallback 鈥?
     * so these tests type the coordinate of the tile they are looking at. `OverlayFocus` is a process-wide
     * object, so a tap left behind by another test is cleared first: it would otherwise beat the typed
     * coordinate and empty every list.
     */
    private fun store(moves: List<LocalTeamMove>): OverlayMonitorState {
        com.local.stzb.diagnostics.OverlayFocus.clearTappedTile()
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        return store.acceptMoves(moves, running = true)
    }

    @Test
    fun standbyListsTheLongestStandingFirst() {
        val state = store(listOf(move(1, 5, arrivedSecondsAgo = 600), move(2, 5, arrivedSecondsAgo = 3600)))
        assertEquals(listOf(2, 1), state.standby.map { it.teamId })
        assertTrue(state.stationed.isEmpty())
    }

    @Test
    fun stayListsTheLongestStandingFirst() {
        val state = store(listOf(
            move(1, 25, arrivedSecondsAgo = 600, stayWid = centre),
            move(2, 25, arrivedSecondsAgo = 3600, stayWid = centre),
        ))
        assertEquals(listOf(2, 1), state.stay.map { it.teamId })
        assertTrue(state.stationed.isEmpty())
        assertTrue(state.standby.isEmpty())
    }

    @Test
    fun stationedListsTheNewestArrivalFirst() {
        val state = store(listOf(move(1, 6, arrivedSecondsAgo = 600), move(2, 6, arrivedSecondsAgo = 3600)))
        assertEquals(listOf(1, 2), state.stationed.map { it.teamId })
    }

    @Test
    fun aTransferIsNotAThreeByThreeDefender() {
        // State 4 arrived long ago, which used to make the geometry test call it stationary.
        val state = store(listOf(move(9, 4, arrivedSecondsAgo = 3600)))
        assertTrue("调动 must leave the 驻守 list", state.stationed.isEmpty())
        assertTrue(state.standby.isEmpty())
        assertTrue(state.stay.isEmpty())
        assertEquals(listOf(9), state.teams.map { it.teamId })
    }

    @Test
    fun standbyOnlyCountsOnTheCentreCell() {
        val neighbour = 8201162
        val state = store(listOf(
            move(1, 5, wid = centre),
            move(2, 5, wid = neighbour, arrivedSecondsAgo = 3600),
        ))
        assertEquals(listOf(1), state.standby.map { it.teamId })
    }

    @Test
    fun troopsAreOnePerHeroAndNeverMoreThanThree() {
        val state = store(listOf(move(1, 5, heroType = "2,2;3,3;1,1;2,2;")))
        assertEquals(listOf(2, 3, 1), state.standby.single().troops)
    }

    @Test
    fun theResidentDurationIsATimeSpanNotAnEpoch() {
        val state = store(listOf(move(1, 6, arrivedSecondsAgo = 90)))
        assertEquals(90L, state.stationed.single().resideSeconds)
    }
}
