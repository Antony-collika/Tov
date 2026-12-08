package com.example.byokchat.ui

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.byokchat.ui.theme.TovShapes

/**
 * Chỗ giữ chỗ nhẹ cho một khối nặng (bảng, HTML) trong lúc stream
 * (08/12/2026, Duy): khối thật chỉ parse + vẽ sau khi stream xong,
 * nên lúc đang stream ở đây chỉ có một dòng chữ, không có layout nặng
 * nào chạy lại theo từng chunk.
 */
@Composable
internal fun HeavyBlockPlaceholder(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = TovShapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/**
 * Thẻ xem HTML trong tin nhắn (08/12/2026): chỉ là thẻ Compose — chưa
 * có WebView nào ở đây. Bấm để mở toàn màn hình ([HtmlViewerDialog]).
 */
@Composable
internal fun HtmlCard(html: String) {
    var viewerOpen by remember { mutableStateOf(false) }
    val firstLine = remember(html) { html.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty() }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = TovShapes.medium,
        modifier = Modifier.fillMaxWidth().clickable { viewerOpen = true },
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Default.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f)) {
                Text("HTML preview", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text(
                    firstLine.ifBlank { "Tap to view full screen" },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
    if (viewerOpen) HtmlViewerDialog(html) { viewerOpen = false }
}

/**
 * Xem HTML toàn màn hình (08/12/2026): WebView chỉ được tạo ở đây, khi
 * user bấm mở — không bao giờ tạo trong lúc stream. JavaScript bật để
 * HTML do agent sinh (thường có script) chạy được; không cho đọc file.
 */
@Composable
fun HtmlViewerDialog(html: String, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = WebViewClient()
                    }
                },
                update = { webView ->
                    // Nạp lại chỉ khi nội dung đổi — update chạy lại mỗi
                    // lần recompose, nạp lại vô cớ sẽ làm mất vị trí cuộn.
                    if (webView.tag != html) {
                        webView.tag = html
                        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
