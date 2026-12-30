package com.local.stzb.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.local.stzb.core.ui.GlassCard
import com.local.stzb.core.ui.MacGlassHeader

/**
 * "帮助" — the three things a new phone must get right: overlay permission, VPN consent, capture state.
 *
 * Written as short steps rather than prose: the user reads this while holding the game.
 */
@Composable
fun HelpScreen(
    overlayPermissionGranted: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onOpenCaptureConsole: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MacGlassHeader(title = "帮助与设置", subtitle = "悬浮窗 · 抓包 · 常见问题")

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. 悬浮窗权限", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (overlayPermissionGranted) {
                        "已授权。打开悬浮窗后可以拖动，拖到屏幕边缘会自动缩成小球。"
                    } else {
                        "尚未授权：点下面的按钮，系统设置里找到「显示在其他应用上层」并允许，再回到战报页点「开启悬浮」。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = onRequestOverlayPermission,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (overlayPermissionGranted) "重新检查权限" else "去授权") }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. 抓包", style = MaterialTheme.typography.titleMedium)
                Text(
                    "在战报页点「启动抓包」，系统会弹一次 VPN 授权，允许即可（只对你选择的游戏包生效）。" +
                        "抓包期间手机耗电会上升，停抓包后战报会自动上传。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = onOpenCaptureConsole,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("打开抓包启动台") }
            }
        }

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("3. 常见问题", style = MaterialTheme.typography.titleMedium)
                Text("· 战报没更新：确认抓包在运行、游戏在线；必要时进一次大地图触发世界场景刷新。", style = MaterialTheme.typography.bodyMedium)
                Text("· 悬浮窗没有队伍：先在输入框粘贴坐标（如 (553,374)），默认显示该格九宫格内的队伍。", style = MaterialTheme.typography.bodyMedium)
                Text("· 显示问号：该队伍没有历史战报、也没在服务器快照里，属于正常。", style = MaterialTheme.typography.bodyMedium)
                Text("· 换赛季：管理员在「我的」里改；普通设备由通行证决定。", style = MaterialTheme.typography.bodyMedium)
            }
        }

        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("返回")
        }
    }
}
