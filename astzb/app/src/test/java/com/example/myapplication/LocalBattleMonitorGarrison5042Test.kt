package com.example.myapplication

import com.local.stzb.diagnostics.TileQuery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * `5042` — the tile's own army roster.
 *
 * Reference client: `QueryGarrison` sends `5042 [wid]`, and `decodeGarrison(raw, 5042, wid)` reads the
 * answer as `[{armyId: <32-field army tuple>}, …]` — the same tuple slot 6 carries
 * (`enemy_garrison.go:11-12, 33-51`). We are a proxy, so we watch the client's own request to learn the
 * wid and attribute the answer to it (the protocol has no request id).
 */
class LocalBattleMonitorGarrison5042Test {

    private val wid = 5000600

    @Before
    fun reset() {
        TileQuery.clear()
        LocalBattleMonitorStore.clear()
    }

    @After
    fun tearDown() {
        TileQuery.clear()
        LocalBattleMonitorStore.clear()
    }

    private fun armyTuple(
        state: Int = 6,
        owner: Int = 10002,
        toWid: Int = wid,
        heroType: String = "2,2;2,2;2,2;",
    ): JSONArray {
        val row = JSONArray()
        for (index in 0 until 32) row.put(0)
        row.put(0, state)
        row.put(1, owner)
        row.put(2, toWid)
        row.put(3, toWid)
        row.put(5, 1_700_000_000)
        row.put(16, heroType)
        return row
    }

    private fun packet(body: String) = LocalStzbPacket(
        msgId = "5042",
        dataType = 5,
        decodeKind = "json",
        streamName = "main",
        preview = body.take(120),
        decodedText = body,
        rawHex = "",
    )

    @Test
    fun aRequestBodyRemembersTheTile() {
        assertEquals(wid, TileQuery.rememberRequest("[$wid]", nowSeconds = 1_000))
        assertEquals(wid, TileQuery.recentWid(nowSeconds = 1_000 + TileQuery.TTL_SECONDS))
        assertNull("a stale query must not claim a later answer", TileQuery.recentWid(nowSeconds = 1_000 + TileQuery.TTL_SECONDS + 1))
        assertEquals(0, TileQuery.rememberRequest("[]", nowSeconds = 1_000))
    }

    @Test
    fun theAnswerIsFullArmyTuples() {
        val body = JSONArray().put(JSONObject().put("123456", armyTuple())).toString()
        val moves = LocalBattleMonitorParser.parseGarrisonDetail(packet(body))
        assertEquals(1, moves.size)
        assertEquals(123456, moves.single().teamId)
        assertEquals("2,2;2,2;2,2;", moves.single().armyHeroType)
        assertEquals(wid, moves.single().toWid)
    }

    @Test
    fun applyingTheAnswerPutsTheArmyOnThatTile() {
        val body = JSONArray().put(JSONObject().put("123456", armyTuple())).toString()
        assertEquals(1, LocalBattleMonitorParser.applyGarrison(packet(body), wid))
        assertEquals(wid, LocalBattleMonitorStore.tileOfArmy()[123456])
        assertNotNull(LocalBattleMonitorStore.latest()?.tileArmies?.get(wid)?.get(123456))
    }

    @Test
    fun aDeletedArmyInsideTheAnswerIsNotARow() {
        val deleted = JSONArray().put(0)
        val body = JSONArray().put(JSONObject().put("123457", deleted)).toString()
        assertEquals(0, LocalBattleMonitorParser.parseGarrisonDetail(packet(body)).size)
    }

    @Test
    fun aBodyWithoutAnArmyMapIsIgnored() {
        assertEquals(0, LocalBattleMonitorParser.parseGarrisonDetail(packet("[]")).size)
        assertEquals(0, LocalBattleMonitorParser.parseGarrisonDetail(packet("not json")).size)
        assertEquals(0, LocalBattleMonitorParser.applyGarrison(packet("[]"), wid))
        assertTrue(LocalBattleMonitorStore.latest() == null)
    }
}
