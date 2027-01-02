package com.example.byokchat.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.ui.theme.TovColors
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val BROWSER_TOP_BAR_HEIGHT_DP = 48f
internal const val BROWSER_BOTTOM_BAR_HEIGHT_DP = 52f
internal const val BROWSER_PIP_MIN_WIDTH_DP = 128f
internal const val BROWSER_PIP_MARGIN_DP = 12f

internal fun browserViewportAspect(
    screenWidthDp: Float,
    screenHeightDp: Float,
    statusBarDp: Float,
    navigationBarDp: Float,
): Float {
    val chromeDp = BROWSER_TOP_BAR_HEIGHT_DP +
        BrowserUiText.STATUS_STRIP_HEIGHT_DP +
        BROWSER_BOTTOM_BAR_HEIGHT_DP
    val viewportHeightDp = screenHeightDp - statusBarDp -
        navigationBarDp - chromeDp
    if (screenWidthDp <= 0f || viewportHeightDp <= 0f) return 0.5f
    return screenWidthDp / viewportHeightDp
}

internal fun browserPipDefaultWidthDp(
    containerWidthDp: Float,
    containerHeightDp: Float,
    viewportAspect: Float,
): Float = sqrt(
    0.25f * containerWidthDp * containerHeightDp * viewportAspect,
)

internal fun browserPipMaxWidthDp(
    containerWidthDp: Float,
    containerHeightDp: Float,
    viewportAspect: Float,
    chromeHeightDp: Float,
): Float {
    val byWidth = containerWidthDp * 0.86f
    val byHeight = (containerHeightDp * 0.94f - chromeHeightDp) *
        viewportAspect
    return minOf(byWidth, byHeight).coerceAtLeast(BROWSER_PIP_MIN_WIDTH_DP)
}

internal fun browserPipClampWidthDp(
    widthDp: Float,
    containerWidthDp: Float,
    containerHeightDp: Float,
    viewportAspect: Float,
    chromeHeightDp: Float,
): Float = widthDp.coerceIn(
    BROWSER_PIP_MIN_WIDTH_DP,
    browserPipMaxWidthDp(
        containerWidthDp,
        containerHeightDp,
        viewportAspect,
        chromeHeightDp,
    ),
)

internal fun browserPipResizeWidthDp(
    startWidthDp: Float,
    dragXDp: Float,
    dragYDp: Float,
    fromLeft: Boolean,
    fromTop: Boolean,
    viewportAspect: Float,
): Float {
    val signX = if (fromLeft) -1f else 1f
    val signY = if (fromTop) -1f else 1f
    val byX = dragXDp * signX
    val byY = dragYDp * signY * viewportAspect
    return startWidthDp + (byX + byY) / 2f
}

internal fun browserPipSnapXDpx(
    xDp: Float,
    widthDp: Float,
    containerWidthDp: Float,
): Float {
    val left = BROWSER_PIP_MARGIN_DP
    val right = (containerWidthDp - BROWSER_PIP_MARGIN_DP - widthDp)
        .coerceAtLeast(left)
    val center = xDp + widthDp / 2f
    return if (center < containerWidthDp / 2f) left else right
}

internal fun browserPipControlScale(widthDp: Float): Float =
    (widthDp / 180f).coerceIn(0.72f, 1.25f)

internal fun browserPipChromeHeightDp(widthDp: Float): Float {
    val scale = browserPipControlScale(widthDp)
    return 38f * scale + 42f * scale + 3f
}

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

private data class PipResizePreview(
    val widthDp: Float,
    val xDp: Float,
    val yDp: Float,
)

@Composable
internal fun BrowserPreviewPip(
    session: BrowserSession,
    task: BrowserPreviewTask,
    tab: TabInfo?,
    containerWidth: Dp,
    containerHeight: Dp,
    settings: SettingsRepository,
    onExpand: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val statusBarDp = with(density) {
        WindowInsets.statusBars.getTop(density).toDp().value
    }
    val navigationBarDp = with(density) {
        WindowInsets.navigationBars.getBottom(density).toDp().value
    }
    val viewportAspect = browserViewportAspect(
        screenWidthDp = configuration.screenWidthDp.toFloat(),
        screenHeightDp = configuration.screenHeightDp.toFloat(),
        statusBarDp = statusBarDp,
        navigationBarDp = navigationBarDp,
    )
    val containerWidthDp = containerWidth.value
    val containerHeightDp = containerHeight.value
    val savedOnLeft by settings.browserPipOnLeft.collectAsState()
    val savedYFraction by settings.browserPipYFraction.collectAsState()
    val savedWidthFraction by settings.browserPipWidthFraction
        .collectAsState()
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
    val initialWidthDp = if (savedWidthFraction > 0f) {
        savedWidthFraction * containerWidthDp
    } else {
        browserPipDefaultWidthDp(
            containerWidthDp,
            containerHeightDp,
            viewportAspect,
        )
    }
    var widthDp by remember { mutableFloatStateOf(initialWidthDp) }
    val scale = browserPipControlScale(widthDp)
    val headerHeightDp = 38f * scale
    val controlHeightDp = 42f * scale
    val chromeHeightDp = browserPipChromeHeightDp(widthDp)
    val clampedWidthDp = browserPipClampWidthDp(
        widthDp,
        containerWidthDp,
        containerHeightDp,
        viewportAspect,
        chromeHeightDp,
    )
    val viewportHeightDp = clampedWidthDp / viewportAspect
    val totalHeightDp = viewportHeightDp + chromeHeightDp
    val maxXDpx = (containerWidthDp - BROWSER_PIP_MARGIN_DP -
        clampedWidthDp).coerceAtLeast(BROWSER_PIP_MARGIN_DP)
    val maxYDpx = (containerHeightDp - BROWSER_PIP_MARGIN_DP -
        totalHeightDp).coerceAtLeast(BROWSER_PIP_MARGIN_DP)
    var offsetDp by remember {
        mutableStateOf(
            Offset(
                if (savedOnLeft) BROWSER_PIP_MARGIN_DP else maxXDpx,
                BROWSER_PIP_MARGIN_DP + savedYFraction *
                    (maxYDpx - BROWSER_PIP_MARGIN_DP).coerceAtLeast(0f),
            ),
        )
    }
    val shownOffset = Offset(
        offsetDp.x.coerceIn(BROWSER_PIP_MARGIN_DP, maxXDpx),
        offsetDp.y.coerceIn(BROWSER_PIP_MARGIN_DP, maxYDpx),
    )
    var resizePreview by remember {
        mutableStateOf<PipResizePreview?>(null)
    }
    fun persistPosition(offset: Offset, frameWidthDp: Float) {
        val frameTotalHeightDp = frameWidthDp / viewportAspect +
            browserPipChromeHeightDp(frameWidthDp)
        val frameMaxY = (containerHeightDp - BROWSER_PIP_MARGIN_DP -
            frameTotalHeightDp).coerceAtLeast(BROWSER_PIP_MARGIN_DP)
        val onLeft = offset.x + frameWidthDp / 2f <
            containerWidthDp / 2f
        val yFraction = if (frameMaxY > BROWSER_PIP_MARGIN_DP) {
            (offset.y - BROWSER_PIP_MARGIN_DP) /
                (frameMaxY - BROWSER_PIP_MARGIN_DP)
        } else {
            0f
        }
        settings.setBrowserPipPosition(onLeft, yFraction)
    }
    fun applyResize(preview: PipResizePreview) {
        widthDp = preview.widthDp
        offsetDp = Offset(preview.xDp, preview.yDp)
        settings.setBrowserPipWidthFraction(
            preview.widthDp / containerWidthDp,
        )
        persistPosition(Offset(preview.xDp, preview.yDp), preview.widthDp)
    }
    val moveModifier = Modifier.pointerInput(
        containerWidthDp,
        containerHeightDp,
        clampedWidthDp,
        totalHeightDp,
    ) {
        detectDragGestures(
            onDragEnd = {
                val snapped = Offset(
                    browserPipSnapXDpx(
                        offsetDp.x,
                        clampedWidthDp,
                        containerWidthDp,
                    ),
                    offsetDp.y.coerceIn(BROWSER_PIP_MARGIN_DP, maxYDpx),
                )
                offsetDp = snapped
                persistPosition(snapped, clampedWidthDp)
            },
            onDragCancel = {
                val snapped = Offset(
                    browserPipSnapXDpx(
                        offsetDp.x,
                        clampedWidthDp,
                        containerWidthDp,
                    ),
                    offsetDp.y.coerceIn(BROWSER_PIP_MARGIN_DP, maxYDpx),
                )
                offsetDp = snapped
                persistPosition(snapped, clampedWidthDp)
            },
        ) { change, dragAmount ->
            change.consume()
            with(density) {
                offsetDp = Offset(
                    (offsetDp.x + dragAmount.x.toDp().value)
                        .coerceIn(BROWSER_PIP_MARGIN_DP, maxXDpx),
                    (offsetDp.y + dragAmount.y.toDp().value)
                        .coerceIn(BROWSER_PIP_MARGIN_DP, maxYDpx),
                )
            }
        }
    }
    Box(
        Modifier.offset {
            IntOffset(
                with(density) { shownOffset.x.dp.roundToPx() },
                with(density) { shownOffset.y.dp.roundToPx() },
            )
        }
            .width(clampedWidthDp.dp)
            .height(totalHeightDp.dp),
    ) {
        Surface(
            color = colors.surface,
            border = BorderStroke(1.dp, colors.outlineVariant),
            shape = RoundedCornerShape(16.dp),
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(headerHeightDp.dp)
                        .then(moveModifier)
                        .padding(
                            start = (8f * scale).dp,
                            end = (18f * scale).dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        (5f * scale).dp,
                    ),
                ) {
                    TovLineIconView(
                        TovLineIcon.Globe,
                        null,
                        colors.primary,
                        Modifier.size((16f * scale).dp),
                    )
                    Surface(
                        color = colors.surfaceContainerHigh,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            previewAddress(tab?.url ?: task.lastUrl),
                            fontSize = (11f * scale).sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(
                                horizontal = (8f * scale).dp,
                                vertical = (4f * scale).dp,
                            ),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            (3f * scale).dp,
                        ),
                    ) {
                        Box(
                            Modifier.size((7f * scale).dp)
                                .clip(CircleShape)
                                .background(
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
                            fontSize = (10f * scale).sp,
                            fontWeight = FontWeight.Bold,
                            color = when (task.status) {
                                BrowserPreviewStatus.DONE ->
                                    TovColors.SemanticSuccess
                                BrowserPreviewStatus.STOPPED,
                                BrowserPreviewStatus.WORKING ->
                                    TovColors.SemanticError
                            },
                            maxLines = 1,
                        )
                    }
                    if (working) {
                        IconButton(
                            onClick = onExpand,
                            modifier = Modifier.size((34f * scale).dp),
                        ) {
                            Icon(
                                Icons.Default.OpenInFull,
                                contentDescription = "Open in browser",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size((16f * scale).dp),
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size((34f * scale).dp),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Close preview",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size((17f * scale).dp),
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
                    Modifier.fillMaxWidth().height(viewportHeightDp.dp)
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
                                        layoutParams =
                                            ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams
                                                    .MATCH_PARENT,
                                                ViewGroup.LayoutParams
                                                    .MATCH_PARENT,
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
                                    Modifier.fillMaxSize().background(
                                        colors.surfaceContainerLow,
                                    ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        Modifier.size((24f * scale).dp),
                                    )
                                }
                            }
                        }
                    } else if (!overlaysHidden) {
                        Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                Modifier.size((24f * scale).dp),
                            )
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
                                .then(moveModifier),
                        )
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                when (task.status) {
                    BrowserPreviewStatus.DONE -> Box(
                        Modifier.fillMaxWidth().height(controlHeightDp.dp)
                            .then(moveModifier)
                            .padding(horizontal = (10f * scale).dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "Done",
                            fontSize = (12f * scale).sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BrowserPreviewStatus.STOPPED -> Box(
                        Modifier.fillMaxWidth().height(controlHeightDp.dp)
                            .then(moveModifier)
                            .padding(horizontal = (10f * scale).dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            "Stopped",
                            fontSize = (12f * scale).sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BrowserPreviewStatus.WORKING -> Row(
                        Modifier.fillMaxWidth().height(controlHeightDp.dp)
                            .then(moveModifier)
                            .padding(
                                start = (10f * scale).dp,
                                end = (16f * scale).dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            (6f * scale).dp,
                        ),
                    ) {
                        CircularProgressIndicator(
                            Modifier.size((15f * scale).dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            AgentStatus.wordAt(
                                AgentStatusMode.WORKING_WEB,
                                tick,
                            ),
                            fontSize = (12f * scale).sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onStop) {
                            Text(
                                "Stop",
                                fontSize = (13f * scale).sp,
                                fontWeight = FontWeight.Bold,
                                color = TovColors.SemanticError,
                            )
                        }
                    }
                }
            }
        }
        PipCornerMarks(colors.primary)
        PipResizeHandle(
            alignment = Alignment.TopStart,
            fromLeft = true,
            fromTop = true,
            startWidthDp = clampedWidthDp,
            startOffset = shownOffset,
            viewportAspect = viewportAspect,
            containerWidthDp = containerWidthDp,
            containerHeightDp = containerHeightDp,
            chromeHeightDp = chromeHeightDp,
            onPreview = { resizePreview = it },
            onApply = ::applyResize,
        )
        PipResizeHandle(
            alignment = Alignment.TopEnd,
            fromLeft = false,
            fromTop = true,
            startWidthDp = clampedWidthDp,
            startOffset = shownOffset,
            viewportAspect = viewportAspect,
            containerWidthDp = containerWidthDp,
            containerHeightDp = containerHeightDp,
            chromeHeightDp = chromeHeightDp,
            onPreview = { resizePreview = it },
            onApply = ::applyResize,
        )
        PipResizeHandle(
            alignment = Alignment.BottomStart,
            fromLeft = true,
            fromTop = false,
            startWidthDp = clampedWidthDp,
            startOffset = shownOffset,
            viewportAspect = viewportAspect,
            containerWidthDp = containerWidthDp,
            containerHeightDp = containerHeightDp,
            chromeHeightDp = chromeHeightDp,
            onPreview = { resizePreview = it },
            onApply = ::applyResize,
        )
        PipResizeHandle(
            alignment = Alignment.BottomEnd,
            fromLeft = false,
            fromTop = false,
            startWidthDp = clampedWidthDp,
            startOffset = shownOffset,
            viewportAspect = viewportAspect,
            containerWidthDp = containerWidthDp,
            containerHeightDp = containerHeightDp,
            chromeHeightDp = chromeHeightDp,
            onPreview = { resizePreview = it },
            onApply = ::applyResize,
        )
    }
    resizePreview?.let { preview ->
        val previewTotalHeightDp = preview.widthDp / viewportAspect +
            browserPipChromeHeightDp(preview.widthDp)
        Box(
            Modifier.offset {
                IntOffset(
                    with(density) { preview.xDp.dp.roundToPx() },
                    with(density) { preview.yDp.dp.roundToPx() },
                )
            }
                .width(preview.widthDp.dp)
                .height(previewTotalHeightDp.dp),
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRoundRect(
                    color = colors.primary,
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(10.dp.toPx(), 7.dp.toPx()),
                        ),
                    ),
                )
            }
            Surface(
                color = colors.inverseSurface,
                contentColor = colors.inverseOnSurface,
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    "${preview.widthDp.roundToInt()} × " +
                        "${(preview.widthDp / viewportAspect).roundToInt()}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(
                        horizontal = 10.dp,
                        vertical = 5.dp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PipCornerMarks(color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val inset = 5.dp.toPx()
        val arm = 16.dp.toPx()
        val stroke = 2.5.dp.toPx()
        val right = size.width - inset
        val bottom = size.height - inset
        drawLine(color, Offset(inset, inset + arm), Offset(inset, inset), stroke)
        drawLine(color, Offset(inset, inset), Offset(inset + arm, inset), stroke)
        drawLine(color, Offset(right - arm, inset), Offset(right, inset), stroke)
        drawLine(color, Offset(right, inset), Offset(right, inset + arm), stroke)
        drawLine(color, Offset(inset, bottom - arm), Offset(inset, bottom), stroke)
        drawLine(color, Offset(inset, bottom), Offset(inset + arm, bottom), stroke)
        drawLine(color, Offset(right - arm, bottom), Offset(right, bottom), stroke)
        drawLine(color, Offset(right, bottom), Offset(right, bottom - arm), stroke)
    }
}

@Composable
private fun BoxScope.PipResizeHandle(
    alignment: Alignment,
    fromLeft: Boolean,
    fromTop: Boolean,
    startWidthDp: Float,
    startOffset: Offset,
    viewportAspect: Float,
    containerWidthDp: Float,
    containerHeightDp: Float,
    chromeHeightDp: Float,
    onPreview: (PipResizePreview?) -> Unit,
    onApply: (PipResizePreview) -> Unit,
) {
    val density = LocalDensity.current
    var accumulated by remember { mutableStateOf(Offset.Zero) }
    var latest by remember { mutableStateOf<PipResizePreview?>(null) }
    Box(
        Modifier.align(alignment).size(28.dp)
            .pointerInput(
                startWidthDp,
                startOffset,
                viewportAspect,
                containerWidthDp,
                containerHeightDp,
            ) {
                detectDragGestures(
                    onDragStart = {
                        accumulated = Offset.Zero
                        latest = null
                    },
                    onDragEnd = {
                        latest?.let(onApply)
                        latest = null
                        onPreview(null)
                    },
                    onDragCancel = {
                        latest = null
                        onPreview(null)
                    },
                ) { change, dragAmount ->
                    change.consume()
                    accumulated += dragAmount
                    val dragDp = with(density) {
                        Offset(
                            accumulated.x.toDp().value,
                            accumulated.y.toDp().value,
                        )
                    }
                    val rawWidth = browserPipResizeWidthDp(
                        startWidthDp = startWidthDp,
                        dragXDp = dragDp.x,
                        dragYDp = dragDp.y,
                        fromLeft = fromLeft,
                        fromTop = fromTop,
                        viewportAspect = viewportAspect,
                    )
                    val previewWidth = browserPipClampWidthDp(
                        rawWidth,
                        containerWidthDp,
                        containerHeightDp,
                        viewportAspect,
                        chromeHeightDp,
                    )
                    val previewTotalHeight = previewWidth / viewportAspect +
                        browserPipChromeHeightDp(previewWidth)
                    val anchoredX = if (fromLeft) {
                        startOffset.x + startWidthDp - previewWidth
                    } else {
                        startOffset.x
                    }
                    val startTotalHeight = startWidthDp / viewportAspect +
                        chromeHeightDp
                    val anchoredY = if (fromTop) {
                        startOffset.y + startTotalHeight -
                            previewTotalHeight
                    } else {
                        startOffset.y
                    }
                    val preview = PipResizePreview(
                        widthDp = previewWidth,
                        xDp = anchoredX.coerceIn(
                            BROWSER_PIP_MARGIN_DP,
                            (containerWidthDp - BROWSER_PIP_MARGIN_DP -
                                previewWidth)
                                .coerceAtLeast(BROWSER_PIP_MARGIN_DP),
                        ),
                        yDp = anchoredY.coerceIn(
                            BROWSER_PIP_MARGIN_DP,
                            (containerHeightDp - BROWSER_PIP_MARGIN_DP -
                                previewTotalHeight)
                                .coerceAtLeast(BROWSER_PIP_MARGIN_DP),
                        ),
                    )
                    latest = preview
                    onPreview(preview)
                }
            },
    )
}

private fun previewAddress(url: String): String {
    if (url.isBlank() || url == "about:blank") return "Browser"
    val withoutScheme = url.substringAfter("://", url)
    return withoutScheme.removePrefix("www.").trimEnd('/')
}
