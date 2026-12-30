package com.local.stzb.sync

import com.example.myapplication.UploadPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a batch actually sends, and which ids the queue is allowed to drop.
 *
 * The server ingests only complete battle bodies (10 个人战报 / 92 同盟战报). Anything else in the queue —
 * a truncated body, a non-JSON payload — must be dropped *and counted*: silently deleting those packets
 * hid the fact that a share of the captures never reached the server.
 */
class BattleUploaderBatchTest {
    private fun packet(id: Long, msgId: String, text: String) = UploadPacket(id, msgId, text)

    private val battleBody = """[[1,2,3]]"""

    @Test
    fun onlyCompleteBattleBodiesAreSent() {
        val (items, ids) = BattleUploader.buildItems(
            listOf(
                packet(1, "10", battleBody),
                packet(2, "92", battleBody),
                packet(3, "5026", battleBody),   // world scene: not ingested
                packet(4, "21", battleBody),     // cell detail: not ingested
            ),
        )
        assertEquals(2, items.length())
        assertEquals("10", items.getJSONObject(0).optInt("msg_id").toString())
        assertEquals("92", items.getJSONObject(1).optInt("msg_id").toString())
        // Every id comes back, so the queue drains instead of retrying forever.
        assertEquals(listOf(1L, 2L, 3L, 4L), ids)
    }

    @Test
    fun anUndecodableBodyIsSkippedButStillDrained() {
        val (items, ids) = BattleUploader.buildItems(
            listOf(
                packet(7, "10", "not json at all"),
                packet(8, "10", battleBody),
            ),
        )
        assertEquals(1, items.length())
        assertEquals(8L, ids.last())
        assertEquals(2, ids.size)
    }

    @Test
    fun aBatchOfNothingUsableSendsNoRequest() {
        val (items, ids) = BattleUploader.buildItems(listOf(packet(9, "10", "{broken")))
        assertTrue(items.length() == 0)
        assertEquals(1, ids.size)
    }

    @Test
    fun theSkippedCountAppearsInTheSummary() {
        val result = BattleUploader.Result(uploaded = 3, batches = 1, season = "X6271", skipped = 4)
        val text = result.summary()
        assertTrue(text, text.contains("3 条"))
        assertTrue(text, text.contains("丢弃 4 条"))
        assertTrue(text, text.contains("X6271"))
    }
}
