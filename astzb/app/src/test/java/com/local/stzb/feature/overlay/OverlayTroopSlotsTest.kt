package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `army_hero_type` parsing, from real captures.
 *
 * A group of `-1,-1` is an **empty hero slot** (a two-hero 斯巴达 sends `3,3;3,3;-1,-1;`). Keeping it as
 * a 0 preserves the hero count, which is part of lineup matching — treating it as "unknown troop" is what
 * let a two-hero scout be shown as a three-hero main team.
 */
class OverlayTroopSlotsTest {
    @Test
    fun anEmptyGroupMarksAnEmptyHeroSlot() {
        assertEquals(listOf(2, 2, 0), "2,2;2,2;-1,-1;".troopSlots())
        assertEquals(2, "2,2;2,2;-1,-1;".troopSlots().takeWhile { it in 1..3 }.size)
    }

    @Test
    fun theAdvancedCodeDecidesTheKind() {
        // 23 -> 骑, 53 -> 骑, 13 -> 骑
        assertEquals(listOf(3, 3, 3), "3,23;3,53;3,13;".troopSlots())
        assertEquals(listOf(1, 1, 1), "1,11;1,11;1,11;".troopSlots())
    }

    @Test
    fun aMissingGroupIsATruncatedPatternNotAFabricatedOne() {
        assertEquals(listOf(2, 3), "2,2;3,3".troopSlots())
        assertEquals(emptyList<Int>(), "".troopSlots())
    }

    @Test
    fun displayTokensDropTheUnknownSlots() {
        assertEquals(listOf(2, 2), "2,2;2,2;-1,-1;".troopTokens())
        assertEquals(listOf(3, 3, 3), "3,23;3,53;3,13;".troopTokens())
    }

    @Test
    fun atMostThreeHeroesAreRead() {
        assertEquals(3, "1,1;2,2;3,3;1,1;".troopSlots().size)
    }
}
