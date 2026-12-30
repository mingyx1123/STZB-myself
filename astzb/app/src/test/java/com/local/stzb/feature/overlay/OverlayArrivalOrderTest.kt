package com.local.stzb.feature.overlay

import com.example.myapplication.LocalTeamMove
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Engagement order on one tile, keyed on the army's ARRIVAL time rather than its 驻守时长.
 *
 * 2026-12-10 report: two armies on the same tile showed 43分 above 1时58分 in our panel while the game
 * listed them the other way round. Sorting by `resideSeconds` cannot produce that, so `resideTime` is
 * not the arrival stamp (it looks like the march's start). The rule the owner states is "后到先触敌",
 * which is arrival time, newest first for 驻守.
 */
class OverlayArrivalOrderTest {

    private val centre = 8171167
    private val now = System.currentTimeMillis() / 1000

    private fun move(teamId: Int, state: Int, arrivedSecondsAgo: Long, resideSecondsAgo: Long = -1) =
        LocalTeamMove(
            teamId = teamId,
            moveType = state,
            subjectId = teamId,
            ownerUid = teamId,
            ownerName = "player$teamId",
            ownerUnion = "union",
            fromWid = centre,
            toWid = centre,
            currentWid = centre,
            fromXy = "817,1167",
            toXy = "817,1167",
            currentXy = "817,1167",
            startTime = now - arrivedSecondsAgo,
            arriveTime = now - arrivedSecondsAgo,
            speed = 0,
            armyHeroType = "2,2;2,2;-1,-1;",
            resideWid = centre,
            // Deliberately the opposite ordering from the arrival time: the old code sorted on this.
            resideTime = now - if (resideSecondsAgo >= 0) resideSecondsAgo else 10L * arrivedSecondsAgo,
        )

    private fun store(moves: List<LocalTeamMove>): OverlayMonitorState {
        val store = OverlayTeamStore()
        store.setFilter("817,1167")
        return store.acceptMoves(moves, running = true)
    }

    @Test
    fun stationedPutsTheLatestArrivalFirst() {
        // Arrived 600 s ago (newer) vs 3600 s ago (older): the newer one engages first.
        val state = store(listOf(move(1, 6, 3600), move(2, 6, 600)))
        assertEquals(listOf(2, 1), state.stationed.map { it.teamId })
    }

    @Test
    fun theReportedPairIsOrderedByArrivalNotByDisplayedDuration() {
        // Mimics the screenshot: the army showing the LONGER 驻守 duration arrived EARLIER, so it must
        // come second even though its duration is bigger.
        val state = store(listOf(
            move(1, 6, arrivedSecondsAgo = 43 * 60, resideSecondsAgo = 43 * 60),
            move(2, 6, arrivedSecondsAgo = 118 * 60, resideSecondsAgo = 118 * 60),
        ))
        assertEquals(listOf(1, 2), state.stationed.map { it.teamId })
    }

    @Test
    fun standbyAndStayPutTheEarliestArrivalFirst() {
        val standby = store(listOf(move(1, 5, 600), move(2, 5, 3600)))
        assertEquals(listOf(2, 1), standby.standby.map { it.teamId })
        val stay = store(listOf(move(3, 25, 600), move(4, 25, 3600)))
        assertEquals(listOf(4, 3), stay.stay.map { it.teamId })
    }

    @Test
    fun anArmyWithoutAnArrivalStampSortsLast() {
        val state = store(listOf(move(1, 6, 600), move(2, 6, 0).copy(arriveTime = 0)))
        assertEquals(listOf(1, 2), state.stationed.map { it.teamId })
    }
}
