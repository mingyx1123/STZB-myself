package com.example.myapplication

import org.json.JSONArray
import org.json.JSONObject

object LocalAuxiliaryParser {

    fun tryParse(packet: LocalStzbPacket) {
        if (packet.msgId == "103") {
            val teamUsers = parseTeamUserRows(packet)
            if (teamUsers.isNotEmpty()) {
                LocalStzbRepository.saveTeamUsers(teamUsers)
                PacketLogStore.add("103 同盟成员专表入库：${teamUsers.size} 人")
            }
        }
        if (packet.msgId == "5026") {
            val cells = parseMapCellRows(packet)
            if (cells.isNotEmpty()) {
                LocalStzbRepository.saveMapCells(cells)
                PacketLogStore.add("5026 地图格子专表入库：${cells.size} 个")
            }
        }
        if (packet.msgId == "700") {
            val (unions, players) = parseRankRows(packet)
            if (unions.isNotEmpty() || players.isNotEmpty()) {
                LocalStzbRepository.saveUnionRanks(unions, players)
                PacketLogStore.add("700 排行专表入库：同盟=${unions.size} 玩家=${players.size}")
            }
        }
        if (packet.msgId == "510") {
            parsePlayerStatsRow(packet)?.let {
                LocalStzbRepository.savePlayerStats(it)
                PacketLogStore.add("510 玩家统计专表入库：${it.userName.ifBlank { it.userId.toString() }}")
            }
        }
        if (packet.msgId == "780") {
            val rows = parseAnnouncementRows(packet)
            if (rows.isNotEmpty()) {
                LocalStzbRepository.saveAnnouncements(rows)
                PacketLogStore.add("780 公告专表入库：${rows.size} 条")
            }
        }
        if (packet.msgId == "671") {
            val rows = parseHeroUnlockRows(packet)
            if (rows.isNotEmpty()) {
                LocalStzbRepository.saveHeroUnlocks(rows)
                PacketLogStore.add("671 武将解锁专表入库：${rows.size} 条")
            }
        }
        if (packet.msgId == "21") {
            // msg 21 is the clicked-cell detail, e.g. ["广平要塞","茶颜丨无形","炸天丨满江红",…]:
            // [0] landmark/facility name, [1] owning player, [2] that player's alliance. It says
            // nothing about *us* (that is the role-login packet's job), and the owner of a cell we
            // happened to tap is not an account of this device — so it is stored as a tile record
            // and never reported as an account.
            val detail = parseTileDetailRow(packet)
            if (detail != null) {
                val owner = detail.ownerName.trim()
                // Bound to the tile that was just opened: the panel shows name / owner / durability for the
                // cell the user is looking at, which is what "这里的资料" means for a watchtower or a fort.
                com.local.stzb.diagnostics.OverlayFocus.rememberTileDetail(
                    name = detail.tileName,
                    owner = detail.ownerName,
                    union = detail.unionName,
                    durability = detail.durability,
                    durabilityMax = detail.durabilityMax,
                )
                PacketLogStore.add(
                    "21 地块详情：${detail.tileName.ifBlank { "未知地块" }}" +
                        if (owner.isEmpty()) "（无归属玩家）" else " 归属=$owner"
                )
            }
        }
        if (packet.msgId == "6243") {
            val rows = parseZonePlayerRows(packet)
            if (rows.isNotEmpty()) {
                LocalStzbRepository.saveZonePlayers(rows)
                PacketLogStore.add("6243 战区玩家专表入库：${rows.size} 人")
            }
        }
        if (packet.msgId == "90005") {
            val rows = parseDbSyncRows(packet)
            if (rows.isNotEmpty()) {
                LocalStzbRepository.saveDbSync(rows)
                PacketLogStore.add("90005 db_sync 专表入库：${rows.size} 条")
            }
            // Tb_user_* tables are our own user rows; their ids are the only proof we have of "me".
            val ownBefore = com.local.stzb.sync.SelfAccount.name
            parseOwnUserIds(packet).forEach { com.local.stzb.sync.SelfAccount.noteOwnId(it) }
            // `Tb_user_city` carries our main city's wid: the one own cell the panel can jump to without a tap.
            parseMainCityWid(packet)?.let { com.local.stzb.sync.SelfAccount.noteMainCityWid(it) }
            val ownIds = parseOwnUserIds(packet).distinct()
            if (ownIds.isNotEmpty() && ownBefore.isBlank()) {
                PacketLogStore.add("90005 识别到自身用户ID：${ownIds.joinToString(",")}（等世界场景解析名字）")
            }
        }
        if (packet.msgId == "4155") {
            parseFort(packet)?.let { fort ->
                com.local.stzb.sync.WorldForts.put(fort)
                PacketLogStore.add(
                    "4155 要塞：${fort.name.ifBlank { "wid=${fort.wid}" }} " +
                        "耐久=${fort.durability}/${fort.durabilityMax} 驻军=${fort.garrison.size} 支 / " +
                        "${fort.garrison.sumOf { it.heroes.size }} 将"
                )
            }
        }
        if (packet.msgId == "5042") {
            // The tile's own army roster (`RequestArmyAssistData`): the reply is attributed to the last
            // `5042 [wid]` the client sent, because the protocol has no request id.
            val wid = com.local.stzb.diagnostics.TileQuery.recentWid()
            if (wid == null) {
                PacketLogStore.add("5042 地块部队：没有匹配的上行查询，已丢弃")
            } else {
                val count = LocalBattleMonitorParser.applyGarrison(packet, wid)
                PacketLogStore.add("5042 地块部队：wid=$wid 部队=$count 支")
            }
        }
        if (packet.msgId == "301") {
            parseMarchRow(packet)?.let {
                LocalStzbRepository.saveMarchEvent(it)
                PacketLogStore.add("301 玩家行军专表入库：wid=${it.wid} 队伍=${it.troopCount}")
            }
        }
        val records = businessRecords(packet)
        if (records.isNotEmpty()) {
            LocalStzbRepository.saveRecords(records)
            PacketLogStore.add("${packet.msgId} 本机业务记录入库：${records.size} 条 type=${records.first().type}")
        }
    }

    internal fun businessRecords(packet: LocalStzbPacket): List<LocalRecord> = when (packet.msgId) {
            "103" -> parseTeamUsers(packet)
            "510" -> parsePlayerStats(packet)
            "5026" -> parseMapCells(packet)
            "6314" -> parseUnionBuildingHelp(packet)
            "301" -> parseMarch(packet)
            "700" -> parseRanks(packet)
            "780" -> parseAnnouncements(packet)
            "671" -> parseHeroUnlock(packet)
            "21" -> parseTileDetail(packet)
            "6243" -> parseZonePlayers(packet)
            "90005" -> parseDbSync(packet)
            "10", "92" -> parseFullBattleRaw(packet)
            else -> emptyList()
        }

    private fun parseTeamUsers(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            if (row.length() < 31) return@mapNotNull null
            val uid = row.optLong(0, 0L)
            val name = row.optString(1, "")
            if (uid <= 0L && name.isBlank()) return@mapNotNull null
            LocalRecord(
                type = "team_user",
                key = uid.toString(),
                title = name.ifBlank { "uid:$uid" },
                subtitle = "势力=${row.optInt(8, 0)} 武勋=${row.optInt(10, 0)} 分组=${row.optString(13, "")}",
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    internal fun parseTeamUserRows(packet: LocalStzbPacket): List<LocalTeamUser> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            if (row.length() < 31) return@mapNotNull null
            val uid = row.optLong(0, 0L)
            val name = row.optString(1, "")
            if (uid <= 0L && name.isBlank()) return@mapNotNull null
            LocalTeamUser(
                uid = uid,
                name = name,
                contributeTotal = row.optInt(2, 0),
                contributeWeek = row.optInt(7, 0),
                pos = row.optInt(3, 0),
                wid = row.optInt(6, 0),
                power = row.optInt(8, 0),
                wuxun = row.optInt(10, 0),
                groupName = row.optString(13, ""),
                headId = row.optInt(16, 0),
                headFrame = row.optString(17, ""),
                weekWuxun = row.optInt(26, 0),
                totalWuxun = row.optInt(27, 0),
                heroConfigId = 0,
                teamId = 0,
                heroSkills = "",
                joinTime = row.optLong(30, 0L),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parsePlayerStats(packet: LocalStzbPacket): List<LocalRecord> {
        val obj = jsonObject(packet.decodedText) ?: return emptyList()
        val uid = obj.optLong("userid", 0L)
        if (uid <= 0L) return emptyList()
        return listOf(
            LocalRecord(
                type = "player_stats",
                key = uid.toString(),
                title = obj.optString("user_name", "uid:$uid"),
                subtitle = "城=${obj.optInt("city_count")} 地=${obj.optInt("land_count")} 武勋=${obj.optInt("wuxun_total")}",
                rawJson = obj.toString(),
                sourceMsgId = packet.msgId,
            )
        )
    }

    private fun parsePlayerStatsRow(packet: LocalStzbPacket): LocalPlayerStats? {
        val obj = jsonObject(packet.decodedText) ?: return null
        val uid = obj.optLong("userid", 0L)
        if (uid <= 0L) return null
        return LocalPlayerStats(
            userId = uid,
            userName = obj.optString("user_name", ""),
            cityCount = obj.optInt("city_count", 0),
            landCount = obj.optInt("land_count", 0),
            forceMax = obj.optInt("force_max", 0),
            powerMax = obj.optInt("power_max", 0),
            season = obj.optInt("season", 0),
            wuxunTotal = obj.optInt("wuxun_total", 0),
            wuxunCurrentWeek = obj.optInt("wuxun_cur_week", 0),
            wuxunLastWeek = obj.optInt("wuxun_last_week", 0),
            killEnemyCount = obj.optInt("kill_enemy_count", 0),
            killEnemyCurrentWeek = obj.optInt("kill_enemy_count_cur_week", obj.optInt("kill_enemy_cur_week", 0)),
            killAiTotal = obj.optInt("kill_ai_total", 0),
            destroyBuild = obj.optInt("destroy_build", 0),
            grabLandCount = obj.optInt("grab_land_count", 0),
            npcCityDestroy = obj.optInt("npc_city_destroy", 0),
            npcCityKill = obj.optInt("npc_city_kill", 0),
            cfgDbId = obj.optInt("cfg_db_id", 0),
            rawJson = obj.toString(),
            sourceMsgId = packet.msgId,
        )
    }

    private fun parseMapCells(packet: LocalStzbPacket): List<LocalRecord> {
        return extractMapCellEntries(packet).take(500).map { entry ->
            LocalRecord(
                type = "map_cell",
                key = entry.wid.toString(),
                title = entry.name.ifBlank { "地块 ${entry.wid}" },
                subtitle = "type=${entry.cellType} cfg=${entry.configId} key=${entry.key}",
                rawJson = entry.payload.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseMapCellRows(packet: LocalStzbPacket): List<LocalMapCell> {
        return extractMapCellEntries(packet).map { entry ->
            LocalMapCell(
                wid = entry.wid,
                x = entry.wid / 10000,
                y = entry.wid % 10000,
                cellType = entry.cellType,
                typeName = localCellTypeName(entry.cellType),
                buildingId = entry.configId,
                ownerName = entry.ownerName,
                cityName = entry.name,
                parentWid = entry.parentWid,
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun extractMapCellEntries(packet: LocalStzbPacket): List<MapCellEntry> {
        val text = normalizeJsKeys(packet.decodedText)
        val root = jsonArray(text) ?: return emptyList()
        val out = linkedMapOf<Int, MapCellEntry>()

        fun addEntry(key: String, arr: JSONArray) {
            val entry = arr.toMapCellEntry(key) ?: return
            out[entry.wid] = entry
        }

        fun collect(value: Any?) {
            when (value) {
                is JSONObject -> {
                    val keys = value.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val child = value.opt(key)
                        if (key.toIntOrNull() != null) {
                            when (child) {
                                is JSONArray -> addEntry(key, child)
                                is JSONObject -> child.optJSONArray("0")?.let { addEntry(key, it) } ?: collect(child)
                                else -> Unit
                            }
                        } else {
                            collect(child)
                        }
                    }
                }
                is JSONArray -> {
                    for (idx in 0 until value.length()) collect(value.opt(idx))
                }
            }
        }

        // 5026/5028 world chunks live only in top-level slot [14]. Do not
        // recursively scan subjects, armies, unions, or other slots: their
        // numeric keys can look like WIDs and overwrite real map cells.
        val chunks = root.optJSONObject(14) ?: return emptyList()
        collect(chunks)
        if (out.isEmpty()) {
            PacketLogStore.add("5026 地图格子解析未命中已知结构：${packet.preview.take(120)}")
        }
        return out.values.toList()
    }

    private fun JSONArray.toMapCellEntry(key: String): MapCellEntry? {
        if (length() < 2) return null
        val first = opt(0)
        return if (first is String) {
            val wid = optInt(1, 0)
            if (wid <= 0) return null
            MapCellEntry(
                key = key,
                wid = wid,
                name = first,
                cellType = optInt(2, 0),
                configId = optInt(2, 0),
                ownerName = "",
                parentWid = key.toIntOrNull() ?: 0,
                payload = this,
            )
        } else {
            val wid = key.toIntOrNull() ?: return null
            MapCellEntry(
                key = key,
                wid = wid,
                name = optString(6, optString(5, "")),
                cellType = optInt(0, 0),
                configId = optInt(1, 0),
                ownerName = optString(5, ""),
                parentWid = optInt(7, 0),
                payload = this,
            )
        }
    }

    private fun localCellTypeName(cellType: Int): String {
        return when (cellType) {
            1 -> "土地"
            2 -> "城池"
            3 -> "关卡"
            4 -> "码头"
            5 -> "要塞"
            6 -> "军营"
            7 -> "城区"
            else -> "type$cellType"
        }
    }

    private data class MapCellEntry(
        val key: String,
        val wid: Int,
        val name: String,
        val cellType: Int,
        val configId: Int,
        val ownerName: String,
        val parentWid: Int,
        val payload: JSONArray,
    )

    private fun parseUnionBuildingHelp(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            if (row.length() < 3) return@mapNotNull null
            val recordId = row.optLong(0, 0L)
            if (recordId <= 0L) return@mapNotNull null
            LocalRecord(
                type = "union_building_help",
                key = recordId.toString(),
                title = "同盟建筑互助",
                subtitle = "记录 $recordId · 互助数据已保留",
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseMarch(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        val wid = arr.optInt(0, 0)
        val troops = arr.optJSONArray(1) ?: JSONArray()
        return listOf(
            LocalRecord(
                type = "march",
                key = "${wid}:${packet.rawHex.hashCode()}",
                title = "行军目标 $wid",
                subtitle = "troops=${troops.length()} dist=${arr.optInt(3, 0)}",
                rawJson = arr.toString(),
                sourceMsgId = packet.msgId,
            )
        )
    }

    private fun parseMarchRow(packet: LocalStzbPacket): LocalMarchEvent? {
        val arr = jsonArray(packet.decodedText) ?: return null
        val wid = arr.optInt(0, 0)
        if (wid <= 0) return null
        val troops = arr.optJSONArray(1) ?: JSONArray()
        return LocalMarchEvent(
            wid = wid,
            dist = arr.optInt(3, 0),
            troopCount = troops.length(),
            troopsJson = troops.toString(),
            sourceMsgId = packet.msgId,
        )
    }

    private fun parseRanks(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        val rows = arr.optJSONArray(4) ?: return emptyList()
        return (0 until rows.length()).mapNotNull { idx ->
            val row = rows.optJSONArray(idx) ?: return@mapNotNull null
            val rank = row.optInt(0, idx + 1)
            val obj = row.optJSONObject(1) ?: return@mapNotNull null
            val type = if (obj.has("union_id")) "union_rank" else if (obj.has("user_id") || obj.has("role_id")) "player_power_rank" else return@mapNotNull null
            val key = obj.optString("union_id", obj.optString("user_id", obj.optString("role_id", rank.toString())))
            LocalRecord(
                type = type,
                key = key,
                title = obj.optString("name", key),
                subtitle = "rank=$rank power=${obj.optLong("power", 0L)} force=${obj.optLong("force", 0L)}",
                rawJson = obj.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseRankRows(packet: LocalStzbPacket): Pair<List<LocalUnionRank>, List<LocalPlayerPowerRank>> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList<LocalUnionRank>() to emptyList()
        val rows = arr.optJSONArray(4) ?: return emptyList<LocalUnionRank>() to emptyList()
        val unions = mutableListOf<LocalUnionRank>()
        val players = mutableListOf<LocalPlayerPowerRank>()
        for (idx in 0 until rows.length()) {
            val row = rows.optJSONArray(idx) ?: continue
            val rank = row.optInt(0, idx + 1)
            val obj = row.optJSONObject(1) ?: continue
            if (obj.has("union_id") && obj.has("name") && hasUnionShape(obj)) {
                unions += LocalUnionRank(
                    unionId = obj.optInt("union_id", 0),
                    name = obj.optString("name", ""),
                    level = obj.optInt("level", 0),
                    power = obj.optLong("power", 0L),
                    force = obj.optLong("force", 0L),
                    totalMember = obj.optInt("total_member", obj.optInt("user_count", 0)),
                    occupyCityValue = obj.optInt("occupy_city_value", obj.optInt("branch_city_count", 0)),
                    totalNpcCity = obj.optInt("total_npc_city", obj.optInt("city_count", 0)),
                    region = obj.optInt("region", 0),
                    area = obj.optInt("area", 0),
                    rank = rank,
                    refreshTime = obj.optLong("refresh_time", 0L),
                    sourceMsgId = packet.msgId,
                )
            } else if (obj.has("user_id") || obj.has("role_id")) {
                players += LocalPlayerPowerRank(
                    userId = obj.optLong("user_id", 0L),
                    roleId = obj.optString("role_id", ""),
                    name = obj.optString("name", ""),
                    power = obj.optLong("power", 0L),
                    force = obj.optLong("force", 0L),
                    area = obj.optInt("area", 0),
                    region = obj.optInt("region", 0),
                    landCount = obj.optInt("land_count", 0),
                    fortCount = obj.optInt("fort_count", 0),
                    branchCityCount = obj.optInt("branch_city_count", 0),
                    shuChengCount = obj.optInt("shu_cheng_count", 0),
                    refreshTime = obj.optLong("refresh_time", 0L),
                    rank = rank,
                    sourceMsgId = packet.msgId,
                )
            }
        }
        return unions to players
    }

    private fun hasUnionShape(obj: JSONObject): Boolean {
        return listOf("user_count", "city_count", "total_member", "total_npc_city", "boss", "state")
            .any { obj.has(it) }
    }

    private fun parseAnnouncements(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            val title = row.optString(0, "")
            val content = row.optString(1, "")
            if (title.isBlank() && content.isBlank()) return@mapNotNull null
            val annId = row.optString(4, "${row.optLong(2, 0L)}:$idx")
            LocalRecord(
                type = "announcement",
                key = annId,
                title = title.ifBlank { "公告 $annId" },
                subtitle = content.take(80),
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseAnnouncementRows(packet: LocalStzbPacket): List<LocalAnnouncement> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            val title = row.optString(0, "")
            val content = row.optString(1, "")
            if (title.isBlank() && content.isBlank()) return@mapNotNull null
            val pubTime = row.optLong(2, 0L)
            LocalAnnouncement(
                annId = row.optLong(4, if (pubTime > 0L) pubTime else idx.toLong()),
                title = title,
                content = content,
                pubTime = pubTime,
                annType = row.optInt(3, 0),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseHeroUnlock(packet: LocalStzbPacket): List<LocalRecord> {
        return packet.decodedText.split(';').mapNotNull { part ->
            val seg = part.trim().split(',')
            if (seg.size < 2) return@mapNotNull null
            val heroId = seg[0].toLongOrNull() ?: return@mapNotNull null
            val ts = seg[1].toLongOrNull() ?: 0L
            LocalRecord(
                type = "hero_unlock",
                key = "$heroId:$ts",
                title = "武将$heroId",
                subtitle = "unlock=$ts",
                rawJson = part,
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseHeroUnlockRows(packet: LocalStzbPacket): List<LocalHeroUnlock> {
        return packet.decodedText.split(';').mapNotNull { part ->
            val seg = part.trim().split(',')
            if (seg.size < 2) return@mapNotNull null
            val heroId = seg[0].toLongOrNull() ?: return@mapNotNull null
            val ts = seg[1].toLongOrNull() ?: 0L
            if (heroId <= 0L) return@mapNotNull null
            LocalHeroUnlock(
                heroId = heroId,
                heroName = HeroNameResolver.nameOf(heroId),
                unlockTime = ts,
                sourceMsgId = packet.msgId,
            )
        }
    }

    /** msg 21 body: [地块/建筑名, 归属玩家, 归属同盟, …]. The uplink form is just [row, col]. */
    private fun parseTileDetail(packet: LocalStzbPacket): List<LocalRecord> {
        val detail = parseTileDetailRow(packet) ?: return emptyList()
        return listOf(
            LocalRecord(
                type = "tile_detail",
                key = "tile:${detail.tileName}:${detail.ownerName}",
                title = detail.tileName.ifBlank { "地块详情" },
                subtitle = buildString {
                    append("归属=")
                    append(detail.ownerName.ifBlank { "无" })
                    if (detail.unionName.isNotBlank()) append("（${detail.unionName}）")
                    append(" 耐久=")
                    append(detail.durability)
                    append("/")
                    append(detail.durabilityMax)
                },
                rawJson = detail.raw,
                sourceMsgId = packet.msgId,
            )
        )
    }

    internal fun parseTileDetailRow(packet: LocalStzbPacket): LocalTileDetail? {
        val arr = jsonArray(packet.decodedText) ?: return null
        // The uplink request shares this id but is a two-number array; require the response shape.
        if (arr.length() < 10 || arr.opt(0) !is String || arr.opt(1) !is String) return null
        return LocalTileDetail(
            tileName = arr.optString(0, ""),
            ownerName = arr.optString(1, ""),
            unionName = arr.optString(2, ""),
            durability = arr.optInt(4, 0),
            durabilityMax = arr.optInt(5, 0),
            raw = arr.toString(),
        )
    }

    /**
     * The only account a clicked cell may contribute: the player who owns it.
     *
     * Kept out of the device-reporting path on purpose — the owner of a cell the user tapped is not an
     * account of this device. Kept here because the 记录 tab still shows it.
     */
    internal fun tileOwner(detail: LocalTileDetail): String = detail.ownerName.trim()

    /**
     * Ids from `Tb_user_*` rows (90005): these tables are the signed-in user's own records, so every id
     * in them belongs to us. Most carry the world player id, `Tb_user_city` carries the main-city wid;
     * both are usable as answers to "which entry in the scene is me".
     */
    internal fun parseOwnUserIds(packet: LocalStzbPacket): List<Long> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        val ids = mutableListOf<Long>()
        for (index in 0 until arr.length()) {
            val row = arr.optJSONArray(index) ?: continue
            val table = row.optString(1, "")
            if (!table.startsWith("Tb_user")) continue
            val data = row.optJSONArray(2) ?: continue
            for (slot in 1..2) {
                val value = data.opt(slot)
                if (value is Number) {
                    val id = value.toLong()
                    if (id > 0L) ids += id
                }
            }
        }
        return ids
    }

    /**
     * Our main city cell from a `Tb_user_city` row: `[0, 7921118, 3, 30156]` -> 7921118 (792,1118).
     *
     * That is the only one of our own cells we can name without a tap: the client never requests its own
     * tiles, so no `21` arrives for them.
     */
    internal fun parseMainCityWid(packet: LocalStzbPacket): Int? {
        val arr = jsonArray(packet.decodedText) ?: return null
        for (index in 0 until arr.length()) {
            val row = arr.optJSONArray(index) ?: continue
            if (row.optString(1, "") != "Tb_user_city") continue
            val data = row.optJSONArray(2) ?: continue
            val value = data.opt(1)
            if (value is Number) {
                val wid = value.toInt()
                // A main city wid is row*10000+col, so it must land inside the map grid.
                if (wid / 10_000 in 1..9999 && wid % 10_000 in 1..9999) return wid
            }
        }
        return null
    }

    /**
     * One `4155` answer: `[wid, ownerUserId, name, durability, durabilityMax, type, ownerName, [], [rows…]]`.
     *
     * Rows are **per hero**, not per army (field names from the reference client's `enemy_garrison.go`):
     * `[0]` army id, `[3]` player, `[4]` hero id, `[5]` level, `[13]` 红度, `[15]` skills, `[16]` 兵种.
     * Rows sharing an army id are one team.
     */
    internal fun parseFort(packet: LocalStzbPacket): com.local.stzb.sync.WorldFort? {
        val arr = jsonArray(packet.decodedText) ?: return null
        if (arr.length() < 8) return null
        val wid = arr.optInt(0, 0)
        if (wid / 10_000 !in 1..9999 || wid % 10_000 !in 1..9999) return null
        val rows = arr.optJSONArray(8)
        val byArmy = LinkedHashMap<Long, Triple<String, Int, MutableList<com.local.stzb.sync.GarrisonHero>>>()
        for (index in 0 until (rows?.length() ?: 0)) {
            val row = rows?.optJSONArray(index) ?: continue
            val armyId = row.optLong(0, 0L)
            if (armyId <= 0L) continue
            val heroId = row.optLong(4, 0L)
            if (heroId <= 0L) continue
            val entry = byArmy.getOrPut(armyId) {
                Triple(row.optString(3, "").trim(), row.optInt(8, 0), mutableListOf())
            }
            entry.third += com.local.stzb.sync.GarrisonHero(
                id = heroId,
                level = row.optInt(5, 0),
                red = row.optInt(13, 0),
                troop = row.optInt(16, 0).takeIf { it in 1..3 } ?: 0,
                skills = parseSkillIds(row.optString(15, "")),
            )
        }
        return com.local.stzb.sync.WorldFort(
            wid = wid,
            name = arr.optString(2, "").trim(),
            ownerUserId = arr.optLong(1, 0L),
            ownerName = arr.optString(6, "").trim(),
            durability = arr.optInt(3, 0),
            durabilityMax = arr.optInt(4, 0),
            garrison = byArmy.map { (armyId, value) ->
                com.local.stzb.sync.GarrisonTeam(armyId, value.first, value.second, value.third.take(3))
            },
            updatedAt = System.currentTimeMillis() / 1000,
        )
    }

    /** `"200015,1;200886,1;0,0;"` -> `[200015, 200886]` (the second number of each pair is its level). */
    internal fun parseSkillIds(text: String): List<Long> = text.split(';')
        .mapNotNull { group -> group.split(',').firstOrNull()?.trim()?.toLongOrNull() }
        .filter { it > 0L }

    private fun parseZonePlayers(packet: LocalStzbPacket): List<LocalRecord> {
        val root = jsonArray(packet.decodedText) ?: return emptyList()
        val rows = flattenRows(root)
        return rows.mapNotNull { row ->
            val uid = row.optLong(0, 0L)
            val name = row.optString(2, "")
            if (uid <= 0L && name.isBlank()) return@mapNotNull null
            LocalRecord(
                type = "zone_player",
                key = uid.toString(),
                title = name.ifBlank { "uid:$uid" },
                subtitle = "power=${row.optLong(3, 0L)} wid=${row.optInt(6, 0)} union=${row.optLong(14, 0L)}",
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseZonePlayerRows(packet: LocalStzbPacket): List<LocalZonePlayer> {
        val root = jsonArray(packet.decodedText) ?: return emptyList()
        return flattenRows(root).mapNotNull { row ->
            val uid = row.optLong(0, 0L)
            val name = row.optString(2, "")
            if (uid <= 0L && name.isBlank()) return@mapNotNull null
            LocalZonePlayer(
                uid = uid,
                roleId = row.optString(1, ""),
                name = name,
                power = row.optLong(3, 0L),
                wid = row.optInt(6, 0),
                posType = row.optInt(7, 0),
                lastActive = row.optLong(10, 0L),
                joinTime = row.optLong(12, 0L),
                unionId = row.optLong(14, 0L),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseDbSync(packet: LocalStzbPacket): List<LocalRecord> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            val table = row.optString(1, "")
            if (table.isBlank()) return@mapNotNull null
            LocalRecord(
                type = "db_sync",
                key = "$table:${row.optString(0)}:${idx}:${row.toString().hashCode()}",
                title = table,
                subtitle = "op=${row.optString(0)}",
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseDbSyncRows(packet: LocalStzbPacket): List<LocalDbSyncEvent> {
        val arr = jsonArray(packet.decodedText) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val row = arr.optJSONArray(idx) ?: return@mapNotNull null
            val table = row.optString(1, "")
            if (table.isBlank()) return@mapNotNull null
            val rowData = row.optJSONArray(2)
            LocalDbSyncEvent(
                op = row.optInt(0, 0),
                tableName = table,
                rowId = rowData?.optLong(0, 0L) ?: 0L,
                rawJson = row.toString(),
                sourceMsgId = packet.msgId,
            )
        }
    }

    private fun parseFullBattleRaw(packet: LocalStzbPacket): List<LocalRecord> {
        val text = packet.decodedText.trim()
        if (text.isBlank()) return emptyList()
        return listOf(
            LocalRecord(
                type = if (packet.msgId == "10") "battle_full_raw" else "union_battle_raw",
                key = "${packet.msgId}:${text.hashCode()}",
                title = "完整战报原始包 ${packet.msgId}",
                subtitle = text.take(120),
                rawJson = text,
                sourceMsgId = packet.msgId,
            )
        )
    }

    private fun flattenRows(root: JSONArray): List<JSONArray> {
        val out = mutableListOf<JSONArray>()
        for (i in 0 until root.length()) {
            val item = root.optJSONArray(i) ?: continue
            if (item.length() > 0 && item.opt(0) is JSONArray) {
                for (j in 0 until item.length()) {
                    item.optJSONArray(j)?.let(out::add)
                }
            } else {
                out += item
            }
        }
        return out
    }

    private fun jsonArray(text: String): JSONArray? {
        val trimmed = text.trim().trimEnd('\u0000').trim()
        return runCatching { JSONArray(trimmed) }.getOrNull()
    }

    private fun jsonObject(text: String): JSONObject? {
        val trimmed = text.trim().trimEnd('\u0000').trim()
        return runCatching { JSONObject(trimmed) }.getOrNull()
    }

    private fun normalizeJsKeys(text: String): String {
        return text.trim().trimEnd('\u0000').trim()
            .replace(Regex("(?<=[{,])\\s*(\\d+)\\s*(?=:)"), "\"$1\"")
    }
}
