package com.local.stzb.feature.battlefield

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.util.Locale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.local.stzb.core.ui.GlassCard
import com.local.stzb.core.ui.EmptyPanel
import com.local.stzb.core.ui.ErrorPanel
import com.local.stzb.core.ui.LoadState
import com.local.stzb.core.ui.LoadingPanel
import com.local.stzb.core.ui.GlassSurface
import com.local.stzb.core.ui.MacGlassHeader
import com.local.stzb.domain.battlefield.BattlefieldEvent
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue

@Composable
fun BattlefieldScreen(
    state: BattlefieldUiState,
    onIntent: (BattlefieldIntent) -> Unit,
    onEventClick: (BattlefieldEvent) -> Unit,
    overlayRunning: Boolean = false,
    onToggleOverlay: () -> Unit = {},
    captureRunning: Boolean = false,
    captureBusyStarting: Boolean? = null,
    onToggleCapture: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LifecycleStartEffect(Unit) {
        onIntent(BattlefieldIntent.SetActive(true))
        onStopOrDispose { onIntent(BattlefieldIntent.SetActive(false)) }
    }

    Box(
        modifier = modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        when (val loadState = state.loadState) {
            LoadState.Loading -> BattlefieldStatePanel(overlayRunning, onToggleOverlay, captureRunning, captureBusyStarting, onToggleCapture) { LoadingPanel() }
            is LoadState.Empty -> BattlefieldStatePanel(overlayRunning, onToggleOverlay, captureRunning, captureBusyStarting, onToggleCapture) {
                EmptyPanel(
                    message = loadState.message,
                    actionLabel = loadState.actionLabel,
                    onAction = { onIntent(BattlefieldIntent.Refresh) },
                )
            }
            is LoadState.Error -> BattlefieldStatePanel(overlayRunning, onToggleOverlay, captureRunning, captureBusyStarting, onToggleCapture) {
                ErrorPanel(
                    message = loadState.message,
                    retryable = loadState.retryable,
                    onRetry = { onIntent(BattlefieldIntent.Refresh) },
                )
            }
            is LoadState.Content -> BattlefieldContent(
                snapshot = loadState.value,
                refreshing = loadState.refreshing,
                onIntent = onIntent,
                onEventClick = onEventClick,
                overlayRunning = overlayRunning,
                onToggleOverlay = onToggleOverlay,
                captureRunning = captureRunning,
                captureBusyStarting = captureBusyStarting,
                onToggleCapture = onToggleCapture,
            )
        }
    }
}

/**
 * State panel for the loading / empty / error cases.
 *
 * The overlay toggle lives here too, not just in [BattlefieldContent]: without a capture build
 * the battlefield is permanently empty, and hiding the only entry point behind "has data" made
 * the overlay unreachable.
 */
@Composable
private fun BattlefieldStatePanel(
    overlayRunning: Boolean,
    onToggleOverlay: () -> Unit,
    captureRunning: Boolean,
    captureBusyStarting: Boolean?,
    onToggleCapture: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 20.dp)) {
        MacGlassHeader(title = "实时战场", subtitle = "战场动态与抓包状态")
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            // One button for both: capture and the overlay start and stop together, so the separate
            // 开启/关闭悬浮 button only raised the question of which one to press first.
            OutlinedButton(
                onClick = onToggleCapture,
                enabled = captureBusyStarting == null,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    when (captureBusyStarting) {
                        true -> "启动中…"
                        false -> "停止中…"
                        null -> if (captureRunning) "停止" else "启动"
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (overlayRunning) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "悬浮中",
                    color = com.local.stzb.core.designsystem.AstzbColors.Success,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Box(Modifier.weight(1f).padding(top = 12.dp)) { content() }
    }
}

@Composable
private fun BattlefieldContent(
    snapshot: com.local.stzb.domain.battlefield.BattlefieldSnapshot,
    refreshing: Boolean,
    onIntent: (BattlefieldIntent) -> Unit,
    onEventClick: (BattlefieldEvent) -> Unit,
    overlayRunning: Boolean,
    onToggleOverlay: () -> Unit,
    captureRunning: Boolean,
    captureBusyStarting: Boolean?,
    onToggleCapture: () -> Unit,
) {
    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("header") {
                BattlefieldHeader(
                    snapshot.capture, snapshot.paused, onIntent, overlayRunning, onToggleOverlay,
                    captureRunning, captureBusyStarting, onToggleCapture,
                )
            }
            item("metrics") { BattlefieldMetricsGrid(snapshot.metrics) }
            item("filters") { EventCategoryFilters(snapshot.selectedCategories, onIntent) }
            if (snapshot.bufferedEventCount > 0) {
                item("buffered") {
                    NewEventsButton(snapshot.bufferedEventCount, onClick = {
                        onIntent(BattlefieldIntent.ConsumeBufferedEvents)
                    })
                }
            }
            items(snapshot.events, key = { it.id }) { event ->
                BattlefieldEventCard(event, onClick = { onEventClick(event) })
            }
        }
        if (refreshing) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .semantics { contentDescription = "正在刷新" },
            )
        }
    }
}
