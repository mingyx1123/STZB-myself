package com.example.myapplication

import com.local.stzb.sync.AccountSightings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * msg 21 is the clicked-cell detail, taken from a real capture:
 * `["广平要塞","茶颜丨无形","炸天丨满江红","",100,100,…]`.
 *
 * It describes a cell, not the account on this device: slot 0 is a landmark ("广平要塞", "东武要塞4",
 * "沃土"), slot 1 the player who owns the cell. Neither may be reported as this device's account — the
 * role-login packet is the only thing that may claim that.
 */
class LocalAuxiliaryParserTileDetailTest {
    private fun packet(msgId: String, body: String) = LocalStzbPacket(
        msgId = msgId,
        dataType = 5,
        decodeKind = "xor",
        streamName = "fixture",
        preview = "",
        decodedText = body,
        rawHex = "",
    )

    private val fort =
        """["广平要塞","茶颜丨无形","炸天丨满江红","",100,100,0,0,"","",0,0,0,0,0,0,0,0,"",0]"""

    @Test
    fun theLandmarkIsSlotZeroAndTheOwnerIsSlotOne() {
        val detail = LocalAuxiliaryParser.parseTileDetailRow(packet("21", fort))!!
        assertEquals("广平要塞", detail.tileName)
        assertEquals("茶颜丨无形", detail.ownerName)
        assertEquals("炸天丨满江红", detail.unionName)
        assertEquals(100, detail.durability)
        assertEquals(100, detail.durabilityMax)
    }

    @Test
    fun aClickedCellIsNeverReportedAsAnAccountOfThisDevice() {
        val detail = LocalAuxiliaryParser.parseTileDetailRow(packet("21", fort))!!
        LocalAuxiliaryParser.tileOwner(detail)
        val reported = AccountSightings.peek().map { it.first }
        assertFalse(reported.contains("茶颜丨无形"))
        assertFalse(reported.contains("广平要塞"))
    }

    @Test
    fun theUplinkRequestSharesTheIdButIsNotACellDetail() {
        // Uplink 21 is the tap itself: [row, col].
        assertNull(LocalAuxiliaryParser.parseTileDetailRow(packet("21", "[698,936]")))
    }

    @Test
    fun theRecordTypeSaysTileDetailAndCarriesTheOwnerInTheSubtitle() {
        val records = LocalAuxiliaryParser.businessRecords(packet("21", fort))
        assertEquals(1, records.size)
        assertEquals("tile_detail", records.single().type)
        assertTrue(records.single().subtitle.contains("茶颜丨无形"))
    }
}
