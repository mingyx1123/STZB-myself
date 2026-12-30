package com.local.stzb.feature.overlay

/**
 * State codes, taken from the reference client (`stzb_headless_client_go`, `enemy_protocol.go: armyState`).
 *
 * That table names 40+ states; this app only ever knew six, so 屯田/练兵/器械建造/军团行军 and friends all read
 * "状态 N". Codes **5 and 6 are taken from our own field check** (2026-12-10, tile 546,371: the game panel called
 * a state-5 army 待命 and a state-6 one 驻守), not from the reference table's 驻守/增援.
 */
internal fun armyStateName(code: Int): String = when (code) {
    5 -> "待命"
    6 -> "驻守"
    0 -> "已移除"
    1 -> "出征"
    2 -> "驻守途中"
    3 -> "增援途中"
    4 -> "调动"
    7 -> "战平休整"
    8 -> "屯田"
    9 -> "练兵"
    10 -> "军团等待"
    11 -> "军团战斗"
    12, 14 -> "军团行军"
    13, 15 -> "军团返程"
    16 -> "修整"
    18 -> "开发"
    19 -> "预备兵训练"
    20 -> "预备兵运输"
    21 -> "垦殖"
    22 -> "火攻"
    23 -> "落石"
    24 -> "溃堤"
    25 -> "停留"
    26 -> "军团停留"
    27 -> "引雷"
    28 -> "祈禳"
    29 -> "床弩"
    30 -> "器械建造"
    31 -> "器械行军"
    32 -> "器械攻击"
    37 -> "开垦"
    38 -> "建设"
    39 -> "进贡途中"
    40 -> "进贡返程"
    41 -> "乘船"
    42 -> "登船"
    45 -> "战略途中"
    46 -> "战略实施"
    47 -> "战略返程"
    48 -> "战略准备"
    50 -> "农夫垦辟"
    51 -> "借出"
    52 -> "借用登记"
    else -> "状态 $code"
}

/**
 * Is this state an attack on the tile it is heading to?
 *
 * 来袭 used to mean "any marching army whose destination is the centre", which listed friendly 调动 and 返程 as
 * incoming attacks. Those are states 4 (调动/返程) — they end on one of our own tiles and never engage.
 */
internal fun isIncomingAttack(stateCode: Int): Boolean = when (stateCode) {
    4 -> false
    else -> true
}

/**
 * Does this army count as an incoming attack on [centre]?
 *
 * Three conditions, each learned from a report:
 * * the destination must be the centre — otherwise it is traffic passing by;
 * * it must be on the road — a garrison standing there is not "coming";
 * * it must not be friendly and not be a 调动/返程. A friendly army marching to garrison the tile (state 2
 *   驻守途中) is reinforcement; listing it as 来袭 was the complaint from 2026-12-13.
 */
internal fun countsAsIncoming(
    centre: Int?,
    toWid: Int,
    stateCode: Int,
    isFriendly: Boolean,
    onTheRoad: Boolean,
): Boolean {
    if (centre == null || toWid <= 0 || toWid != centre) return false
    if (!onTheRoad || isFriendly) return false
    return isIncomingAttack(stateCode)
}
