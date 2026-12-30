package com.local.stzb.core.navigation

/**
 * The bottom bar is intentionally three entries.
 *
 * Everything that used to sit next to 战场 (战报详情、同盟、排行、模拟器、旧控制台、抓包启动台) moved one level
 * down under 我的 → 高级, so the app opens on the battle feed and nothing else competes with it.
 */
enum class AppDestination(val route: String, val label: String) {
    BATTLEFIELD("battlefield", "战报"),
    MINE("mine", "我的"),
    HELP("help", "帮助"),
}
