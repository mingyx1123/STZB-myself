package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Tb_user_*` rows are the signed-in user's own records, so their leading ids belong to us: most carry
 * the world player id, `Tb_user_city` the main-city wid. Payloads are copied from a real capture.
 */
class LocalAuxiliaryParserOwnIdTest {
    private fun packet(body: String) = LocalStzbPacket(
        msgId = "90005",
        dataType = 5,
        decodeKind = "xor",
        streamName = "fixture",
        preview = "",
        decodedText = body,
        rawHex = "",
    )

    @Test
    fun theUserRowIdsAreCollected() {
        val body =
            """[[2,"Tb_user_res",[0,11686,6,2324,4,625626]],[2,"Tb_user_city",[0,7921118,8,6568]],""" +
                """[2,"Tb_hero",[0,270373,5,0]]]"""
        val ids = LocalAuxiliaryParser.parseOwnUserIds(packet(body))
        assertTrue("world player id", ids.contains(11686L))
        assertTrue("main-city wid", ids.contains(7921118L))
    }

    @Test
    fun otherTablesContributeNothing() {
        val body = """[[2,"Tb_hero",[0,270373,5,0]],[2,"Tb_army",[0,117510582,133,0]]]"""
        assertEquals(emptyList<Long>(), LocalAuxiliaryParser.parseOwnUserIds(packet(body)))
    }

    @Test
    fun aUplinkRequestIsNotAUserRow() {
        assertEquals(emptyList<Long>(), LocalAuxiliaryParser.parseOwnUserIds(packet("[698,936]")))
    }
}
