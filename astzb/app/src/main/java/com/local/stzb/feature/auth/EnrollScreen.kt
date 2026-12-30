package com.local.stzb.feature.auth

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.local.stzb.StzbApplication
import com.local.stzb.core.ui.GlassCard
import com.local.stzb.core.ui.MacGlassHeader
import com.local.stzb.sync.SnapshotClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * 邀请码激活.
 *
 * The app must not ship with an identity baked in: a new install presents the invite code handed to it
 * and receives its own device token, which can be revoked individually on the server. The token also
 * carries the season binding, so the user never types a season during onboarding.
 */
@Composable
fun EnrollScreen(onEnrolled: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val application = context.applicationContext as StzbApplication

    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        MacGlassHeader(title = "激活设备", subtitle = "输入通行证，本机将获得独立的访问令牌")

        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.trim() },
                    singleLine = true,
                    label = { Text("通行证") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "设备：${Build.MODEL}（激活后可在管理端单独停用）",
                    style = MaterialTheme.typography.labelMedium,
                )
                Button(
                    onClick = {
                        if (busy || code.isBlank()) return@Button
                        busy = true
                        message = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    SnapshotClient.enroll(
                                        StzbApplication.SERVER_BASE_URL.toHttpUrl(),
                                        code,
                                        Build.MODEL.orEmpty(),
                                        deviceId = application.deviceFingerprint(),
                                    )
                                }
                            }
                            result.onSuccess { enrolled ->
                                application.saveDeviceToken(enrolled.token)
                                application.saveSeasonLabel(enrolled.season)
                                message = "激活成功"
                                onEnrolled()
                            }.onFailure {
                                message = it.message ?: "激活失败"
                            }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (busy) "激活中…" else "激活") }

                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }

        Text(
            "通行证由管理员发放，一张对应一个赛季；激活后如需停用，请在管理端按设备撤销。",
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
