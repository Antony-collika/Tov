package com.example.byokchat.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.browser.BrowserPreviewStatus
import com.example.byokchat.browser.BrowserPreviewTask
import com.example.byokchat.browser.BrowserSession
import com.example.byokchat.browser.TabInfo
import com.example.byokchat.browser.attachAgentPreview
import com.example.byokchat.browser.detachAgentPreview
import com.example.byokchat.browser.setBrowserPreviewInteractive
import com.example.byokchat.ui.theme.TovColors
import com.example.byokchat.ui.theme.TovShapes
import kotlinx.coroutines.delay

internal val BROWSER_PREVIEW_HEIGHT = 360.dp

internal fun browserPreviewStatusLabel(
    status: BrowserPreviewStatus,
): String = when (status) {
    BrowserPreviewStatus.WORKING -> "LIVE"
    BrowserPreviewStatus.DONE -> "DONE"
    BrowserPreviewStatus.STOPPED -> "Stopped"
}

internal fun browserPreviewNearBottom(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffsetPx: Int,
    thresholdPx: Int,
): Boolean = firstVisibleItemIndex == 0 &&
    firstVisibleItemScrollOffsetPx <= thresholdPx

internal fun browserPreviewShowScrollArrow(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffsetPx: Int,
    thresholdPx: Int,
): Boolean = firstVisibleItemIndex > 0 ||
    firstVisibleItemScrollOffsetPx > thresholdPx

internal fun browserPreviewShouldMoveAnchor(
    anchorMessageId: String?,
    latestAssistantMessageId: String?,
    followNewest: Boolean,
    nearBottom: Boolean,
    pendingSendMove: Boolean,
    anchorVisible: Boolean,
): Boolean = latestAssistantMessageId != null &&
    latestAssistantMessageId != anchorMessageId &&
    (!anchorVisible || followNewest || nearBottom || pendingSendMove)

internal fun browserFabPushedUpY(
    fabX: Float,
    fabY: Float,
    fabSizePx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    arrowSizePx: Float,
    arrowEndMarginPx: Float,
    arrowBottomMarginPx: Float,
    gapPx: Float,
): Float? {
    val arrowLeft = containerWidthPx - arrowEndMarginPx - arrowSizePx
    val arrowTop = containerHeightPx - arrowBottomMarginPx - arrowSizePx
    val overlaps = fabX + fabSizePx > arrowLeft &&
        fabX < containerWidthPx - arrowEndMarginPx &&
        fabY + fabSizePx > arrowTop &&
        fabY < containerHeightPx - arrowBottomMarginPx
    if (!overlaps) return null
    return (arrowTop - gapPx - fabSizePx).coerceAtLeast(0f)
}

@Composable
internal fun BrowserPreviewCard(
    session: BrowserSession,
    task: BrowserPreviewTask,
    tab: TabInfo?,
    onExpand: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val overlaysHidden by session.pageOverlaysHiddenForScreenshot
        .collectAsState()
    val working = task.status == BrowserPreviewStatus.WORKING
    var tick by remember {
        mutableIntStateOf(AgentStatus.tickAt(System.currentTimeMillis()))
    }
    LaunchedEffect(task.status) {
        while (task.status == BrowserPreviewStatus.WORKING) {
            delay(AgentStatus.ROTATION_MS)
            tick = AgentStatus.tickAt(System.currentTimeMillis())
        }
    }
    DisposableEffect(session, task.tabId, task.status) {
        val tabId = task.tabId
        if (tabId != null) {
            session.setBrowserPreviewInteractive(tabId, !working)
        }
        onDispose {
            if (tabId != null && !working) {
                session.setBrowserPreviewInteractive(tabId, false)
            }
        }
    }
    Surface(
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = TovShapes.large,
        modifier = Modifier.fillMaxWidth().height(BROWSER_PREVIEW_HEIGHT),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TovLineIconView(
                    TovLineIcon.Globe,
                    null,
                    colors.primary,
                    Modifier.size(20.dp),
                )
                Surface(
                    color = colors.surfaceContainerHigh,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        previewAddress(tab?.url ?: task.lastUrl),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(
                            when (task.status) {
                                BrowserPreviewStatus.DONE ->
                                    TovColors.SemanticSuccess
                                BrowserPreviewStatus.STOPPED,
                                BrowserPreviewStatus.WORKING ->
                                    TovColors.SemanticError
                            },
                        ),
                    )
                    Text(
                        browserPreviewStatusLabel(task.status),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = when (task.status) {
                            BrowserPreviewStatus.DONE ->
                                TovColors.SemanticSuccess
                            BrowserPreviewStatus.STOPPED,
                            BrowserPreviewStatus.WORKING ->
                                TovColors.SemanticError
                        },
                    )
                }
                if (working) {
                    IconButton(onClick = onExpand, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.OpenInFull,
                            contentDescription = "Open in browser",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                } else {
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close preview",
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            if (tab?.loading == true && tab.progress in 1..99) {
                LinearProgressIndicator(
                    progress = { tab.progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = colors.primary,
                    trackColor = colors.surfaceContainerHigh,
                )
            } else {
                HorizontalDivider(color = colors.primary, thickness = 3.dp)
            }
            Box(
                Modifier.fillMaxWidth().weight(1f)
                    .background(colors.surfaceContainerLow),
            ) {
                val tabId = task.tabId
                if (tabId != null) {
                    key(tabId) {
                        var frameReady by remember(tabId) {
                            mutableStateOf(false)
                        }
                        AndroidView(
                            factory = { factoryContext ->
                                FrameLayout(factoryContext).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    clipChildren = true
                                    clipToPadding = true
                                    session.attachAgentPreview(
                                        this,
                                        tabId,
                                    ) { frameReady = true }
                                }
                            },
                            onRelease = { host ->
                                session.detachAgentPreview(host, tabId)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (!frameReady && !overlaysHidden) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(colors.surfaceContainerLow),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                            }
                        }
                    }
                } else if (!overlaysHidden) {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
                if (working) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(
                                if (overlaysHidden) {
                                    colors.surface.copy(alpha = 0f)
                                } else {
                                    colors.surface.copy(alpha = 0.18f)
                                },
                            )
                            .pointerInput(task.runKey) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(
                                            PointerEventPass.Initial,
                                        )
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                    )
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            when (task.status) {
                BrowserPreviewStatus.DONE -> Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "Done",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BrowserPreviewStatus.STOPPED -> Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "Stopped",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BrowserPreviewStatus.WORKING -> Row(
                    Modifier.fillMaxWidth().height(52.dp)
                        .padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        AgentStatus.wordAt(AgentStatusMode.WORKING_WEB, tick),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onStop) {
                        Text(
                            "Stop",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = TovColors.SemanticError,
                        )
                    }
                    Spacer(Modifier.width(56.dp))
                }
            }
        }
    }
}

private fun previewAddress(url: String): String {
    if (url.isBlank() || url == "about:blank") return "Browser"
    val withoutScheme = url.substringAfter("://", url)
    return withoutScheme.removePrefix("www.").trimEnd('/')
}
