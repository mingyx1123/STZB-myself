package com.local.stzb.feature.overlay

import com.example.myapplication.HeroNameResolver
import com.example.myapplication.SkillNameResolver
import com.example.myapplication.LocalBattleHero
import com.example.myapplication.LocalBattleMonitorStore
import com.example.myapplication.LocalFullBattle
import com.example.myapplication.LocalTeamMove
import com.example.myapplication.PacketLogStore
import com.local.stzb.sync.SelfAccount
import com.local.stzb.sync.SessionInfo
import com.local.stzb.sync.SnapshotCache
import com.local.stzb.sync.SnapshotPlayer
import com.local.stzb.sync.SnapshotTeam
import com.local.stzb.sync.TroopSignature
import com.local.stzb.sync.VendorLineupCache
import com.local.stzb.sync.VendorTeam
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Overlay rows.
 *
 * Everything here is O(n) over the in-memory army table: no SQL, no battle-history joins. Lineups come
 * from the player snapshot that the server produced, so the panel is a pure view of captured facts.
 */
class OverlayTeamStore {
    private val mutableState = MutableStateFlow(OverlayMonitorState())
    private var latestBattles: List<OverlayBattle> = emptyList()
    private var latestPlayers: List<OverlayPlayer> = emptyList()
    private var snapshotTotal = 0
    private var snapshotGeneratedAt = 0L
    private var captureRunning = false
    private var filterText = ""
    /** When the coordinate in the search box was typed; a later tap takes the centre back. */
    private var typedCentreAt = 0L

    /**
     * The coordinate the user typed/pasted as the centre. Kept apart from [filterText] so that closing
     * the search box ("完成") does not throw the centre away — the panel used to snap back to the tile
     * that was tapped before. Only a later tap (a new `21` for a different tile) or an edited box clears it.
     */
    private var pinnedCentre: Int? = null
    /** 1 = 3x3 (default, "wide first"), 0 = single cell. */
    private var rangeMode = 1
    private var rows: List<OverlayTeam> = emptyList()
    val state: StateFlow<OverlayMonitorState> = mutableState.asStateFlow()

    /** Called on a short timer by the service with the latest army table. */
    fun acceptMoves(moves: List<LocalTeamMove>, running: Boolean): OverlayMonitorState {
        captureRunning = running
        rows = assignLineups(moves)
        return publish()
    }

    /**
     * Give every army a lineup, but never the same one twice for the same player.
     *
     * The old path matched each army on its own, so two armies of one player could both wear his
     * highest-exchange team. Armies with more known troop kinds are matched first — they are the ones
     * that can actually be verified.
     */
    private fun assignLineups(moves: List<LocalTeamMove>): List<OverlayTeam> {
        val chosen = HashMap<Int, List<VendorTeam>>(moves.size)
        for ((_, armies) in moves.groupBy { it.ownerName.trim() }) {
            val ordered = armies.sortedByDescending { army -> army.observedTroops().size }
            for (army in ordered) {
                chosen[army.teamId] = VendorLineupCache.teamsFor(army.ownerName, army.observedTroops())
            }
        }
        return moves.map { it.toOverlayTeam(chosen[it.teamId].orEmpty()) }
    }

    fun acceptBattles(battles: List<LocalFullBattle>): OverlayMonitorState {
        latestBattles = battles
            .sortedByDescending { it.time }
            .take(BATTLE_LIMIT)
            .map { it.toOverlayBattle() }
        return publish()
    }

    fun acceptLineups(query: String, total: Int, generatedAt: Long): OverlayMonitorState {
        snapshotTotal = total
        snapshotGeneratedAt = generatedAt
        latestPlayers = SnapshotCache.search(query).map { it.toOverlayPlayer() }
        return publish()
    }

    fun setFilter(text: String): OverlayMonitorState {
        filterText = text
        com.local.stzb.diagnostics.OverlayFocus.lastFilterText = text
        val wid = parseCentreWid(text)
        // Editing the box replaces the pinned centre: a coordinate pins its tile, anything else (a name
        // filter, or an emptied box) lets the pin go.
        pinnedCentre = wid
        com.local.stzb.diagnostics.OverlayFocus.lastCoordinateWid = wid ?: 0
        if (wid != null) {
            // Remember when the coordinate was typed: a tap that happens afterwards must win again, otherwise
            // the panel stayed on the typed tile for the rest of the session.
            typedCentreAt = System.currentTimeMillis() / 1000
        }
        return publish()
    }

    /**
     * Emptied by the search box's "完成" button: the text goes, the pinned coordinate stays, so the panel
     * keeps showing that tile until a newer `21` tap or a new coordinate says otherwise.
     */
    fun clearFilter(): OverlayMonitorState {
        filterText = ""
        com.local.stzb.diagnostics.OverlayFocus.lastFilterText = ""
        return publish()
    }

    fun setRangeMode(mode: Int): OverlayMonitorState {
        rangeMode = mode.coerceIn(0, 1)
        return publish()
    }

    /** Manual lineup sync result, shown in the panel so the user sees why it failed. */
    fun reportSync(message: String) {
        mutableState.value = mutableState.value.copy(syncStatus = message)
    }

    fun reportError(message: String) {
        mutableState.value = mutableState.value.copy(error = message)
    }

    private fun publish(): OverlayMonitorState {
        val nowSeconds = System.currentTimeMillis() / 1_000L
        // A frame keeps its old armies: 5028 is a delta stream, so when capture stops the store simply
        // holds the last one. Showing that as live is how a 21:04 army was still listed at 21:40.
        val snapshotFrame = runCatching { LocalBattleMonitorStore.latest() }.getOrNull()
        val frameAt = normalizeEpochSeconds(snapshotFrame?.capturedAt ?: 0L)
        val ageSeconds = if (frameAt > 0) (nowSeconds - frameAt).coerceAtLeast(0) else 0L
        val dataStale = frameAt > 0 && ageSeconds > OverlayMonitorState.STALE_AFTER_SECONDS
        // Centre: whoever asked last wins. The tile the user typed into the box, or the tile they opened in the
        // game (a `21 [row,col]` request) — a tap after typing used to lose, so the panel stayed on the typed
        // coordinate for the rest of the session and every later tap did nothing.
        val typedCentre = pinnedCentre ?: parseCentreWid(filterText)
        val tappedCentre = freshTappedWid(
            com.local.stzb.diagnostics.OverlayFocus.lastTappedWid,
            com.local.stzb.diagnostics.OverlayFocus.lastTappedSeenAt,
            nowSeconds,
        )
        if (tappedCentre == null && com.local.stzb.diagnostics.OverlayFocus.lastTappedWid > 0) {
            com.local.stzb.diagnostics.OverlayFocus.clearTappedTile()
        }
        // Whichever came last wins, and only a real coordinate can compete: while the user is still
        // typing "82" the text is a name filter, not a place, so the tapped tile stays the centre.
        //
        // `lastTappedAt` only moves when the selected tile *changes* (see OverlayFocus): the client re-sends
        // `21` for the tile it already has open, and counting those as taps is what made a pasted coordinate
        // vanish a second after pasting.
        val tapWins = tappedCentre != null &&
            typedCentre != null &&
            com.local.stzb.diagnostics.OverlayFocus.lastTappedAt > typedCentreAt
        if (tapWins) {
            // Drop the stale coordinate text as well, so the box does not keep showing a place we left.
            filterText = ""
            com.local.stzb.diagnostics.OverlayFocus.lastFilterText = ""
            com.local.stzb.diagnostics.OverlayFocus.lastCoordinateWid = 0
            typedCentreAt = 0L
            pinnedCentre = null
            PacketLogStore.add("中心格→点选 ${xyOf(tappedCentre)}（输入坐标作废）")
        }
        val useTyped = typedCentre != null && !tapWins
        // No viewport fallback on purpose: without a tap or a typed coordinate the panel shows nothing. A
        // centre that drifts with wherever the player pans looks like data for the tile being handled and
        // gets in the way of operating the game.
        val centre = if (useTyped) typedCentre else tappedCentre
        val centreLabel = when {
            useTyped -> "指定格"
            tappedCentre != null -> "点选格"
            else -> ""
        }
        val radius = if (rangeMode == RANGE_NEIGHBOURHOOD) 1 else 0
        val rowFilter = filterText.trim().takeIf { it.isNotEmpty() && typedCentre == null }.orEmpty()

        // Stale frames are dropped entirely rather than annotated: an army list from two minutes ago is not
        // a slightly worse answer, it is a wrong one.
        // Slot 16 of the world scene: `wid -> (armyId -> ownerUserId)`, the map's own answer to "which armies
        // stand on this tile". The geometry filter below is only a fallback — an army whose tuple we hold but
        // whose `toWid` is stale (a moved garrison, a finished march) belongs to the tile the roster says, and
        // an army we hold no tuple for still belongs in the list.
        val tileRoster: Map<Int, Long> = if (centre == null) emptyMap() else {
            snapshotFrame?.tileArmies?.get(centre).orEmpty()
        }
        val liveRows = if (dataStale) emptyList() else rows
        val visible = if (centre == null || dataStale) {
            emptyList()
        } else {
            // A garrison can sit on a neighbouring cell of the same fortress while belonging to the
            // tile the panel shows, so match either the holding cell or the destination cell.
            liveRows.filter { row ->
                gridDistance(row.positionWid(), centre) <= radius ||
                    tileRoster.containsKey(row.teamId)
            }
        }
        // 调动 (state 4) is a march to another of your own tiles. Once it "arrives" its arrival time is
        // in the past, so the geometry test below called it stationary and it showed up as a 3x3
        // defender - which it is not. Report says: 调动 does not take part in the 九宫格 count.
        fun mobile(row: OverlayTeam) = row.onTheRoad(com.local.stzb.sync.GameClock.nowSeconds()) || row.stateCode in TROOP_MOVE_STATES

        val marching = visible
            .filter { mobile(it) && matchesRowFilter(it, rowFilter) }
            .sortedBy { it.arrivalAt ?: Long.MAX_VALUE }
        val stationary = visible
            .filter { !mobile(it) && matchesRowFilter(it, rowFilter) }
            .map { row -> row.copy(distanceToCenter = row.distanceTo(centre ?: 0)) }

        // Three stationary kinds, in the order the game itself lists them: 驻守 → 停留 → 待命.
        // 驻守 holds a tile and takes part in the 3x3 neighbourhood; 停留 and 待命 only fight on their
        // own cell, so they are never listed for a neighbouring cell.
        //
        // Engagement order, and the key that produces it:
        //   驻守      later arrival fights first  -> arrivalAt descending
        //   停留/待命  earlier arrival fights first -> arrivalAt ascending
        //
        // The key is the army's ARRIVAL time at this tile, not "how long it has been here". Sorting by
        // `resideSeconds` produced the wrong order for the pair in the 2026-12-10 report: two armies on
        // one tile showed 43分 above 1时58分 while the game listed them the other way round, which only
        // makes sense if `resideTime` is not the arrival stamp (it looks like the march started then).
        // Distance is the tie-breaker so the list stays stable for two arrivals in the same second.
        // Armies the roster lists for this tile but whose tuple we never received (an identity-only record:
        // army id + owner). The reference client synthesises exactly this (`MapArmy{Source:"garrison",
        // Limited:true}`) and then fills the lineup from the battle-report index; here the row still tells the
        // player *who* is standing on the tile, which is more than an empty list did.
        val rosterOnly = if (centre == null || dataStale) {
            emptyList()
        } else {
            val known = rows.map { it.teamId }.toSet()
            tileRoster.filterKeys { it !in known }.map { (armyId, ownerId) ->
                val owner = snapshotFrame?.subjects?.firstOrNull { it.id.toLong() == ownerId }?.name.orEmpty()
                OverlayTeam(
                    teamId = armyId,
                    playerName = owner.ifBlank { "玩家 $ownerId" },
                    stateText = armyStateName(ROSTER_STATE_CODE),
                    heroes = emptyList(),
                    destination = xyOf(centre),
                    arrivalAt = null,
                    updatedAt = nowSeconds,
                    winRate = null,
                    stateCode = ROSTER_STATE_CODE,
                    positionXy = xyOf(centre),
                    toWid = centre,
                    currentWid = centre,
                    distanceToCenter = 0,
                )
            }.filter { matchesRowFilter(it, rowFilter) }
        }

        val stationed = (stationary
            .filter { it.stateCode !in STANDBY_STATES && it.stateCode !in STAY_STATES } + rosterOnly)
            .sortedWith(compareByDescending<OverlayTeam> { it.arrivalAt ?: Long.MIN_VALUE }
                .thenBy { it.distanceToCenter ?: Int.MAX_VALUE })
        // 停留: state 25 with stayWid set. Captured at tile (209,208): 永樂丨修修修, from == to,
        // stayWid=2090208, speed 0, and the game panel calls that army 停留.
        val stay = stationary
            .filter { it.stateCode in STAY_STATES && centre != null && it.positionWid() == centre }
            .sortedWith(compareBy<OverlayTeam> { it.arrivalAt ?: Long.MAX_VALUE }
                .thenByDescending { it.resideSeconds })
        // 待命 only counts on the centre cell itself: neighbouring cells' standby armies are not what the tile
        // panel shows. Earlier arrival first, same reasoning as above.
        val standby = stationary
            .filter { it.stateCode in STANDBY_STATES && centre != null && it.positionWid() == centre }
            .sortedWith(compareBy<OverlayTeam> { it.arrivalAt ?: Long.MAX_VALUE }
                .thenByDescending { it.resideSeconds })
        // 来袭: enemy armies on the road with this tile as their destination — "谁朝这格来、几点到".
        // A friendly army heading here is reinforcement (state 2 驻守途中) and a 调动/返程 ends on our own tiles;
        // both were listed as attacks, which is the complaint `countsAsIncoming` encodes.
        val arriving = liveRows
            .filter { row ->
                countsAsIncoming(centre, row.toWid, row.stateCode, row.isFriendly, mobile(row))
            }
            .filter { matchesRowFilter(it, rowFilter) }
            .sortedBy { it.arrivalAt ?: Long.MAX_VALUE }
            .map { row -> row.copy(distanceToCenter = row.distanceTo(centre ?: 0)) }

        // What the clicked cell is: 21's answer for the tile just opened, and when that answer never came —
        // the client does not request its own tiles, it already has them — the local map-cell index built
        // from the world-scene chunks.
        //
        // When both are blank the cell is one no captured scene has covered yet. Saying so is the difference
        // between "the app has no data for your tile" and "the app is broken", which is what an empty line
        // looked like.
        val tileLine = tileLineFor(centre, nowSeconds).ifBlank { mapCellLine(centre) }.ifBlank {
            if (centre != null) "地块：本机还没有这一格（未被地图包覆盖）" else ""
        }
        // A fort's garrison comes from `4155` and is the only live lineup for our *own* tiles. Armies already
        // listed from the world scene or from the tile roster are skipped rather than shown twice.
        val sceneIds = rows.map { it.teamId }.toSet() + rosterOnly.map { it.teamId }
        val garrison = centre?.let { com.local.stzb.sync.WorldForts.of(it) }?.garrison.orEmpty()
            .filter { it.armyId.toInt() !in sceneIds }
            .map { it.toOverlayTeam(nowSeconds) }
        val next = OverlayMonitorState(
            teams = marching,
            arriving = arriving,
            stationed = stationed,
            stay = stay,
            standby = standby,
            garrison = garrison,
            tileLine = tileLine,
            battles = latestBattles,
            players = latestPlayers,
            snapshotTotal = snapshotTotal,
            snapshotGeneratedAt = snapshotGeneratedAt,
            viewCenterXy = centre?.let(::xyOf).orEmpty(),
            viewCenterLabel = centreLabel,
            hasCentre = centre != null,
            rangeMode = rangeMode,
            filterText = filterText,
            season = com.local.stzb.sync.SessionInfo.season.ifBlank {
                com.local.stzb.sync.SessionInfo.inviteSeason
            },
            captureRunning = captureRunning,
            dataAgeSeconds = ageSeconds,
            dataStale = dataStale,
            friendlyKnown = selfUnionName()?.isNotBlank() == true,
            error = mutableState.value.error,
        )
        mutableState.value = next
        return next
    }

    /**
     * Our alliance, used by the 友/敌 filter.
     *
     * Priority: what this launch's role-login packet said (a branch/二盟 account may differ from the
     * pass), then 本同盟 the administrator set on the pass. The login value is process-scoped, so
     * closing the app falls back to the pass — that is the "temporary override" this ordering buys.
     */
    private fun selfUnionName(): String? {
        val own = SelfAccount.unionName.trim()
        if (own.isNotEmpty()) return own
        return SessionInfo.union().trim().ifBlank { null }
    }

    /**
     * Never true: a passive capture cannot prove which army is ours (msg 21 is a cell detail). 友 covers
     * our own teams anyway, because they carry the same alliance as 本同盟.
     */
    private fun selfPlayerName(): String? = null

    private fun LocalTeamMove.toOverlayTeam(imported: List<VendorTeam>): OverlayTeam {
        val player = ownerName.ifBlank { "未知玩家" }
        val packetTroops = observedTroops()
        val signature = TroopSignature.fromKinds(packetTroops)
        val snapshotCandidates = if (signature == null) {
            emptyList()
        } else {
            SnapshotCache.teamsOf(player)
                .filter { team -> team.isMain && team.troopSignature == signature }
                .groupBy { team ->
                    team.familyKey.ifBlank {
                        team.heroes.joinToString(",") { it.canonicalId.toString() }
                    }
                }
                .values
                .mapNotNull { versions -> versions.maxByOrNull { it.lastUse } }
                .sortedWith(compareByDescending<SnapshotTeam> { it.lastUse }.thenByDescending { it.games })
                .map { it.toOverlayCandidate() }
        }
        val lineupCandidates = if (snapshotCandidates.isNotEmpty()) {
            snapshotCandidates
        } else {
            imported.map { it.toOverlayCandidate() }
        }
        val primaryCandidate = lineupCandidates.firstOrNull()
        val nowSeconds = System.currentTimeMillis() / 1000
        // Arrival/reside are game-server epochs; compare them with the game clock, not the phone clock.
        val gameSeconds = com.local.stzb.sync.GameClock.nowSeconds()
        val arrive = normalizeEpochSeconds(arriveTime)
        return OverlayTeam(
            teamId = teamId,
            playerName = player,
            stateText = if (arrive > gameSeconds && currentWid != toWid) "行军" else stateLabel(moveType),
            heroes = primaryCandidate?.heroes.orEmpty(),
            heroesApproximate = primaryCandidate?.approximate == true,
            destination = toXy.ifBlank { xyOf(toWid) }.ifBlank { "--" },
            arrivalAt = arrive.takeIf { it > 0 },
            updatedAt = nowSeconds,
            winRate = primaryCandidate?.winRate,
            lineupCandidates = lineupCandidates,
            troopSignature = signature,
            speedCellsPerHour = speedCellsPerHour,
            speedSource = speedSource,
            secondsPerCell = unitTimeCost,
            heroTypeText = armyHeroType.trim().trim(';'),
            // Show the packet's order-independent observed kinds; lineup candidates are only interpretations.
            troops = packetTroops.ifEmpty { imported.firstOrNull()?.troops.orEmpty() },
            stateCode = moveType,
            // resideTime is an epoch, not a length of time. Assigning it raw made the row read
            // "驻守 499058时37分"; the duration is how long ago that epoch was.
            resideSeconds = normalizeEpochSeconds(resideTime).let { started ->
                if (started > 0) (gameSeconds - started).coerceAtLeast(0) else 0
            },
            isSelf = selfPlayerName()?.let { it.isNotBlank() && it == player } == true,
            isFriendly = selfUnionName()?.let { it.isNotBlank() && it == ownerUnion.trim() } == true,
            positionXy = currentXy.ifBlank { fromXy },
            toWid = toWid,
            currentWid = currentWid,
            resideWid = resideWid,
            stayWid = stayWid,
            // The map's roster is the only source that says which tile a stationary army is standing on
            // when its tuple still carries the old march destination (a moved garrison).
            garrisonWid = com.example.myapplication.LocalBattleMonitorStore.tileOfArmy()[teamId] ?: 0,
        )
    }

    /**
     * State shown on the row.
     *
     * `armyStateName` carries the reference client's full 40+ state table; the only local override is that a
     * marching army whose destination is still ahead reads 行军 whatever its code (1/2/4 all occur in the field
     * for a march), because that is what the game panel shows.
     */
    private fun stateLabel(code: Int): String =
        if (code == 1) "行军" else armyStateName(code)

    private companion object {
        const val BATTLE_LIMIT = 20
        const val RANGE_NEIGHBOURHOOD = 1

        /**
         * State 5 is what the game panel calls 待命 (tile 546,371, 2026-12-10: the three armies marked 待命
         * carried state 5; the one marked 驻守 carried 6).
         */
        val STANDBY_STATES = setOf(5)

        /**
         * 停留: an army stopped on the tile it was marching through, and allowed to be there.
         *
         * Confirmed on tile (209,208): 永樂丨修修修 carried state 25, from == to == 209,208,
         * stayWid = 2090208, speed 0, and the game panel labels that army 停留. It is not 调动 -
         * there is no destination, and the army sits there waiting.
         */
        val STAY_STATES = setOf(25)

        /**
         * 调动 (state 4): troops moving to another of your own tiles.
         *
         * It marches like 行军 but the game does not count it as a 3x3 defender. Captured in the
         * field: 大国上将 at (807,1180) with state 4 appeared under 驻守 as 距中心 1 格.
         */
        val TROOP_MOVE_STATES = setOf(4)

        /**
         * The state the reference client gives a slot-16 roster army: `State: 6, StateName: "增援"`.
         *
         * It is a "standing on this tile" identity record, not a state the client sent, and its whole point
         * is to say "this army is here" before any tuple exists. Our table reads 6 as 驻守, which is what the
         * panel should show for an army the map places on a tile.
         */
        const val ROSTER_STATE_CODE = 6
    }
}

/**
 * The one tile this army belongs to — the reference client's `armyStationaryWid`.
 *
 * Copied from `enemy_protocol.go:302-315` instead of guessing from `toWid`/`currentWid`:
 *
 *   停留 (state 25)        -> stayWid
 *   其余静止                -> toWid, then garrisonWid, then stayWid, then resideWid
 *
 * `garrisonWid` sits right after `toWid` on purpose: the map's slot-16 roster says where a stationary
 * army actually stands, and a tuple whose `toWid` still points at an old march destination would
 * otherwise keep the army on the tile the player already left.
 */
internal fun OverlayTeam.positionWid(): Int {
    if (stateCode == 25 && stayWid > 0) return stayWid
    for (wid in intArrayOf(toWid, garrisonWid, stayWid, resideWid)) {
        if (wid > 0) return wid
    }
    return currentWid
}

/** Distance from this army's tile to a cell. */
private fun OverlayTeam.distanceTo(cell: Int): Int = gridDistance(positionWid(), cell)

/**
 * Is this army on the road?
 *
 * State codes are unreliable across order types (real captures show marches as 1, 2 and 4), so this is
 * decided geometrically: the destination is still in the future and the army is not already there.
 */
private fun OverlayTeam.onTheRoad(nowSeconds: Long): Boolean {
    val arrival = arrivalAt ?: 0L
    if (arrival <= nowSeconds) return false
    if (currentWid > 0 && toWid > 0) return currentWid != toWid
    return true
}

private fun gridDistance(a: Int, b: Int): Int {
    if (a <= 0 || b <= 0) return Int.MAX_VALUE / 2
    val rowDelta = kotlin.math.abs(a / 10_000 - b / 10_000)
    val colDelta = kotlin.math.abs(a % 10_000 - b % 10_000)
    return maxOf(rowDelta, colDelta)
}

/** "553,374" / "(553,374)" / "553，374" -> 5530374 (wid). Anything else is not a coordinate. */
internal fun parseCentreWid(text: String): Int? {
    val parts = text.replace('（', '(').replace('）', ')')
        .filterNot { it in "()[]【】 \t" }
        .trim()
        .split(',', '，')
        .filter { it.isNotBlank() }
    if (parts.size != 2) return null
    val row = parts[0].toIntOrNull() ?: return null
    val col = parts[1].toIntOrNull() ?: return null
    if (row !in 1..9999 || col !in 1..9999) return null
    return row * 10_000 + col
}

private fun matchesRowFilter(team: OverlayTeam, filter: String): Boolean {
    if (filter.isBlank()) return true
    val needle = filter.replace('（', '(').replace('）', ')').filterNot { it in "()[]【】 \t" }
    return team.destination.replace("(", "").replace(")", "").contains(needle, ignoreCase = true) ||
        team.playerName.contains(filter, ignoreCase = true) ||
        team.positionXy.contains(needle, ignoreCase = true)
}

/**
 * Observed map area (slot 17 of 5026), accepted in either documented shape: a pair of wids or four grid
 * coordinates. Only the centre matters now that the range filter is explicit.
 */
internal class MapBounds(
    private val rowMin: Int,
    private val rowMax: Int,
    private val colMin: Int,
    private val colMax: Int,
) {
    val centre: Int get() = (rowMin + rowMax) / 2 * 10_000 + (colMin + colMax) / 2

    companion object {
        fun of(area: List<Int>): MapBounds? {
            val nums = area.filter { it > 0 }
            if (nums.size < 2) return null
            if (nums.all { it >= 10_000 }) {
                val rows = nums.map { it / 10_000 }
                val cols = nums.map { it % 10_000 }
                return MapBounds(rows.min(), rows.max(), cols.min(), cols.max())
            }
            if (nums.size < 4) return null
            val rows = listOf(nums[0], nums[2])
            val cols = listOf(nums[1], nums[3])
            return MapBounds(rows.min(), rows.max(), cols.min(), cols.max())
        }
    }
}

/** Result codes as the server stores them: attacker win, defender win, draw. */
private fun battleResultLabel(result: Int): Pair<String, Boolean?> = when (result) {
    1, 7, 11 -> "攻方胜" to true
    2, 6, 8, 12 -> "守方胜" to false
    0, 3, 9 -> "平局" to null
    4 -> "撤退" to null
    else -> "结果 $result" to null
}

private fun LocalFullBattle.toOverlayBattle(): OverlayBattle {
    val (label, attackerWon) = battleResultLabel(result)
    return OverlayBattle(
        battleId = battleId,
        occurredAt = time,
        location = widName.ifBlank { xyOf(wid) }.ifBlank { "未知地点" },
        resultText = label,
        attackerWon = attackerWon,
        attackerName = attackerName.ifBlank { "未知攻方" },
        attackerLineup = attackerHeroes.lineup(),
        defenderName = defenderName.ifBlank { "未知守方" },
        defenderLineup = defenderHeroes.lineup(),
    )
}

private fun List<LocalBattleHero>.lineup(): List<OverlayHero> = sortedBy { it.pos }
    .map { hero -> OverlayHero(hero.heroName.ifBlank { "武将${hero.heroId}" }, hero.star) }
    .take(3)

private fun xyOf(wid: Int): String = if (wid > 0) "${wid / 10_000},${wid % 10_000}" else ""

private fun normalizeEpochSeconds(timestamp: Long): Long =
    if (timestamp >= 100_000_000_000L) timestamp / 1_000L else timestamp

private fun SnapshotPlayer.toOverlayPlayer(): OverlayPlayer {
    val team = teams.maxByOrNull { (it.winRate ?: 0.0) * 1000.0 + it.games }
    return OverlayPlayer(
        name = name,
        union = union,
        heroes = team?.heroes?.map { OverlayHero(it.name, it.star) }.orEmpty(),
        winRate = team?.winRate,
        games = team?.games ?: 0,
        lastSeen = lastSeen,
    )
}

/**
 * Troop kind per hero **by slot**, 0 where the army has no hero there, at most three entries.
 *
 * `army_hero_type` is `base,advCode;base,advCode;...`: one group per **filled** hero slot. A group of
 * `-1,-1` is an empty slot — a two-hero 斯巴达 sends `3,3;3,3;-1,-1;` — so the count of non-zero entries
 * is the army's hero count, and that count is part of lineup matching (a 2-hero scout must not wear a
 * 3-hero main lineup).
 *
 * The advanced code's units digit is the resulting kind (22 -> 步, 51 -> 弓), matching
 * hero_table.hero_type (1=弓 2=步 3=骑); the base value is the fallback.
 */
internal fun String.troopSlots(): List<Int> = split(';')
    .mapNotNull { group -> group.trim().takeIf { it.isNotEmpty() } }
    .map { group ->
        val parts = group.split(',').mapNotNull { it.trim().toIntOrNull() }
        if (parts.isEmpty()) return@map 0
        parts.getOrNull(1)?.mod(10)?.takeIf { it in 1..3 }
            ?: parts[0].takeIf { it in 1..3 }
            ?: 0
    }
    .take(3)

/** New field-15 triples are facadeId,unknown,kind; their order is not a lineup position. */
private fun LocalTeamMove.observedTroops(): List<Int> {
    val facadeKinds = armyFacadeList.split(';')
        .mapNotNull { group -> group.trim().takeIf { it.isNotEmpty() } }
        .mapNotNull { group ->
            val parts = group.split(',').mapNotNull { it.trim().toIntOrNull() }
            parts.takeIf { it.size == 3 }?.get(2)?.takeIf { it in 1..3 }
        }
        .take(3)
    return facadeKinds.takeIf { it.isNotEmpty() } ?: armyHeroType.troopTokens()
}

private fun SnapshotTeam.toOverlayCandidate(): OverlayLineupCandidate = OverlayLineupCandidate(
    heroes = heroes.take(3).mapIndexed { index, hero ->
        OverlayHero(
            name = hero.name,
            advance = hero.star,
            troop = HeroNameResolver.troopOf(hero.id.toLong()),
            country = HeroNameResolver.countryOf(hero.id.toLong()),
            tactics = skills.getOrNull(index).orEmpty().drop(1),
        )
    },
    approximate = true,
    winRate = winRate,
    games = games,
    lastUse = lastUse,
    source = "自抓战报",
)

private fun VendorTeam.toOverlayCandidate(): OverlayLineupCandidate = OverlayLineupCandidate(
    heroes = heroes.take(3).map {
        OverlayHero(
            name = it.name,
            advance = it.red,
            troop = it.troop,
            country = it.country,
            tactics = it.tactic.split(" ", "　").filter { name -> name.isNotBlank() },
            treasure = it.treasure,
        )
    },
    approximate = false,
    winRate = null,
    games = battles,
    lastUse = lastSeen,
    source = "外部阵容库",
)

/**
 * One `4155` garrison army as a panel row.
 *
 * Its lineup is complete — hero ids, levels, 红度, 兵种 and the skill ids — because the fort query answers per
 * hero. That makes it the one live lineup source for the player's own forts, which no `21` ever describes.
 */
private fun com.local.stzb.sync.GarrisonTeam.toOverlayTeam(nowSeconds: Long): OverlayTeam = OverlayTeam(
    teamId = armyId.toInt(),
    playerName = playerName.ifBlank { "未知玩家" },
    // The fort answer carries a real state code, so a detachment that is marching out of the fort reads 出征
    // rather than a flat "要塞驻军".
    stateText = armyStateName(stateCode),
    heroes = heroes.take(3).map { hero ->
        OverlayHero(
            name = HeroNameResolver.nameOf(hero.id),
            advance = hero.red,
            troop = hero.troop,
            country = HeroNameResolver.countryOf(hero.id),
            // `4155` row field [15] also lists the hero's fixed 主战法 first
            // (e.g. 200015 洛水佳人 for 甄洛, then the learned one); drop it.
            tactics = hero.skills.map { SkillNameResolver.nameOf(it) }.drop(1),
        )
    },
    destination = "",
    arrivalAt = null,
    updatedAt = nowSeconds,
    winRate = null,
    stateCode = stateCode,
)

/**
 * The centre cell from the local map-cell index, used when no `21` detail arrived.
 *
 * The client never asks its server about a tile it already owns the data for — its own cities, forts and the
 * land around them — so a tapped own tile produced no `21` at all and the tile line stayed empty. Those cells
 * *are* in the world-scene chunks we already store, so this is a lookup, not a guess.
 */
private fun mapCellLine(centre: Int?): String {
    if (centre == null || centre <= 0) return ""
    val cell = runCatching {
        com.example.myapplication.LocalStzbRepository.loadMapCellsByWids(listOf(centre)).firstOrNull()
    }.getOrNull() ?: return ""
    return cellLine(cell.typeName, cell.cityName, cell.ownerName)
}

/** `广平要塞 · 归属 承影丨孤單` / `要塞 · 归属 某人` / `土地 · 无归属`. */
internal fun cellLine(typeName: String, cityName: String, ownerName: String): String {
    val name = cityName.trim().ifBlank { typeName.trim().ifBlank { "地块" } }
    val owner = ownerName.trim()
    return if (owner.isEmpty()) "$name · 无归属" else "$name · 归属 $owner"
}

/**
 * The clicked cell's own description.
 *
 * Three sources, in order: the `21` answer for the tile just opened (name / owner / durability), then the `4155`
 * fort record (the only source for our own forts — durability and the garrison inside), then the local map-cell
 * index. Whatever a fort record adds — its garrison — is appended to the `21` line rather than replacing it.
 */
internal fun tileLineFor(centre: Int?, nowSeconds: Long): String {
    if (centre == null) return ""
    val fort = com.local.stzb.sync.WorldForts.of(centre)
    val detail = tappedDetailLine(centre, nowSeconds)
    val base = detail.ifBlank { fort?.let { fortLine(it, com.local.stzb.sync.SelfAccount.userId) }.orEmpty() }
    if (base.isBlank()) return ""
    val garrison = fort?.garrison.orEmpty().map { it.playerName }.filter { it.isNotBlank() }
    return if (garrison.isEmpty()) base else "$base · 驻军 ${garrison.joinToString("、")}"
}

/** `广平要塞2 · 你的 · 耐久 200/250`. */
internal fun fortLine(fort: com.local.stzb.sync.WorldFort, selfUserId: Long): String {
    val name = fort.name.ifBlank { "要塞" }
    val owner = when {
        fort.ownerUserId > 0L && fort.ownerUserId == selfUserId -> "你的"
        fort.ownerName.isBlank() -> "归属未知"
        else -> "归属 ${fort.ownerName}"
    }
    val durability = if (fort.durabilityMax > 0) " · 耐久 ${fort.durability}/${fort.durabilityMax}" else ""
    return "$name · $owner$durability"
}

/** The `21` part only, bound to the tile that is currently the centre. */
private fun tappedDetailLine(centre: Int, nowSeconds: Long): String {
    val focus = com.local.stzb.diagnostics.OverlayFocus
    if (focus.tileWid == 0 || focus.tileWid != centre) return ""
    if (focus.tileAt > 0 && nowSeconds - focus.tileAt > focus.TAPPED_TTL_SECONDS) return ""
    val parts = mutableListOf<String>()
    parts += focus.tileName.ifBlank { "地块" }
    parts += if (focus.tileOwner.isBlank()) {
        "无归属"
    } else if (focus.tileUnion.isBlank()) {
        "归属 ${focus.tileOwner}"
    } else {
        "归属 ${focus.tileOwner}（${focus.tileUnion}）"
    }
    if (focus.tileDurabilityMax > 0) {
        parts += "耐久 ${focus.tileDurability}/${focus.tileDurabilityMax}"
    }
    return parts.joinToString(" · ")
}

/**
 * The tapped tile, while it is still recent enough to describe what the player is looking at.
 *
 * Five minutes of silence clears it: an army that left the tile half an hour ago must not be listed as if it
 * were still standing there. There is deliberately no fallback to the viewport centre.
 */
internal fun freshTappedWid(
    tappedWid: Int,
    tappedAt: Long,
    now: Long,
    ttlSeconds: Long = com.local.stzb.diagnostics.OverlayFocus.TAPPED_TTL_SECONDS,
): Int? {
    if (tappedWid <= 0) return null
    if (tappedAt <= 0L) return null
    if (now - tappedAt > ttlSeconds) return null
    return tappedWid
}

/** Known troop kinds only, for display. */
internal fun String.troopTokens(): List<Int> = troopSlots().filter { it in 1..3 }

/**
 * Can a team taken from battle reports be the army the packet describes?
 *
 * The snapshot only says "who this player fights with", so the packet's troop kinds are the only way to
 * tell whether it is *this* army. Both sides must have the same number of known heroes and the same
 * order-independent bow/foot/cavalry counts; an unknown kind means "cannot verify", not a pass.
 */
internal fun snapshotTeamMatches(packetTroops: List<Int>, snapshotTroops: List<Int>): Boolean {
    val packet = TroopSignature.fromKinds(packetTroops) ?: return false
    val snapshot = TroopSignature.fromKinds(snapshotTroops) ?: return false
    return packet.total == packetTroops.count { it in 1..3 } &&
        snapshot.total == snapshotTroops.count { it in 1..3 } &&
        packet == snapshot
}

/**
 * Among one player's battle-report teams, the one that is actually this army.
 *
 * Picking "his best team" was wrong in both directions: a two-hero 斯巴达 (步步·空) cannot be his three-hero
 * main team, and the best team is usually not the one marching. Every stored team is tried — including
 * two-hero ones, which the lineups document keeps with `complete=false` — and the most-played fit wins.
 */
internal fun <T> pickSnapshotTeam(
    teams: List<T>,
    packetTroops: List<Int>,
    troopsOf: (T) -> List<Int>,
    scoreOf: (T) -> Int,
): T? = teams
    .filter { snapshotTeamMatches(packetTroops, troopsOf(it)) }
    .maxByOrNull(scoreOf)

/**
 * The player's own main team whose recorded order-independent troop counts equal this army's.
 * Newest exact configuration first; null when the player has no such team on record.
 */
internal fun matchSnapshotByHeroType(teams: List<SnapshotTeam>, kinds: String): SnapshotTeam? {
    val signature = TroopSignature.fromHeroTypes(kinds) ?: return null
    return teams
        .filter { it.isMain && (it.troopSignature ?: TroopSignature.fromHeroTypes(it.heroType)) == signature }
        .maxWithOrNull(compareBy<SnapshotTeam> { it.lastUse }.thenBy { it.games })
}

internal fun troopLabel(token: Int): String = when (token) {
    1 -> "弓"
    2 -> "步"
    3 -> "骑"
    else -> "?"
}
