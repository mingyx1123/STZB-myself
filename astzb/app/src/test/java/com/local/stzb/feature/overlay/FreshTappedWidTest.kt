package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A tapped tile is the panel's centre for five minutes, then it is cleared.
 *
 * Clearing matters more than the number: the report that prompted this showed armies which had left the tile
 * half an hour earlier, because the old centre never expired and never fell back either.
 */
class FreshTappedWidTest {
    private val tapped = 6860929
    private val at = 1_796_990_000L

    @Test
    fun aFreshTapIsTheCentre() {
        assertEquals(tapped, freshTappedWid(tapped, at, at + 30))
        assertEquals(tapped, freshTappedWid(tapped, at, at + 299))
    }

    @Test
    fun fiveMinutesLaterItIsGone() {
        assertEquals(tapped, freshTappedWid(tapped, at, at + 300))
        assertNull(freshTappedWid(tapped, at, at + 301))
        assertNull(freshTappedWid(tapped, at, at + 1800))
    }

    @Test
    fun nothingTappedMeansNoCentre() {
        assertNull(freshTappedWid(0, 0, at))
        // A tap recorded without a timestamp (an older build) is not trusted either.
        assertNull(freshTappedWid(tapped, 0, at))
    }
}
