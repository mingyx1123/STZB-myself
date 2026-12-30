package com.example.myapplication

import com.local.stzb.sync.SelfAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * Our own main city cell, taken from `Tb_user_city` (real row: `[0,7921118,3,30156]`).
 *
 * Own tiles produce no `21` — the client already has their data — so this is the only one of our own cells the
 * panel can jump to without the player typing a coordinate.
 */
class LocalAuxiliaryParserCityTest {
    private fun packet(body: String) = LocalStzbPacket(
        msgId = "90005",
        dataType = 5,
        decodeKind = "xor",
        streamName = "fixture",
        preview = "",
        decodedText = body,
        rawHex = "",
    )

    @Before
    fun reset() {
        SelfAccount.reset()
    }

    @Test
    fun theUserCityRowNamesOurMainCity() {
        val body = """[[2,"Tb_user_city",[0,7921118,3,30156]],[2,"Tb_user_res",[0,11686,6,2324]]]"""
        assertEquals(7921118, LocalAuxiliaryParser.parseMainCityWid(packet(body)))
    }

    @Test
    fun otherTablesNeverLookLikeAMainCity() {
        val body = """[[2,"Tb_user_res",[0,11686,6,2324]],[2,"Tb_army",[0,117510582,133]]]"""
        assertNull(LocalAuxiliaryParser.parseMainCityWid(packet(body)))
    }

    @Test
    fun aValueOutsideTheMapGridIsNotACell() {
        val body = """[[2,"Tb_user_city",[0,123,3,1]]]"""
        assertNull(LocalAuxiliaryParser.parseMainCityWid(packet(body)))
    }

    @Test
    fun theCityIsRememberedOnceAndOnlyChangesWhenItMoves() {
        assertEquals(true, SelfAccount.noteMainCityWid(7921118))
        assertEquals(false, SelfAccount.noteMainCityWid(7921118))
        assertEquals(true, SelfAccount.noteMainCityWid(7931119))
        assertEquals(7931119, SelfAccount.mainCityWid)
        assertEquals(false, SelfAccount.noteMainCityWid(0))
    }
}
