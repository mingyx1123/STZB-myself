package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The game's 行军速度 is not transmitted, so the row shows nothing and the expanded row shows the one
 * march-timing number a packet *does* state: seconds per cell from `realMarch`.
 */
class OverlayPerCellTextTest {
    private fun team(secondsPerCell: Int) = OverlayTeam(
        teamId = 1,
        playerName = "某人",
        stateText = "行军",
        heroes = emptyList(),
        destination = "818,1159",
        arrivalAt = null,
        updatedAt = 0,
        winRate = null,
        secondsPerCell = secondsPerCell,
    )

    @Test
    fun thePacketNumberIsShownWithItsUnit() {
        assertEquals("每格 28 秒（行军）", perCellText(team(28)))
    }

    @Test
    fun withoutARealMarchThereIsNothingToShow() {
        // Every capture so far had slot 29 absent, so this is the common case.
        assertEquals("", perCellText(team(0)))
        assertEquals("", perCellText(team(-3)))
    }
}
