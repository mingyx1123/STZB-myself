package com.local.stzb.feature.lineup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.stzb.core.ui.GlassCard
import com.local.stzb.core.ui.MacGlassHeader
import com.local.stzb.sync.SnapshotCache
import com.local.stzb.sync.SnapshotEquipment
import com.local.stzb.sync.SnapshotHero
import com.local.stzb.sync.SnapshotPlayer
import com.local.stzb.sync.SnapshotTeam
import com.local.stzb.sync.VendorHero
import com.local.stzb.sync.VendorLineupCache
import com.local.stzb.sync.VendorPlayer
import com.local.stzb.sync.VendorTeam
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The lineup browser, laid out like the query service the owner uses: three hero cards per team with
 * level, 红度 stars, country and troop badges, two tactics each and the treasure, plus the exchange
 * ratio as the number you sort by.
 *
 * Data comes from `/v1/lineups` (imported from that service into our own database), and falls back to
 * the snapshot built from our own battle reports when nothing has been imported yet.
 */
private enum class LineupSource(val label: String) {
    SELF("自抓战报"),
    VENDOR("外部阵容库"),
}

private enum class SortKey(val label: String) {
    EXCHANGE("交换比"),
    BATTLES("场次"),
    MERIT("武勋"),
    RED("红度"),
}

@Composable
fun LineupSnapshotScreen(
    season: String,
    onBack: () -> Unit,
    syncSnapshot: (suspend (String) -> String)? = null,
    fetchVendor: (suspend (String) -> String)? = null,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(LineupSource.SELF) }
    var refreshVersion by remember { mutableStateOf(0) }
    var sort by remember { mutableStateOf(SortKey.EXCHANGE) }
    var troopFilter by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var hasVendor by remember { mutableStateOf(VendorLineupCache.current != null) }

    LaunchedEffect(source) {
        if (source == LineupSource.VENDOR && VendorLineupCache.current == null && fetchVendor != null) {
            busy = true
            status = "正在拉取阵容…"
            val error = runCatching { fetchVendor(season) }.exceptionOrNull()
            busy = false
            hasVendor = VendorLineupCache.current != null
            status = if (error == null) "" else "拉取失败：${error.message}"
            if (error != null) hasVendor = false
        }
    }

    val vendor = VendorLineupCache.current
    val players = VendorLineupCache.search(query)
    val shown = remember(players, sort, troopFilter) {
        val filtered = if (troopFilter == 0) players else players.mapNotNull { player ->
            val teams = player.teams.filter { team -> team.troops.contains(troopFilter) }
            if (teams.isEmpty()) null else player.copy(teams = teams)
        }
        filtered.sortedWith(
            when (sort) {
                SortKey.EXCHANGE -> compareByDescending<VendorPlayer> {
                    it.teams.maxOfOrNull { team -> team.exchange ?: 0.0 } ?: 0.0
                }
                SortKey.BATTLES -> compareByDescending { player -> player.teams.maxOf { it.battles } }
                SortKey.MERIT -> compareByDescending { player -> player.teams.maxOf { it.merit } }
                SortKey.RED -> compareByDescending { player -> player.teams.maxOf { it.red } }
            }.thenBy { it.name },
        )
    }
    val selfPlayers = remember(query, refreshVersion, SnapshotCache.generatedAt) {
        val needle = query.trim()
        SnapshotCache.allPlayers()
            .mapNotNull { player ->
                val teams = player.teams.filter { it.isMain }.sortedByDescending { it.lastUse }
                val matches = needle.isEmpty() || player.name.contains(needle, true) ||
                    player.union.contains(needle, true) ||
                    teams.any { team -> team.heroes.any { hero -> hero.name.contains(needle, true) } }
                if (teams.isEmpty() || !matches) null else player.copy(teams = teams)
            }
            .sortedByDescending { player -> player.teams.maxOfOrNull { it.lastUse } ?: 0L }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    status = if (source == LineupSource.SELF) "正在同步自抓阵容…" else "正在拉取外部阵容…"
                    val result = runCatching {
                        if (source == LineupSource.SELF) syncSnapshot?.invoke(season)
                        else fetchVendor?.invoke(season)
                    }
                    busy = false
                    hasVendor = VendorLineupCache.current != null
                    status = result.fold(
                        onSuccess = { it.orEmpty().ifBlank { "刷新完成" } },
                        onFailure = { "拉取失败：${it.message}" },
                    )
                    refreshVersion++
                }
            }) { Text(if (busy) "拉取中…" else "刷新") }
        }
        MacGlassHeader(
            title = "阵容",
            subtitle = if (source == LineupSource.SELF) {
                "自抓战报 · ${selfPlayers.size} 人" +
                    (if (SnapshotCache.generatedAt > 0) " · 更新 ${timeText(SnapshotCache.generatedAt)}" else "")
            } else if (vendor != null) {
                "外部阵容库 · 赛季 ${vendor.server.ifBlank { season }} · ${vendor.players.size} 人 · " +
                    "${vendor.teamCount} 队" +
                    (if (vendor.fetchedAt > 0) " · 更新 ${timeText(vendor.fetchedAt)}" else "")
            } else {
                "外部阵容库 · 暂无数据"
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LineupSource.entries.forEach { item ->
                Chip(item.label, source == item) {
                    source = item
                    status = ""
                }
            }
        }

        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelMedium)

        if (source == LineupSource.SELF) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text("搜索玩家、同盟或武将") },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("共 ${selfPlayers.size} 人", style = MaterialTheme.typography.labelMedium)
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(max = 1200.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(selfPlayers, key = { it.name }) { player -> SnapshotPlayerCard(player) }
            }
            return@Column
        }

        if (!hasVendor) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("还没有导入的阵容", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "点「刷新」从服务器拉一次；如果服务器上也还没有，先跑 tools/fetch_lineups.py + import_lineups.py。",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    TextButton(onClick = { source = LineupSource.SELF }) { Text("查看自抓战报") }
                }
            }
            return@Column
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("搜索玩家、同盟或武将") },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("兵种", style = MaterialTheme.typography.labelSmall)
            Chip("全部", troopFilter == 0) { troopFilter = 0 }
            Chip("骑", troopFilter == 3) { troopFilter = 3 }
            Chip("弓", troopFilter == 1) { troopFilter = 1 }
            Chip("步", troopFilter == 2) { troopFilter = 2 }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("排序", style = MaterialTheme.typography.labelSmall)
            SortKey.entries.forEach { key -> Chip(key.label, sort == key) { sort = key } }
        }

        Text("共 ${shown.size} 人", style = MaterialTheme.typography.labelMedium)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 1200.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.name }) { player -> PlayerCard(player) }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color(0xFF2F6B5A) else Color(0x1A000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) Color.White else Color(0xFF4A5568),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
private fun SnapshotPlayerCard(player: SnapshotPlayer) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(Color(0x0F0F1115)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                player.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(
                listOfNotNull(player.union.takeIf { it.isNotBlank() }, "${player.teams.size} 队").joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, maxLines = 1,
            )
        }
        player.teams.forEach { team ->
            SnapshotTeamBlock(team)
            if (team.history.isNotEmpty()) {
                var expanded by remember(player.name, team.identityKey) { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起历史版本" else "历史版本 ${team.history.size} 套")
                }
                if (expanded) {
                    team.history.sortedByDescending { it.lastUse }.forEach { version ->
                        SnapshotHistoryBlock(team, version)
                    }
                }
            }
        }
    }
}

@Composable
private fun SnapshotTeamBlock(team: SnapshotTeam) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            team.heroes.take(3).forEachIndexed { index, hero ->
                SnapshotHeroTile(
                    hero,
                    team.skills.getOrNull(index).orEmpty(),
                    team.equipment.getOrNull(index),
                    Modifier.weight(1f),
                )
            }
        }
        val signature = team.troopSignature?.let { value ->
            buildList {
                if (value.bow > 0) add("弓×${value.bow}")
                if (value.foot > 0) add("步×${value.foot}")
                if (value.cavalry > 0) add("骑×${value.cavalry}")
            }.joinToString(" ")
        }.orEmpty()
        Text(
            buildString {
                if (signature.isNotBlank()) append(signature).append(" · ")
                append("${team.games} 场")
                team.winRate?.let { append(" · 胜率 ${"%.1f".format(Locale.US, it)}%") }
                if (team.lastUse > 0) append(" · 最后 ${timeText(team.lastUse)}")
            },
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SnapshotHistoryBlock(team: SnapshotTeam, version: com.local.stzb.sync.SnapshotSkillVersion) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0x08000000)).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "历史 · ${version.games} 场" +
                (if (version.lastUse > 0) " · 最后 ${timeText(version.lastUse)}" else ""),
            style = MaterialTheme.typography.labelSmall,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            team.heroes.take(3).forEachIndexed { index, hero ->
                SnapshotHeroTile(
                    hero,
                    version.skills.getOrNull(index).orEmpty(),
                    version.equipment.getOrNull(index),
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SnapshotHeroTile(
    hero: SnapshotHero,
    skills: List<String>,
    equipment: SnapshotEquipment?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFF5F6F8)).padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("${hero.level}级 · ${hero.star}红", fontSize = 10.sp, color = Color(0xFF6B7280), maxLines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hero.troopType in 1..3) Badge(troopLabel(hero.troopType), Color(0xFF1D4ED8))
            if (hero.country.isNotBlank()) Badge(hero.country, Color(0xFF9A3412))
        }
        Text(
            hero.name, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFF111827),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        skills.take(3).forEach { skill ->
            Text(skill, fontSize = 9.sp, color = Color(0xFF374151), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        equipment?.takeIf { it.gearId > 0 }?.let { item ->
            Text(
                buildString {
                    append(item.name.ifBlank { "宝物 #${item.gearId}" })
                    if (item.level > 0) append(" · 强化${item.level}")
                },
                fontSize = 9.sp,
                color = Color(0xFF1D4ED8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.featureId > 0) {
                Text(
                    buildString {
                        append(item.featureName.ifBlank { "词条 #${item.featureId}" })
                        if (item.featureName.isNotBlank() && item.featureLevel > 0) append(" Lv.${item.featureLevel}")
                    },
                    fontSize = 9.sp,
                    color = Color(0xFF7C3AED),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlayerCard(player: VendorPlayer) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x0F0F1115))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                player.name,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (player.alliance.isBlank()) "${player.teams.size} 队" else "${player.alliance} · ${player.teams.size} 队",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
        player.teams.forEach { team -> TeamBlock(team) }
    }
}

@Composable
private fun TeamBlock(team: VendorTeam) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                team.heroes.forEach { hero -> HeroTile(hero, Modifier.weight(1f)) }
            }
            Text(
                buildString {
                    append("红度 ${team.red}")
                    if (team.completeness.isNotBlank()) append(" · ${team.completeness}")
                    append(" · ${team.battles} 场")
                    if (team.merit > 0) append(" · 武勋 ${team.merit}")
                    if (team.lastSeen > 0) append(" · 最后 ${timeText(team.lastSeen)}")
                },
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ExchangeBadge(team.exchange)
    }
}

@Composable
private fun HeroTile(hero: VendorHero, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFF5F6F8))
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                "${hero.level}级",
                fontSize = 10.sp,
                color = Color(0xFF6B7280),
                maxLines = 1,
            )
            Text(stars(hero.red), fontSize = 9.sp, color = Color(0xFFE0533D), maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hero.troop in 1..3) Badge(troopLabel(hero.troop), Color(0xFF1D4ED8))
            if (hero.country.isNotBlank()) Badge(hero.country, Color(0xFF9A3412))
        }
        Text(
            hero.name,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = Color(0xFF111827),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        hero.tactic.split(" ", "　").filter { it.isNotBlank() }.take(2).forEach { tactic ->
            Text(
                tactic,
                fontSize = 9.sp,
                color = Color(0xFF374151),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hero.treasure.isNotBlank()) {
            Text(
                hero.treasure,
                fontSize = 9.sp,
                color = Color(0xFF1D4ED8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 3.dp, vertical = 1.dp),
    ) {
        Text(text, fontSize = 9.sp, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun ExchangeBadge(exchange: Double?) {
    val value = exchange ?: return
    val strong = value >= 1.2
    Column(
        Modifier
            .width(54.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (strong) Color(0xFFDFF3E6) else Color(0xFFF1F2F4))
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "%.2f".format(Locale.US, value),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = if (strong) Color(0xFF15803D) else Color(0xFF4B5563),
            textAlign = TextAlign.Center,
        )
        Text("交换比", fontSize = 9.sp, color = Color(0xFF6B7280))
    }
}

private fun troopLabel(code: Int) = when (code) {
    1 -> "弓"
    2 -> "步"
    3 -> "骑"
    else -> "?"
}

private fun stars(red: Int): String {
    val filled = red.coerceIn(0, 5)
    return "★".repeat(filled) + "☆".repeat(5 - filled)
}

private fun timeText(epochSeconds: Long): String {
    val millis = if (epochSeconds in 1..99_999_999_999L) epochSeconds * 1000 else epochSeconds
    return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(millis))
}
