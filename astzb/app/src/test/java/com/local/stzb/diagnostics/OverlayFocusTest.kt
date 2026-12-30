package com.local.stzb.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tile the player tapped comes from a client request, not from a coordinate they type.
 *
 * Captured 2026-12-10 while tapping around the map: the client sends `21` requests carrying the
 * tile's `[row,col]`, e.g. `[822,1167]`, `[820,1168]`, `[819,1167]`.
 */
class OverlayFocusTest {

    @Test
    fun readsTheTileFromARealRequestBody() {
        assertEquals(8221167, OverlayFocus.rememberTappedTile("[822,1167]"))
        assertEquals(8221167, OverlayFocus.lastTappedWid)
    }

    @Test
    fun readsCoordinatesWithSpacesOrQuotes() {
        assertEquals(8201168, OverlayFocus.rememberTappedTile("[820, 1168]"))
        assertEquals(8151167, OverlayFocus.rememberTappedTile("[815,1167]"))
    }

    @Test
    fun ignoresBodiesThatAreNotACoordinate() {
        OverlayFocus.lastTappedWid = 5
        assertEquals(0, OverlayFocus.rememberTappedTile("[]"))
        assertEquals(0, OverlayFocus.rememberTappedTile("[11]"))
        assertEquals(0, OverlayFocus.rememberTappedTile("[1,2,3]"))
        assertEquals(0, OverlayFocus.rememberTappedTile("[0,0]"))
        assertEquals("a rejected body must not move the focus", 5, OverlayFocus.lastTappedWid)
    }

    @Test
    fun aZeroCoordinateIsRefusedButOneIsFine() {
        assertEquals(0, OverlayFocus.rememberTappedTile("[0,1167]"))
        assertEquals(10001, OverlayFocus.rememberTappedTile("[1,1]"))
    }

    /**
     * The action clock vs the keep-alive clock. The client re-sends `21` for the tile that is already
     * selected; only a **change** of tile may count as "the player tapped somewhere", otherwise a typed
     * coordinate loses the centre to itself.
     */
    @Test
    fun onlyAChangeOfTileMovesTheActionClock() {
        OverlayFocus.clearTappedTile()
        OverlayFocus.rememberTappedTile("[822,1167]", nowSeconds = 1_000)
        assertEquals(1_000, OverlayFocus.lastTappedAt)

        OverlayFocus.rememberTappedTile("[822,1167]", nowSeconds = 1_060)
        assertEquals("a re-send of the same tile is not an action", 1_000, OverlayFocus.lastTappedAt)
        assertEquals("but it does keep the tile alive", 1_060, OverlayFocus.lastTappedSeenAt)

        OverlayFocus.rememberTappedTile("[820,1168]", nowSeconds = 1_100)
        assertEquals(1_100, OverlayFocus.lastTappedAt)
        assertEquals(1_100, OverlayFocus.lastTappedSeenAt)
    }
}
