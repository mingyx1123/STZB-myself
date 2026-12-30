package com.local.stzb.feature.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class OverlayTab(val label: String) {
    // 阵容 and 战报 were dropped from the overlay on 2026-12-10: they ate two of four tabs plus a
    // background SQLite read every 5 s and a snapshot refresh every 30 s, and neither is something
    // you read while playing. Both live in the app where there is room for them.
    MARCH("行军"),
    STATIONED("驻守"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BattlefieldOverlayContent(
    state: OverlayMonitorState,
    collapsed: Boolean,
    compact: Boolean,
    onToggleCompact: () -> Unit,
    onMark: () -> Unit,
    onRangeModeChange: (Int) -> Unit,
    onSyncLineups: () -> Unit,
    onUserInteraction: () -> Unit,
    searchActive: Boolean,
    searchQuery: String,
    onSearchToggle: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCollapse: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    dragHandleModifier: Modifier,
) {
    if (collapsed) {
        Surface(
            modifier = dragHandleModifier.size(72.dp).clickable(onClick = onExpand),
            shape = RoundedCornerShape(24.dp), color = Color(0xDC111827), shadowElevation = 12.dp,
        ) { Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("战场", color = Color.White, fontWeight = FontWeight.Bold)
            Text(
                "${state.teams.size}/${state.arriving.size + state.stationed.size + state.stay.size + state.standby.size}",
                color = Color(0xFFC4B5FD), style = MaterialTheme.typography.titleMedium,
            )
            Box(Modifier.fillMaxSize().clickable(onClickLabel = "展开悬浮窗", onClick = onExpand))
        } }
        return
    }

    // 驻守 tab is the default: it answers "what is on this tile" the moment a tile is opened, which is
    // the question this panel exists for.
    var tab by remember { mutableStateOf(OverlayTab.STATIONED) }
    // Empty set means "no filter"; chips toggle troop kinds (1=弓 2=步 3=骑).
    var troopFilter by remember { mutableStateOf(emptySet<Int>()) }
    // The 兵种 filter row is only worth a row while it is being used.
    var troopOpen by remember { mutableStateOf(false) }
    // Tapping a row reveals its tactics and treasure; only one row is open at a time, so the
    // list cannot grow taller than the space the user asked for.
    var expandedTeam by remember { mutableStateOf(0) }
    // 0 = both sides, 1 = our alliance, 2 = everyone else. Same idea as 单格/九宫格.
    var sideFilter by remember { mutableStateOf(0) }

    Surface(
        modifier = Modifier
            .width(if (compact) 250.dp else 370.dp)
            // Observe (never consume) every pointer event on the panel, so a tap anywhere restores
            // the panel from the idle fade while children still receive their own gestures.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final)
                        onUserInteraction()
                    }
                }
            },
        shape = RoundedCornerShape(22.dp),
        color = Color(0xD9141D2F), shadowElevation = 14.dp,
    ) {
        Column(
            Modifier.padding(if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
        ) {
            // ── Row 1: title + status + window buttons (the drag handle is this whole row) ──────────
            Row(dragHandleModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (compact) "战场" else "战场监控",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                )
                // Counts moved onto the title line: the whole separate status line was taller than the
                // information it carried.
                Text(
                    " 行${state.teams.size} 袭${state.arriving.size} 守${state.stationed.size}" +
                        " 留${state.stay.size} 命${state.standby.size}",
                    color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                val iconSize = if (compact) 26.dp else 32.dp
                val glyphSize = if (compact) 15.dp else 19.dp
                IconButton(onClick = onSearchToggle, modifier = Modifier.size(iconSize)) {
                    Icon(
                        Icons.Outlined.Search, "搜索",
                        tint = if (searchActive) Color(0xFFC4B5FD) else Color.White,
                        modifier = Modifier.size(glyphSize),
                    )
                }
                IconButton(onClick = onMark, modifier = Modifier.size(iconSize)) {
                    Icon(
                        Icons.Outlined.Edit, "标记",
                        tint = Color(0xFF86EFAC), modifier = Modifier.size(glyphSize),
                    )
                }
                IconButton(onClick = onCollapse, modifier = Modifier.size(iconSize)) {
                    Icon(
                        Icons.Outlined.Remove, "折叠悬浮窗", tint = Color.White,
                        modifier = Modifier.size(glyphSize),
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(iconSize)) {
                    Icon(
                        Icons.Outlined.Close, "关闭悬浮窗", tint = Color.White,
                        modifier = Modifier.size(glyphSize),
                    )
                }
            }

            // ── Row 2: tabs + centre + range switch, all on one line ───────────────────────────────
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TinyChip("行军 ${state.teams.size}", tab == OverlayTab.MARCH) { tab = OverlayTab.MARCH }
                TinyChip(
                    "驻守 ${state.arriving.size + state.stationed.size + state.stay.size + state.standby.size}",
                    tab == OverlayTab.STATIONED,
                ) { tab = OverlayTab.STATIONED }
                Spacer(Modifier.weight(1f))
                if (tab == OverlayTab.MARCH) {
                    TinyChip("兵种", troopOpen) { troopOpen = !troopOpen }
                } else if (state.hasCentre) {
                    Text(
                        state.viewCenterXy,
                        color = Color(0xFF7DD3FC), style = MaterialTheme.typography.labelSmall,
                        maxLines = 1, softWrap = false,
                    )
                }
                if (state.friendlyKnown) {
                    // One chip that cycles like a switch, not three buttons: at 240dp every chip costs
                    // horizontal room the hero line needs.
                    TinyChip(listOf("全", "友", "敌")[sideFilter], sideFilter != 0) {
                        sideFilter = (sideFilter + 1) % 3
                    }
                }
                TinyChip(if (state.rangeMode == 0) "单格" else "九宫", true) {
                    onRangeModeChange(if (state.rangeMode == 0) 1 else 0)
                }
            }

            val onToggleTeam: (Int) -> Unit = { id -> expandedTeam = if (expandedTeam == id) 0 else id }
            if (searchActive) {
                Text(
                    "输入中：游戏触摸被悬浮窗拦截，点「完成」恢复",
                    color = Color(0xFFFBBF24), style = MaterialTheme.typography.labelSmall, maxLines = 1,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { OverlaySearchField(searchQuery, onSearchQueryChange) }
                    val clipboardContext = LocalContext.current
                    TextButton(onClick = {
                        // Clipboard read is the reliable path here: long-press paste inside an overlay
                        // window is flaky, and the user always has the coordinate on the clipboard.
                        val text = readClipboard(clipboardContext)
                        if (text.isNotBlank()) onSearchQueryChange(text)
                    }) { Text("粘贴", color = Color(0xFF7DD3FC), style = MaterialTheme.typography.labelMedium) }
                    TextButton(onClick = onSearchToggle) {
                        Text("完成", color = Color(0xFF86EFAC), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (state.filterText.isNotBlank() && !searchActive) {
                Text(
                    "筛选：${state.filterText}",
                    color = Color(0xFFFBBF24), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }

            // What the clicked cell is: 瞭望塔/要塞/普通地块, owner, durability. This is the `21` answer for the
            // tile just opened, so it describes exactly what the player tapped.
            if (state.tileLine.isNotBlank()) {
                Text(
                    state.tileLine,
                    color = Color(0xFFA5F3FC), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }

            // Stale frames are refused rather than shown (see OverlayMonitorState.dataStale): a list from
            // minutes ago reads as "these armies are still here", which is how a 21:04 army was still being
            // trusted at 21:40.
            if (state.dataStale) {
                Text(
                    staleText(state.dataAgeSeconds),
                    color = Color(0xFFFCA5A5), style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp),
                )
            }

            when (tab) {
                OverlayTab.MARCH -> {
                    val sideTeams = when (sideFilter) {
                        1 -> state.teams.filter { it.isFriendly || it.isSelf }
                        2 -> state.teams.filter { !it.isFriendly && !it.isSelf }
                        else -> state.teams
                    }
                    // Troop kind is the only exact filter (level/policy bonuses shift speed by
                    // 0.5-50), and it costs a row only while the 兵种 chip is on.
                    if (troopOpen) {
                        TroopFilterRow(troopFilter) { token ->
                            troopFilter = if (token in troopFilter) troopFilter - token else troopFilter + token
                        }
                    }
                    val visible = filterByTroops(sideTeams, troopFilter)
                    if (visible.isEmpty()) {
                        Text(
                            when {
                                state.dataStale -> staleText(state.dataAgeSeconds)
                                !state.hasCentre -> MSG_NO_CENTRE
                                sideTeams.isEmpty() -> "该范围内没有正在行军的队伍"
                                else -> "当前兵种筛选下没有队伍"
                            },
                            color = Color(0xFFCBD5E1), modifier = Modifier.padding(12.dp),
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = if (compact) 200.dp else 420.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            items(visible, key = OverlayTeam::teamId) { team -> OverlayTeamRow(team, false, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) } }
                        }
                    }
                }

                OverlayTab.STATIONED -> {
                    fun side(list: List<OverlayTeam>) = when (sideFilter) {
                        1 -> list.filter { it.isFriendly || it.isSelf }
                        2 -> list.filter { !it.isFriendly && !it.isSelf }
                        else -> list
                    }
                    val arriving = side(state.arriving)
                    val stationed = side(state.stationed)
                    val stay = side(state.stay)
                    val standby = side(state.standby)
                    val garrison = state.garrison
                    if (arriving.isEmpty() && stationed.isEmpty() && stay.isEmpty() && standby.isEmpty() && garrison.isEmpty()) {
                        Text(
                            when {
                                state.dataStale -> staleText(state.dataAgeSeconds)
                                !state.hasCentre -> MSG_NO_CENTRE
                                else -> "该范围内没有来袭/驻守/停留/待命队伍"
                            },
                            color = Color(0xFFCBD5E1), modifier = Modifier.padding(12.dp),
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = if (compact) 200.dp else 420.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            // 要塞驻军 first: it comes from `4155` and carries the full lineup (hero ids, 红度,
                            // 兵种, skills), which no other packet describes for a fort we own.
                            if (garrison.isNotEmpty()) {
                                item("garrison-header") {
                                    Text(
                                        "要塞驻军 ${garrison.size} 支（4155）",
                                        color = Color(0xFF86EFAC),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(garrison, key = { "f-${it.teamId}" }) { team ->
                                    OverlayTeamRow(team, true, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) }
                                }
                            }
                            // 来袭 next: when a tile is opened, the question is who is coming and when.
                            if (arriving.isNotEmpty()) {
                                item("arriving-header") {
                                    Text(
                                        "来袭 ${arriving.size} 支（目标=中心格）",
                                        color = Color(0xFFFCA5A5),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(arriving, key = { "a-${it.teamId}" }) { team ->
                                    OverlayTeamRow(team, false, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) }
                                }
                            }
                            // The game lists 驻守 first, then 停留, then 待命, and that is also the order
                            // defenders engage in — keep it. 停留/待命 are centre-cell only, so they are
                            // never mixed into the 3x3 rows above.
                            items(stationed, key = { "g-${it.teamId}" }) { team ->
                                OverlayTeamRow(team, true, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) }
                            }
                            if (stay.isNotEmpty()) {
                                item("stay-header") {
                                    Text(
                                        "停留 ${stay.size} 支（中心格）",
                                        color = Color(0xFF7DD3FC),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(stay, key = { "t-${it.teamId}" }) { team ->
                                    OverlayTeamRow(team, true, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) }
                                }
                            }
                            if (standby.isNotEmpty()) {
                                item("standby-header") {
                                    Text(
                                        "待命 ${standby.size} 支（中心格）",
                                        color = Color(0xFFFBBF24),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(standby, key = { "s-${it.teamId}" }) { team ->
                                    OverlayTeamRow(team, true, compact, expandedTeam == team.teamId) { onToggleTeam(team.teamId) }
                                }
                            }
                        }
                    }
                }
            }
            state.error?.let { Text(it, color = Color(0xFFFCA5A5), style = MaterialTheme.typography.labelSmall) }
        }
    }
}

@Composable
private fun TroopFilterRow(selected: Set<Int>, onToggle: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = selected.isEmpty(),
            onClick = { selected.toList().forEach(onToggle) },
            label = { Text("全部", style = MaterialTheme.typography.labelSmall) },
        )
        listOf(3 to "骑", 2 to "步", 1 to "弓").forEach { (token, label) ->
            FilterChip(
                selected = token in selected,
                onClick = { onToggle(token) },
                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}

@Composable
private fun RangeChips(rangeMode: Int, onChange: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(
            selected = rangeMode == 0,
            onClick = { onChange(0) },
            label = { Text("单格", style = MaterialTheme.typography.labelSmall) },
        )
        FilterChip(
            selected = rangeMode == 1,
            onClick = { onChange(1) },
            label = { Text("九宫格", style = MaterialTheme.typography.labelSmall) },
        )
    }
}

/** Shown when neither a pasted coordinate nor an observed map area gives us a centre. */
private const val MSG_NO_CENTRE = "未选择范围：在游戏里点一个格子，或粘贴坐标"

/**
 * What to say instead of a stale army list.
 *
 * Capture stopping is normal (the panel can stay open), so the message has to make the state obvious rather
 * than looking like "no enemies nearby".
 */
internal fun staleText(ageSeconds: Long): String {
    val age = when {
        ageSeconds >= 3600 -> "${ageSeconds / 3600} 小时 ${(ageSeconds % 3600) / 60} 分钟前"
        ageSeconds >= 60 -> "${ageSeconds / 60} 分钟前"
        else -> "${ageSeconds.coerceAtLeast(0)} 秒前"
    }
    // ${age}: a bare $age would swallow the following Chinese characters into the identifier.
    return "数据已过期：${age}的一帧，重新启动抓包才会更新"
}

private fun filterByTroops(teams: List<OverlayTeam>, filter: Set<Int>): List<OverlayTeam> =
    if (filter.isEmpty()) teams else teams.filter { team -> team.troops.any { it in filter } }

/**
 * The search field can only receive the keyboard while the overlay window is focusable, which the
 * service flips on when the magnifier is tapped. Focusing here (rather than on a tap) keeps the
 * ordering deterministic: window first, then request focus.
 */
@Composable
private fun OverlaySearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = {
            // The game's 分享坐标 dialog copies "(553,374)"; pasting it here is the intended flow
            // because the selected tile itself never appears in the traffic we can read.
            Text(
                "坐标 (553,374) 或目的地/玩家",
                color = Color(0xFF94A3B8),
                style = MaterialTheme.typography.labelSmall,
            )
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
        // The overlay sits on a dark translucent surface, so the theme defaults (dark text, theme
        // container) render nearly invisible. Every colour is pinned explicitly.
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            cursorColor = Color(0xFF86EFAC),
            focusedBorderColor = Color(0xFF86EFAC),
            unfocusedBorderColor = Color(0xFF64748B),
            focusedContainerColor = Color(0x33FFFFFF),
            unfocusedContainerColor = Color(0x22FFFFFF),
            focusedPlaceholderColor = Color(0xFF94A3B8),
            unfocusedPlaceholderColor = Color(0xFF94A3B8),
            selectionColors = TextSelectionColors(
                handleColor = Color(0xFF86EFAC),
                backgroundColor = Color(0x6686EFAC),
            ),
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
    )
}

/** Clipboard text for the 粘贴 button: the overlay cannot rely on long-press inside its window. */
private fun readClipboard(context: android.content.Context): String {
    return runCatching {
        val manager = context.getSystemService(android.content.ClipboardManager::class.java)
        manager?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }.getOrDefault("")
}

@Composable private fun OverlayPlayerRow(player: OverlayPlayer, compact: Boolean = false) {
    Column(
        Modifier.fillMaxWidth().background(Color(0x18FFFFFF), RoundedCornerShape(13.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(player.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (!compact) {
                Text(
                    player.winRate?.let { "胜率 ${"%.1f".format(Locale.US, it)}%" } ?: "胜率 --",
                    color = Color(0xFFFBBF24), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            player.heroes.joinToString(" · ") { "${it.name} ${it.advance}红" }.ifBlank { "阵容未记录" },
            color = Color(0xFFE2E8F0), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            listOfNotNull(
                player.union.ifBlank { null },
                if (player.games > 0) "${player.games} 战" else null,
            ).joinToString(" · ").ifBlank { "--" },
            color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
    }
}

@Composable private fun OverlayTeamRow(
    team: OverlayTeam,
    stationed: Boolean,
    compact: Boolean = false,
    expanded: Boolean = false,
    onToggle: () -> Unit = {},
) {
    // Three lines became two, and the second one only carries what a fight decision needs:
    //   line 1: 名字  状态  兵种
    //   line 2: 距离 + 驻守时长 (stationary)  /  目的地 + 到达时间 (marching)
    // Dropped: 胜率 (usually "--"), 速度, the "驻地" label, and one level of padding.
    Column(
        Modifier.fillMaxWidth()
            .background(Color(0x18FFFFFF), RoundedCornerShape(if (compact) 8.dp else 10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 4.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            if (team.isSelf) {
                Text("我", color = Color(0xFF86EFAC), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
            Text(
                team.playerName, color = Color.White, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
            )
            team.troopSignature?.let { signature ->
                Text(
                    troopCountText(signature),
                    color = Color(0xFFA5B4FC), style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (team.lineupCandidates.size > 1) {
            Text(
                "匹配到 ${team.lineupCandidates.size} 套 · ${candidateLine(team.lineupCandidates.first())}",
                color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else if (team.lineupCandidates.size == 1) {
            Text(
                candidateLine(team.lineupCandidates.first()),
                color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                lineupLine(team),
                color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (expanded) {
            if (team.lineupCandidates.size > 1) {
                team.lineupCandidates.forEachIndexed { index, candidate ->
                    Text(
                        "${index + 1}. ${candidateLine(candidate)}",
                        color = Color(0xFFE2E8F0), style = MaterialTheme.typography.labelSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        candidateTacticLine(candidate),
                        color = Color(0xFF93C5FD), style = MaterialTheme.typography.labelSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    tacticLine(team),
                    color = Color(0xFF93C5FD), style = MaterialTheme.typography.labelSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            // Tapped open, so there is room to say where the speed came from. It is a reference
            // number only; it never decides which lineup the row shows.
            if (team.secondsPerCell > 0) {
                Text(
                    perCellText(team),
                    color = Color(0xFFA5F3FC), style = MaterialTheme.typography.labelSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val meta = if (stationed) {
            // Show the arrival time, not just a duration: the order is "later arrival fights first",
            // and two armies whose durations look wrong are only checkable against this stamp.
            listOfNotNull(
                team.distanceToCenter?.takeIf { it > 0 }?.let { "距${it}格" },
                team.arrivalAt?.let { "到 ${formatOverlayTime(it).take(5)}" },
                if (team.resideSeconds > 0) "驻 ${durationText(team.resideSeconds)}" else null,
            ).joinToString(" · ").ifBlank { "驻守中" }
        } else {
            val arrival = team.arrivalAt?.let { "到达 ${formatOverlayTime(it)}" }
                ?: "更新 ${formatOverlayTime(team.updatedAt)}"
            // Speed before the arrival: the line is ellipsized, and a long destination used to push
            // the speed off the end so the row looked like it had none at all.
            listOfNotNull(
                team.destination.ifBlank { "--" },
                speedText(team).ifBlank { null },
                arrival,
            ).joinToString(" · ")
        }
        Text(
            meta, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable private fun OverlayBattleRow(battle: OverlayBattle) {
    Column(
        Modifier.fillMaxWidth().background(Color(0x18FFFFFF), RoundedCornerShape(13.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(
                "${battle.attackerName} 攻 ${battle.defenderName}",
                color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(
                battle.resultText,
                color = when (battle.attackerWon) {
                    true -> Color(0xFF86EFAC)
                    false -> Color(0xFFFCA5A5)
                    null -> Color(0xFFFBBF24)
                },
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "攻方 ${battle.attackerLineup.lineupText()}",
            color = Color(0xFFE2E8F0), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            "守方 ${battle.defenderLineup.lineupText()}",
            color = Color(0xFFE2E8F0), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            "${battle.location}　${formatOverlayTime(battle.occurredAt)}",
            color = Color(0xFFCBD5E1), style = MaterialTheme.typography.labelSmall, maxLines = 1,
        )
    }
}

private fun List<OverlayHero>.lineupText(): String =
    joinToString(" · ") { "${it.name} ${it.advance}红" }.ifBlank { "阵容未记录" }

/**
 * Troop kinds, one entry per hero.
 *
 * The packet sends two values per hero — the base troop kind and the kind after the advanced
 * upgrade (an advanced archer such as 禁卫兵 counts as infantry) — so three heroes arrive as six
 * numbers. Pair them back up and show the change as an arrow.
 */
/** Compact chip for the overlay toolbar: 24dp tall, one line - the default FilterChip is ~40dp. */
@Composable private fun TinyChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(24.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) Color(0xFF3B82F6) else Color(0x26FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) Color.White else Color(0xFFCBD5E1),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 行军速度 for the collapsed row: 距离 ÷ 时间, the same relation the game shows.
 *
 * Validated against a real march: 12.2 格 / 4 分 31 秒 → the game said 161, this computes 159 (the 1.2%
 * gap is the integer cell distance; the game shows one decimal).
 */
internal fun speedText(team: OverlayTeam): String {
    if (team.speedCellsPerHour <= 0) return ""
    return "速度${team.speedCellsPerHour}"
}

/**
 * March timing as the packet states it, shown only in the expanded row.
 *
 * `realMarch` (world-scene slot 29) carries `unit_time_cost`: the seconds one cell takes.
 */
internal fun perCellText(team: OverlayTeam): String {
    if (team.secondsPerCell <= 0) return ""
    return "每格 ${team.secondsPerCell} 秒（行军）"
}

private fun troopText(tokens: List<Int>): String {    if (tokens.isEmpty()) return ""
    val perHero = if (tokens.size % 2 == 0 && tokens.size >= 6) tokens.chunked(2) else tokens.map { listOf(it) }
    return perHero.joinToString(" · ") { pair ->
        val base = troopLabel(pair.first())
        val advanced = pair.getOrNull(1)?.takeIf { it != pair.first() }?.let(::troopLabel)
        if (advanced == null) base else "$base→$advanced"
    }
}

private fun troopCountText(signature: com.local.stzb.sync.TroopSignature): String = buildList {
    if (signature.bow > 0) add("弓×${signature.bow}")
    if (signature.foot > 0) add("步×${signature.foot}")
    if (signature.cavalry > 0) add("骑×${signature.cavalry}")
}.joinToString(" · ")

private fun candidateLine(candidate: OverlayLineupCandidate): String {
    val lineup = candidate.heroes.take(3).joinToString(" ") { hero ->
        buildString {
            if (hero.country.isNotBlank()) append(hero.country)
            if (hero.troop in 1..3) append(troopLabel(hero.troop))
            append(hero.name)
            append(hero.advance)
        }
    }
    val seen = candidate.lastUse.takeIf { it > 0 }?.let { " · 最后 ${formatOverlayTime(it)}" }.orEmpty()
    return lineup + seen
}

private fun candidateTacticLine(candidate: OverlayLineupCandidate): String =
    candidate.heroes.take(3).joinToString(" · ") { hero ->
        val tactics = hero.tactics.take(2).joinToString("/")
        if (tactics.isBlank()) hero.name else "${hero.name}:$tactics"
    }

/**
 * Hero line.
 *
 * "？·？·？" is deliberate: three question marks stand for 大营/中军/前锋 when neither a battle of
 * this very army nor the player's snapshot says who is in it. A snapshot lineup is prefixed with ≈
 * because it is the player's usual team, not necessarily the army on this march.
 */
private fun lineupLine(team: OverlayTeam): String {
    if (team.heroes.isEmpty()) {
        return team.troopSignature?.let { "${troopCountText(it)} · 暂无具体主力阵容" } ?: "阵容未记录"
    }
    val prefix = if (team.heroesApproximate) "≈ " else ""
    return prefix + team.heroes.take(3).joinToString(" ") { hero ->
        buildString {
            if (hero.country.isNotBlank()) append(hero.country)
            if (hero.troop in 1..3) append(troopLabel(hero.troop))
            append(hero.name)
            append(hero.advance)
        }
    }
}

private fun tacticLine(team: OverlayTeam): String {
    if (team.heroes.isEmpty()) return ""
    return team.heroes.take(3).joinToString(" · ") { hero ->
        val tactics = hero.tactics.take(2).joinToString("/")
        when {
            tactics.isNotBlank() -> "${hero.name}:$tactics"
            hero.treasure.isNotBlank() -> "${hero.name}:${hero.treasure}"
            else -> hero.name
        }
    }
}

private fun heroText(team: OverlayTeam): String {
    if (team.heroes.isEmpty()) return "？ · ？ · ？"
    val prefix = if (team.heroesApproximate) "≈ " else ""
    return prefix + team.heroes.joinToString(" · ") { "${it.name} ${it.advance}红" }
}

private fun durationText(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    return when {
        hours > 0 -> "${hours}时${minutes}分"
        minutes > 0 -> "${minutes}分"
        else -> "${safe}秒"
    }
}

private val overlayTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA)
private fun formatOverlayTime(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).format(overlayTimeFormatter)
