package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The two directions of the game stream do not share a frame header, and reading an upstream frame
 * with the server layout produces a garbage msg id: before this was fixed the packet table filled up
 * with ids like -1493172205 and the request the game sends when a tile is tapped was invisible.
 *
 * The fixture below is a real client frame captured on 2026-12-10: the game asking for the world
 * scene of viewport rows 810-830 / columns 1153-1173. Only the client side is exercised here; the
 * server side needs Room, and its parsing is covered by the live capture itself.
 */
class StzbStreamParserTest {

    private fun hex(text: String): ByteArray =
        text.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    /** A real 5025 request, 80 bytes, XOR key 0x0D. */
    private val realClientFrame = hex(
        """
        00 00 00 4C 00 00 B0 BE 00 00 2D A6
        61 31 65 32 64 31 65 35 65 66 37 66 38 66 34 33 32 32 39 35 35 31 33 65 63 61 31 65 61 35 34 63
        00 00 13 A1 00 05 CB B2 00 4B 66 0D 05
        56 35 3C 3D 21 35 3E 3D 21 3C 3C 38 3E 21 3C 3C 3A 3E 21 3D 21 3D 50
        """,
    )

    private fun lastRequest(): String {
        val lines = UpstreamSniffer.lines()
        assertTrue("a request should have been recorded", lines.isNotEmpty())
        return lines.last()
    }

    @Before
    fun reset() {
        UpstreamSniffer.clear()
    }

    @Test
    fun readsTheMsgIdAndBodyOfARealClientRequest() {
        StzbStreamParser("client->game:8001").append(realClientFrame, realClientFrame.size)

        val line = lastRequest()
        assertTrue(line, line.contains("id=5025"))
        assertTrue(line, line.contains("[810,830,1153,1173,0,0]"))
    }

    @Test
    fun theBodyIsReadFromByte57Not13() {
        // Byte 13 is inside the session string ("a"), so a server-style read would show ASCII there.
        assertEquals('a'.code.toByte(), realClientFrame[12])
        assertEquals('1'.code.toByte(), realClientFrame[13])
        StzbStreamParser("client->game:8001").append(realClientFrame, realClientFrame.size)
        assertFalse("the session string must not end up as the body", lastRequest().contains("a1e2d1e5"))
    }

    @Test
    fun byteByByteDeliveryGivesTheSameFrame() {
        val parser = StzbStreamParser("client->game:8001")
        for (byte in realClientFrame) {
            parser.append(byteArrayOf(byte), 1)
        }
        val line = lastRequest()
        assertTrue(line, line.contains("id=5025"))
        assertTrue(line, line.contains("[810,830,1153,1173"))
    }

    @Test
    fun twoFramesInOneChunkAreBothRead() {
        val twice = realClientFrame + realClientFrame
        StzbStreamParser("client->game:8001").append(twice, twice.size)
        assertEquals(2, UpstreamSniffer.lines().size)
    }

    @Test
    fun aZlibClientRequestIsInflated() {
        // Same framing, encoding 3 (zlib) instead of 5: length(4) + 8 + session(32) + id + seq +
        // 3 + key + encoding, body = zlib of the JSON.
        val payload = "[1,2]".toByteArray()
        val packed = java.io.ByteArrayOutputStream().also {
            java.util.zip.DeflaterOutputStream(it).use { stream -> stream.write(payload) }
        }.toByteArray()
        val total = 57 + packed.size
        val frame = ByteArray(total)
        frame[0] = ((total - 4) ushr 24 and 0xff).toByte()
        frame[1] = ((total - 4) ushr 16 and 0xff).toByte()
        frame[2] = ((total - 4) ushr 8 and 0xff).toByte()
        frame[3] = ((total - 4) and 0xff).toByte()
        "session-session-session-session-1".toByteArray().copyInto(frame, 12)
        frame[44] = 0
        frame[45] = 0
        frame[46] = 0x13
        frame[47] = 0xA3.toByte()             // 5027
        frame[55] = 0                         // key (unused for zlib)
        frame[56] = 3                         // encoding: zlib
        packed.copyInto(frame, 57)

        StzbStreamParser("client->game:8001").append(frame, frame.size)
        val line = lastRequest()
        assertTrue(line, line.contains("id=5027"))
        assertTrue(line, line.contains("[1,2]"))
    }

    @Test
    fun aPendingPartialFrameIsHeldUntilItIsComplete() {
        val parser = StzbStreamParser("client->game:8001")
        parser.append(realClientFrame.copyOfRange(0, 40), 40)
        assertTrue("nothing is emitted for half a frame", UpstreamSniffer.lines().isEmpty())
        val rest = realClientFrame.copyOfRange(40, realClientFrame.size)
        parser.append(rest, rest.size)
        assertTrue(lastRequest().contains("id=5025"))
    }
}
