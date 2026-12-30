package com.example.myapplication

import android.content.Context
import hev.sockstun.TProxyService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

object LocalMigrationDiagnostics {
    private val fileFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    private val stampFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun export(context: Context): File {
        val outDir = File(context.filesDir, "exports")
        if (!outDir.exists()) outDir.mkdirs()
        val file = File(outDir, "stzb_diagnostics_${fileFormat.format(Date())}.txt")
        val counts = LocalStzbRepository.counts()
        // Wide enough that a battle report is still inside the window when the user exports after a
        // fight: the interesting msg_ids are sparse compared to world-scene pushes.
        val packets = LocalStzbRepository.loadRecentPackets(1000)
        val msgDist = packets.groupingBy { it.msgId }.eachCount().toSortedMap(compareBy { it.toIntOrNull() ?: Int.MAX_VALUE })

        file.writeText(
            buildString {
                appendLine("ASTZB Android 真机迁移诊断")
                appendLine("generated_at=${System.currentTimeMillis()}")
                appendLine()
                appendLine("== build ==")
                appendLine("app_version=" + com.example.myapplication.BuildConfig.VERSION_NAME +
                    " code=" + com.example.myapplication.BuildConfig.VERSION_CODE)
                appendLine("tapped_wid=" + com.local.stzb.diagnostics.OverlayFocus.lastTappedWid)
                appendLine()
                appendLine("== counts ==")
                appendLine("packets=${counts.packets}")
                appendLine("full_battles=${counts.fullBattles}")
                appendLine("battle_notices=${counts.battleNotices}")
                appendLine("chats=${counts.chats}")
                appendLine("monitor_moves=${counts.monitorMoves}")
                appendLine("team_users=${counts.teamUsers}")
                appendLine("map_cells=${counts.mapCells}")
                appendLine("union_ranks=${counts.unionRanks}")
                appendLine("player_power_ranks=${counts.playerPowerRanks}")
                appendLine("local_records=${counts.localRecords}")
                appendLine()
                appendLine("== recent msg_id distribution ==")
                if (msgDist.isEmpty()) appendLine("empty")
                msgDist.forEach { (msgId, count) -> appendLine("$msgId=$count") }
                appendLine()
                appendLine("== monitor store ==")
                val snapshot = LocalBattleMonitorStore.latest()
                if (snapshot == null) {
                    appendLine("empty (no 5026/5028 world-scene payload parsed on this device)")
                } else {
                    appendLine("captured_at=${snapshot.capturedAt}")
                    appendLine("source_message=${snapshot.sourceMessageId} label=${snapshot.sourceLabel}")
                    appendLine("teams=${snapshot.teamIds.size} moves=${snapshot.moves.size} subjects=${snapshot.subjects.size}")
                    appendLine("raw_length=${snapshot.rawLength} marker=${snapshot.marker}")
                    appendLine("observed_area=${snapshot.observedArea}")
                    snapshot.moves.take(10).forEach { move ->
                        // dist/now make the speed checkable against the game's own 距离/行军时间:
                        // the game shows 速度 = 距离 ÷ 时间, and whether begin..arrive is the whole
                        // march is the open question these two extra fields answer.
                        val dist = if (move.fromWid > 0 && move.toWid > 0) {
                            maxOf(
                                kotlin.math.abs(move.fromWid / 10_000 - move.toWid / 10_000),
                                kotlin.math.abs(move.fromWid % 10_000 - move.toWid % 10_000),
                            )
                        } else {
                            0
                        }
                        appendLine(
                            "move team=${move.teamId} owner=${move.ownerName}/${move.ownerUnion} " +
                                "state=${move.moveType} from=${move.fromXy} to=${move.toXy} " +
                                "begin=${move.startTime} arrive=${move.arriveTime} " +
                                "dist=$dist now=${System.currentTimeMillis() / 1000} " +
                                "heroType=${move.armyHeroType} facade=${move.armyFacadeList} " +
                                "newTroops=${facadeTroops(move.armyFacadeList)} " +
                                "speed=${move.speedCellsPerHour}(${move.speedSource}) cost=${move.unitTimeCost} " +
                                "stateId=${move.stateId} resideWid=${move.resideWid} stayWid=${move.stayWid} " +
                                "resideTime=${move.resideTime}",
                        )
                    }
                }
                // Compact one-line summaries survive the server's 64 KiB upload cap and do not depend on
                // the target tuple happening to be in the first 1,600 characters of a large slot-6 frame.
                // Scan persisted frames as well as memory so installing this diagnostic build does not erase
                // the evidence collected by the previous build.
                appendLine()
                appendLine("== persisted army troop fields (field 15 triples) ==")
                val persistedArmyDiagnostics = loadPersistedArmyDiagnostics()
                appendLine(
                    "army_frames_scanned=${persistedArmyDiagnostics.armyFramesScanned} " +
                        "subject_frames_scanned=${persistedArmyDiagnostics.subjectFramesScanned} " +
                        "tuples_found=${persistedArmyDiagnostics.totalTuples} " +
                        "tuples_printed=${persistedArmyDiagnostics.entries.size}",
                )
                if (persistedArmyDiagnostics.entries.isEmpty()) appendLine("empty")
                persistedArmyDiagnostics.entries.forEach { entry ->
                    appendLine(
                        "army_tuple team=${entry.teamId} owner=${entry.ownerName}/${entry.ownerUnion} " +
                            "subject=${entry.subjectId} fields=${entry.fieldCount} " +
                            "facade=${entry.facade} troops=${entry.troops} oldHeroType=${entry.oldHeroType}",
                    )
                }

                // Keep a few raw heads for structural debugging, after the compact summaries so truncation
                // cannot hide the requested teams.
                appendLine()
                appendLine("== world scene armies raw (slot 6, newest first) ==")
                val armyFrames = LocalStzbRepository.loadRecentSlotPayloads(6, 3)
                if (armyFrames.isEmpty()) {
                    appendLine("empty")
                } else {
                    armyFrames.forEachIndexed { idx, raw ->
                        appendLine("--- slot6 frame=$idx len=${raw.length} ---")
                        appendLine(raw.take(1600))
                    }
                }
                // A scout team can leave the map view before the report is written, and the report used to
                // keep only the newest snapshot. Keep the last few distinct armies instead, newest first.
                appendLine()
                appendLine("== recent distinct armies (from the last ${LocalBattleMonitorStore.history().size} snapshots) ==")
                val seen = LinkedHashMap<String, LocalTeamMove>()
                for (frame in LocalBattleMonitorStore.history()) {
                    for (move in frame.moves) {
                        val key = "${move.teamId}:${move.startTime}"
                        if (seen.size >= 40) break
                        seen.getOrPut(key) { move }
                    }
                    if (seen.size >= 40) break
                }
                for (move in seen.values) {
                    appendLine(
                        "army team=${move.teamId} owner=${move.ownerName} state=${move.moveType} " +
                            "from=${move.fromXy} to=${move.toXy} begin=${move.startTime} " +
                            "arrive=${move.arriveTime} heroType=${move.armyHeroType} " +
                            "facade=${move.armyFacadeList} newTroops=${facadeTroops(move.armyFacadeList)} " +
                            "speed=${move.speedCellsPerHour}(${move.speedSource}) cost=${move.unitTimeCost}",
                    )
                }
                appendLine()
                appendLine("== upstream requests (oldest first) ==")
                // Tapping a tile makes the game ask its server about that tile. That request is the
                // only way to know which tile the user is looking at, so its decoded body has to be
                // in here for "点开一格看敌军" to work without typing coordinates.
                UpstreamSniffer.lines().forEach { appendLine(it) }
                appendLine()
                appendLine("== recent packets preview ==")
                packets.take(80).forEachIndexed { idx, packet ->
                    appendLine("-- packet ${idx + 1} --")
                    appendLine("msg_id=${packet.msgId}")
                    appendLine("decode=${packet.decodeKind}")
                    appendLine("type=${packet.dataType}")
                    appendLine("stream=${packet.streamName}")
                    appendLine("preview=${packet.preview}")
                    appendLine("raw_hex_prefix=${packet.rawHex.take(240)}")
                }
                appendLine()
                appendLine("== capture runtime ==")
                appendLine("native_ready=${TProxyService.isNativeReady()}")
                appendLine("socks_connections=${LocalSocksCaptureServer.acceptedConnectionCount()}")
                appendLine("capture_root=${LocalStzbCaptureWriter.captureRoot(context).absolutePath}")
                appendLine()
                appendLine("== tile raw tuple ==")
                appendLine("filter=${com.local.stzb.diagnostics.OverlayFocus.lastFilterText}")
                appendLine(
                    "tapped=${com.local.stzb.diagnostics.OverlayFocus.lastTappedWid}" +
                        "@${com.local.stzb.diagnostics.OverlayFocus.lastTappedAt}" +
                        " seen=${com.local.stzb.diagnostics.OverlayFocus.lastTappedSeenAt}" +
                        " now=${System.currentTimeMillis() / 1000}",
                )
                val wid = com.local.stzb.diagnostics.OverlayFocus.lastCoordinateWid
                appendLine("wid=$wid")
                if (wid > 0) {
                    // Largest frames first (baselines), then the newest deltas as a supplement.
                    val frames = (LocalStzbRepository.loadLargestSlotPayloads(14, 12) +
                        LocalStzbRepository.loadRecentSlotPayloads(14, 40)).distinct()
                    appendLine("worldChunks frames kept=${frames.size}")
                    if (frames.isEmpty()) {
                        appendLine("worldChunks slot empty (no complete 5026 baseline yet)")
                    } else {
                        val candidates = listOf(wid, wid - 1, wid + 1, wid - 10_000, wid + 10_000)
                        for (candidate in candidates) {
                            val key = "\"" + candidate + "\":"
                            var matches = 0
                            for ((frameIndex, frame) in frames.withIndex()) {
                                var from = 0
                                while (true) {
                                    val at = frame.indexOf(key, from)
                                    if (at < 0) break
                                    from = at + key.length
                                    // Print every frame that mentions the tile, complete, so a value that
                                    // changes over time (like 耐久 347/600) is visible.
                                    appendLine("--- tile $candidate frame=$frameIndex ---")
                                    appendLine(frame.substring(at, minOf(frame.length, at + 900)))
                                    matches++
                                    if (matches >= 8) break
                                }
                                if (matches >= 8) break
                            }
                            if (matches == 0) appendLine("--- tile $candidate: not found in ${frames.size} frames ---")
                        }
                        // Troops sitting on the tile: the user says one standby + two garrisoned.
                        appendLine("--- armies at $wid ---")
                        val snapshotMoves = LocalBattleMonitorStore.latest()?.moves.orEmpty()
                        val onTile = snapshotMoves.filter {
                            it.resideWid == wid || it.stayWid == wid || it.currentWid == wid || it.toWid == wid
                        }
                        if (onTile.isEmpty()) appendLine("none in monitor snapshot (${snapshotMoves.size} moves known)")
                        onTile.forEach { move ->
                            appendLine(
                                "army team=${move.teamId} owner=${move.ownerName} state=${move.moveType} " +
                                    "reside=${move.resideWid} stay=${move.stayWid} cur=${move.currentWid} " +
                                    "heroType=${move.armyHeroType}",
                            )
                        }
                        // Structure reference: one arbitrary tile with its neighbours from the newest frame.
                        appendLine("--- newest-frame sample ---")
                        appendLine(frames.first().substring(0, minOf(frames.first().length, 500)))
                    }
                }
                appendLine()
                appendLine("== packet timeline (newest first) ==")
                // A tile tap only shows up as "these ids arrived at this second", so print raw times.
                val timeline = LocalStzbRepository.loadPacketTimeline(300)
                if (timeline.isEmpty()) appendLine("empty")
                timeline.forEach { (at, msgId) ->
                    appendLine(stampFormat.format(Date(at)) + " " + msgId)
                }
                appendLine()
                appendLine("== packet log tail ==")
                // The in-memory log is where parse results land ("5028 本机监控：teams=… moves=…" or
                // "本机解析失败：槽位=…"), and it is the only place that says why a payload was
                // dropped. Persist it before the process dies with the capture session.
                PacketLogStore.snapshot().takeLast(60).forEach { appendLine(it) }
            },
            Charsets.UTF_8,
        )
        return file
    }

    private data class SubjectLabel(val name: String, val unionName: String)

    private data class ArmyTupleDiagnostic(
        val teamId: Int,
        val subjectId: Int,
        val ownerName: String,
        val ownerUnion: String,
        val fieldCount: Int,
        val facade: String,
        val troops: String,
        val oldHeroType: String,
    )

    private data class PersistedArmyDiagnostics(
        val armyFramesScanned: Int,
        val subjectFramesScanned: Int,
        val totalTuples: Int,
        val entries: List<ArmyTupleDiagnostic>,
    )

    /**
     * Extract compact troop-field rows from persisted world-scene frames.
     *
     * The app process restarts during an APK upgrade, so the in-memory monitor history is empty immediately
     * afterwards. The SQLite slot history survives the upgrade and contains the exact tuples we need. Recent
     * frames catch current deltas; largest frames catch full 5026 baselines where an arbitrary army may occur.
     */
    private fun loadPersistedArmyDiagnostics(): PersistedArmyDiagnostics {
        val armyFrames = (
            LocalStzbRepository.loadRecentSlotPayloads(6, 500) +
                LocalStzbRepository.loadLargestSlotPayloads(6, 80)
            ).distinct()
        val subjectFrames = (
            LocalStzbRepository.loadRecentSlotPayloads(1, 500) +
                LocalStzbRepository.loadLargestSlotPayloads(1, 80)
            ).distinct()

        val subjects = LinkedHashMap<Int, SubjectLabel>()
        subjectFrames.forEach { raw ->
            runCatching {
                val root = JSONObject(raw)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val subjectId = key.toIntOrNull() ?: continue
                    val tuple = root.optJSONArray(key) ?: continue
                    if (subjects.containsKey(subjectId)) continue
                    val unionName = tuple.optJSONArray(12)?.optString(2, "").orEmpty()
                    subjects[subjectId] = SubjectLabel(tuple.optString(0, ""), unionName)
                }
            }
        }

        val tuples = LinkedHashMap<Int, JSONArray>()
        armyFrames.forEach { raw ->
            runCatching {
                val root = JSONObject(raw)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val teamId = key.toIntOrNull() ?: continue
                    val tuple = root.optJSONArray(key) ?: continue
                    if (tuple.length() <= 15 || tuples.containsKey(teamId)) continue
                    tuples[teamId] = tuple
                }
            }
        }

        val currentTeamIds = LocalStzbRepository.loadMonitorMoves(0).map { it.teamId }.toSet()
        // Put the protocol-verification examples first. This is diagnostic-only and makes sure a 64 KiB
        // server cap cannot hide the teams whose real troop kinds were supplied during this investigation.
        val focusTeamIds = setOf(45508893, 59911794, 67407071, 67407073, 67407074, 73309171)
        val entries = tuples.map { (teamId, tuple) ->
            val subjectId = tuple.optInt(1, 0)
            val owner = subjects[subjectId]
            val facade = tuple.optString(15, "").trim()
            ArmyTupleDiagnostic(
                teamId = teamId,
                subjectId = subjectId,
                ownerName = owner?.name.orEmpty(),
                ownerUnion = owner?.unionName.orEmpty(),
                fieldCount = tuple.length(),
                facade = facade,
                troops = facadeTroops(facade),
                oldHeroType = tuple.optString(16, "").trim(),
            )
        }.sortedBy { entry ->
            when {
                entry.teamId in focusTeamIds -> 0
                entry.teamId in currentTeamIds -> 1
                else -> 2
            }
        }.take(180)

        return PersistedArmyDiagnostics(
            armyFramesScanned = armyFrames.size,
            subjectFramesScanned = subjectFrames.size,
            totalTuples = tuples.size,
            entries = entries,
        )
    }

    /** New field-15 shape: one `facadeId,unknown,troopKind` triple per hero slot. */
    private fun facadeTroops(raw: String): String {
        if (raw.isBlank()) return ""
        val groups = raw.trim().trimEnd(';').split(';')
        if (groups.isEmpty() || groups.size > 3) return ""
        val kinds = ArrayList<Int>(groups.size)
        for (group in groups) {
            val parts = group.split(',').map { it.trim().toIntOrNull() ?: return "" }
            if (parts.size != 3) return ""
            val kind = parts[2]
            if (kind !in 0..3) return ""
            kinds += kind
        }
        return kinds.joinToString(",")
    }
}
