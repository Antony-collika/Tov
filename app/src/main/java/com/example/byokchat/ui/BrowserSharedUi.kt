package com.example.byokchat.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.byokchat.AppContainer
import com.example.byokchat.R
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.DirectBrowserOrder
import com.example.byokchat.browser.DirectOrderKind
import com.example.byokchat.browser.TabMode
import com.example.byokchat.browser.enqueueDirectOrder
import com.example.byokchat.chat.writeDirectOrderEvent
import androidx.core.content.FileProvider
import com.example.byokchat.chat.temporaryTitle
import com.example.byokchat.container
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.isDefaultTitle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
internal fun ModeIcon(
    mode: TabMode,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
) {
    when (mode) {
        TabMode.USER -> Icon(
            Icons.Default.Person, contentDescription, modifier, tint,
        )
        TabMode.AI_COLLAB -> Icon(
            Icons.Default.AutoAwesome, contentDescription, modifier, tint,
        )
        TabMode.INCOGNITO -> Icon(
            painterResource(R.drawable.ic_incognito),
            contentDescription, modifier, tint,
        )
    }
}

internal fun modeLabel(mode: TabMode): String = when (mode) {
    TabMode.USER -> "Normal tab"
    TabMode.INCOGNITO -> "Incognito"
    TabMode.AI_COLLAB -> "With AI"
}

@Composable
internal fun FaviconOrLetter(
    bitmap: Bitmap?,
    label: String,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(
        Modifier.size(size).background(
            MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape,
        ),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(size * 0.62f),
            )
        } else {
            Text(
                label.trim().firstOrNull()?.uppercase() ?: "?",
                fontWeight = FontWeight.Bold,
                fontSize = (size.value * 0.42f).sp,
            )
        }
    }
}

internal fun storedFavicon(
    store: com.example.byokchat.browser.BrowserStore?,
    url: String,
): Bitmap? {
    val bytes = store?.faviconPngForUrl(url) ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}

internal data class AddressSuggestion(val title: String, val url: String, val kind: String)

internal fun shareLink(context: Context, url: String, title: String?) {
    if (url.isBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share link")) }
        .onFailure { browserToast(context, "No app found to share with.") }
}

internal fun exportPageLog(context: Context, log: String, name: String = "page-log", title: String = "Export page log") {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val dir = File(context.cacheDir, "page-log").apply { mkdirs() }
    val file = File(dir, "$name-$stamp.txt")
    val uri = runCatching {
        file.writeText(log)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
    if (uri == null) {
        browserToast(context, "Could not export log.")
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, title)) }
        .onFailure { browserToast(context, "No app found to share with.") }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

internal suspend fun sendToMain(
    container: AppContainer,
    conversationId: String?,
    text: String,
    imagePaths: List<String> = emptyList(),
): String? {
    if (text.isBlank() && imagePaths.isEmpty()) return null
    val cid = conversationId ?: container.conversations.create()
    if (container.engine.isActive(cid)) {
        container.engine.stop(cid, AgentRunEnd.SUPERSEDED)
        container.engine.awaitSettled()
    }
    val turnId = UUID.randomUUID().toString()
    val turnNo = (container.db.messages().maxTurnNo(cid) ?: 0) + 1
    val seq = (container.db.messages().maxSeq(cid) ?: 0) + 1
    container.db.messages().upsert(
        MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = cid,
            turnId = turnId,
            turnNo = turnNo,
            seq = seq,
            role = "user",
            text = text,
            imagePaths = encodeImages(imagePaths),
            createdAt = System.currentTimeMillis(),
            reasoningEpoch = container.db.conversations().get(cid)?.reasoningEpoch ?: 0,
        ),
    )
    val conv = container.db.conversations().get(cid)
    if (conv != null && isDefaultTitle(conv.title)) {
        container.db.conversations().rename(cid, temporaryTitle(text))
    }
    container.engine.start(cid, turnId)
    return cid
}

internal suspend fun routeDirectBrowserOrder(
    container: AppContainer,
    tabId: String?,
    kind: DirectOrderKind,
    userText: String,
    pageContent: String? = null,
    pageUrl: String = "",
    imagePaths: List<String> = emptyList(),
    expectedRunKey: String? = null,
): DirectBrowserOrder? {
    val order = container.browserSession.enqueueDirectOrder(
        tabId = tabId,
        kind = kind,
        userText = userText,
        pageContent = pageContent,
        pageUrl = pageUrl,
        imagePaths = imagePaths,
        expectedRunKey = expectedRunKey,
    ) ?: return null
    runCatching { writeDirectOrderEvent(container.db, order) }
    return order
}

internal fun formatTypingSpeed(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

internal fun formatVerificationSecondsSetting(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()
