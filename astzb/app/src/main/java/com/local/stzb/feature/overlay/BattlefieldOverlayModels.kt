package com.local.stzb.feature.overlay

import com.local.stzb.sync.TroopSignature

/**
 * One hero in an army row.
 *
 * `advance` is 红度 (0-5). `troop` is 1 弓 / 2 步 / 3 骑, `country` is 魏/蜀/吴/群 — both come from
 * the imported lineups, and stay empty/0 when only our own battle reports know this player.
 */
data class OverlayHero(
    val name: String,
    val advance: Int,
    val troop: Int = 0,
    val country: String = "",
    val tactics: List<String> = emptyList(),
    val treasure: String = "",
)

data class OverlayLineupCandidate(
    val heroes: List<OverlayHero>,
    val approximate: Boolean = true,
    val winRate: Double? = null,
    val games: Int = 0,
    val lastUse: Long = 0L,
    val source: String = "自抓战报",
)

data class OverlayTeam(
    val teamId: Int,
    val playerName: String,
    val stateText: String,
    val heroes: List<OverlayHero>,
    /** True when the lineup came from the player's snapshot rather than from this army's record. */
    val heroesApproximate: Boolean = false,
    val destination: String,
    val arrivalAt: Long?,
    val updatedAt: Long,
    val winRate: Double?,
    /** All self-captured main-lineup candidates with the same order-independent troop counts. */
    val lineupCandidates: List<OverlayLineupCandidate> = emptyList(),
    val troopSignature: TroopSignature? = null,
    /** Cells per hour, from the route distance and time (or per-cell cost as a fallback). */
    val speedCellsPerHour: Int = 0,
    /** "route" or "realMarch" — how the speed was obtained. */
    val speedSource: String = "",
    /**
     * Seconds the packet says one cell takes (`realMarch` slot 29, `unit_time_cost`), 0 when absent.
     *
     * This is the only march-timing number that comes straight out of a packet. The game's own 行军速度
     * value is *not* transmitted at all, so nothing here should be presented as if it were.
     */
    val secondsPerCell: Int = 0,
    /** Raw army_hero_type string from the packet: what we know when no heroes were matched. */
    val heroTypeText: String = "",
    /** Troop kinds by column, 1=弓 2=步 3=骑 (from hero_table.hero_type); empty when unknown. */
    val troops: List<Int> = emptyList(),
    /**
     * Game state code; see `armyStateName` for the full table (5 = 驻守, 6 = 增援).
     * 1/2/4 occur in the field for a march, 25 = 停留.
     */
    val stateCode: Int = 0,
    /** Seconds this army has been stationed where it is; 0 while marching. */
    val resideSeconds: Long = 0,
    /** Grid distance in cells to the centre of the observed map area, when that is known. */
    val distanceToCenter: Int? = null,
    /**
     * Owner is the local player. Always false until a reliable self source exists: msg 21 turned out
     * to be the clicked-cell detail, so name matching against it was matching against a landmark.
     */
    val isSelf: Boolean = false,
    /** Owner's alliance equals ours: what the 友 filter selects. */
    val isFriendly: Boolean = false,
    /** Coordinates the army holds, used to sort the 3x3 neighbourhood. */
    val positionXy: String = "",
    /** Destination wid and current wid, kept so the viewport and 3x3 filters can use raw ids. */
    val toWid: Int = 0,
    val currentWid: Int = 0,
    /**
     * The other three cell fields the game sends, kept because "which tile is this army on" cannot be
     * answered from `toWid` alone. Mirrors the reference client's `MapArmy`
     * (`enemy_protocol.go:88-90`) so the same `armyStationaryWid` rule can be applied.
     */
    val resideWid: Int = 0,
    val stayWid: Int = 0,
    /** Tile this army is standing on according to the map's own roster (slot 16), 0 when unknown. */
    val garrisonWid: Int = 0,
)

/**
 * One battle report row.
 *
 * March rows are empty whenever nobody moves; battle rows come from the battle table, so the panel
 * still has content in a quiet map.
 */
data class OverlayBattle(
    val battleId: Int,
    val occurredAt: Long,
    val location: String,
    val resultText: String,
    /** Attacker won; null for a draw or an unknown result code. */
    val attackerWon: Boolean?,
    val attackerName: String,
    val attackerLineup: List<OverlayHero>,
    val defenderName: String,
    val defenderLineup: List<OverlayHero>,
)

data class OverlayMonitorState(
    val teams: List<OverlayTeam> = emptyList(),
    /**
     * Armies marching towards the centre tile: "谁朝这格来、几点到".
     *
     * Unlike [teams] this is not limited to the 3x3 radius - a march aimed at the centre is listed
     * however far away it still is, which is the whole point of opening a tile.
     */
    val arriving: List<OverlayTeam> = emptyList(),
    /** Armies holding a tile (驻守). They engage in the 3x3 neighbourhood, so they are not cell-bound. */
    val stationed: List<OverlayTeam> = emptyList(),
    /**
     * 停留: an army stopped on a tile it was marching through (state 25, `stayWid` = that tile).
     * It only fights on its own cell, so it is never counted in the 3x3 neighbourhood, and it is listed
     * after 驻守.
     */
    val stay: List<OverlayTeam> = emptyList(),
    /** Armies waiting inside the centre cell's fortress (state 5, 待命), listed last as the game does. */
    val standby: List<OverlayTeam> = emptyList(),
    val battles: List<OverlayBattle> = emptyList(),
    /**
     * What the clicked cell is, from the `21` answer for the tile that was just opened:
     * `瞭望塔 · 归属 超爆遊龍弓（炸天丨满江红）· 耐久 150/150`. Empty when the centre did not come from a tap.
     */
    val tileLine: String = "",
    /**
     * The centre fort's garrison, from `4155`: complete lineups (hero id / level / 红度 / 兵种 / skills) for
     * armies standing inside a fort, including the player's own — which no `21` ever describes.
     */
    val garrison: List<OverlayTeam> = emptyList(),
    /** Players known from the server snapshot: available with no capture at all. */
    val players: List<OverlayPlayer> = emptyList(),
    val snapshotTotal: Int = 0,
    val snapshotGeneratedAt: Long = 0L,
    /** Centre used by the viewport / 3x3 filters as "row,col"; empty when nothing is known. */
    val viewCenterXy: String = "",
    /** "视野中心" when slot 17 supplied the area, "自身位置" when it fell back to our own army. */
    val viewCenterLabel: String = "",
    /** True when a centre exists, i.e. the army lists can be filtered and shown at all. */
    val hasCentre: Boolean = false,
    /** 1 = 3x3 neighbourhood, 0 = the single cell. */
    val rangeMode: Int = 1,
    /** The coordinate / destination text currently in effect. */
    val filterText: String = "",
    /** Season this build is syncing, e.g. "X6489"; empty means unlabelled. */
    val season: String = "",
    /** Result of the last manual lineup sync, shown under the header. */
    val syncStatus: String = "",
    val captureRunning: Boolean = false,
    /**
     * Age in seconds of the world-scene snapshot the lists were built from; 0 when there is none.
     *
     * Capture can stop while the panel stays open, and then the last frame is not "current" any more — a
     * 21:04 army was still being listed half an hour later. Anything older than [STALE_AFTER_SECONDS] is
     * refused instead of displayed.
     */
    val dataAgeSeconds: Long = 0L,
    /** True when [dataAgeSeconds] is past the point where the rows may still be shown. */
    val dataStale: Boolean = false,
    /** True when our own alliance is known, i.e. the 友/敌 filter can do anything. */
    val friendlyKnown: Boolean = false,
    val error: String? = null,
) {
    companion object {
        /**
         * How old a world-scene frame may be and still be shown as if it were live. Armies move every few
         * seconds, so two minutes of silence already means "this is history".
         */
        const val STALE_AFTER_SECONDS = 120L
    }
}

/** One player row in the lineup browser. */
data class OverlayPlayer(
    val name: String,
    val union: String,
    val heroes: List<OverlayHero>,
    /** True when the lineup came from the player's snapshot rather than from this army's record. */
    val heroesApproximate: Boolean = false,
    val winRate: Double?,
    val games: Int,
    val lastSeen: Long,
)
