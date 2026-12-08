package com.example.byokchat.ui

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.Toast
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayInputStream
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
 * Nút chuyển Preview/Code (08/12/2026, Duy): Code hiện đúng mã nguồn
 * của khối HTML, kèm nút Copy. Trạng thái nút chỉ theo lần mở này,
 * mặc định Preview. Khung nội dung cố định: WebView sống suốt vòng đời
 * viewer, sang Code chỉ bị khung mã nền đặc che lên trên — không hủy,
 * không tải lại, không nhảy, giữ vị trí cuộn. Nhốt mạng (08/12/2026,
 * Duy): WebView không tải gì từ mạng — link https:// tuyệt đối trong
 * HTML (ảnh, script, stylesheet, font) đều bị chặn, chỉ nội dung có
 * sẵn trong đoạn HTML (style/script inline, SVG inline, data: URI)
 * mới hiện/chạy được.
 */
private enum class HtmlViewMode { Preview, Code }

@Composable
fun HtmlViewerDialog(html: String, onDismiss: () -> Unit) {
    var mode by remember { mutableStateOf(HtmlViewMode.Preview) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val codeVScroll = rememberScrollState()
    val codeHScroll = rememberScrollState()
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        HtmlViewMode.entries.forEachIndexed { index, m ->
                            SegmentedButton(
                                selected = mode == m,
                                onClick = { mode = m },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = HtmlViewMode.entries.size),
                                label = { Text(if (m == HtmlViewMode.Preview) "Preview" else "Code") },
                            )
                        }
                    }
                    if (mode == HtmlViewMode.Code) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(html))
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy")
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
                // Khung nội dung CỐ ĐỊNH (08/12/2026, Duy): Preview và Code
                // cùng nằm trong một khung — cùng vị trí, cùng kích thước.
                // WebView sống suốt vòng đời viewer, chỉ bị che khi sang Code,
                // nên chuyển qua lại không tải lại, không nhảy, giữ vị trí cuộn.
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                // Nhốt mạng (08/12/2026, Duy): viewer không
                                // được tải gì từ mạng — link https:// tuyệt
                                // đối trong HTML (ảnh, script, stylesheet,
                                // font) đều bị chặn. Chặn ở cả hai chỗ để
                                // chắc không lọt: setting của WebView, và
                                // WebViewClient chặn từng request http/https.
                                // Nội dung trong trang (style/script inline,
                                // SVG inline, data: URI) không phải mạng nên
                                // vẫn hiện/chạy như thường; loadDataWithBaseURL
                                // nạp dữ liệu trực tiếp, không qua mạng.
                                settings.blockNetworkLoads = true
                                settings.blockNetworkImage = true
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView,
                                        request: WebResourceRequest,
                                    ): WebResourceResponse? {
                                        val scheme = request.url.scheme?.lowercase()
                                        return if (scheme == "http" || scheme == "https") {
                                            // Trả về rỗng thay vì tải — ảnh
                                            // ngoài hiện hỏng, script ngoài
                                            // không chạy, đúng luật đã đặt.
                                            WebResourceResponse(
                                                "text/plain",
                                                "UTF-8",
                                                ByteArrayInputStream(ByteArray(0)),
                                            )
                                        } else {
                                            // data:, blob:, about:... — nội
                                            // dung trong trang, không phải
                                            // mạng, để WebView xử lý thường.
                                            super.shouldInterceptRequest(view, request)
                                        }
                                    }
                                }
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
                    if (mode == HtmlViewMode.Code) {
                        // Mã nguồn đúng như khối HTML — cùng nội dung WebView render.
                        // Nền đặc che kín WebView bên dưới, không gì xuyên qua được.
                        Box(
                            Modifier.fillMaxSize()
                                .background(MaterialTheme.colorScheme.surface)
                                .verticalScroll(codeVScroll)
                        ) {
                            Text(
                                html,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                softWrap = false,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.horizontalScroll(codeHScroll).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
