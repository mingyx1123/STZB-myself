package com.local.stzb.feature.overlay

import com.example.myapplication.LocalBattleMonitorSnapshot
import com.example.myapplication.LocalBattleMonitorStore
import com.example.myapplication.LocalSubject
import com.example.myapplication.LocalTeamMove
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * "Which tile is this army on" — the reference client's `armyStationaryWid`, ported verbatim.
 *
 * Before this we asked the panel `currentWid + toWid`, which is why a garrison whose tuple still carried
 * an old march destination stayed on the tile the player had already left. The map's slot-16 roster
 * (`garrisonWid`) now sits right after `toWid`, exactly where the reference puts `GarrisonWid`.
 */
class OverlayPositionWidTest {

    private fun team(
        state: Int,
        toWid: Int = 0,
        currentWid: Int = 0,
        resideWid: Int = 0,
        stayWid: Int = 0,
        garrisonWid: Int = 0,
    ) = OverlayTeam(
        teamId = 1,
        playerName = "某人",
        stateText = armyStateName(state),
        heroes = emptyList(),
        destination = "",
        arrivalAt = null,
        updatedAt = 0,
        winRate = null,
        stateCode = state,
        toWid = toWid,
        currentWid = currentWid,
        resideWid = resideWid,
        stayWid = stayWid,
        garrisonWid = garrisonWid,
    )

    @Test
    fun aStayingArmyBelongsToItsStayCell() {
        // 停留: toWid may still point at the tile it was marching to; stayWid is where it stopped.
        assertEquals(5020600, team(25, toWid = 5000600, stayWid = 5020600).positionWid())
    }

    @Test
    fun aStationaryArmyPrefersItsDestination() {
        assertEquals(5000600, team(6, toWid = 5000600, garrisonWid = 5010600).positionWid())
    }

    @Test
    fun theMapRosterPlacesAnArmyWhoseTupleHasNoDestination() {
        assertEquals(5010600, team(6, garrisonWid = 5010600).positionWid())
    }

    @Test
    fun residentCellIsTheFallbackWhenNothingElseIsKnown() {
        assertEquals(5030600, team(6, resideWid = 5030600).positionWid())
        assertEquals(5040600, team(6, currentWid = 5040600).positionWid())
    }

    /**
     * The regression behind "坐标和建筑切过去了，部队信息没跟上": the army tuple still says `toWid = 旧格`,
     * the map roster says it is standing on the new tile, and the panel has to follow the roster.
     */
    @Test
    fun aMovedGarrisonFollowsTheRosterNotItsStaleTuple() {
        val oldTile = 5000600
        val newTile = 5000700
        LocalBattleMonitorStore.update(
            LocalBattleMonitorSnapshot(
                teamIds = listOf(9),
                moves = listOf(
                    LocalTeamMove(
                        teamId = 9,
                        moveType = 6,
                        subjectId = 10002,
                        ownerUid = 10002,
                        ownerName = "铁柱",
                        ownerUnion = "",
                        fromWid = oldTile,
                        toWid = oldTile,
                        currentWid = oldTile,
                        fromXy = "500,600",
                        toXy = "500,600",
                        currentXy = "500,600",
                        startTime = 0,
                        arriveTime = 0,
                        speed = 0,
                    ),
                ),
                subjects = listOf(
                    LocalSubject(id = 10002, name = "铁柱", displayId = 0, forceId = 0, unionName = "", blockIndex = 1),
                ),
                mapStates = emptyList(),
                marker = 1,
                rawLength = 34,
                tileArmies = mapOf(newTile to mapOf(9 to 10002L)),
            ),
            "5026",
        )
        val store = OverlayTeamStore()
        store.setFilter("500,700")
        val state = store.acceptMoves(emptyList(), running = true)
        assertEquals(listOf(9), state.stationed.map { it.teamId })
        // And the old tile no longer lists it.
        val old = OverlayTeamStore()
        old.setFilter("500,600")
        assertEquals(emptyList<Int>(), old.acceptMoves(emptyList(), running = true).stationed.map { it.teamId })
    }

    @Before
    fun reset() {
        com.local.stzb.diagnostics.OverlayFocus.clearTappedTile()
        LocalBattleMonitorStore.clear()
    }

    @After
    fun tearDown() {
        LocalBattleMonitorStore.clear()
    }
}
