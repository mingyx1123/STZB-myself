package com.local.stzb.sync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Report-level upload dedup (stzb-warroom upload.py:154-185): a battle report is sent again only
 * when its content changed; everything else stays in the shape the server's parser expects.
 */
class BattleUploaderDedupTest {

    private fun battle(id: Int, name: String = "A") =
        JSONObject().put("battle_id", id).put("attack_name", name).put("defend_name", "B")

    @Test
    fun theSamePersonalReportIsNotSentTwice() {
        val seen = ReportSeen()
        val payload = JSONArray().put(0).put(JSONArray().put(battle(1)))
        val (first, records) = seen.prepare(10, payload)
        assertNotNull(first)
        seen.commit(records)
        val (second, _) = seen.prepare(10, payload)
        assertNull(second)
    }

    @Test
    fun aChangedReportIsSentAgain() {
        val seen = ReportSeen()
        val before = JSONArray().put(0).put(JSONArray().put(battle(1, "old")))
        seen.commit(seen.prepare(10, before).second)
        val after = JSONArray().put(0).put(JSONArray().put(battle(1, "new")))
        val (out, records) = seen.prepare(10, after)
        assertNotNull(out)
        assertEquals(1, records.size)
    }

    @Test
    fun onlyNewAllianceTuplesAreKeptAndTheShapeSurvives() {
        val seen = ReportSeen()
        val first = JSONArray().put(JSONArray().put(battle(1)).put(11).put(22).put(0).put(0))
        seen.commit(seen.prepare(92, first).second)
        val mixed = JSONArray()
            .put(JSONArray().put(battle(1)).put(11).put(22).put(0).put(0))
            .put(JSONArray().put(battle(2)).put(33).put(44).put(1).put(5))
        val (out, records) = seen.prepare(92, mixed)
        val kept = out as JSONArray
        assertEquals(1, kept.length())
        assertEquals(2, kept.getJSONArray(0).getJSONObject(0).getInt("battle_id"))
        assertEquals(33, kept.getJSONArray(0).getInt(1))
        assertEquals(1, records.size)
    }

    @Test
    fun nothingNewMeansNothingToSend() {
        val seen = ReportSeen()
        val tuple = JSONArray().put(battle(7)).put(1).put(2).put(0).put(0)
        val payload = JSONArray().put(tuple)
        seen.commit(seen.prepare(92, payload).second)
        assertNull(seen.prepare(92, payload).first)
    }

    @Test
    fun anUnknownShapePassesThrough() {
        val seen = ReportSeen()
        val payload = JSONArray().put("weird")
        val (out, records) = seen.prepare(92, payload)
        assertTrue(out === payload)
        assertTrue(records.isEmpty())
    }
}
