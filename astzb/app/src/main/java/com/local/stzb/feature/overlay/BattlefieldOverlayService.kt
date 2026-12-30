package com.local.stzb.feature.overlay

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.local.stzb.StzbAppActivity
import com.local.stzb.StzbApplication
import com.local.stzb.auth.AuthEntryGuard
import com.local.stzb.core.designsystem.AstzbTheme
import com.example.myapplication.LocalStzbRepository
import com.example.myapplication.LocalSocksCaptureServer
import hev.sockstun.Preferences
import com.example.myapplication.PacketLogStore
import com.local.stzb.sync.SnapshotCache
import com.local.stzb.sync.SnapshotClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.*

class BattlefieldOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore = ViewModelStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = OverlayTeamStore()
    private lateinit var windowManager: WindowManager
    private var overlayView: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var collapsed by mutableStateOf(false)
    private var searchActive by mutableStateOf(false)
    // Always the compact layout now: the wide one used two more rows and was never used.
    private val compact by mutableStateOf(true)
    private var idleJob: Job? = null
    private var searchIdleJob: Job? = null
    private var lastWakeAt = 0L

    override fun onCreate() {
        super.onCreate()
        // startForeground must happen before ANY early return. The service is started with
        // startForegroundService(), and returning without it throws
        // "Context.startForegroundService() did not then call Service.startForeground()".
        startForegroundCompat()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
        windowManager = getSystemService(WindowManager::class.java)
        OverlayServiceState.setRunning(true)
        // The author's access gate does not apply when the app runs on our own server and already
        // holds an invite-gate device token: without this the service denies itself on start and
        // the overlay can never appear.
        val signedInLocally = (application as StzbApplication).hasDeviceToken()
        if (!signedInLocally && AuthEntryGuard.stopServiceIfDenied(this)) return
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        addOverlay()
        registry.currentState = Lifecycle.State.STARTED
        // Rows come from the in-memory army table on a short timer. No repository event stream and no
        // per-army SQL: with 300+ armies the old path could not keep up and the panel stayed empty.
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                runCatching {
                    val moves = com.example.myapplication.LocalBattleMonitorStore.latest()?.moves.orEmpty()
                    val running = Preferences(this@BattlefieldOverlayService).enable ||
                        LocalSocksCaptureServer.isRunning()
                    store.acceptMoves(moves, running)
                }.onFailure { store.reportError(it.message ?: "刷新失败") }
                delay(1_500)
            }
        }
        // The battle-list (5 s SQLite read) and lineup (30 s snapshot) loops are gone: the overlay lost
        // its 战报/阵容 tabs on 2026-12-10, and both reads were pure background cost at that point.
        // Those two views live in the app.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopSelf()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        OverlayServiceState.setRunning(false)
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun addOverlay() {
        val density = resources.displayMetrics.density
        val view = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@BattlefieldOverlayService)
            setViewTreeSavedStateRegistryOwner(this@BattlefieldOverlayService)
            setViewTreeViewModelStoreOwner(this@BattlefieldOverlayService)
        }
        val layout = WindowManager.LayoutParams(
            (370 * density).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 180 }
        params = layout
        view.setContent {
            val state by store.state.collectAsState()
            val drag = Modifier.pointerInput(collapsed) {
                detectDragGestures { change, amount ->
                    change.consume()
                    pingIdle()
                    moveBy(amount.x.toInt(), amount.y.toInt())
                }
            }
            AstzbTheme {
                BattlefieldOverlayContent(
                    state, collapsed,
                    compact = compact,
                    onToggleCompact = {},
                    onUserInteraction = ::wakeFromTouch,
                    onRangeModeChange = { store.setRangeMode(it) },
                    onSyncLineups = {
                        scope.launch(Dispatchers.IO) {
                            val application = application as StzbApplication
                            val token = application.deviceTokenOrEmpty()
                            if (token.isEmpty()) {
                                store.reportSync("同步失败：无设备令牌")
                                return@launch
                            }
                            val client = SnapshotClient(
                                StzbApplication.SERVER_BASE_URL.toHttpUrl(), token,
                                java.io.File(application.filesDir, "sync"),
                            )
                            runCatching {
                                // Always ask for the season this device is pinned to.
                                client.refresh(com.local.stzb.sync.SessionInfo.season)
                            }
                                .onSuccess { result ->
                                    store.acceptLineups(
                                        store.state.value.filterText,
                                        SnapshotCache.size,
                                        SnapshotCache.generatedAt,
                                    )
                                    store.reportSync(
                                        if (result.updated) {
                                            "阵容已同步：${result.players.size} 人 · " +
                                                java.time.Instant.ofEpochSecond(result.generatedAt)
                                                    .atZone(java.time.ZoneId.systemDefault())
                                                    .format(
                                                        java.time.format.DateTimeFormatter.ofPattern(
                                                            "HH:mm:ss", java.util.Locale.CHINA,
                                                        ),
                                                    )
                                        } else {
                                            "阵容已是最新（304）"
                                        },
                                    )
                                }
                                .onFailure { store.reportSync("同步失败：${it.message ?: it.javaClass.simpleName}") }
                        }
                    },
                    onMark = {
                        PacketLogStore.add(
                            "MARK epochMs=" + System.currentTimeMillis() +
                                " filter=" + store.state.value.filterText +
                                " teams=" + store.state.value.teams.size +
                                " stationed=" + store.state.value.stationed.size +
                                " stay=" + store.state.value.stay.size +
                                " standby=" + store.state.value.standby.size +
                                " garrison=" + store.state.value.garrison.size,
                        )
                        pingIdle()
                    },
                    searchActive = searchActive,
                    // The store owns the text: it is also where a tile tapped in the game clears a
                    // coordinate that no longer describes what the panel shows.
                    searchQuery = state.filterText,
                    onSearchToggle = {
                        if (searchActive) {
                            applySearchFocus(false)
                            // Only the text goes: the coordinate pinned as the centre must survive "完成".
                            store.clearFilter()
                            scope.launch(Dispatchers.IO) {
                                store.acceptLineups("", SnapshotCache.size, SnapshotCache.generatedAt)
                            }
                        } else {
                            applySearchFocus(true)
                        }
                    },
                    onSearchQueryChange = { value ->
                        // One field, two jobs: a coordinate centres the 3x3 (and clears the row
                        // filter), any other text filters marches by destination and lineups by name.
                        // Keep search alive while the user types, close it 15 s after the last key.
                        applySearchFocus(true)
                        store.setFilter(value)
                        store.acceptLineups(value, SnapshotCache.size, SnapshotCache.generatedAt)
                    },
                    onCollapse = { collapsed = true; resize(true) },
                    onExpand = { collapsed = false; resize(false) },
                    onClose = {
                        // Closing the panel means "stop watching this battle", so the tunnel goes down
                        // with it. Leaving capture running after the panel is gone is how the user ends
                        // up with an invisible session that still eats battery and data.
                        scope.launch {
                            runCatching {
                                com.local.stzb.data.capture.AndroidCaptureConsoleController(
                                    this@BattlefieldOverlayService,
                                ).stop()
                            }
                        }
                        stopSelf()
                    },
                    dragHandleModifier = drag,
                )
            }
        }
        overlayView = view
        windowManager.addView(view, layout)
        pingIdle()
    }

    private fun moveBy(dx: Int, dy: Int) {
        val layout = params ?: return
        val bounds = windowManager.currentWindowMetrics.bounds
        val size = if (collapsed) OverlaySize(dp(72), dp(72)) else OverlaySize(dp(370), dp(600))
        val position = clampOverlayPosition(layout.x + dx, layout.y + dy, size, OverlaySize(bounds.width(), bounds.height()))
        layout.x = position.x; layout.y = position.y
        overlayView?.let { windowManager.updateViewLayout(it, layout) }
        // Dragging the panel against a screen edge is an obvious "get out of my way": collapse to
        // the bubble instead of making the user find the collapse button first.
        if (!collapsed && (dx != 0 || dy != 0)) {
            val nearLeft = position.x <= EDGE_SNAP_PX
            val nearRight = position.x + layout.width >= bounds.width() - EDGE_SNAP_PX
            if (nearLeft || nearRight) {
                collapsed = true
                resize(true)
            }
        }
    }

    private fun resize(toCollapsed: Boolean) {
        val layout = params ?: return
        layout.width = if (toCollapsed) dp(72) else if (compact) dp(240) else dp(370)
        layout.height = if (toCollapsed) dp(72) else WindowManager.LayoutParams.WRAP_CONTENT
        moveBy(0, 0)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /**
     * Touch-driven wake, throttled to twice a second.
     *
     * The fade is only visual, so the panel kept working while looking disabled — which is exactly
     * why "tapping it did nothing" looked like a bug. Any touch now snaps it back to full opacity.
     */
    private fun wakeFromTouch() {
        val now = System.currentTimeMillis()
        if (now - lastWakeAt < 500) return
        lastWakeAt = now
        pingIdle()
    }

    /**
     * Keep the panel fully opaque.
     *
     * A previous version faded to 45% after 20 s. That looked exactly like a disabled panel and taps
     * did not reliably clear it, so the fade is gone: the overlay is either visible or collapsed.
     */
    private fun pingIdle() {
        idleJob?.cancel()
        setOverlayAlpha(1f)
    }

    private fun setOverlayAlpha(value: Float) {
        val layout = params ?: return
        if (layout.alpha == value) return
        layout.alpha = value
        overlayView?.let { runCatching { windowManager.updateViewLayout(it, layout) } }
    }

    /**
     * A TYPE_APPLICATION_OVERLAY window is created non-focusable, which is what keeps the game
     * interactive underneath. The keyboard only works on a focusable window, so search flips the
     * flag on demand and restores it afterwards; FLAG_NOT_TOUCH_MODAL keeps taps outside our 370dp
     * rectangle going to the game even while we are focusable.
     */
    private fun applySearchFocus(active: Boolean) {
        searchActive = active
        // Logged with a timestamp: a focus change is a reliable boundary for packet experiments, and
        // it is also how we confirm the user could still reach the game afterwards.
        PacketLogStore.add("UI search=" + active)
        searchIdleJob?.cancel()
        if (active) {
            searchIdleJob = scope.launch {
                delay(SEARCH_IDLE_MS)
                PacketLogStore.add("UI search auto-closed (idle)")
                searchActive = false
                applySearchFocus(false)
            }
        }
        val layout = params ?: return
        layout.flags = if (active) {
            (layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) and
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            hideKeyboard()
            (layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        overlayView?.let { runCatching { windowManager.updateViewLayout(it, layout) } }
    }

    private fun hideKeyboard() {
        runCatching {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(overlayView?.windowToken, 0)
        }
    }

    private fun startForegroundCompat() {
        val channelId = "battlefield_overlay"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channelId, "战场悬浮监控", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(this, 20, Intent(this, StzbAppActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 21, Intent(this, BattlefieldOverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("战场悬浮监控运行中")
            .setContentText("队伍状态将在其他应用上方显示")
            .setContentIntent(open).addAction(0, "停止", stop).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        const val ACTION_START = "com.local.stzb.overlay.START"
        const val ACTION_STOP = "com.local.stzb.overlay.STOP"
        private const val NOTIFICATION_ID = 30
        private const val EDGE_SNAP_PX = 24
        private const val IDLE_FADE_MS = 20_000L
        private const val SEARCH_IDLE_MS = 15_000L
        private const val IDLE_FADED_ALPHA = 0.45f
        private const val BATTLE_ROWS = 20

        fun start(context: android.content.Context) = ContextCompat.startForegroundService(
            context, Intent(context, BattlefieldOverlayService::class.java).setAction(ACTION_START),
        )
        fun stop(context: android.content.Context) = context.startService(
            Intent(context, BattlefieldOverlayService::class.java).setAction(ACTION_STOP),
        )
    }
}
