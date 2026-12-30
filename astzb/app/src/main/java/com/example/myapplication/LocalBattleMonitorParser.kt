package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject

object LocalBattleMonitorParser {

    fun tryParse(packet: LocalStzbPacket) {
        if (packet.msgId != "5026" && packet.msgId != "5028") return
        val parsed = parse(
            raw = packet.decodedText,
            plainText = packet.preview,
            sourceLabel = packet.streamName.ifBlank { packet.msgId },
        ) ?: run {
            PacketLogStore.add("${packet.msgId} 本机解析失败：槽位=${slotCountOf(packet.decodedText)}（需要 >= $WORLD_SCENE_SLOT_COUNT）")
            return
        }
        // Which scene entry is "me": only the one whose key (world player id) or main-city wid matches an
        // id taken from our own Tb_user_* rows. Everything else is somebody else's city.
        parsed.subjects.forEach { subject ->
            com.local.stzb.sync.SelfAccount.observeSceneEntry(
                key = subject.id.toLong(),
                mainCityWid = subject.displayId.toLong(),
                name = subject.name,
                unionName = subject.unionName,
            )
        }
        val published = LocalBattleMonitorStore.update(parsed, packet.msgId)
        if (published) {
            LocalBattleMonitorStore.latest()?.let { LocalStzbRepository.saveBattleMonitor(it, packet.msgId) }
        }
        PacketLogStore.add(
            "${packet.msgId} 本机监控：teams=${parsed.teamIds.size} moves=${parsed.moves.size} users=${parsed.subjects.size} deleted=${parsed.deletedTeamIds.size} marker=${parsed.marker}"
        )
    }

    internal fun parse(raw: String, plainText: String = "", sourceLabel: String = ""): LocalBattleMonitorSnapshot? {
        val data = parseJsonArray(raw) ?: return null
        // The PC client sends a 31-slot world-scene list; the mobile client appends three more slots
        // at the end (34 observed on 9.x phone builds). Slots 0..30 keep their meaning — verified
        // against real captures: 18=serverOrderId, 20=blockInfo, 29=realMarch — so requiring an
        // exact count threw away every single 5026/5028 payload the phone received.
        val slotCount = data.length()
        if (slotCount < WORLD_SCENE_SLOT_COUNT) return null
        val subjects = linkedMapOf<Int, LocalSubject>()
        val mapStates = linkedMapOf<Int, LocalMapState>()
        val moves = mutableListOf<LocalTeamMove>()
        val teamIds = mutableListOf<Int>()

        data.optJSONObject(MAP_USERS_SLOT)?.let { users ->
            forEachEntry(users) { objId, value ->
                if (value !is JSONArray || value.length() < 25 || value.opt(0) !is String) return@forEachEntry
                val extra = value.optJSONArray(12)
                subjects[objId] = LocalSubject(
                    id = objId,
                    name = value.optString(0, ""),
                    displayId = value.optInt(1, 0),
                    forceId = value.optInt(2, 0),
                    unionName = extra?.optString(2, "").orEmpty(),
                    blockIndex = MAP_USERS_SLOT,
                )
            }
        }

        data.optJSONObject(WORLD_CHUNKS_SLOT)?.let { chunks ->
            forEachEntry(chunks) { wid, value ->
                if (value is JSONObject) {
                    mapStates[wid] = LocalMapState(wid, value.length(), WORLD_CHUNKS_SLOT, value.toString())
                }
            }
        }

        data.optJSONObject(ARMIES_SLOT)?.let { armies ->
            forEachEntry(armies) { armyId, value ->
                if (value !is JSONArray || value.length() == 0 || value.opt(0) !is Number) return@forEachEntry
                armyTupleToMove(armyId, value, subjects)?.let { move ->
                    moves += move
                    teamIds += armyId
                }
            }
        }

        if (teamIds.isEmpty() && mapStates.isNotEmpty()) {
            teamIds += mapStates.keys
        }
        val entities = buildList {
            addAll(genericEntities("strategy", data.opt(4)))
            addAll(genericEntities("nation_strategy", data.opt(5)))
            addAll(genericEntities("war_ship", data.opt(8)))
            addAll(genericEntities("assist_army", data.opt(10)))
            addAll(genericEntities("army_group", data.opt(12)))
            addAll(genericEntities("short_message", data.opt(13)))
            addAll(genericEntities("ext_garrison", data.opt(16)))
            addAll(genericEntities("manor_family", data.opt(19)))
            addAll(genericEntities("career_support", data.opt(24)))
        }
        val directEntityDeletes = entities
            .filter(LocalWorldEntity::deleted)
            .groupBy(LocalWorldEntity::category, LocalWorldEntity::entityId)

        // The army tuple carries no speed field: speed lives in slot 29 (realMarch) as seconds per
        // cell. Attach it to the moves we just parsed, and fall back to "distance / travel time"
        // when that slot was not part of this packet.
        val realMarches = data.optJSONObject(REAL_MARCH_SLOT)?.let { marches ->
            buildList {
                forEachEntry(marches) { id, value ->
                    if (value is JSONArray && value.length() >= 14) {
                        add(LocalRealMarch(
                            id = id,
                            lastWid = value.optInt(0),
                            currentWid = value.optInt(1),
                            currentArriveTime = value.optLong(2),
                            nextWid = value.optInt(3),
                            nextBeginTime = value.optLong(4),
                            nextNeedTime = value.optLong(5),
                            nextSpendTime = value.optLong(6),
                            pathId = value.optInt(7),
                            unitTimeCost = value.optInt(8),
                            marchType = value.optInt(9),
                            belongId = value.optInt(10),
                            morale = value.optInt(11),
                            moraleStayLastCalcTime = value.optLong(12),
                            moraleHungryLastCalcTime = value.optLong(13),
                        ))
                    }
                }
            }
        }.orEmpty()
        val marchById = realMarches.associateBy { it.id }
        for (index in moves.indices) {
            moves[index] = moves[index].withSpeed(marchById[moves[index].realMarchId])
        }

        return LocalBattleMonitorSnapshot(
            teamIds = teamIds.distinct(),
            moves = moves,
            subjects = subjects.values.toList(),
            mapStates = mapStates.values.toList(),
            observedArea = intList(data.opt(17)),
            marker = data.optInt(18, 0),
            rawLength = data.length(),
            plainText = plainText.trim(),
            sourceLabel = sourceLabel.trim(),
            deletedTeamIds = buildList {
                val deleted = data.optJSONArray(DELETED_ARMIES_SLOT)
                if (deleted != null) for (index in 0 until deleted.length()) deleted.optInt(index).takeIf { it > 0 }?.let(::add)
            }.distinct(),
            directDeletedTeamIds = buildList {
                data.optJSONObject(ARMIES_SLOT)?.let { armies ->
                    forEachEntry(armies) { id, value -> if (value is JSONArray && value.optInt(0, -1) == 0) add(id) }
                }
            }.distinct(),
            blockMode = data.optJSONArray(BLOCK_INFO_SLOT)?.optInt(0, 0) ?: 0,
            blockId = data.optJSONArray(BLOCK_INFO_SLOT)?.optInt(1, 0) ?: 0,
            blockArmyIds = data.optJSONObject(BLOCK_ARMIES_SLOT)?.let { blocks ->
                buildMap {
                    forEachEntry(blocks) { id, value ->
                        val ids = value as? JSONArray ?: return@forEachEntry
                        put(id, buildList { for (index in 0 until ids.length()) ids.optInt(index).takeIf { it > 0 }?.let(::add) })
                    }
                }
            }.orEmpty(),
            clearChunks = data.optJSONObject(CLEAR_CHUNKS_SLOT)?.let { chunks ->
                buildMap {
                    forEachEntry(chunks) { wid, value ->
                        val chunkTypes = value as? JSONArray ?: return@forEachEntry
                        put(wid, buildList {
                            for (index in 0 until chunkTypes.length()) {
                                chunkTypes.optString(index).takeIf(String::isNotBlank)?.let(::add)
                            }
                        })
                    }
                }
            }.orEmpty(),
            realMarches = realMarches,
            changedTeamIds = moves.map { it.teamId },
            entities = entities.filterNot(LocalWorldEntity::deleted),
            directDeletedEntityIds = directEntityDeletes.mapValues { (_, ids) -> ids.distinct() },
            deletedEntityIds = buildMap {
                mergeDeleteIds("war_ship", idList(data.optJSONArray(9)))
                mergeDeleteIds("assist_army", idList(data.optJSONArray(11)))
                mergeDeleteIds("career_support", idList(data.optJSONArray(25)))
                mergeDeleteIds("short_message", idList(data.optJSONArray(26)))
                mergeDeleteIds("strategy", idList(data.optJSONArray(27)))
            },
            blockShipIds = blockMemberships(data.optJSONObject(22)),
            blockAssistArmyIds = blockMemberships(data.optJSONObject(23)),
            tileArmies = parseTileArmies(data.optJSONObject(TILE_GARRISON_SLOT)),
            slotPayloads = (0 until slotCount).associateWith { index ->
                data.opt(index)?.toString() ?: "null"
            },
        )
    }

    /**
     * `{wid: {armyId: ownerUserId}}` from slot 16.
     *
     * The official client sends the roster as a flat pair list; an odd-length list is malformed and is
     * dropped rather than half-read, the same rule the reference client applies (`len(v)%2 != 0`).
     */
    internal fun parseTileArmies(slot: JSONObject?): Map<Int, Map<Int, Long>> {
        if (slot == null) return emptyMap()
        val out = linkedMapOf<Int, Map<Int, Long>>()
        forEachEntry(slot) { wid, value ->
            if (wid <= 0) return@forEachEntry
            val roster = value as? JSONArray ?: return@forEachEntry
            if (roster.length() % 2 != 0) return@forEachEntry
            val ids = linkedMapOf<Int, Long>()
            var index = 0
            while (index + 1 < roster.length()) {
                val armyId = roster.optInt(index, 0)
                val owner = roster.optLong(index + 1, 0L)
                if (armyId > 0 && owner > 0L) ids[armyId] = owner
                index += 2
            }
            out[wid] = ids
        }
        return out
    }

    /**
     * One 32-field army tuple -> [LocalTeamMove]. Shared by the world scene (slot 6) and by the tile
     * garrison answer (`5042`), which returns the very same tuple shape (`enemy_garrison.go:39-51`).
     */
    private fun armyTupleToMove(
        armyId: Int,
        value: JSONArray,
        subjects: Map<Int, LocalSubject>,
    ): LocalTeamMove? {
        if (value.length() == 0 || value.opt(0) !is Number) return null
        if (value.optInt(0, 0) == 0 || value.length() < 32) return null
        val subjectId = value.optInt(1, 0)
        val subject = subjects[subjectId]
        val fromWid = value.optInt(2, 0)
        val toWid = value.optInt(3, 0)
        val resideWid = value.optInt(10, 0)
        val stayWid = value.optInt(11, 0)
        return LocalTeamMove(
            teamId = armyId,
            moveType = value.optInt(0, 0),
            subjectId = subjectId,
            ownerUid = subjectId,
            ownerName = subject?.name.orEmpty(),
            ownerUnion = subject?.unionName.orEmpty(),
            fromWid = fromWid,
            toWid = toWid,
            currentWid = stayWid.takeIf { it > 0 } ?: resideWid,
            fromXy = widToXy(fromWid),
            toXy = widToXy(toWid),
            currentXy = widToXy(stayWid.takeIf { it > 0 } ?: resideWid),
            startTime = value.optLong(4, 0L),
            arriveTime = value.optLong(5, 0L),
            speed = 0,
            armyGroupId = value.optInt(6, 0),
            centerWid = value.optInt(7, 0),
            targetType = value.optInt(9, 0),
            resideWid = resideWid,
            stayWid = stayWid,
            invitedUserId = value.optInt(14, 0),
            armyFacadeList = value.optString(15, ""),
            // 2026-12-16 game update: field 16 came through empty for every army (own included).
            // Until the new layout is confirmed from raw diagnostics, fall back to any other field
            // that still carries the `base,adv;base,adv;…` shape so troop chips and matching keep working.
            armyHeroType = value.optString(16, "").ifBlank { movedArmyHeroType(value) },
            emotion = value.optString(17, ""),
            battleEffect = value.optString(18, ""),
            seriousInjuryTime = value.optLong(21, 0L),
            fortArmyGroup = value.optInt(22, 0),
            resideTime = value.optLong(23, 0L),
            siegeCampNextAttackTime = value.optLong(24, 0L),
            morale = value.optInt(27, 0),
            realMarchId = value.optInt(28, 0),
            buffIdList = value.optString(29, ""),
            obstacleWid = value.optInt(30, 0),
            battleShow = value.optString(31, ""),
            stateId = if (value.length() > 32 && !value.isNull(32)) value.optInt(32) else null,
        )
    }

    /**
     * Finds the `army_hero_type` string when the expected field (index 16) is blank.
     *
     * `army_hero_type` is `base,adv;base,adv;…` with `base` ∈ {1,2,3} (or `-1,-1` for an empty slot) and
     * `adv` in 0..99 (e.g. `2,22;1,32;2,32;`, `3,3;-1,-1;-1,-1;`). No other army field carries this shape,
     * so a match anywhere in the tuple is a safe stand-in until we know where the update put it.
     */
    internal fun movedArmyHeroType(value: JSONArray): String {
        for (index in 6 until value.length()) {
            if (index == 16) continue
            val candidate = value.optString(index, "").trim()
            if (candidate.isNotEmpty() && isArmyHeroTypeString(candidate)) return candidate
        }
        return ""
    }

    internal fun isArmyHeroTypeString(raw: String): Boolean {
        val groups = raw.trim().trimEnd(';').split(';')
        if (groups.isEmpty() || groups.size > 4) return false
        var filled = 0
        for (group in groups) {
            val parts = group.split(',').map { it.trim().toIntOrNull() ?: return false }
            if (parts.size != 2) return false
            val base = parts[0]
            val adv = parts[1]
            if (base == -1 && adv == -1) continue
            if (base !in 1..3 || adv !in 0..99) return false
            filled++
        }
        return filled in 1..3
    }

    /**
     * A `5042 [wid]` answer: `[{armyId: <32-field tuple>}, …]` for the tile the client just opened.
     *
     * This is the reference client's `decodeGarrison(raw, 5042, wid)` path — it feeds the same tuple
     * decoder as slot 6 and then replaces the identity-only roster rows with full ones. We do not send
     * the request (we are a proxy); we attribute the answer to the most recent uplink `5042`.
     */
    internal fun parseGarrisonDetail(packet: LocalStzbPacket): List<LocalTeamMove> {
        val root = parseJsonArray(packet.decodedText) ?: return emptyList()
        val armies = root.optJSONObject(0) ?: return emptyList()
        val frame = LocalBattleMonitorStore.latest()
        val subjects = frame?.subjects?.associateBy { it.id }.orEmpty()
        val marches = frame?.realMarches?.associateBy { it.id }.orEmpty()
        val out = mutableListOf<LocalTeamMove>()
        forEachEntry(armies) { armyId, value ->
            if (value is JSONArray) {
                armyTupleToMove(armyId, value, subjects)?.let { out += it.withSpeed(marches[it.realMarchId]) }
            }
        }
        return out
    }

    /**
     * Merge a tile garrison answer into the live view: the armies become full rows (hero types, arrival
     * time, state) and the tile roster is replaced by exactly the ids the server returned.
     *
     * Returns how many armies were applied; 0 means the body carried nothing usable.
     */
    internal fun applyGarrison(packet: LocalStzbPacket, wid: Int): Int {
        val moves = parseGarrisonDetail(packet)
        if (moves.isEmpty() || wid <= 0) return 0
        val frame = LocalBattleMonitorStore.latest()
        LocalBattleMonitorStore.update(
            LocalBattleMonitorSnapshot(
                teamIds = moves.map { it.teamId },
                moves = moves,
                subjects = frame?.subjects.orEmpty(),
                mapStates = emptyList(),
                marker = SPECIAL_ORDER_ID,
                rawLength = 0,
                tileArmies = mapOf(wid to moves.associate { it.teamId to it.ownerUid.toLong() }),
                capturedAt = System.currentTimeMillis(),
            ),
            GARRISON_DETAIL_MSG_ID,
        )
        return moves.size
    }

    private fun genericEntities(category: String, value: Any?): List<LocalWorldEntity> {
        val obj = value as? JSONObject ?: return emptyList()
        return buildList {
            forEachEntry(obj) { id, raw ->
                val deleted = raw is JSONArray && raw.length() > 0 && raw.optInt(0, -1) == 0
                add(LocalWorldEntity(category, id, raw.toString(), deleted))
            }
        }
    }

    private fun idList(value: JSONArray?): List<Int> = buildList {
        if (value != null) for (index in 0 until value.length()) {
            value.optInt(index).takeIf { it > 0 }?.let(::add)
        }
    }.distinct()

    private fun blockMemberships(value: JSONObject?): Map<Int, List<Int>> = value?.let { blocks ->
        buildMap {
            forEachEntry(blocks) { blockId, raw ->
                val ids = raw as? JSONArray ?: return@forEachEntry
                put(blockId, idList(ids))
            }
        }
    }.orEmpty()

    private fun MutableMap<String, List<Int>>.mergeDeleteIds(category: String, ids: List<Int>) {
        if (ids.isNotEmpty()) put(category, (get(category).orEmpty() + ids).distinct())
    }

    private fun parseJsonArray(raw: String): JSONArray? {
        val text = raw.trim().trimEnd('\u0000').trim()
        if (text.isBlank()) return null
        val normalized = text.replace(Regex("(?<=[{,])\\s*(\\d+)\\s*(?=:)"), "\"$1\"")
        return runCatching { JSONArray(normalized) }.getOrNull()
    }

    /**
     * Slot 17 (observedMapArea) as a flat list of numbers.
     *
     * The shape is not documented: it may be four grid coordinates or a pair of wids, so it is kept
     * verbatim and interpreted by the overlay, which only needs a bounding box.
     */
    private fun intList(value: Any?): List<Int> {
        val array = value as? JSONArray ?: return emptyList()
        val result = ArrayList<Int>(array.length())
        for (index in 0 until array.length()) {
            val item = array.opt(index)
            if (item is Number) result += item.toInt()
        }
        return result
    }

    /** Slot count for diagnostics: tells us why a payload was rejected without shipping the payload. */
    private fun slotCountOf(raw: String): Int = parseJsonArray(raw)?.length() ?: 0

    /**
     * Speed handling.
     *
     * realMarch gives "seconds per cell" directly, which is the number the game uses for march
     * timing (base speed plus the +80 march bonus shows up here). When the packet has no slot 29 we
     * fall back to the route: cells between the two coordinates over the travel time.
     */
    private fun LocalTeamMove.withSpeed(march: LocalRealMarch?): LocalTeamMove {
        val cost = march?.unitTimeCost?.takeIf { it > 0 } ?: 0
        val distance = gridDistance(fromWid, toWid)
        val travel = arriveTime - startTime
        // The route average is the primary number: the game stores per-cell cost as whole seconds
        // (127 speed -> 28 s/cell), and 3600/28 rounds to 129, two cells off. Distance over the real
        // travel time lands on 127 and absorbs terrain/road differences.
        val computed = if (distance > 0 && travel > 0) {
            kotlin.math.round(distance * 3_600.0 / travel).toInt()
        } else {
            0
        }
        val resolved = if (computed > 0) computed else if (cost > 0) speedFromCost(cost) else 0
        return copy(
            unitTimeCost = cost,
            speedCellsPerHour = resolved,
            speedSource = when {
                computed > 0 -> "route"
                cost > 0 -> "realMarch"
                else -> ""
            },
        )
    }

    /**
     * Convert the game's per-cell cost into cells per hour.
     *
     * The unit of `unit_time_cost` is not documented and the raw value is kept verbatim in the move
     * so a mis-scaled number is visible instead of silently wrong: a 127-speed march needs ~28.3 s
     * per cell, which the game may store as 28 (seconds) or 283 (tenths). Small values are read as
     * seconds, values from 200 up as tenths of a second.
     */
    private fun speedFromCost(cost: Int): Int {
        val seconds = if (cost >= 200) cost / 10.0 else cost.toDouble()
        return kotlin.math.round(3_600.0 / seconds).toInt()
    }

    /** Chebyshev distance: STZB marches move in eight directions, one cell per step. */
    private fun gridDistance(fromWid: Int, toWid: Int): Int {
        if (fromWid <= 0 || toWid <= 0) return 0
        val rowDelta = kotlin.math.abs(fromWid / 10_000 - toWid / 10_000)
        val colDelta = kotlin.math.abs(fromWid % 10_000 - toWid % 10_000)
        return maxOf(rowDelta, colDelta)
    }

    private fun forEachEntry(obj: JSONObject, block: (objId: Int, value: Any) -> Unit) {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val objId = key.toIntOrNull() ?: continue
            if (objId <= 0) continue
            obj.opt(key)?.let { block(objId, it) }
        }
    }

    private fun widToXy(wid: Int): String {
        if (wid <= 0) return ""
        return "${wid / 10000},${wid % 10000}"
    }

    private const val WORLD_SCENE_SLOT_COUNT = 31
    private const val MAP_USERS_SLOT = 1
    private const val ARMIES_SLOT = 6
    private const val DELETED_ARMIES_SLOT = 7
    private const val WORLD_CHUNKS_SLOT = 14
    private const val CLEAR_CHUNKS_SLOT = 15

    /**
     * `ReceiveNewExtGarrisonDataParam`: 地块 -> `[部队ID, 玩家ID, 部队ID, 玩家ID, ...]`.
     *
     * This is the authoritative "which armies are standing on this tile" index, and the one thing our panel
     * used to guess instead: it filtered armies by `toWid`/`currentWid` and hoped. The reference client
     * (`enemy_protocol.go`, slot `list[16]`) reads exactly this slot, and marks those armies with
     * `GarrisonWid = wid` before anything else, which is why a tile's army list follows a tapped tile there.
     */
    private const val TILE_GARRISON_SLOT = 16

    private const val BLOCK_INFO_SLOT = 20
    private const val BLOCK_ARMIES_SLOT = 21
    private const val REAL_MARCH_SLOT = 29

    /** A `5042` answer is not a map baseline: it carries no order, so it must skip the marker check. */
    private const val SPECIAL_ORDER_ID = -999999999
    private const val GARRISON_DETAIL_MSG_ID = "5042"
}

data class LocalBattleMonitorSnapshot(
    val teamIds: List<Int>,
    val moves: List<LocalTeamMove>,
    val subjects: List<LocalSubject>,
    val mapStates: List<LocalMapState>,
    val marker: Int,
    val rawLength: Int,
    val plainText: String = "",
    val sourceLabel: String = "",
    val deletedTeamIds: List<Int> = emptyList(),
    val directDeletedTeamIds: List<Int> = emptyList(),
    val blockMode: Int = 0,
    val blockId: Int = 0,
    val blockArmyIds: Map<Int, List<Int>> = emptyMap(),
    val clearChunks: Map<Int, List<String>> = emptyMap(),
    val realMarches: List<LocalRealMarch> = emptyList(),
    val changedTeamIds: List<Int> = moves.map { it.teamId },
    val sourceMessageId: String = "",
    val entities: List<LocalWorldEntity> = emptyList(),
    val deletedEntityIds: Map<String, List<Int>> = emptyMap(),
    val directDeletedEntityIds: Map<String, List<Int>> = emptyMap(),
    val blockShipIds: Map<Int, List<Int>> = emptyMap(),
    val blockAssistArmyIds: Map<Int, List<Int>> = emptyMap(),
    /** Visible map area from slot 17 (5026 only); empty when the packet had none. */
    val observedArea: List<Int> = emptyList(),
    /**
     * Slot 16: `wid -> (armyId -> ownerUserId)`, the armies standing on each tile. Empty when the packet
     * carried no roster for the tiles it covers (a delta only lists the tiles that changed).
     */
    val tileArmies: Map<Int, Map<Int, Long>> = emptyMap(),
    val slotPayloads: Map<Int, String> = emptyMap(),
    val capturedAt: Long = System.currentTimeMillis(),
)

data class LocalWorldEntity(
    val category: String,
    val entityId: Int,
    val rawJson: String,
    val deleted: Boolean = false,
)

data class LocalRealMarch(
    val id: Int,
    val lastWid: Int,
    val currentWid: Int,
    val currentArriveTime: Long,
    val nextWid: Int,
    val nextBeginTime: Long,
    val nextNeedTime: Long,
    val nextSpendTime: Long,
    val pathId: Int,
    val unitTimeCost: Int,
    val marchType: Int,
    val belongId: Int,
    val morale: Int,
    val moraleStayLastCalcTime: Long,
    val moraleHungryLastCalcTime: Long,
)

data class LocalTeamMove(
    val teamId: Int,
    val moveType: Int,
    val subjectId: Int,
    val ownerUid: Int,
    val ownerName: String,
    val ownerUnion: String,
    val fromWid: Int,
    val toWid: Int,
    val currentWid: Int,
    val fromXy: String,
    val toXy: String,
    val currentXy: String,
    val startTime: Long,
    val arriveTime: Long,
    val speed: Int,
    /** Seconds per map cell, straight from the realMarch slot; 0 when that slot was absent. */
    val unitTimeCost: Int = 0,
    /** Cells per hour, from realMarch when available and otherwise derived from the route. */
    val speedCellsPerHour: Int = 0,
    /** "realMarch" | "computed" | "" — tells us how much to trust the number. */
    val speedSource: String = "",
    val armyGroupId: Int = 0,
    val centerWid: Int = 0,
    val targetType: Int = 0,
    val resideWid: Int = 0,
    val stayWid: Int = 0,
    val invitedUserId: Int = 0,
    val armyFacadeList: String = "",
    val armyHeroType: String = "",
    val emotion: String = "",
    val battleEffect: String = "",
    val seriousInjuryTime: Long = 0,
    val fortArmyGroup: Int = 0,
    val resideTime: Long = 0,
    val siegeCampNextAttackTime: Long = 0,
    val morale: Int = 0,
    val realMarchId: Int = 0,
    val buffIdList: String = "",
    val obstacleWid: Int = 0,
    val battleShow: String = "",
    val stateId: Int? = null,
)

data class LocalSubject(
    val id: Int,
    val name: String,
    val displayId: Int,
    val forceId: Int,
    val unionName: String,
    val blockIndex: Int,
)

data class LocalMapState(
    val wid: Int,
    val stateCount: Int,
    val blockIndex: Int,
    val chunksJson: String = "{}",
)

object LocalBattleMonitorStore {
    private var latest: LocalBattleMonitorSnapshot? = null
    private val history = ArrayDeque<LocalBattleMonitorSnapshot>()
    private val currentMoves = linkedMapOf<Int, LocalTeamMove>()
    private val currentSubjects = linkedMapOf<Int, LocalSubject>()
    private val pendingFullMoves = linkedMapOf<Int, LocalTeamMove>()
    private val pendingFullSubjects = linkedMapOf<Int, LocalSubject>()
    private val currentEntities = linkedMapOf<Pair<String, Int>, LocalWorldEntity>()
    private val pendingFullEntities = linkedMapOf<Pair<String, Int>, LocalWorldEntity>()
    private val pendingFullMapStates = linkedMapOf<Int, LocalMapState>()
    private val pendingFullRealMarches = linkedMapOf<Int, LocalRealMarch>()
    private val pendingFullBlockArmies = linkedMapOf<Int, MutableSet<Int>>()
    private val pendingFullBlockShips = linkedMapOf<Int, MutableSet<Int>>()
    private val pendingFullBlockAssistArmies = linkedMapOf<Int, MutableSet<Int>>()
    private val pendingFullSlots = linkedMapOf<Int, String>()
    private val armyBlocks = linkedMapOf<Int, MutableSet<Int>>()
    private val shipBlocks = linkedMapOf<Int, MutableSet<Int>>()
    private val assistArmyBlocks = linkedMapOf<Int, MutableSet<Int>>()

    /**
     * Accumulated slot-16 tile rosters: `wid -> (armyId -> ownerUserId)`.
     *
     * A 5026 baseline replaces it; a 5028 delta only carries the tiles that changed, so each listed tile
     * replaces its own roster and every army in it is removed from the tile it used to stand on. An army is
     * on exactly one tile — the reference client enforces the same rule (`enemies.go`, the `Garrisons`
     * loop) and without it a moved garrison shows up on both its old and its new tile.
     */
    private val currentTileArmies = linkedMapOf<Int, LinkedHashMap<Int, Long>>()
    private var assemblingFullSnapshot = false
    private var fullSnapshotMarker = -1
    private const val HISTORY_LIMIT = 50

    @Synchronized
    fun update(snapshot: LocalBattleMonitorSnapshot, sourceMessageId: String = "5028"): Boolean {
        if (sourceMessageId == "5026") {
            if (!assemblingFullSnapshot) {
                pendingFullMoves.clear()
                pendingFullSubjects.clear()
                pendingFullEntities.clear()
                pendingFullMapStates.clear()
                pendingFullRealMarches.clear()
                pendingFullBlockArmies.clear()
                pendingFullBlockShips.clear()
                pendingFullBlockAssistArmies.clear()
                pendingFullSlots.clear()
                armyBlocks.clear()
                shipBlocks.clear()
                assistArmyBlocks.clear()
                assemblingFullSnapshot = true
            }
            snapshot.subjects.forEach { pendingFullSubjects[it.id] = it }
            snapshot.moves.forEach { pendingFullMoves[it.teamId] = it }
            snapshot.entities.forEach { pendingFullEntities[it.category to it.entityId] = it }
            snapshot.mapStates.forEach { pendingFullMapStates[it.wid] = it }
            snapshot.realMarches.forEach { pendingFullRealMarches[it.id] = it }
            mergePendingMemberships(pendingFullBlockArmies, snapshot.blockArmyIds)
            mergePendingMemberships(pendingFullBlockShips, snapshot.blockShipIds)
            mergePendingMemberships(pendingFullBlockAssistArmies, snapshot.blockAssistArmyIds)
            snapshot.slotPayloads.forEach { (index, raw) ->
                pendingFullSlots[index] = mergeSlotPayload(pendingFullSlots[index], raw)
            }
            snapshot.blockArmyIds.forEach { (block, ids) -> ids.forEach { armyBlocks.getOrPut(it, ::linkedSetOf).add(block) } }
            snapshot.blockShipIds.forEach { (block, ids) -> ids.forEach { shipBlocks.getOrPut(it, ::linkedSetOf).add(block) } }
            snapshot.blockAssistArmyIds.forEach { (block, ids) -> ids.forEach { assistArmyBlocks.getOrPut(it, ::linkedSetOf).add(block) } }
            if (snapshot.marker <= 0) return false
            currentSubjects.clear()
            currentSubjects.putAll(pendingFullSubjects)
            currentMoves.clear()
            pendingFullMoves.forEach { (id, move) -> currentMoves[id] = move.withSubject(currentSubjects) }
            pendingFullSubjects.clear()
            pendingFullMoves.clear()
            currentEntities.clear()
            currentEntities.putAll(pendingFullEntities)
            pendingFullEntities.clear()
            assemblingFullSnapshot = false
            fullSnapshotMarker = snapshot.marker
        } else {
            // A 5026 baseline only arrives when the client (re)loads the world scene. Starting the
            // tunnel mid-session therefore leaves us with deltas alone, and rejecting them meant the
            // overlay stayed empty all game. Deltas carry full army tuples for whatever changed, so
            // apply them anyway; the marker check below only guards ordering once a baseline exists.
            val hasBaseline = fullSnapshotMarker >= 0
            if (hasBaseline && snapshot.marker != SPECIAL_ORDER_ID && snapshot.marker <= fullSnapshotMarker) return false
            snapshot.subjects.forEach { currentSubjects[it.id] = it }
            snapshot.entities.forEach { currentEntities[it.category to it.entityId] = it }
            snapshot.directDeletedEntityIds.forEach { (category, ids) ->
                ids.forEach { currentEntities.remove(category to it) }
            }
            snapshot.directDeletedTeamIds.forEach { id ->
                armyBlocks.remove(id)
                currentMoves.remove(id)
            }
            if (snapshot.blockMode == 2 && snapshot.blockId > 0) {
                snapshot.moves.forEach { armyBlocks.getOrPut(it.teamId, ::linkedSetOf).add(snapshot.blockId) }
                snapshot.deletedTeamIds.forEach { id ->
                    armyBlocks[id]?.remove(snapshot.blockId)
                    if (armyBlocks[id].isNullOrEmpty()) { armyBlocks.remove(id); currentMoves.remove(id) }
                }
                removeScopedEntities("war_ship", snapshot.deletedEntityIds["war_ship"].orEmpty(), snapshot.blockId, shipBlocks)
                removeScopedEntities("assist_army", snapshot.deletedEntityIds["assist_army"].orEmpty(), snapshot.blockId, assistArmyBlocks)
            }
            snapshot.deletedEntityIds.forEach { (category, ids) ->
                if (category != "war_ship" && category != "assist_army") {
                    ids.forEach { currentEntities.remove(category to it) }
                }
            }
        }
        snapshot.moves.forEach { move ->
            currentMoves[move.teamId] = move.withSubject(currentSubjects)
        }
        // Slot 16 is the tile -> army roster: apply it for baselines and deltas alike (a delta only lists the
        // tiles that changed, which is exactly the per-tile replace this needs).
        snapshot.tileArmies.forEach { (wid, roster) -> applyTileRoster(wid, roster) }
        // An army the map deleted must not linger in a tile roster either.
        (snapshot.deletedTeamIds + snapshot.directDeletedTeamIds).forEach { id ->
            currentTileArmies.values.forEach { roster -> roster.remove(id) }
        }
        val previousArea = latest?.observedArea.orEmpty()
        val published = if (sourceMessageId == "5026") snapshot.copy(
            mapStates = pendingFullMapStates.values.toList(),
            entities = currentEntities.values.toList(),
            realMarches = pendingFullRealMarches.values.toList(),
            blockArmyIds = pendingFullBlockArmies.mapValues { it.value.toList() },
            blockShipIds = pendingFullBlockShips.mapValues { it.value.toList() },
            blockAssistArmyIds = pendingFullBlockAssistArmies.mapValues { it.value.toList() },
            slotPayloads = pendingFullSlots.toMap(),
        ) else snapshot
        latest = published.copy(
            // Only a 5026 carries the observed area (slot 17). A 5028 delta was publishing its own
            // empty list, which wiped the centre - and with no centre the overlay filters every army
            // away and shows an empty panel even though it knows about teams.
            observedArea = published.observedArea.ifEmpty { previousArea },
            moves = currentMoves.values.toList(),
            teamIds = currentMoves.keys.toList(),
            subjects = currentSubjects.values.toList(),
            entities = currentEntities.values.toList(),
            tileArmies = currentTileArmies.mapValues { it.value.toMap() },
            sourceMessageId = sourceMessageId,
        )
        val merged = checkNotNull(latest)
        val last = history.firstOrNull()
        if (last == null || last.marker != merged.marker || last.rawLength != merged.rawLength || last.teamIds != merged.teamIds || last.moves != merged.moves) {
            history.addFirst(merged)
            while (HISTORY_LIMIT > 0 && history.size > HISTORY_LIMIT) history.removeLast()
        }
        return true
    }

    @Synchronized
    fun latest(): LocalBattleMonitorSnapshot? = latest

    /**
     * Replace one tile's roster and keep every army on exactly one tile.
     *
     * Same rule as the reference client: an army that appears in this tile's roster is removed from every
     * other tile's roster. Without it a garrison that moved from A to B shows on both tiles, which is the
     * "army list did not follow the tile" complaint in its most confusing form.
     */
    private fun applyTileRoster(wid: Int, roster: Map<Int, Long>) {
        if (wid <= 0) return
        val target = currentTileArmies.getOrPut(wid, ::LinkedHashMap)
        target.clear()
        target.putAll(roster)
        if (roster.isEmpty()) return
        for ((otherWid, other) in currentTileArmies) {
            if (otherWid == wid) continue
            roster.keys.forEach { other.remove(it) }
        }
    }

    /** `armyId -> wid` for the armies the map told us are standing on a tile. */
    @Synchronized
    fun tileOfArmy(): Map<Int, Int> = buildMap {
        currentTileArmies.forEach { (wid, roster) -> roster.keys.forEach { put(it, wid) } }
    }

    @Synchronized
    fun history(): List<LocalBattleMonitorSnapshot> = history.toList()

    @Synchronized
    fun clear() {
        latest = null
        currentMoves.clear()
        currentSubjects.clear()
        pendingFullMoves.clear()
        pendingFullSubjects.clear()
        currentEntities.clear()
        pendingFullEntities.clear()
        pendingFullMapStates.clear()
        pendingFullRealMarches.clear()
        pendingFullBlockArmies.clear()
        pendingFullBlockShips.clear()
        pendingFullBlockAssistArmies.clear()
        pendingFullSlots.clear()
        armyBlocks.clear()
        shipBlocks.clear()
        assistArmyBlocks.clear()
        currentTileArmies.clear()
        assemblingFullSnapshot = false
        fullSnapshotMarker = -1
        history.clear()
    }

    private fun LocalTeamMove.withSubject(subjects: Map<Int, LocalSubject>): LocalTeamMove {
        val subject = subjects[subjectId] ?: return this
        return copy(ownerUid = subjectId, ownerName = subject.name, ownerUnion = subject.unionName)
    }

    private fun removeScopedEntities(
        category: String,
        ids: List<Int>,
        blockId: Int,
        memberships: MutableMap<Int, MutableSet<Int>>,
    ) {
        ids.forEach { id ->
            memberships[id]?.remove(blockId)
            if (memberships[id].isNullOrEmpty()) {
                memberships.remove(id)
                currentEntities.remove(category to id)
            }
        }
    }

    private fun mergePendingMemberships(
        target: MutableMap<Int, MutableSet<Int>>,
        incoming: Map<Int, List<Int>>,
    ) {
        incoming.forEach { (blockId, ids) -> target.getOrPut(blockId, ::linkedSetOf).addAll(ids) }
    }

    private fun mergeSlotPayload(previous: String?, incoming: String): String {
        if (previous == null || previous in setOf("{}", "[]", "null", "")) return incoming
        if (incoming in setOf("{}", "[]", "null", "")) return previous
        val previousObject = runCatching { JSONObject(previous) }.getOrNull()
        val incomingObject = runCatching { JSONObject(incoming) }.getOrNull()
        if (previousObject != null && incomingObject != null) {
            val keys = incomingObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                previousObject.put(key, incomingObject.opt(key))
            }
            return previousObject.toString()
        }
        val previousArray = runCatching { JSONArray(previous) }.getOrNull()
        val incomingArray = runCatching { JSONArray(incoming) }.getOrNull()
        if (previousArray != null && incomingArray != null) {
            for (index in 0 until incomingArray.length()) previousArray.put(incomingArray.opt(index))
            return previousArray.toString()
        }
        return incoming
    }

    private const val SPECIAL_ORDER_ID = -999999999
}
