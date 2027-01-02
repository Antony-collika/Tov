package com.example.byokchat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.example.byokchat.ui.theme.TovColors

internal enum class TovLineIcon {
    History, Layers, Play, Gear, Doc, Window, List, Photo, Clip, People,
    Globe, Pencil, Menu, More, ChevronRight, ChevronLeft, Plus,
}

@Composable
internal fun TovLineIconView(
    icon: TovLineIcon,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier.size(24.dp),
) {
    Canvas(
        modifier.then(
            if (contentDescription != null) {
                Modifier.semantics { this.contentDescription = contentDescription }
            } else {
                Modifier
            },
        ),
    ) {
        val s = size.minDimension / 24f
        val stroke = Stroke(width = 1.8f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * s, y * s)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, p(x1, y1), p(x2, y2), strokeWidth = stroke.width, cap = StrokeCap.Round)
        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) {
            if (filled) drawCircle(tint, r * s, p(cx, cy))
            else drawCircle(tint, r * s, p(cx, cy), style = stroke)
        }
        fun arc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float) = drawArc(
            color = tint,
            startAngle = start,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = p(cx - r, cy - r),
            size = Size(2 * r * s, 2 * r * s),
            style = stroke,
        )
        fun rect(x: Float, y: Float, w: Float, h: Float, r: Float) = drawRoundRect(
            color = tint,
            topLeft = p(x, y),
            size = Size(w * s, h * s),
            cornerRadius = CornerRadius(r * s, r * s),
            style = stroke,
        )
        fun poly(vararg pts: Pair<Float, Float>, close: Boolean = false) {
            val path = Path()
            pts.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(x * s, y * s) else path.lineTo(x * s, y * s)
            }
            if (close) path.close()
            drawPath(path, tint, style = stroke)
        }
        when (icon) {
            TovLineIcon.History -> {
                arc(12f, 12f, 8f, 130f, 300f)
                poly(4f to 17f, 4f to 12f, 9f to 12f)
                poly(12f to 8f, 12f to 12f, 15f to 14f)
            }
            TovLineIcon.Layers -> {
                poly(12f to 3f, 21f to 8f, 12f to 13f, 3f to 8f, close = true)
                poly(3f to 13f, 12f to 18f, 21f to 13f)
            }
            TovLineIcon.Play -> {
                circle(12f, 12f, 9f)
                poly(10f to 8.5f, 16f to 12f, 10f to 15.5f, close = true)
            }
            TovLineIcon.Gear -> {
                circle(12f, 12f, 3.2f)
                line(12f, 2.8f, 12f, 5.8f); line(12f, 18.2f, 12f, 21.2f)
                line(2.8f, 12f, 5.8f, 12f); line(18.2f, 12f, 21.2f, 12f)
                line(5.5f, 5.5f, 7.6f, 7.6f); line(16.4f, 16.4f, 18.5f, 18.5f)
                line(18.5f, 5.5f, 16.4f, 7.6f); line(7.6f, 16.4f, 5.5f, 18.5f)
            }
            TovLineIcon.Doc -> {
                rect(6f, 3f, 12f, 18f, 2f)
                line(9f, 8f, 15f, 8f); line(9f, 12f, 15f, 12f); line(9f, 16f, 13f, 16f)
            }
            TovLineIcon.Window -> {
                rect(3f, 5f, 18f, 14f, 2f)
                line(3f, 9.5f, 21f, 9.5f)
            }
            TovLineIcon.List -> {
                line(8f, 6f, 21f, 6f); line(8f, 12f, 21f, 12f); line(8f, 18f, 21f, 18f)
                circle(3.5f, 6f, 1f, filled = true)
                circle(3.5f, 12f, 1f, filled = true)
                circle(3.5f, 18f, 1f, filled = true)
            }
            TovLineIcon.Photo -> {
                rect(3f, 5f, 18f, 14f, 2f)
                circle(8.5f, 10f, 1.6f)
                poly(4f to 18f, 9f to 13f, 12.5f to 16.5f, 16f to 13f, 20f to 17f)
            }
            TovLineIcon.Clip -> {
                val path = Path().apply {
                    moveTo(18.5f * s, 11.5f * s)
                    lineTo(10.3f * s, 19.7f * s)
                    cubicTo(8.4f * s, 21.6f * s, 5.2f * s, 21.6f * s, 3.3f * s, 19.7f * s)
                    cubicTo(1.4f * s, 17.8f * s, 1.4f * s, 14.6f * s, 3.3f * s, 12.7f * s)
                    lineTo(12f * s, 4f * s)
                    cubicTo(13.3f * s, 2.7f * s, 15.4f * s, 2.7f * s, 16.7f * s, 4f * s)
                    cubicTo(18f * s, 5.3f * s, 18f * s, 7.4f * s, 16.7f * s, 8.7f * s)
                    lineTo(8.3f * s, 17.1f * s)
                    cubicTo(7.6f * s, 17.8f * s, 6.6f * s, 17.8f * s, 5.9f * s, 17.1f * s)
                    cubicTo(5.2f * s, 16.4f * s, 5.2f * s, 15.4f * s, 5.9f * s, 14.7f * s)
                    lineTo(13.5f * s, 7.1f * s)
                }
                drawPath(path, tint, style = stroke)
            }
            TovLineIcon.People -> {
                circle(9f, 8f, 3.5f)
                arc(9f, 20f, 6.2f, 180f, 180f)
                arc(16f, 8f, 3.5f, -70f, 140f)
                arc(17.8f, 20f, 5.8f, 215f, 95f)
            }
            TovLineIcon.Globe -> {
                circle(12f, 12f, 9f)
                line(3f, 12f, 21f, 12f)
                drawOval(
                    color = tint,
                    topLeft = p(8f, 3f),
                    size = Size(8f * s, 18f * s),
                    style = stroke,
                )
            }
            TovLineIcon.Pencil -> {
                poly(16.5f to 4.5f, 19.5f to 7.5f, 8f to 19f, 4f to 20f, 5f to 16f, close = true)
                line(14.5f, 6.5f, 17.5f, 9.5f)
            }
            TovLineIcon.Menu -> {
                line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 20f, 17f)
            }
            TovLineIcon.More -> {
                circle(12f, 5f, 1.4f, filled = true)
                circle(12f, 12f, 1.4f, filled = true)
                circle(12f, 19f, 1.4f, filled = true)
            }
            TovLineIcon.ChevronRight -> poly(9f to 5f, 16f to 12f, 9f to 19f)
            TovLineIcon.ChevronLeft -> poly(15f to 5f, 8f to 12f, 15f to 19f)
            TovLineIcon.Plus -> {
                line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f)
            }
        }
    }
}

internal object ChatMenuTokens {
    val shape = RoundedCornerShape(20.dp)
    val width = 232.dp
    val rowMinHeight = 50.dp
    val horizontalPadding = 18.dp
}

@Composable
internal fun TovMenuPopup(
    alignment: Alignment,
    offset: IntOffset,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Popup(
        alignment = alignment,
        offset = offset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Surface(
            shape = ChatMenuTokens.shape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 14.dp,
            tonalElevation = 0.dp,
            modifier = Modifier.widthIn(min = 200.dp, max = ChatMenuTokens.width),
        ) {
            Column(
                Modifier
                    .padding(vertical = 8.dp)
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun TovMenuRow(
    icon: TovLineIcon?,
    label: String,
    drawableRes: Int? = null,
    description: String? = null,
    showChevron: Boolean = false,
    iconInCircle: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ChatMenuTokens.rowMinHeight)
            .then(
                if (onClick != null) {
                    Modifier
                        .semantics { role = Role.Button }
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = ChatMenuTokens.horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (drawableRes != null) {
            androidx.compose.material3.Icon(
                androidx.compose.ui.res.painterResource(drawableRes),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(22.dp),
            )
        } else if (icon != null) {
            if (iconInCircle) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    TovLineIconView(icon, null, colors.onPrimaryContainer, Modifier.size(22.dp))
                }
            } else {
                TovLineIconView(icon, null, colors.primary, Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                label,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = if (description == null) FontWeight.Normal else FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (description != null) {
                Text(
                    description,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showChevron) {
            TovLineIconView(TovLineIcon.ChevronRight, null, colors.onSurfaceVariant, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun TovMenuHeader(title: String, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 8.dp, end = ChatMenuTokens.horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .semantics { role = Role.Button; contentDescription = "Back" }
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            TovLineIconView(TovLineIcon.ChevronLeft, null, colors.onSurface, Modifier.size(22.dp))
        }
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.2.sp,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun TovMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(
            start = ChatMenuTokens.horizontalPadding,
            end = ChatMenuTokens.horizontalPadding,
            top = 6.dp,
            bottom = 6.dp,
        ),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
internal fun TovMenuAgentRow(name: String, role: String, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                if (onClick != null) {
                    Modifier
                        .semantics { this.role = Role.Button }
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = ChatMenuTokens.horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.trim().firstOrNull()?.uppercase() ?: "?",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colors.onPrimaryContainer,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                name,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (role.isNotBlank()) {
                Text(
                    role,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun TovMenuEmptyRow(text: String) {
    Text(
        text,
        fontSize = 15.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(
            horizontal = ChatMenuTokens.horizontalPadding,
            vertical = 14.dp,
        ),
    )
    Spacer(Modifier.height(2.dp))
}

@Composable
internal fun BrowserChatFab(
    agentWorkingWeb: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.size(58.dp)) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(19.dp),
            color = colors.inverseSurface,
            contentColor = colors.inverseOnSurface,
            shadowElevation = 12.dp,
            modifier = Modifier
                .size(56.dp)
                .align(Alignment.BottomStart)
                .semantics {
                    contentDescription = if (agentWorkingWeb) {
                        "Open browser, agent is working on the web"
                    } else {
                        "Open browser"
                    }
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                TovLineIconView(
                    TovLineIcon.Globe,
                    null,
                    colors.inversePrimary,
                    Modifier.size(28.dp),
                )
            }
        }
        if (agentWorkingWeb) {
            Box(
                Modifier
                    .size(15.dp)
                    .align(Alignment.TopEnd)
                    .clip(CircleShape)
                    .background(TovColors.SemanticError),
            )
        }
    }
}
