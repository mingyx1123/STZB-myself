package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 行军速度 = 距离 ÷ 时间, the number the game shows.
 *
 * Pinned by a real march: 嵐乄月下's two-hero scout, 12.2 格 in 4 分 31 秒 (271 s). The game showed 161,
 * this app computes 159 — the gap is only the integer cell distance.
 */
class OverlaySpeedTextTest {
    private fun team(speed: Int) = OverlayTeam(
        teamId = 1,
        playerName = "嵐乄月下",
        stateText = "行军",
        heroes = emptyList(),
        destination = "708,944",
        arrivalAt = null,
        updatedAt = 0,
        winRate = null,
        speedCellsPerHour = speed,
    )

    @Test
    fun theDerivedSpeedIsShownAsTheGameQuotesIt() {
        assertEquals("速度159", speedText(team(159)))
    }

    @Test
    fun aStandingArmyShowsNoSpeed() {
        // 驻守/待命/停留 all report 0; printing "速度0" would be noise.
        assertEquals("", speedText(team(0)))
        assertEquals("", speedText(team(-5)))
    }
}
