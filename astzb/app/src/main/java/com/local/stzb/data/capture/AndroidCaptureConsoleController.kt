package com.local.stzb.data.capture

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.myapplication.CaptureVpnService
import com.example.myapplication.LocalBattleMonitorStore
import com.example.myapplication.LocalMigrationDiagnostics
import com.example.myapplication.LocalSocksCaptureServer
import com.example.myapplication.LocalStzbCaptureWriter
import com.example.myapplication.LocalStzbPacketStore
import com.example.myapplication.LocalStzbRepository
import com.example.myapplication.PacketCaptureStore
import com.example.myapplication.PacketLogStore
import com.local.stzb.diagnostics.CrashReporter
import com.local.stzb.feature.capture.*
import hev.sockstun.Preferences
import hev.sockstun.TProxyService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AndroidCaptureConsoleController(private val context: Context) : CaptureConsoleController {
    private val preferences get() = Preferences(context)
    private var sessionStarted = false
    private var sessionVpnEstablished = false
    private var sessionStopped = false
    private var sessionNetworkRestored = false
    private var sessionTargetPackage = ""
    private var protocolBaseline = emptyMap<String, Int>()
    private var databaseBaseline = 0
    private var socksBaseline = 0L

    override fun observe(): Flow<CaptureRuntime> = callbackFlow {
        fun publish(logs: List<String> = PacketLogStore.snapshot()) {
            val running = preferences.enable || LocalSocksCaptureServer.isRunning() || CaptureVpnService.isRunning
            if (sessionStarted && preferences.enable) sessionVpnEstablished = true
            trySend(CaptureRuntime(
                running = running,
                nativeReady = TProxyService.isNativeReady(),
                socksHost = preferences.socksAddress,
                socksPort = preferences.socksPort,
                packetCount = LocalStzbPacketStore.snapshot().size,
                targetPackage = preferences.apps.firstOrNull().orEmpty(),
                logs = logs,
                evidence = currentEvidence(),
            ))
        }
        val listener: (List<String>) -> Unit = ::publish
        PacketLogStore.addListener(listener)
        publish()
        val poller = launch {
            while (isActive) {
                delay(1_000)
                publish()
            }
        }
        awaitClose {
            poller.cancel()
            PacketLogStore.removeListener(listener)
        }
    }.conflate()

    override suspend fun resolveTargetPackage(): String? {
        val apps = installedApps()
        val candidates = apps.filter { it.packageName.startsWith(OFFICIAL_PREFIX, ignoreCase = true) }
        if (candidates.size == 1) return candidates.first().packageName
        candidates.firstOrNull { it.packageName.equals(OFFICIAL_PACKAGE, ignoreCase = true) }
            ?.let { return it.packageName }
        candidates.firstOrNull { it.packageName.endsWith(".netease", ignoreCase = true) }
            ?.let { return it.packageName }
        if (candidates.isNotEmpty()) return candidates.first().packageName
        // Unknown repackaging: fall back to anything that mentions stzb rather than failing outright.
        return apps.firstOrNull { it.packageName.contains("stzb", ignoreCase = true) }?.packageName
    }

    // PackageManager returns every installed app and loadLabel() resolves resources for each one.
    // That used to run on the caller's dispatcher - the UI scope - so tapping 抓包 froze the main
    // thread for as long as the scan took: the button never got to paint "启动中…", and by the time
    // the frame came the service was already up, which looked like "loading and success together".
    override suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        context.packageManager
            .getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
            .map {
                InstalledApp(it.loadLabel(context.packageManager).toString().ifBlank { it.packageName },
                             it.packageName)
            }
            .filter { it.packageName.isNotBlank() && it.packageName != context.packageName }
            .distinctBy(InstalledApp::packageName)
            .sortedWith(compareBy<InstalledApp> { it.label.lowercase() }
                .thenBy(InstalledApp::packageName))
    }

    override suspend fun start(targetPackage: String) {
        require(targetPackage.isNotBlank()) { "请先选择目标 App" }
        CrashReporter.mark(context, "capture.start target=$targetPackage native=${TProxyService.isNativeReady()}")
        check(TProxyService.isNativeReady()) { "抓包 native 组件不可用" }
        context.packageManager.getApplicationInfo(targetPackage, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
        sessionStarted = true
        sessionVpnEstablished = false
        sessionStopped = false
        sessionNetworkRestored = false
        sessionTargetPackage = targetPackage
        protocolBaseline = protocolDistribution()
        databaseBaseline = businessRowCount()
        socksBaseline = LocalSocksCaptureServer.acceptedConnectionCount()
        val port = LocalSocksCaptureServer.start()
        preferences.apply {
            socksAddress = "127.0.0.1"
            socksPort = port
            socksUdpAddress = ""
            socksUsername = ""
            socksPassword = ""
            ipv4 = true
            ipv6 = true
            global = false
            udpInTcp = false
            remoteDns = true
            apps = setOf(targetPackage)
        }
        context.startForegroundService(Intent(context, TProxyService::class.java).setAction(TProxyService.ACTION_CONNECT))
        PacketLogStore.add("启动本机 STZB 抓包桥接：target=$targetPackage, tun2socks -> 127.0.0.1:$port")
    }

    override suspend fun stop() {
        context.stopService(Intent(context, CaptureVpnService::class.java))
        context.startService(Intent(context, TProxyService::class.java).setAction(TProxyService.ACTION_DISCONNECT))
        LocalSocksCaptureServer.stop()
        repeat(20) {
            if (!preferences.enable) return@repeat
            delay(100)
        }
        sessionStopped = !preferences.enable && !LocalSocksCaptureServer.isRunning()
        sessionNetworkRestored = sessionStopped && hasInternetNetwork()
        PacketLogStore.add("已请求停止抓取服务")
        // Hand the captured battles to the server before the session ends: that is what keeps the
        // shared lineup snapshot current. Failures leave the packets queued for the 5-minute ticker.
        runCatching { com.local.stzb.sync.BattleUploader.uploadAccounts(context) }
        val result = runCatching { com.local.stzb.sync.BattleUploader.uploadPending(context) }.getOrNull()
        if (result != null) PacketLogStore.add("战报上传：" + result.summary())
        // A capture session is exactly when the interesting packet mix exists, and the phone is also
        // exactly where we cannot look. Ship the digest before the memory state goes cold.
        uploadDigest("capture-stop")
    }

    override suspend fun clear() {
        PacketLogStore.clear()
        PacketCaptureStore.clear()
        LocalStzbPacketStore.clear()
        LocalBattleMonitorStore.clear()
    }

    override suspend fun prepareExport(kind: CaptureExportKind): CaptureExport? {
        val file = when (kind) {
            CaptureExportKind.STZB -> LocalStzbCaptureWriter.exportSummary(context) ?: return null
            CaptureExportKind.DATABASE -> LocalStzbRepository.exportDatabase(context)
            CaptureExportKind.DIAGNOSTICS -> LocalMigrationDiagnostics.export(context)
            CaptureExportKind.EVIDENCE -> writeEvidenceExport()
        }
        if (kind == CaptureExportKind.DIAGNOSTICS) {
            // Exporting diagnostics is the user's way of saying "something is wrong, look at this",
            // so push it instead of leaving it in a share sheet we cannot see.
            uploadDigest("diagnostics-export", file)
        }
        return captureExport(kind, file)
    }

    /** Best effort: never let a failed upload break the button the user pressed. */
    private fun uploadDigest(kind: String, file: File? = null) {
        Thread({
            var message = "诊断上传：未知结果"
            runCatching {
                val source = file ?: LocalMigrationDiagnostics.export(context)
                val text = source.readText()
                val ok = CrashReporter.uploadText(context, kind, text)
                message = if (ok) {
                    "诊断已上传：$kind（${text.length} 字节）"
                } else {
                    "诊断上传失败：没有设备令牌或网络不通"
                }
                PacketLogStore.add(message)
            }.onFailure {
                message = "诊断上传异常：${it.message}"
                PacketLogStore.add(message)
            }
            // The button used to write its result into a card further up the page, so tapping it at
            // the bottom of the screen looked like nothing happened. Say it where the finger is.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching {
                    android.widget.Toast.makeText(context.applicationContext, message,
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }, "diag-upload").start()
    }

    private fun currentEvidence(): CaptureEvidence {
        if (sessionStopped && !sessionNetworkRestored) {
            sessionNetworkRestored = hasInternetNetwork()
        }
        val protocols = protocolDistribution().mapValues { (id, count) ->
            (count - (protocolBaseline[id] ?: 0)).coerceAtLeast(0)
        }.filterValues { it > 0 }
        return CaptureEvidence.from(
            nativeReady = TProxyService.isNativeReady(),
            vpnEstablished = sessionVpnEstablished,
            socksConnections = (LocalSocksCaptureServer.acceptedConnectionCount() - socksBaseline).coerceAtLeast(0),
            protocolCounts = protocols,
            databaseRowDelta = (businessRowCount() - databaseBaseline).coerceAtLeast(0),
            stopped = sessionStopped,
            networkRestored = sessionNetworkRestored,
            targetPackage = sessionTargetPackage,
        )
    }

    private fun protocolDistribution(): Map<String, Int> = LocalStzbPacketStore.snapshot()
        .groupingBy { it.msgId }
        .eachCount()

    private fun businessRowCount(): Int = LocalStzbRepository.counts().let { counts ->
        counts.fullBattles + counts.battleNotices + counts.chats + counts.monitorMoves +
            counts.teamUsers + counts.mapCells + counts.unionRanks + counts.playerPowerRanks +
            counts.playerStats + counts.announcements + counts.heroUnlocks + counts.playerSelf +
            counts.zonePlayers + counts.dbSync + counts.battleFields + counts.marchEvents + counts.localRecords
    }

    private fun hasInternetNetwork(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private companion object {
        const val OFFICIAL_PACKAGE = "com.netease.stzb.netease"

        /** Channel builds are com.netease.stzb.<channel>; the official one lives here too. */
        const val OFFICIAL_PREFIX = "com.netease.stzb"
    }

    private fun writeEvidenceExport(): File {
        val dir = File(context.filesDir, "exports").apply { mkdirs() }
        return File(dir, "capture_evidence_${System.currentTimeMillis()}.txt").apply {
            writeText(currentEvidence().toRedactedText(), Charsets.UTF_8)
        }
    }
}

fun captureExport(kind: CaptureExportKind, file: File, now: Long = System.currentTimeMillis()): CaptureExport {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(now))
    val (prefix, extension, mime) = when (kind) {
        CaptureExportKind.STZB -> Triple("STZB解析包", "txt", "text/plain")
        CaptureExportKind.DATABASE -> Triple("STZB数据库", "db", "application/octet-stream")
        CaptureExportKind.DIAGNOSTICS -> Triple("STZB诊断", "txt", "text/plain")
        CaptureExportKind.EVIDENCE -> Triple("STZB抓包证据", "txt", "text/plain")
    }
    return CaptureExport("${prefix}_${timestamp}.$extension", mime, file.readBytes())
}
