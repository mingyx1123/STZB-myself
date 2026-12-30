package com.local.stzb.feature.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * State names come from the reference client's full table (`armyState`), with our field-verified 待命/驻守 kept.
 *
 * Two states decide whether a row may be called 来袭: 调动/返程 (4) must not, because it ends on one of our own
 * tiles and never engages — that is the "友方调动显示为来袭" complaint.
 */
class ArmyStateNameTest {
    @Test
    fun ourFieldObservationWinsOverTheReferenceForFiveAndSix() {
        // 2026-12-10, tile 546,371: the game panel called state 5 待命 and state 6 驻守.
        assertEquals("待命", armyStateName(5))
        assertEquals("驻守", armyStateName(6))
    }

    @Test
    fun theReferenceTableFillsInEverythingElse() {
        assertEquals("出征", armyStateName(1))
        assertEquals("驻守途中", armyStateName(2))
        assertEquals("调动", armyStateName(4))
        assertEquals("屯田", armyStateName(8))
        assertEquals("练兵", armyStateName(9))
        assertEquals("器械建造", armyStateName(30))
        assertEquals("军团行军", armyStateName(12))
        assertEquals("军团行军", armyStateName(14))
        assertEquals("战略实施", armyStateName(46))
    }

    @Test
    fun anUnknownCodeStillReadsAsItsNumber() {
        assertEquals("状态 99", armyStateName(99))
    }

    @Test
    fun aTransferIsNotAnIncomingAttack() {
        assertFalse(isIncomingAttack(4))
        assertTrue(isIncomingAttack(1))
        assertTrue(isIncomingAttack(2))
        assertTrue(isIncomingAttack(3))
    }

    /**
     * 2026-12-13: 嵐乄揽月 (an ally) marched to the centre with state 2 驻守途中 and the panel called it 来袭.
     */
    @Test
    fun aFriendlyMarchToThisTileIsReinforcementNotAnAttack() {
        assertFalse(countsAsIncoming(6680951, 6680951, 2, isFriendly = true, onTheRoad = true))
        // Same army, same state, but a stranger: that is an attack.
        assertTrue(countsAsIncoming(6680951, 6680951, 2, isFriendly = false, onTheRoad = true))
    }

    @Test
    fun onlyArmiesAimedAtTheCentreCount() {
        assertFalse(countsAsIncoming(6680951, 6930933, 1, isFriendly = false, onTheRoad = true))
        assertFalse(countsAsIncoming(null, 6680951, 1, isFriendly = false, onTheRoad = true))
    }

    @Test
    fun anArmyThatAlreadyArrivedIsNotComing() {
        assertFalse(countsAsIncoming(6680951, 6680951, 1, isFriendly = false, onTheRoad = false))
    }
}
