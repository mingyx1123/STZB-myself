package com.local.stzb.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.stzb.core.ui.GlassCard
import com.local.stzb.core.ui.MacGlassHeader

/**
 * "我的" — the whole account surface in one page.
 *
 * The old bottom bar had 战场 / 战报 / 同盟 / 工具; everything except the battle feed now lives here, with
 * the rarely used pages one level down under 高级.
 */
@Composable
fun MineScreen(
    season: String,
    seasons: List<String>,
    role: String,
    deviceId: String,
    label: String,
    syncStatus: String,
    isAdmin: Boolean,
    onSetSeason: (String) -> Unit,
    onSelectSeason: (String) -> Unit,
    onAddPass: (String) -> Unit,
    onSyncLineups: () -> Unit,
    lineupCount: Int = 0,
    onOpenLineup: () -> Unit = {},
    onExportDiagnostics: () -> Unit,
    onOpenAdvanced: () -> Unit,
) {
    var seasonInput by remember(season) { mutableStateOf(season) }
    var passCode by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MacGlassHeader(title = "我的", subtitle = "设备、赛季与同步")

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("设备", style = MaterialTheme.typography.titleMedium)
                Text("设备 ID：${deviceId.ifBlank { "--" }}", style = MaterialTheme.typography.bodyMedium)
                Text("用途标签：${label.ifBlank { "--" }}", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "权限：${if (isAdmin) "管理员（可改赛季）" else "普通（赛季由通行证绑定）"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                // Testers kept asking which build they are on; the diagnostics upload names it too, but
                // that is only visible after the fact.
                Text(
                    "版本：${com.example.myapplication.BuildConfig.VERSION_NAME}" +
                        "（${com.example.myapplication.BuildConfig.VERSION_CODE}）",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("赛季", style = MaterialTheme.typography.titleMedium)
                Text(
                    "当前赛季：${season.ifBlank { "未绑定" }}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (seasons.size > 1) {
                    Text("本机可用赛季（点选切换）", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        seasons.forEach { item ->
                            val selected = item == season
                            if (selected) {
                                Button(onClick = { onSelectSeason(item) }) { Text(item) }
                            } else {
                                OutlinedButton(onClick = { onSelectSeason(item) }) { Text(item) }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = passCode,
                    onValueChange = { passCode = it },
                    singleLine = true,
                    label = { Text("再加一张通行证（另一个赛季）") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (passCode.isNotBlank()) onAddPass(passCode.trim())
                        },
                    ) { Text("添加") }
                    TextButton(onClick = { passCode = "" }) { Text("清空") }
                }
                if (isAdmin) {
                    OutlinedTextField(
                        value = seasonInput,
                        onValueChange = { seasonInput = it },
                        singleLine = true,
                        label = { Text("赛季号，例如 X6489") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onSetSeason(seasonInput) }) { Text("保存赛季") }
                        TextButton(onClick = { seasonInput = season }) { Text("重置") }
                    }
                } else {
                    Text(
                        "普通设备的赛季由通行证决定，如需更换请联系管理员。",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("阵容数据", style = MaterialTheme.typography.titleMedium)
                Text("服务器每天汇总一次，可随时手动拉取。", style = MaterialTheme.typography.labelMedium)
                if (syncStatus.isNotBlank()) {
                    Text(syncStatus, style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(onClick = onSyncLineups, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("同步阵容")
                }
                OutlinedButton(onClick = onOpenLineup, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (lineupCount > 0) "查看阵容（${lineupCount} 人）" else "查看阵容")
                }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("高级", style = MaterialTheme.typography.titleMedium)
                Text(
                    "同盟、排行、模拟器、旧控制台、抓包启动台等页面收在这里。",
                    style = MaterialTheme.typography.labelMedium,
                )
                OutlinedButton(onClick = onOpenAdvanced, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("打开高级页面")
                }
                OutlinedButton(onClick = onExportDiagnostics, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("上传诊断（排查问题用）")
                }
                // The result of the button above used to be written into the 阵容数据 card further up
                // the page, which is usually scrolled away. Repeat it here, where the finger is.
                if (syncStatus.isNotBlank()) {
                    Text(syncStatus, style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    "已开通抓包并进入战场后上传，文件里会带上最近的全量战场帧和当前队伍状态。",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}
