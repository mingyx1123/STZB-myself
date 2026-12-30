package com.example.myapplication

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.InflaterInputStream

/**
 * Splits one TCP direction of the game's stream into frames and decodes each body.
 *
 * The two directions do NOT share a frame header, and getting that wrong hides every request the
 * game client makes:
 *
 *   server -> client: length(4) msg_id(4) ...(4) encoding(1) body            body at 13
 *   client -> server: length(4) ...(8) session(32) msg_id(4) seq(4) ...(3) key(1) encoding(1) body
 *                                                                             body at 57
 *
 * `length` counts everything after the 4-byte length field in both cases. Before this was split,
 * every upstream frame was read with the server layout, so its "msg id" was whatever bytes happened
 * to sit at offset 4 - the packet table filled with ids like -1493172205, and the request the game
 * sends when you tap a tile was unrecognisable.
 */
class StzbStreamParser(
    private val streamName: String,
    private val clientSide: Boolean = streamName.startsWith("client->"),
) {

    private val buffer = ByteArrayOutputStream()
    private val headerSize = if (clientSide) CLIENT_HEADER else SERVER_HEADER

    @Synchronized
    fun append(bytes: ByteArray, length: Int) {
        if (length <= 0) return
        buffer.write(bytes, 0, length)
        processBufferedPackets()
    }

    private fun processBufferedPackets() {
        var data = buffer.toByteArray()
        var offset = 0

        while (data.size - offset >= headerSize) {
            val bodyLen = readIntBE(data, offset)
            val totalLen = bodyLen + 4
            if (bodyLen < 4 || bodyLen > MAX_PACKET_SIZE) {
                offset += 1
                continue
            }
            if (data.size - offset < totalLen) break

            val packet = data.copyOfRange(offset, offset + totalLen)
            inspectPacket(packet)
            offset += totalLen
        }

        if (offset > 0) {
            data = data.copyOfRange(offset, data.size)
            buffer.reset()
            buffer.write(data)
        }
        if (buffer.size() > MAX_PACKET_SIZE) {
            PacketLogStore.add("STZB 解析缓冲过大，已重置：$streamName size=${buffer.size()}")
            buffer.reset()
        }
    }

    private fun inspectPacket(packet: ByteArray) {
        if (packet.size < headerSize) return

        val msgIdNumber: Int
        val seq: Int
        val dataType: Int
        val xorKey: Int
        val body: ByteArray
        if (clientSide) {
            msgIdNumber = readIntBE(packet, CLIENT_MSG_ID_OFFSET)
            seq = readIntBE(packet, CLIENT_SEQ_OFFSET)
            xorKey = packet[CLIENT_KEY_OFFSET].toInt() and 0xff
            dataType = packet[CLIENT_ENCODING_OFFSET].toInt() and 0xff
            body = packet.copyOfRange(CLIENT_HEADER, packet.size)
        } else {
            msgIdNumber = readIntBE(packet, 4)
            seq = msgIdNumber
            dataType = packet[12].toInt() and 0xff
            xorKey = packet[7].toInt() and 0xff
            body = packet.copyOfRange(SERVER_HEADER, packet.size)
        }
        val msgId = msgIdNumber.toString()

        val decoded = decodeBody(dataType, body, xorKey)
        val preview = decoded.preview
        val kind = decoded.kind

        if (clientSide) {
            // Requests are where the game says what it is looking at; keep the last few readable and
            // stop there. Running the business parsers on a request body would feed them the wrong
            // shape (msg id 21 is a player response AND a request), and the packet table only needs
            // the server side for uploads.
            //
            // Undecodable bodies (type 5/xor_raw, e.g. 90009) get their first bytes in hex: without the raw
            // ciphertext a sample of "the game did something when I tapped a building" cannot be analysed at
            // all, and 90009 is the only traffic a building tap produces.
            UpstreamSniffer.add(msgId, packet.size, preview, if (kind.contains("raw")) body.toHexPrefix() else "")
            PacketLogStore.add(
                "STZB请求 $msgId type=$dataType/$kind len=${body.size} preview=$preview" +
                    if (kind.contains("raw")) " hex=${body.toHexPrefix()}" else ""
            )
            // Opening a tile in the game sends `21` with the tile's `[row,col]`: that is the signal
            // the overlay needs to show "this tile's armies" without the user typing anything.
            if (msgIdNumber == TILE_REQUEST_MSG_ID) {
                com.local.stzb.diagnostics.OverlayFocus.rememberTappedTile(decoded.text)
            }
            // Opening a tile that HAS armies also asks the server for them (`5042 [wid]`). Its answer is
            // the only place the full army tuples for a garrisoned tile can come from, so remember which
            // tile was asked — the answer itself carries no id (see TileQuery).
            if (msgIdNumber == GARRISON_REQUEST_MSG_ID) {
                val wid = com.local.stzb.diagnostics.TileQuery.rememberRequest(decoded.text)
                PacketLogStore.add("STZB 5042 地块部队查询 wid=$wid")
            }
            return
        }
        PacketLogStore.add(
            "STZB包 $msgId type=$dataType/$kind len=${body.size} stream=$streamName preview=$preview"
        )
        val capturedPacket = LocalStzbPacket(
            msgId = msgId,
            dataType = dataType,
            decodeKind = kind,
            streamName = streamName,
            preview = preview,
            decodedText = decoded.text,
            rawHex = packet.take(96).joinToString(" ") { "%02X".format(it) },
        )
        LocalStzbPacketStore.add(capturedPacket)
        LocalStzbRepository.savePacket(capturedPacket)
        LocalStzbCaptureWriter.save(capturedPacket)
        LocalBattleMonitorParser.tryParse(capturedPacket)
        LocalBattleNoticeParser.tryParse(capturedPacket)
        LocalFullBattleParser.tryParse(capturedPacket)
        // A complete battle body is the only thing worth uploading, and it is also the only thing that
        // can fill the gaps the purchased lineup library leaves. Upload it now rather than up to five
        // minutes later, when the app may already be closed.
        if (msgIdNumber == BATTLE_PERSONAL_MSG_ID || msgIdNumber == BATTLE_UNION_MSG_ID) {
            com.local.stzb.sync.BattleUploader.request()
        }
        LocalAuxiliaryParser.tryParse(capturedPacket)
        // 0x2B6: the game's own time sync. Arrival times and march countdowns are in game time, so a
        // phone clock that is minutes off must not decide "has this army arrived yet".
        if (msgIdNumber == TIME_SYNC_MSG_ID) {
            runCatching { org.json.JSONArray(decoded.text).optLong(0, 0L) }
                .getOrNull()
                ?.let { com.local.stzb.sync.GameClock.noteServerTime(it) }
        }
    }

    private fun decodeBody(dataType: Int, body: ByteArray, xorKey2: Int): DecodeResult {
        return when (dataType) {
            2 -> decodedTextResult("plain", body)
            3 -> decodeZlib(body)
            5 -> decodeXor(body, xorKey2)
            else -> {
                if (body.size >= 2 && body[0] == 0x78.toByte()) {
                    decodeZlib(body).copy(kind = "type${dataType}_zlib")
                } else {
                    decodedTextResult("raw", body)
                }
            }
        }
    }

    private fun decodeXor(body: ByteArray, xorKey2: Int): DecodeResult {
        val keys = listOf(0x98, xorKey2, 0x00).distinct()
        for (key in keys) {
            val decoded = if (key == 0) body else body.map { (it.toInt() xor key).toByte() }.toByteArray()
            val directText = bytesToText(decoded)
            val direct = textPreview(directText)
            if (direct.startsWith("[") || direct.startsWith("{")) {
                return DecodeResult(if (key == 0) "plain" else "xor", direct, directText)
            }
            val zlib = tryDecodeZlib(decoded)
            if (zlib != null) {
                return DecodeResult(if (key == 0) "zlib" else "xor_zlib", textPreview(zlib), zlib)
            }
        }
        return decodedTextResult("xor_raw", body)
    }

    private fun decodeZlib(body: ByteArray): DecodeResult {
        val direct = tryDecodeZlib(body)
        if (direct != null) return DecodeResult("zlib", textPreview(direct), direct)
        if (body.size > 4) {
            val skip4 = tryDecodeZlib(body.copyOfRange(4, body.size))
            if (skip4 != null) return DecodeResult("zlib_skip4", textPreview(skip4), skip4)
        }
        return decodedTextResult("zlib_fail", body)
    }

    private fun tryDecodeZlib(bytes: ByteArray): String? {
        return runCatching {
            InflaterInputStream(bytes.inputStream()).use { input ->
                val decoded = input.readBytes()
                bytesToText(decoded)
            }
        }.getOrNull()
    }

    private fun decodedTextResult(kind: String, bytes: ByteArray): DecodeResult {
        val text = bytesToText(bytes)
        return DecodeResult(kind, textPreview(text), text)
    }

    private fun bytesToText(bytes: ByteArray): String {
        return runCatching { String(bytes, Charsets.UTF_8) }.getOrDefault("")
    }

    private fun textPreview(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return "<empty>"
        // This used to run JSONTokener().nextValue() over the whole payload just to normalise a
        // 180-character preview - a full parse of every 5026 world scene, on the forwarding thread.
        // The preview only feeds the log line and the packet table, so a plain slice is enough.
        val flat = StringBuilder(180)
        for (character in trimmed) {
            if (character == '\n' || character == '\r') continue
            flat.append(character)
            if (flat.length >= 180) break
        }
        return flat.toString()
    }

    private fun readIntBE(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xff) shl 24) or
            ((data[offset + 1].toInt() and 0xff) shl 16) or
            ((data[offset + 2].toInt() and 0xff) shl 8) or
            (data[offset + 3].toInt() and 0xff)
    }

    private data class DecodeResult(
        val kind: String,
        val preview: String,
        val text: String,
    )

    companion object {
        private const val MIN_PACKET_SIZE = 14
        private const val MAX_PACKET_SIZE = 10 * 1024 * 1024

        /**
         * The request the client sends when a tile is opened; its body is `[row,col]`.
         *
         * Confirmed from captures on 2026-12-10: tapping around produced `21` requests carrying
         * `[822,1167]`, `[820,1168]`, `[819,1167]` ... while no typed coordinate was involved.
         */
        private const val TILE_REQUEST_MSG_ID = 21

        /**
         * `RequestArmyAssistData`: `5042 [wid]` asks the server for the armies standing on a tile.
         *
         * The reference client sends this itself (`enemy_garrison.go:11-12, 126-131`); we only watch for
         * it. It is sent when the tile has armies per the map roster, which is why a tile's full army rows
         * (hero types, arrival time) can appear even when slot 6 never carried them.
         */
        private const val GARRISON_REQUEST_MSG_ID = 5042

        /** Game time sync reply `[millisSinceEpoch]` (stzb-warroom SYNC_SERVER_TIME). */
        private const val TIME_SYNC_MSG_ID = 0x2B6

        /** Complete battle bodies: 10 = 个人战报, 92 = 同盟战报. The only msg ids the server ingests. */
        private const val BATTLE_PERSONAL_MSG_ID = 10
        private const val BATTLE_UNION_MSG_ID = 92

        /** Server frame: length(4) msg_id(4) ...(4) encoding(1), body from 13. */
        private const val SERVER_HEADER = 13

        /** Client frame: length(4) ...(8) session(32) msg_id(4) seq(4) ...(3) key(1) encoding(1). */
        private const val CLIENT_HEADER = 57
        private const val CLIENT_MSG_ID_OFFSET = 44
        private const val CLIENT_SEQ_OFFSET = 48
        private const val CLIENT_KEY_OFFSET = 55
        private const val CLIENT_ENCODING_OFFSET = 56
    }
}

/** One packet queued for upload: the row id lets us delete exactly what the server accepted. */
data class UploadPacket(val id: Long, val msgId: String, val decodedText: String)

data class LocalStzbPacket(
    val msgId: String,
    val dataType: Int,
    val decodeKind: String,
    val streamName: String,
    val preview: String,
    val decodedText: String,
    val rawHex: String,
)

object LocalStzbPacketStore {
    private const val LIMIT = 100
    private val packets = ArrayDeque<LocalStzbPacket>()

    @Synchronized
    fun add(packet: LocalStzbPacket) {
        packets.addFirst(packet)
        while (packets.size > LIMIT) {
            packets.removeLast()
        }
    }

    @Synchronized
    fun snapshot(): List<LocalStzbPacket> = packets.toList()

    @Synchronized
    fun clear() {
        packets.clear()
    }
}

/**
 * The last few requests the game client sent, decoded.
 *
 * The tap on a tile is a request: the game asks its server for that tile's detail. Matching that
 * request to the tile the user tapped is how "点开一格看敌军" works without any manual coordinate
 * entry, so the newest requests need to be readable from a diagnostics upload.
 */
object UpstreamSniffer {
    private const val LIMIT = 40
    /** Long enough for a short request body, short enough to survive the diagnostics upload. */
    private const val HEX_BYTES = 48
    private val formatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val entries = ArrayDeque<String>()

    @Synchronized
    fun add(msgId: String, size: Int, preview: String, hex: String = "") {
        val suffix = if (hex.isBlank()) "" else "  hex=$hex"
        entries.addFirst("${formatter.format(Date())}  id=$msgId  len=$size  $preview$suffix")
        while (entries.size > LIMIT) {
            entries.removeLast()
        }
    }

    /** Oldest first, so the list reads like a timeline. */
    @Synchronized
    fun lines(): List<String> = entries.toList().reversed()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

/** First bytes of a request body as hex, for bodies the decoder cannot read. */
private fun ByteArray.toHexPrefix(limit: Int = 48): String =
    take(limit).joinToString(" ") { "%02X".format(it) }
