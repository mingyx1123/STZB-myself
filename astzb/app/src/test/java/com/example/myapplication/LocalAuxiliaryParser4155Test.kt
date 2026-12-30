package com.example.myapplication

import com.local.stzb.sync.WorldForts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * `4155` is the only packet that describes **our own** forts, and its garrison rows are per hero — a complete
 * lineup (id, level, 红度, 兵种, skills) for armies standing inside.
 *
 * Field indices follow the reference client (`stzb_headless_client_go/enemy_garrison.go`); the payload is a
 * real 2026-12-13 answer for wid 6780947.
 */
class LocalAuxiliaryParser4155Test {
    private val fort = """[6780947,11686,"广平要塞2",200,250,2,"嵐乄月下",[],[""" +
        """[78809611,0,13914,"承影丨瓜瓜皮",100015,40,7200,21600,5,0,16475,false,1797085504,5,1,"200015,1;200886,1;0,0;",1,0,0,111011,0,6780947,6780947,7],""" +
        """[78809611,0,13914,"承影丨瓜瓜皮",100264,38,6900,21600,5,0,16000,false,1797085504,3,1,"200345,1;200777,1;0,0;",2,0,0,111011,0,6780947,6780947,7]""" +
        """]]"""

    private fun packet(body: String) = LocalStzbPacket(
        msgId = "4155",
        dataType = 5,
        decodeKind = "xor",
        streamName = "fixture",
        preview = "",
        decodedText = body,
        rawHex = "",
    )

    @Before
    fun reset() {
        WorldForts.clear()
    }

    @Test
    fun theFortFieldsAreRead() {
        val parsed = LocalAuxiliaryParser.parseFort(packet(fort))!!
        assertEquals(6780947, parsed.wid)
        assertEquals(11686L, parsed.ownerUserId)
        assertEquals("广平要塞2", parsed.name)
        assertEquals(200, parsed.durability)
        assertEquals(250, parsed.durabilityMax)
        assertEquals("嵐乄月下", parsed.ownerName)
    }

    /** Rows are per hero: two rows with the same army id are one team of two heroes. */
    @Test
    fun rowsWithOneArmyIdBecomeOneTeam() {
        val parsed = LocalAuxiliaryParser.parseFort(packet(fort))!!
        assertEquals(1, parsed.garrison.size)
        val team = parsed.garrison.single()
        assertEquals(78809611L, team.armyId)
        assertEquals("承影丨瓜瓜皮", team.playerName)
        assertEquals(2, team.heroes.size)
        assertEquals(100015L, team.heroes[0].id)
        assertEquals(40, team.heroes[0].level)
        assertEquals(5, team.heroes[0].red)
        assertEquals(1, team.heroes[0].troop)
        assertEquals(listOf(200015L, 200886L), team.heroes[0].skills)
        assertEquals(100264L, team.heroes[1].id)
        assertEquals(2, team.heroes[1].troop)
    }

    @Test
    fun aSkillGroupOfZeroMeansNoSkill() {
        assertEquals(listOf(200015L), LocalAuxiliaryParser.parseSkillIds("200015,1;0,0;"))
        assertEquals(emptyList<Long>(), LocalAuxiliaryParser.parseSkillIds(""))
    }

    @Test
    fun anEmptyGarrisonIsStillAFort() {
        val body = """[6780947,11686,"广平要塞2",200,250,2,"嵐乄月下",[],[]]"""
        val parsed = LocalAuxiliaryParser.parseFort(packet(body))!!
        assertEquals(0, parsed.garrison.size)
    }

    @Test
    fun somethingThatIsNotAFortIsIgnored() {
        assertNull(LocalAuxiliaryParser.parseFort(packet("""[1,2,3]""")))
        assertNull(LocalAuxiliaryParser.parseFort(packet("""{"a":1}""")))
    }

    @Test
    fun theStoreKeepsTheNewestAnswerPerWid() {
        WorldForts.put(LocalAuxiliaryParser.parseFort(packet(fort))!!)
        assertNotNull(WorldForts.of(6780947))
        val damaged = """[6780947,11686,"广平要塞2",90,250,2,"嵐乄月下",[],[]]"""
        WorldForts.put(LocalAuxiliaryParser.parseFort(packet(damaged))!!)
        assertEquals(90, WorldForts.of(6780947)?.durability)
        assertEquals(1, WorldForts.size())
    }
}
