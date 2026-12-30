package com.local.stzb.feature.overlay

import com.local.stzb.diagnostics.OverlayFocus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Which tile the panel is on, when the user both typed a coordinate and tapped a tile in the game.
 *
 * Two bugs are pinned here:
 *
 *  1. After typing a coordinate, tapping another tile did nothing — the typed coordinate had permanent
 *     priority, so the panel kept describing a tile the user had left.
 *  2. The first fix then lost the typed coordinate instead: the client re-sends `21 [row,col]` for the tile
 *     that is already selected (returning to the game, refreshing the cell panel), and counting those re-sends
 *     as taps meant a pasted coordinate was dropped a second after pasting. A tap only counts as an action
 *     when the selected tile *changes*.
 */
class OverlayCentrePriorityTest {

    private val typed = 8221167
    private val tapped = 8201168
    private val now = System.currentTimeMillis() / 1000

    @Before
    fun resetFocus() {
        OverlayFocus.clearTappedTile()
    }

    @After
    fun clearFocus() {
        OverlayFocus.clearTappedTile()
    }

    /** What the parser does for an uplink `21 [row,col]`: the tile the game has open. */
    private fun tileSelected(row: Int, col: Int, atSeconds: Long) {
        OverlayFocus.rememberTappedTile("[$row,$col]", nowSeconds = atSeconds)
    }

    @Test
    fun aTypedCoordinateBeatsAnOlderTap() {
        tileSelected(820, 1168, now - 600)
        val store = OverlayTeamStore()
        val state = store.setFilter("822,1167")
        assertEquals("822,1167", state.viewCenterXy)
        assertEquals("指定格", state.viewCenterLabel)
        assertEquals("822,1167", state.filterText)
    }

    @Test
    fun aTapOnAnotherTileMovesTheCentreAndClearsTheCoordinate() {
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        // The player opens a different tile in the game, later than the paste.
        tileSelected(820, 1168, now + 5)
        val state = store.acceptMoves(emptyList(), running = true)
        assertEquals("820,1168", state.viewCenterXy)
        assertEquals("点选格", state.viewCenterLabel)
        assertEquals("", state.filterText)
        assertTrue(state.hasCentre)
    }

    /**
     * The regression from 2.9.2: the game re-sends `21` for the tile it already has selected (同一格), e.g.
     * when it regains focus after the overlay's keyboard closed. That must not count as "the player tapped
     * somewhere else" — the pasted coordinate has to stay.
     */
    @Test
    fun aResent21ForTheSameTileDoesNotStealTheTypedCoordinate() {
        tileSelected(820, 1168, now - 30)
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        assertEquals("822,1167", store.state.value.viewCenterXy)

        // Same tile, again, after the paste.
        tileSelected(820, 1168, now + 5)
        val state = store.acceptMoves(emptyList(), running = true)
        assertEquals("822,1167", state.viewCenterXy)
        assertEquals("822,1167", state.filterText)
    }

    @Test
    fun partialTextIsANameFilterAndDoesNotStealTheCentre() {
        tileSelected(820, 1168, now)
        val store = OverlayTeamStore()
        // Still typing a coordinate: "82" is not a place, so the tapped tile stays the centre and the
        // text must survive for the next keystroke.
        val state = store.setFilter("82")
        assertEquals("82", state.filterText)
        assertEquals("820,1168", state.viewCenterXy)
    }

    @Test
    fun aTapThatChangesTheTileStillWinsAfterAPaste() {
        // Paste, then genuinely tap a third tile: the centre follows, and the stale coordinate goes away.
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        tileSelected(820, 1168, now + 2)
        store.acceptMoves(emptyList(), running = true)
        tileSelected(819, 1167, now + 6)
        val state = store.acceptMoves(emptyList(), running = true)
        assertEquals("819,1167", state.viewCenterXy)
    }
    /** Closing the search box ("完成") must not throw the typed/pasted centre away. */
    @Test
    fun closingTheSearchBoxKeepsTheTypedCentre() {
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        val state = store.clearFilter()
        assertEquals("822,1167", state.viewCenterXy)
        assertEquals("", state.filterText)
        assertTrue(state.hasCentre)
    }

    @Test
    fun aTapAfterTheBoxClosedStillTakesOver() {
        val store = OverlayTeamStore()
        store.setFilter("822,1167")
        store.clearFilter()
        tileSelected(820, 1168, now + 5)
        val state = store.acceptMoves(emptyList(), running = true)
        assertEquals("820,1168", state.viewCenterXy)
    }
}
