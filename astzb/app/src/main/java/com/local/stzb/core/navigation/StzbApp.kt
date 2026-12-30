package com.local.stzb.core.navigation

import com.local.stzb.StzbApplication

import android.app.Activity
import android.net.VpnService
import android.provider.Settings
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.MoreHoriz
import okhttp3.HttpUrl.Companion.toHttpUrl
import android.content.Intent
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import com.local.stzb.core.designsystem.AstzbColors
import com.local.stzb.core.ui.MacGlassBackground
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.local.stzb.domain.battlefield.BattlefieldRepository
import com.local.stzb.domain.battles.BattleRepository
import com.local.stzb.domain.alliance.AllianceRepository
import com.local.stzb.domain.intel.IntelRepository
import com.local.stzb.domain.rankings.RankingRepository
import com.local.stzb.domain.teams.TeamsRepository
import com.local.stzb.feature.account.MineScreen
import com.local.stzb.feature.account.HelpScreen
import com.local.stzb.feature.battlefield.BattlefieldScreen
import com.local.stzb.feature.battlefield.BattlefieldEventDetailScreen
import com.local.stzb.feature.battlefield.BattlefieldViewModel
import com.local.stzb.domain.battlefield.BattlefieldEvent
import com.local.stzb.domain.battlefield.EventTarget
import com.local.stzb.core.ui.LoadState
import com.local.stzb.feature.battles.BattleDetailScreen
import com.local.stzb.feature.battles.BattlesIntent
import com.local.stzb.feature.battles.BattlesScreen
import com.local.stzb.feature.battles.BattlesViewModel
import com.local.stzb.feature.alliance.AllianceScreen
import com.local.stzb.feature.alliance.AllianceViewModel
import com.local.stzb.feature.intel.IntelPage
import com.local.stzb.feature.intel.IntelScreen
import com.local.stzb.feature.tools.LegacyToolsScreen
import com.local.stzb.feature.rankings.RankingsScreen
import com.local.stzb.feature.rankings.RankingsViewModel
import com.local.stzb.feature.teams.TeamsScreen
import com.local.stzb.feature.teams.TeamsViewModel
import com.local.stzb.feature.teamreport.TeamReportScreen
import com.local.stzb.feature.teamreport.TeamReportViewModel
import com.local.stzb.feature.capture.*
import com.local.stzb.feature.overlay.BattlefieldOverlayService
import com.local.stzb.feature.overlay.OverlayServiceState
import com.local.stzb.feature.simulator.BattleLogScreen
import com.local.stzb.feature.simulator.BattleSimulatorScreen
import com.local.stzb.feature.simulator.BattleSimulatorViewModel
import com.local.stzb.feature.simulator.LocalBattleSimulatorEngine
import com.local.stzb.feature.simulator.BattleSimulatorIntent
import com.local.stzb.feature.simulator.SimulatorCamp
import com.local.stzb.feature.profile.ProfileScreen
import com.local.stzb.profile.ProfileSnapshot
import com.local.stzb.feature.livearmy.LiveArmyScreen
import com.local.stzb.feature.livearmy.LiveArmyViewModel
import com.local.stzb.feature.attendance.AttendanceScreen
import com.local.stzb.feature.attendance.AttendanceViewModel
import com.local.stzb.feature.score.ScoreCenterScreen
import com.local.stzb.feature.score.ScoreCenterViewModel
import com.local.stzb.feature.research.LineupResearchScreen
import com.local.stzb.data.research.LineupResearchRepository
import kotlinx.coroutines.launch

@Composable
fun StzbApp(
    repository: BattlefieldRepository,
    teamsRepository: TeamsRepository,
    battleRepository: BattleRepository,
    allianceRepository: AllianceRepository,
    intelRepository: IntelRepository,
    rankingRepository: RankingRepository,
    captureController: CaptureConsoleController,
    openLegacyDashboard: (String) -> Unit,
    openCaptureConsole: () -> Unit,
    profileSnapshot: ProfileSnapshot = ProfileSnapshot(emptyList(), null),
    onRegisterProfile: (String, String, String) -> Result<ProfileSnapshot> = { _, _, _ -> Result.failure(IllegalStateException("档案功能未配置")) },
    onSwitchProfile: (String) -> Result<Unit> = { Result.failure(IllegalStateException("档案功能未配置")) },
    onLogout: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val battlefieldViewModel: BattlefieldViewModel = viewModel {
        BattlefieldViewModel(repository)
    }
    val battlefieldState by battlefieldViewModel.state.collectAsStateWithLifecycle()
    val battlesViewModel: BattlesViewModel = viewModel { BattlesViewModel(battleRepository) }
    val battlesState by battlesViewModel.state.collectAsStateWithLifecycle()
    val allianceViewModel: AllianceViewModel = viewModel { AllianceViewModel(allianceRepository) }
    val allianceState by allianceViewModel.state.collectAsStateWithLifecycle()
    val rankingsViewModel: RankingsViewModel = viewModel { RankingsViewModel(rankingRepository) }
    val rankingsState by rankingsViewModel.state.collectAsStateWithLifecycle()
    val teamsViewModel: TeamsViewModel = viewModel { TeamsViewModel(teamsRepository) }
    val teamsState by teamsViewModel.state.collectAsStateWithLifecycle()
    val teamReportViewModel: TeamReportViewModel = viewModel { TeamReportViewModel(rankingRepository) }
    val teamReportState by teamReportViewModel.state.collectAsStateWithLifecycle()
    val captureViewModel: CaptureConsoleViewModel = viewModel { CaptureConsoleViewModel(captureController) }
    val captureState by captureViewModel.state.collectAsStateWithLifecycle()
    val simulatorViewModel: BattleSimulatorViewModel = viewModel { BattleSimulatorViewModel() }
    val simulatorState by simulatorViewModel.state.collectAsStateWithLifecycle()
    val liveArmyViewModel: LiveArmyViewModel = viewModel { LiveArmyViewModel() }
    val liveArmyState by liveArmyViewModel.state.collectAsStateWithLifecycle()
    val attendanceViewModel: AttendanceViewModel = viewModel { AttendanceViewModel() }
    val attendanceState by attendanceViewModel.state.collectAsStateWithLifecycle()
    val scoreViewModel: ScoreCenterViewModel = viewModel { ScoreCenterViewModel() }
    val scoreState by scoreViewModel.state.collectAsStateWithLifecycle()
    val overlayRunning by OverlayServiceState.running.collectAsStateWithLifecycle()
    // null = idle, true = starting, false = stopping. Tracking the intent avoids the label flipping to
    // "停止中" the moment the service sets its running flag.
    var captureBusyStarting by remember { mutableStateOf<Boolean?>(null) }
    // 我的 page state: the season shown/edited there and the result of the last manual action.
    val seasonLabelState by com.local.stzb.sync.SessionInfo.seasonFlow.collectAsStateWithLifecycle()
    val seasonListState by com.local.stzb.sync.SessionInfo.seasonsFlow.collectAsStateWithLifecycle()
    var mineSyncStatus by remember { mutableStateOf("") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingExport by remember { mutableStateOf<CaptureExport?>(null) }
    var selectedBattlefieldEvent by remember { mutableStateOf<BattlefieldEvent?>(null) }
    // Season prompt: a device enrolled before seasons existed has none, and the server lets it pin one
    // exactly once. Asking here keeps onboarding free of a settings screen.
    val sessionSeason by com.local.stzb.sync.SessionInfo.seasonFlow.collectAsStateWithLifecycle()
    var seasonInput by remember { mutableStateOf("") }
    var seasonPromptVisible by remember { mutableStateOf(false) }
    var seasonMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sessionSeason) {
        // Only admins may set their own season; ordinary devices are bound by the invite code and
        // must not be asked to type anything.
        if (sessionSeason.isBlank() && com.local.stzb.sync.SessionInfo.isAdmin() && !seasonPromptVisible) {
            val suggestion = com.local.stzb.sync.SessionInfo.inviteSeason
            seasonInput = if (suggestion.isNotBlank() && !suggestion.equals("unlabelled", true)) suggestion else ""
            seasonPromptVisible = true
        }
    }
    val documentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val export = pendingExport
        pendingExport = null
        if (uri != null && export != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(export.bytes) }
                ?: error("无法打开导出位置")
        }.onSuccess {
            captureViewModel.onIntent(CaptureConsoleIntent.Message("已导出 ${export.name}"))
        }.onFailure {
            captureViewModel.onIntent(CaptureConsoleIntent.Message("导出失败：${it.message}"))
        }
    }
    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) captureViewModel.onIntent(CaptureConsoleIntent.StartApproved)
        else captureViewModel.onIntent(CaptureConsoleIntent.Message("已取消 VPN 授权"))
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) BattlefieldOverlayService.start(context)
    }
    // Start capture straight from the battlefield tab: resolve the game package, ask for VPN once,
    // then let the existing StartApproved path do the work.
    fun startCaptureFromTab() {
        scope.launch {
            val packageName = runCatching { captureController.resolveTargetPackage() }.getOrNull()
            if (packageName.isNullOrBlank()) {
                captureViewModel.onIntent(CaptureConsoleIntent.Message("未找到三国志战略版，请到抓包启动台手动选择"))
                return@launch
            }
            captureViewModel.onIntent(
                CaptureConsoleIntent.SelectApp(InstalledApp(packageName, packageName)),
            )
            val permission = VpnService.prepare(context)
            if (permission == null) {
                captureViewModel.onIntent(CaptureConsoleIntent.StartApproved)
            } else {
                vpnLauncher.launch(permission)
            }
        }
    }

    fun toggleCapture() {
        // One switch for both: capture and the overlay are never used apart, so starting capture also
        // raises the panel (asking for the overlay permission the first time) and stopping it takes the
        // panel down. Debounce: a second tap during the handshake used to start a second request.
        if (captureBusyStarting != null) return
        val starting = !captureState.running
        captureBusyStarting = starting
        scope.launch {
            // Paint "启动中…" before anything else happens. Waiting one frame is what makes the label
            // visible at all: without it the whole start could finish inside the same frame.
            androidx.compose.runtime.withFrameNanos { }
            try {
                if (starting) {
                    startCaptureFromTab()
                    // 本同盟 may have been set or changed on the server since this app launched; the
                    // overlay's 友/敌 filter needs it now, so re-read identity in the background.
                    (context.applicationContext as? StzbApplication)?.refreshSessionAsync()
                    // Keep the label up until the service really reports running, instead of guessing
                    // with a fixed delay that expired while the VPN dialog was still open.
                    kotlinx.coroutines.withTimeoutOrNull(8_000) {
                        while (!captureState.running) kotlinx.coroutines.delay(120)
                    }
                    if (Settings.canDrawOverlays(context)) {
                        BattlefieldOverlayService.start(context)
                    } else {
                        overlayPermissionLauncher.launch(
                            android.content.Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            ),
                        )
                    }
                } else {
                    captureViewModel.onIntent(CaptureConsoleIntent.Stop)
                    BattlefieldOverlayService.stop(context)
                    kotlinx.coroutines.withTimeoutOrNull(5_000) {
                        while (captureState.running) kotlinx.coroutines.delay(120)
                    }
                }
            } finally {
                captureBusyStarting = null
            }
        }
    }

    /** Kept for the empty-state panel, which has no capture button to piggyback on. */
    fun toggleOverlay() {
        if (overlayRunning) BattlefieldOverlayService.stop(context)
        else if (Settings.canDrawOverlays(context)) BattlefieldOverlayService.start(context)
        else overlayPermissionLauncher.launch(
            android.content.Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
        )
    }

    MacGlassBackground(modifier = modifier) {
        if (seasonPromptVisible) {
            AlertDialog(
                onDismissRequest = { seasonPromptVisible = false },
                title = { Text("确认赛季") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("管理员设备可指定/修改本赛季号，例如 X6489。普通设备由邀请码自动绑定，不会看到此弹窗。")
                        OutlinedTextField(
                            value = seasonInput,
                            onValueChange = { seasonInput = it },
                            singleLine = true,
                            label = { Text("赛季号") },
                        )
                        seasonMessage?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        scope.launch {
                            val application = context.applicationContext as? StzbApplication
                            val result = runCatching { application?.pinSeason(seasonInput) ?: error("应用上下文不可用") }
                            result.onSuccess { pinned ->
                                seasonMessage = "已绑定：$pinned"
                                seasonPromptVisible = false
                                captureViewModel.onIntent(CaptureConsoleIntent.Message("赛季已绑定：$pinned"))
                            }.onFailure { seasonMessage = it.message ?: "绑定失败" }
                        }
                    }) { Text("绑定") }
                },
                dismissButton = {
                    TextButton(onClick = { seasonPromptVisible = false }) { Text("稍后") }
                },
            )
        }
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                if (currentRoute !in setOf("simulator", "simulator-log")) {
                    MacGlassNavigationDock(
                        currentRoute = currentRoute,
                        onDestinationClick = { destination ->
                            navController.navigate(destination.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = AppDestination.BATTLEFIELD.route,
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize(),
            ) {
                composable(AppDestination.BATTLEFIELD.route) {
                    BattlefieldScreen(
                        state = battlefieldState,
                        onIntent = battlefieldViewModel::onIntent,
                        onEventClick = { event ->
                            selectedBattlefieldEvent = event
                            navController.navigate("battlefield-event-detail")
                        },
                        overlayRunning = overlayRunning,
                        onToggleOverlay = ::toggleOverlay,
                        captureRunning = captureState.running,
                        captureBusyStarting = captureBusyStarting,
                        onToggleCapture = ::toggleCapture,
                    )
                }
                composable(AppDestination.MINE.route) {
                    MineScreen(
                        season = seasonLabelState,
                        seasons = seasonListState,
                        role = com.local.stzb.sync.SessionInfo.role,
                        deviceId = com.local.stzb.sync.SessionInfo.deviceId,
                        label = com.local.stzb.sync.SessionInfo.label,
                        syncStatus = mineSyncStatus,
                        isAdmin = com.local.stzb.sync.SessionInfo.isAdmin(),
                        onSetSeason = { value ->
                            scope.launch {
                                runCatching {
                                    val application = context.applicationContext as? StzbApplication
                                    application?.pinSeason(value) ?: error("应用上下文不可用")
                                }.onSuccess { pinned ->
                                    mineSyncStatus = "赛季已保存：$pinned"
                                    captureViewModel.onIntent(CaptureConsoleIntent.Message("赛季已保存：$pinned"))
                                }.onFailure { mineSyncStatus = "保存失败：${it.message}" }
                            }
                        },
                        onSelectSeason = { selected ->
                            val application = context.applicationContext as? StzbApplication
                            application?.selectSeason(selected)
                            mineSyncStatus = "已切换赛季：$selected"
                        },
                        onAddPass = { code ->
                            scope.launch {
                                val application = context.applicationContext as? StzbApplication
                                if (application == null) {
                                    mineSyncStatus = "添加失败：应用上下文不可用"
                                } else {
                                    application.addPass(code)
                                        .onSuccess { list ->
                                            mineSyncStatus =
                                                "已添加通行证，可用赛季：${list.joinToString("、")}"
                                        }
                                        .onFailure { mineSyncStatus = "添加失败：${it.message}" }
                                }
                            }
                        },
                        lineupCount = com.local.stzb.sync.SnapshotCache.size,
                        onOpenLineup = { navController.navigate("lineup") },
                        onSyncLineups = {
                            scope.launch {
                                val application = context.applicationContext as? StzbApplication
                                val token = application?.deviceTokenOrEmpty().orEmpty()
                                if (token.isEmpty()) {
                                    mineSyncStatus = "同步失败：无设备令牌"
                                    toast(context, mineSyncStatus)
                                } else {
                                    // Must not run on main: Android throws NetworkOnMainThreadException there,
                                    // and its message is null — that is the "同步失败：null".
                                    val ok = runCatching {
                                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            val filesDir = application?.filesDir ?: error("应用上下文不可用")
                                            val client = com.local.stzb.sync.SnapshotClient(
                                                StzbApplication.SERVER_BASE_URL.toHttpUrl(), token,
                                                java.io.File(filesDir, "sync"),
                                            )
                                            client.refresh(com.local.stzb.sync.SessionInfo.season)
                                        }
                                    }
                                    ok.onSuccess { result ->
                                        mineSyncStatus = if (result.updated) {
                                            "阵容已同步：${result.players.size} 人"
                                        } else {
                                            "阵容已是最新（304）"
                                        }
                                        // The status line lives in a card that can be scrolled away;
                                        // say it once over the screen as well.
                                        toast(context, mineSyncStatus)
                                    }.onFailure {
                                        mineSyncStatus = "同步失败：${it.message ?: it.javaClass.simpleName}"
                                        toast(context, mineSyncStatus)
                                    }
                                }
                            }
                        },
                        onExportDiagnostics = {
                            scope.launch {
                                runCatching { captureViewModel.prepareExport(CaptureExportKind.DIAGNOSTICS) }
                                    .onSuccess { mineSyncStatus = "诊断已生成并尝试上传" }
                                    .onFailure { mineSyncStatus = "导出失败：${it.message}" }
                            }
                        },
                        onOpenAdvanced = { navController.navigate("advanced") },
                    )
                }
                composable(AppDestination.HELP.route) {
                    HelpScreen(
                        overlayPermissionGranted = Settings.canDrawOverlays(context),
                        onRequestOverlayPermission = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + context.packageName),
                                ),
                            )
                        },
                        onOpenCaptureConsole = { navController.navigate("capture-console") },
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(AppDestination.BATTLEFIELD.route) {
                                    launchSingleTop = true
                                }
                            }
                        },
                    )
                }
                composable("battles") {
                    if (battlesState.selected == null) {
                        BattlesScreen(battlesState, battlesViewModel::onIntent, { navController.popBackStack() })
                    } else {
                        BattleDetailScreen(
                            state = battlesState,
                            onBack = { battlesViewModel.onIntent(BattlesIntent.CloseBattle) },
                        )
                    }
                }
                composable("alliance") {
                    AllianceScreen(allianceState, allianceViewModel, { navController.popBackStack() })
                }
                composable("advanced") {
                    LegacyToolsScreen(
                        openCaptureConsole = { navController.navigate("capture-console") },
                        openLegacyDashboard = { openLegacyDashboard("ranking") },
                        openMap = { navController.navigate("map") },
                        openAnnouncements = { navController.navigate("announcements") },
                        openRankings = { navController.navigate("rankings") },
                        openTeams = { navController.navigate("teams") },
                        openTeamReport = { navController.navigate("team-report") },
                        openSimulator = { navController.navigate("simulator") },
                        openProfiles = { navController.navigate("profiles") },
                        openLiveArmies = { navController.navigate("live-armies") },
                        openAttendance = { navController.navigate("attendance") },
                        openScores = { navController.navigate("scores") },
                        openResearch = { navController.navigate("research") },
                        onLogout = onLogout,
                        onBack = {
                            if (!navController.popBackStack()) {
                                navController.navigate(AppDestination.BATTLEFIELD.route) { launchSingleTop = true }
                            }
                        },
                    )
                }
                composable("teams") { TeamsScreen(teamsState, teamsViewModel::onIntent, onBack = { navController.popBackStack() }) }
                composable("team-report") { TeamReportScreen(teamReportState, teamReportViewModel, onBack = { navController.popBackStack() }) }
                composable("simulator") {
                    BattleSimulatorScreen(
                        state = simulatorState,
                        onIntent = simulatorViewModel::onIntent,
                        heroName = LocalBattleSimulatorEngine::heroName,
                        heroIconId = LocalBattleSimulatorEngine::heroIconId,
                        skillName = LocalBattleSimulatorEngine::skillName,
                        onOpenLog = { navController.navigate("simulator-log") },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("simulator-log") {
                    BattleLogScreen(simulatorState.result?.firstRun) { navController.popBackStack() }
                }
                composable("map") {
                    IntelScreen(IntelPage.MAP, intelRepository.load(), { navController.popBackStack() }, intelRepository::load)
                }
                composable("announcements") {
                    IntelScreen(IntelPage.ANNOUNCEMENTS, intelRepository.load(), { navController.popBackStack() }, intelRepository::load)
                }
                composable("rankings") {
                    RankingsScreen(rankingsState, rankingsViewModel, { navController.popBackStack() })
                }
                composable("capture-console") {
                    CaptureConsoleScreen(
                        state = captureState,
                        onIntent = captureViewModel::onIntent,
                        onRequestVpnPermission = {
                            val permission = VpnService.prepare(context)
                            if (permission == null) captureViewModel.onIntent(CaptureConsoleIntent.StartApproved)
                            else vpnLauncher.launch(permission)
                        },
                        onExport = { kind -> scope.launch {
                            runCatching { captureViewModel.prepareExport(kind) }
                                .onSuccess { export ->
                                    if (export == null) captureViewModel.onIntent(CaptureConsoleIntent.Message("当前没有可导出的解析包"))
                                    else { pendingExport = export; documentLauncher.launch(export.name) }
                                }
                                .onFailure { captureViewModel.onIntent(CaptureConsoleIntent.Message("导出准备失败：${it.message}")) }
                        } },
                        onOpenLegacy = openCaptureConsole,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("profiles") {
                    ProfileScreen(
                        snapshot = profileSnapshot,
                        onRegister = onRegisterProfile,
                        onSwitch = onSwitchProfile,
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("live-armies") {
                    LiveArmyScreen(
                        state = liveArmyState,
                        onQuery = liveArmyViewModel::setQuery,
                        onRefresh = liveArmyViewModel::refresh,
                        onLocate = { teamId ->
                            val event = (battlefieldState.loadState as? LoadState.Content)?.value?.events
                                ?.firstOrNull { (it.target as? EventTarget.Team)?.teamId == teamId }
                            if (event != null) {
                                selectedBattlefieldEvent = event
                                navController.navigate("battlefield-event-detail")
                            } else {
                                navController.navigate(AppDestination.BATTLEFIELD.route) { launchSingleTop = true }
                            }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("attendance") {
                    AttendanceScreen(
                        state = attendanceState,
                        viewModel = attendanceViewModel,
                        onExportCsv = { csv, name ->
                            pendingExport = CaptureExport(name, "text/csv", csv.toByteArray(Charsets.UTF_8))
                            documentLauncher.launch(name)
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("scores") { ScoreCenterScreen(scoreState, scoreViewModel, onBack = { navController.popBackStack() }) }
                composable("lineup") {
                    com.local.stzb.feature.lineup.LineupSnapshotScreen(
                        season = seasonLabelState,
                        onBack = { navController.popBackStack() },
                        fetchVendor = { targetSeason ->
                            val application = context.applicationContext as? StzbApplication
                                ?: error("应用上下文不可用")
                            val token = application.deviceTokenOrEmpty()
                            if (token.isEmpty()) error("没有设备令牌，请先激活")
                            val client = com.local.stzb.sync.VendorLineupClient(
                                StzbApplication.SERVER_BASE_URL.toHttpUrl(), token,
                                java.io.File(application.filesDir, "sync"),
                            )
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                client.refresh(targetSeason)
                            }
                            "ok"
                        },
                        syncSnapshot = { targetSeason ->
                            val application = context.applicationContext as? StzbApplication
                                ?: error("应用上下文不可用")
                            val token = application.deviceTokenOrEmpty()
                            if (token.isEmpty()) error("没有设备令牌，请先激活")
                            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.local.stzb.sync.SnapshotClient(
                                    StzbApplication.SERVER_BASE_URL.toHttpUrl(), token,
                                    java.io.File(application.filesDir, "sync"),
                                ).refresh(targetSeason)
                            }
                            if (result.updated) "自抓阵容已同步：${result.players.size} 人" else "自抓阵容已是最新"
                        },
                    )
                }
                composable("research") {
                    LineupResearchScreen(
                        repository = remember { LineupResearchRepository() },
                        onOpenSimulator = { heroIds ->
                            simulatorViewModel.onIntent(BattleSimulatorIntent.ApplyResearchLineup(SimulatorCamp.BLUE, heroIds))
                            navController.navigate("simulator")
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("battlefield-event-detail") {
                    BattlefieldEventDetailScreen(
                        event = selectedBattlefieldEvent,
                        onBack = { navController.popBackStack() },
                        onOpenBattle = { battleId ->
                            battlesViewModel.onIntent(BattlesIntent.OpenBattle(battleId))
                            navController.navigate("battles")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MacGlassNavigationDock(
    currentRoute: String?,
    onDestinationClick: (AppDestination) -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val dockShape = RoundedCornerShape(30.dp)
        Row(
            modifier = Modifier
                .shadow(
                    elevation = 18.dp,
                    shape = dockShape,
                    ambientColor = Color(0x24325A8A),
                    spotColor = Color(0x24325A8A),
                )
                .clip(dockShape)
                .background(
                    Brush.linearGradient(
                        listOf(AstzbColors.GlassFloating, AstzbColors.GlassVeil),
                    ),
                )
                .border(1.dp, AstzbColors.Outline, dockShape)
                .padding(7.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppDestination.entries.forEach { destination ->
                MacGlassDockItem(
                    destination = destination,
                    selected = currentRoute == destination.route,
                    onClick = { onDestinationClick(destination) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MacGlassDockItem(
    destination: AppDestination,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val itemShape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .heightIn(min = 54.dp)
            .clip(itemShape)
            .then(
                if (selected) {
                    Modifier
                        .background(AstzbColors.GlassFrost, itemShape)
                        .border(1.dp, AstzbColors.OutlineLow, itemShape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            destination.icon,
            contentDescription = destination.label,
            modifier = Modifier.size(21.dp),
            tint = if (selected) AstzbColors.Primary else AstzbColors.TextSecondary,
        )
        Spacer(Modifier.width(1.dp))
        Text(
            destination.label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) AstzbColors.Primary else AstzbColors.TextSecondary,
        )
    }
}

private val AppDestination.icon: ImageVector
    get() = when (this) {
        AppDestination.BATTLEFIELD -> Icons.Outlined.Radar
        AppDestination.MINE -> Icons.Outlined.Person
        AppDestination.HELP -> Icons.Outlined.HelpOutline
    }

/** One line of feedback over whatever is on screen; used where a card's text can scroll away. */
private fun toast(context: android.content.Context, message: String) {
    android.os.Handler(android.os.Looper.getMainLooper()).post {
        runCatching {
            android.widget.Toast.makeText(context.applicationContext, message,
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
