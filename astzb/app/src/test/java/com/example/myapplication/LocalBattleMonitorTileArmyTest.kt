package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Slot 16 (`ReceiveNewExtGarrisonDataParam`): `地块 -> [部队ID, 玩家ID, ...]`.
 *
 * This is the map's own answer to "which armies stand on this tile", copied from the reference client
 * (`enemy_protocol.go`, slot `list[16]`, pairs of army id and owner). Before this, the overlay guessed a
 * tile's armies from the `toWid`/`currentWid` of army tuples, which is why a tapped tile could show the
 * armies of the tile the player had just left.
 */
class LocalBattleMonitorTileArmyTest {

    @After
    fun tearDown() {
        LocalBattleMonitorStore.clear()
    }

    private fun packet(tileArmies: JSONObject?, marker: Int = 1): String {
        val slots = JSONArray()
        for (index in 0 until 34) slots.put(JSONObject.NULL)
        slots.put(1, JSONObject().put("10002", player("铁柱")))
        slots.put(16, tileArmies ?: JSONObject())
        slots.put(18, marker)
        return slots.toString()
    }

    private fun player(name: String): JSONArray {
        val row = JSONArray()
        for (index in 0 until 30) row.put(0)
        row.put(0, name)
        row.put(1, 5000600)
        return row
    }

    private fun roster(vararg pairs: Int): JSONArray = JSONArray(pairs.toList())

    @Test
    fun aRosterIsArmyIdAndOwnerInPairs() {
        val snapshot = LocalBattleMonitorParser.parse(packet(JSONObject().put("5000600", roster(9001, 10002, 9002, 10003))))
        assertEquals(mapOf(9001 to 10002L, 9002 to 10003L), snapshot?.tileArmies?.get(5000600))
    }

    @Test
    fun anOddRosterIsDroppedRatherThanHalfRead() {
        val snapshot = LocalBattleMonitorParser.parse(packet(JSONObject().put("5000600", roster(9001, 10002, 9002))))
        assertNull(snapshot?.tileArmies?.get(5000600))
    }

    @Test
    fun aPacketWithoutRostersHasNoTileArmies() {
        val snapshot = LocalBattleMonitorParser.parse(packet(null))
        assertTrue(snapshot?.tileArmies?.isEmpty() == true)
    }

    /**
     * An army stands on exactly one tile: when a delta moves a garrison from A to B, A loses it.
     * Copied from the reference client's `apply()` — its own test is called "garrison appeared in both its
     * old and new land tile", and that is the bug this prevents.
     */
    @Test
    fun anArmyOnlyEverStandsOnItsLatestTile() {
        val first = LocalBattleMonitorParser.parse(packet(JSONObject().put("5000600", roster(9001, 10002))))
        checkNotNull(first)
        LocalBattleMonitorStore.update(first, "5026")
        assertEquals(5000600, LocalBattleMonitorStore.tileOfArmy()[9001])

        // A 5028 delta that only lists the new tile.
        val second = LocalBattleMonitorParser.parse(
            packet(JSONObject().put("5010600", roster(9001, 10002)), marker = 2),
        )
        checkNotNull(second)
        LocalBattleMonitorStore.update(second, "5028")
        assertEquals(5010600, LocalBattleMonitorStore.tileOfArmy()[9001])
        assertEquals(null, LocalBattleMonitorStore.latest()?.tileArmies?.get(5000600)?.get(9001))
    }
}
