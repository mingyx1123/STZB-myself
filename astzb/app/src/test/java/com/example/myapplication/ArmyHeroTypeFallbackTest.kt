package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-16 game update: the world-scene army tuple's field 16 (`army_hero_type`) arrives empty.
 *
 * Until raw diagnostics pin the new layout, [LocalBattleMonitorParser.movedArmyHeroType] scans the
 * tuple for the distinctive `base,adv;…` troop-kind string so 兵种 chips and lineup matching survive a
 * pure field shift. These tests keep that fallback narrow enough not to pick up unrelated fields.
 */
class ArmyHeroTypeFallbackTest {

    @Test
    fun theOldHeroTypeShapeIsRecognised() {
        assertTrue(LocalBattleMonitorParser.isArmyHeroTypeString("2,2;2,2;2,2;"))
        assertTrue(LocalBattleMonitorParser.isArmyHeroTypeString("3,3;-1,-1;-1,-1;"))
        assertTrue(LocalBattleMonitorParser.isArmyHeroTypeString("2,22;1,32;2,32;"))
    }

    @Test
    fun unrelatedFieldsDoNotLookLikeHeroTypes() {
        assertFalse(LocalBattleMonitorParser.isArmyHeroTypeString("外观"))
        assertFalse(LocalBattleMonitorParser.isArmyHeroTypeString("1001,1002"))
        assertFalse(LocalBattleMonitorParser.isArmyHeroTypeString("4,1;2,0;11,1;"))
        assertFalse(LocalBattleMonitorParser.isArmyHeroTypeString(""))
    }

    @Test
    fun aShiftedHeroTypeFieldIsPickedUp() {
        val tuple = JSONArray()
        for (index in 0 until 32) tuple.put(0)
        tuple.put(0, 4)
        tuple.put(1, 10002)
        tuple.put(2, 100010)
        tuple.put(3, 100020)
        tuple.put(15, "外观")
        tuple.put(16, "")
        tuple.put(17, "3,3;-1,-1;-1,-1;")
        val body = JSONArray().put(JSONObject().put("123456", tuple)).toString()
        val packet = LocalStzbPacket(
            msgId = "5042",
            dataType = 5,
            decodeKind = "json",
            streamName = "main",
            preview = body.take(120),
            decodedText = body,
            rawHex = "",
        )
        val moves = LocalBattleMonitorParser.parseGarrisonDetail(packet)
        assertEquals("3,3;-1,-1;-1,-1;", moves.single().armyHeroType)
    }
}
