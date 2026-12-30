package com.local.stzb.feature.overlay

import com.example.myapplication.LocalBattleMonitorSnapshot
import com.example.myapplication.LocalBattleMonitorStore
import com.example.myapplication.LocalSubject
import com.local.stzb.diagnostics.OverlayFocus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The panel's army list for a tile comes from the map's own roster (slot 16), not only from army geometry.
 *
 * The complaint this encodes: after switching the centre to another tile, the coordinate and the building
 * line changed but the army list did not follow. The reference client answers "which armies are on this
 * tile" from slot 16 and synthesises an identity-only record (`Source:"garrison"`, `Limited:true`) for an
 * army whose full tuple it has not received yet; that is what makes the list follow the tile.
 */
class OverlayTileRosterTest {

    private val centre = 5000600
    private val now = System.currentTimeMillis() / 1000

    @Before
    fun reset() {
        OverlayFocus.clearTappedTile()
        LocalBattleMonitorStore.clear()
    }

    @After
    fun tearDown() {
        LocalBattleMonitorStore.clear()
    }

    private fun publishWithRoster(): OverlayMonitorState {
        LocalBattleMonitorStore.update(
            LocalBattleMonitorSnapshot(
                teamIds = emptyList(),
                moves = emptyList(),
                subjects = listOf(LocalSubject(id = 10002, name = "铁柱", displayId = 0, forceId = 0, unionName = "", blockIndex = 1)),
                mapStates = emptyList(),
                marker = 1,
                rawLength = 34,
                tileArmies = mapOf(centre to mapOf(9001 to 10002L)),
            ),
            "5026",
        )
        val store = OverlayTeamStore()
        store.setFilter("500,600")
        return store.acceptMoves(emptyList(), running = true)
    }

    @Test
    fun anArmyTheRosterListsIsShownEvenWithoutItsTuple() {
        val state = publishWithRoster()
        assertEquals(listOf(9001), state.stationed.map { it.teamId })
        assertEquals("铁柱", state.stationed.single().playerName)
        assertEquals("驻守", state.stationed.single().stateText)
    }

    @Test
    fun theRosterOnlyAppliesToItsOwnTile() {
        publishWithRoster()
        val store = OverlayTeamStore()
        store.setFilter("500,601")
        val state = store.acceptMoves(emptyList(), running = true)
        assertTrue(state.stationed.isEmpty())
    }
}
