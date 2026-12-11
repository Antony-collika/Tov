package com.example.byokchat.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.AppContainer
import com.example.byokchat.ai.ImageStore
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.SiteApproval
import com.example.byokchat.chat.temporaryTitle
import com.example.byokchat.container
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.ui.theme.TovColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * The browser screen (wave 3, web-session MVP, brief §7; route
 * "browser" in AppNav, opened from the chat top bar — never pushed
 * over the user's screen by itself).
 *
 * The WebView belongs to [com.example.byokchat.browser.BrowserSession];
 * this screen only shows it (AndroidView) and observes the session's
 * StateFlows. All user-visible strings are plain English, no technical
 * terms: no tool names, no ref numbers, no "snapshot". Colours come
 * from the theme tokens only.
 */
private data class SelectedElement(val id: String, val tag: String, val label: String, val text: String)

private data class BriefTarget(val preview: String, val imagePath: String?, val url: String)

/** The selection overlay's own JS — the UI's code, never model code. Runs through [BrowserSession.evaluateForUi]. */
private const val SELECT_INSTALL_JS = """(function(){
  if (window.__tovPickInstalled) { window.__tovSelect = true; return 'ok'; }
  window.__tovPickInstalled = true;
  window.__tovSelect = true;
  window.__tovPicked = [];
  window.__tovPickSeq = 0;
  document.addEventListener('click', function(e){
    if (!window.__tovSelect) return;
    e.preventDefault(); e.stopPropagation();
    var el = e.target;
    if (!el || !el.tagName) return;
    var id = el.getAttribute('data-tov-pick-id');
    if (id) {
      el.style.outline = '';
      el.removeAttribute('data-tov-pick-id');
      window.__tovPicked = window.__tovPicked.filter(function(p){ return p.id !== id; });
      return;
    }
    window.__tovPickSeq += 1;
    id = 'p' + window.__tovPickSeq;
    el.setAttribute('data-tov-pick-id', id);
    el.style.outline = '3px solid #1a73e8';
    var label = el.getAttribute('aria-label') || el.getAttribute('alt') || el.getAttribute('title') || (el.innerText || '').trim().slice(0, 80);
    var text = (el.innerText || '').trim().slice(0, 500);
    window.__tovPicked.push({id: id, tag: el.tagName.toLowerCase(), label: label, text: text});
  }, true);
  return 'ok';
})()"""

private const val SELECT_READ_JS = "(function(){return JSON.stringify(window.__tovPicked || []);})()"
private const val SELECT_STOP_JS = "window.__tovSelect=false; 'ok'"
private const val SELECT_CLEAR_JS = """(function(){
  var els=document.querySelectorAll('[data-tov-pick-id]');
  els.forEach(function(el){el.style.outline='';el.removeAttribute('data-tov-pick-id');});
  window.__tovPicked=[]; return 'ok';
})()"""

private fun parseSelected(json: String): List<SelectedElement> {
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            SelectedElement(
                id = o.optString("id"),
                tag = o.optString("tag"),
                label = o.optString("label"),
                text = o.optString("text"),
            )
        }
    }.getOrDefault(emptyList())
}

private fun toast(context: Context, msg: String) {
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

/**
 * The send-to-Main seam — the SAME path ChatScreen uses, reused from a
 * non-chat screen ([ChatViewModel.send]): insert a user message into the
 * conversation and start the engine on it, so Main (never a helper)
 * receives the brief. When no conversation was passed in (opened
 * without one), a fresh conversation is created for the message.
 * Returns the conversation id the message went to, or null when
 * nothing was sent.
 */
private suspend fun sendToMain(
    container: AppContainer,
    conversationId: String?,
    text: String,
    imagePaths: List<String> = emptyList(),
): String? {
    if (text.isBlank() && imagePaths.isEmpty()) return null
    val cid = conversationId ?: container.conversations.create()
    if (container.engine.isActive(cid)) {
        container.engine.stop(cid)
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
        ),
    )
    val conv = container.db.conversations().get(cid)
    if (conv != null && isDefaultTitle(conv.title)) {
        container.db.conversations().rename(cid, temporaryTitle(text))
    }
    container.engine.start(cid, turnId)
    return cid
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    conversationId: String?,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.container
    val session = container.browserSession
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current

    val ownership by session.ownership.collectAsState()
    val tabs by session.tabs.collectAsState()
    val activeTabId by session.activeTabId.collectAsState()
    val snapshot by session.currentSnapshot.collectAsState()
    val taskBrief by session.taskBrief.collectAsState()
    val takeoverRemaining by session.takeoverSecondsRemaining.collectAsState()
    val takeoverExpired by session.takeoverExpired.collectAsState()
    val loginNeeded by session.loginNeeded.collectAsState()
    val pendingScript by session.pendingScriptApproval.collectAsState()
    val pendingSite by session.pendingSiteApproval.collectAsState()
    val selectedTextForAi by session.selectedTextForAi.collectAsState()

    val currentUrl = snapshot?.url ?: session.currentUrlNow()
    val currentTitle = snapshot?.title?.takeIf { it.isNotBlank() }
        ?: session.currentTitleNow().takeIf { it.isNotBlank() }

    var webView by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(activeTabId) {
        webView = runCatching { session.activeWebView() }.getOrNull()
    }

    var addressText by rememberSaveable { mutableStateOf("") }
    var addressFocused by remember { mutableStateOf(false) }
    LaunchedEffect(currentUrl) {
        if (!addressFocused && currentUrl.isNotBlank() && currentUrl != addressText) {
            addressText = currentUrl
        }
    }

    // Resolved conversation for Main's replies: the one passed in, or
    // the one the first send created.
    var resolvedCid by remember { mutableStateOf<String?>(conversationId) }
    val replyCid = resolvedCid ?: ""
    val replyMessagesFlow = remember(replyCid) { container.db.messages().observe(replyCid) }
    val replyMessages by replyMessagesFlow.collectAsState(initial = emptyList())
    val generatingCids by container.engine.activeConversations.collectAsState()
    val mainGenerating = resolvedCid != null && resolvedCid in generatingCids
    var lastSentAt by remember { mutableStateOf(0L) }
    var replyDismissed by remember { mutableStateOf(false) }
    val latestReply = replyMessages.lastOrNull {
        it.role == "assistant" && it.sender == null && it.text.isNotBlank() &&
            it.createdAt >= lastSentAt && lastSentAt > 0L
    }

    var messageText by rememberSaveable { mutableStateOf("") }
    var showFabSheet by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showStopConfirm by remember { mutableStateOf(false) }
    var showCantSolve by remember { mutableStateOf(false) }
    var cantSolveReason by rememberSaveable { mutableStateOf("") }
    var handbackState by remember { mutableStateOf<HandbackState?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<List<SelectedElement>>(emptyList()) }
    var capturing by remember { mutableStateOf(false) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    var webAreaSize by remember { mutableStateOf(IntSize.Zero) }
    var briefTarget by remember { mutableStateOf<BriefTarget?>(null) }
    var briefInput by rememberSaveable { mutableStateOf("") }
    var showScriptDetails by remember { mutableStateOf(false) }
    var clipboardText by remember { mutableStateOf<String?>(null) }

    fun goTo(raw: String) {
        val url = BrowserUiText.normalizeAddressInput(raw)
        if (url.isBlank()) return
        keyboard?.hide()
        scope.launch {
            val result = session.navigate(url, agentDriven = false)
            if (!result.ok) toast(context, result.error ?: "Could not open that page.")
        }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            val cid = sendToMain(container, resolvedCid, trimmed)
            if (cid != null) {
                resolvedCid = cid
                lastSentAt = System.currentTimeMillis()
                replyDismissed = false
            }
        }
    }

    fun clearSelection() {
        scope.launch { session.evaluateForUi(SELECT_CLEAR_JS) }
        selected = emptyList()
    }

    /**
     * Finishes a screenshot-region drag: screenshot the visible page,
     * crop to the dragged rectangle (scaled to the bitmap size), save
     * it to cache and attach it exactly like "Screenshot to Main",
     * then open the same brief popup. A drag too small to be a region
     * stays in capture mode; a failed capture leaves it with a plain
     * message.
     */
    fun finishCapture() {
        val start = dragStart
        val end = dragEnd
        dragStart = null
        dragEnd = null
        if (start == null || end == null) return
        val size = webAreaSize
        if (size.width <= 0 || size.height <= 0) {
            capturing = false
            return
        }
        scope.launch {
            val bytes = session.screenshot()
            if (bytes == null) {
                toast(context, "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (full == null) {
                toast(context, "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val crop = BrowserUiText.cropRectForBitmap(
                viewWidth = size.width.toFloat(),
                viewHeight = size.height.toFloat(),
                bitmapWidth = full.width,
                bitmapHeight = full.height,
                left = minOf(start.x, end.x),
                top = minOf(start.y, end.y),
                right = maxOf(start.x, end.x),
                bottom = maxOf(start.y, end.y),
            )
            if (crop == null) {
                // A tap, not a drag — stay in capture mode.
                full.recycle()
                return@launch
            }
            val cropped = runCatching {
                Bitmap.createBitmap(full, crop.left, crop.top, crop.width, crop.height)
            }.getOrNull()
            full.recycle()
            if (cropped == null) {
                toast(context, "Could not take a picture of the page.")
                capturing = false
                return@launch
            }
            val out = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            cropped.recycle()
            val file = File(context.cacheDir, "browser-shot-part-${System.currentTimeMillis()}.png")
            runCatching { file.writeBytes(out.toByteArray()) }
            val path = runCatching { ImageStore.import(context, Uri.fromFile(file)) }.getOrNull()
            capturing = false
            briefTarget = BriefTarget(
                preview = "Screenshot of ${currentTitle ?: currentUrl}",
                imagePath = path,
                url = currentUrl,
            )
            briefInput = ""
        }
    }

    // While selecting, poll the page's picked list (there is no JS
    // bridge into the app by design — brief §5 — so the UI reads it).
    LaunchedEffect(selecting) {
        while (selecting) {
            delay(600)
            val got = runCatching { parseSelected(session.evaluateForUi(SELECT_READ_JS)) }.getOrDefault(emptyList())
            if (got != selected) selected = got
        }
    }

    // "Send to AI" from the page's text-selection toolbar: the same
    // brief popup as element selection. Selecting text is driving, so
    // it takes over first when the agent is driving (like a tap does).
    LaunchedEffect(selectedTextForAi) {
        val text = selectedTextForAi ?: return@LaunchedEffect
        session.consumeSelectedTextForAi()
        if (ownership == BrowserOwnership.AgentDriving) session.takeOver()
        briefTarget = BriefTarget(preview = text, imagePath = null, url = currentUrl)
        briefInput = ""
    }

    // Clipboard text for the manual layer: refreshed while the user drives.
    LaunchedEffect(ownership) {
        while (ownership == BrowserOwnership.UserDriving) {
            clipboardText = runCatching { clipboard.getText()?.text }.getOrNull()?.takeIf { it.isNotBlank() }
            delay(2000)
        }
        if (ownership != BrowserOwnership.UserDriving) clipboardText = null
    }

    // A new script request starts with its details collapsed.
    LaunchedEffect(pendingScript) { showScriptDetails = false }

    val userDriving = ownership == BrowserOwnership.UserDriving
    val agentDriving = ownership == BrowserOwnership.AgentDriving
    val taskActive = taskBrief != null && ownership != BrowserOwnership.Stopped

    Scaffold(
        topBar = {
            Column {
                TovTopBar(
                    title = { Text(currentTitle ?: "Browser", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
                // Editable address bar (manual navigation never goes
                // through the site gate — agentDriven=false).
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = addressText,
                        onValueChange = { addressText = it },
                        singleLine = true,
                        placeholder = { Text("Enter a web address") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { goTo(addressText) }),
                        modifier = Modifier.weight(1f)
                            .onFocusChanged { addressFocused = it.isFocused },
                    )
                    IconButton(onClick = {
                        scope.launch {
                            val result = if (currentUrl.isNotBlank()) {
                                session.navigate(currentUrl, agentDriven = false)
                            } else {
                                session.readPage()
                            }
                            if (!result.ok) toast(context, result.error ?: "Could not reload the page.")
                        }
                    }) { Icon(Icons.Default.Refresh, contentDescription = "Reload") }
                    Box {
                        IconButton(onClick = { showTabsSheet = true }) {
                            Text("${tabs.size}", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                // Ownership bar — always visible, plain words only.
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                BrowserUiText.ownershipText(ownership),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (userDriving) {
                                Text(
                                    BrowserUiText.formatCountdown(takeoverRemaining),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (takeoverExpired && ownership == BrowserOwnership.Paused) {
                                Text(
                                    "Your time driving ran out.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 6.dp),
                        ) {
                            when (ownership) {
                                BrowserOwnership.AgentDriving -> {
                                    Button(onClick = { session.takeOver() }) { Text("Take over") }
                                }
                                BrowserOwnership.UserDriving -> {
                                    Button(onClick = {
                                        scope.launch {
                                            handbackState = session.handBack()
                                        }
                                    }) { Text("Hand back") }
                                    OutlinedButton(onClick = { showCantSolve = true }) { Text("Can't solve") }
                                }
                                BrowserOwnership.Paused -> {
                                    if (taskActive) {
                                        Button(onClick = {
                                            scope.launch {
                                                handbackState = session.handBack()
                                            }
                                        }) { Text("Hand back") }
                                    }
                                }
                                else -> Unit
                            }
                            // Stop ends the task — a different kind of
                            // action from Take over, so it sits apart in
                            // its own red text style, never next to it as
                            // an equal button.
                            if (taskActive) {
                                Spacer(Modifier.weight(1f))
                                TextButton(
                                    onClick = { showStopConfirm = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) { Text("Stop") }
                            }
                        }
                    }
                }
                // Selection bar (count + send), only while picking.
                if (selecting) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (selected.isEmpty()) "Tap items on the page" else "${selected.size} picked",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected.isNotEmpty()) {
                                Button(onClick = {
                                    val preview = selected.joinToString("\n\n") { el ->
                                        val label = el.label.ifBlank { el.tag }
                                        if (el.text.isNotBlank() && el.text != el.label) "$label\n${el.text}" else label
                                    }
                                    briefTarget = BriefTarget(preview = preview, imagePath = null, url = currentUrl)
                                    briefInput = ""
                                }) { Text("Send ${selected.size} to Main") }
                                Spacer(Modifier.width(8.dp))
                            }
                            TextButton(onClick = {
                                selecting = false
                                clearSelection()
                                scope.launch { session.evaluateForUi(SELECT_STOP_JS) }
                            }) { Text("Done") }
                        }
                    }
                }
                // Capture bar (drag a screenshot region), only while capturing.
                if (capturing) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Drag over the part of the page to send it",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                capturing = false
                                dragStart = null
                                dragEnd = null
                            }) { Text("Cancel") }
                        }
                    }
                }
                // Hand-back comparison card, in plain words.
                handbackState?.let { hb ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                BrowserUiText.handbackLines(hb).forEach { line ->
                                    Text(line, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            IconButton(onClick = { handbackState = null }) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss")
                            }
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            // Single floating button, usable while watching and while
            // driving. Green dot while the agent is reading/driving.
            Box {
                FloatingActionButton(onClick = { showFabSheet = true }) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = "Browser actions")
                }
                if (agentDriving) {
                    Box(
                        Modifier.size(12.dp)
                            .align(Alignment.TopEnd)
                            .background(TovColors.StatusAvailable, CircleShape),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding(),
        ) {
            // WebView area.
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .onSizeChanged { webAreaSize = it },
            ) {
                val wv = webView
                if (wv != null) {
                    key(wv) {
                        AndroidView(
                            factory = { wv },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // While the agent drives, a tap on the page takes
                    // over: the agent pauses and the user drives from
                    // there (explicit hand back to resume). Scrolling
                    // is only viewing and does not take over. Not
                    // shown while picking, where taps go to the page's
                    // own picker.
                    if (agentDriving && !selecting) {
                        Box(
                            Modifier.fillMaxSize().pointerInput(Unit) {
                                detectTapGestures(onTap = { session.takeOver() })
                            },
                        )
                    }
                    // Drag-to-capture overlay: only while capturing, so
                    // scrolling and taps work exactly as before when it
                    // is off. While it is on, drags draw the region
                    // and taps do nothing (a tap on a link must not
                    // navigate away mid-capture).
                    if (capturing) {
                        Box(
                            Modifier.fillMaxSize()
                                .pointerInput(Unit) {
                                    detectDragGestures(
                                        onDragStart = { offset ->
                                            dragStart = offset
                                            dragEnd = offset
                                        },
                                        onDrag = { change, dragAmount ->
                                            dragEnd = (dragEnd ?: dragStart)?.plus(dragAmount)
                                            change.consume()
                                        },
                                        onDragEnd = { finishCapture() },
                                        onDragCancel = {
                                            dragStart = null
                                            dragEnd = null
                                        },
                                    )
                                }
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = {})
                                },
                        ) {
                            val s = dragStart
                            val e = dragEnd
                            if (s != null && e != null) {
                                val rect = Rect(
                                    Offset(minOf(s.x, e.x), minOf(s.y, e.y)),
                                    Offset(maxOf(s.x, e.x), maxOf(s.y, e.y)),
                                )
                                // Colours are read here (composable
                                // scope) — MaterialTheme cannot be read
                                // inside the Canvas draw scope below.
                                val capturePrimary = MaterialTheme.colorScheme.primary
                                Canvas(Modifier.fillMaxSize()) {
                                    drawRect(
                                        color = capturePrimary.copy(alpha = 0.12f),
                                        topLeft = rect.topLeft,
                                        size = rect.size,
                                    )
                                    drawRect(
                                        color = capturePrimary,
                                        topLeft = rect.topLeft,
                                        size = rect.size,
                                        style = Stroke(width = 2.dp.toPx()),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Opening the browser…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Main's reply card (stays on the page; "Open chat" leaves).
            if (latestReply != null && !replyDismissed) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            latestReply.text,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            if (mainGenerating) {
                                Text(
                                    "Main is writing…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { replyDismissed = true }) { Text("Stay on page") }
                            TextButton(onClick = onOpenChat) { Text("Open chat") }
                        }
                    }
                }
            }

            // Manual layer: clipboard text ready — Paste sits right above
            // the message box while the user drives.
            if (userDriving && clipboardText != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Copied text is ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val clip = clipboardText ?: return@TextButton
                        messageText = if (messageText.isBlank()) clip else "$messageText\n$clip"
                    }) { Text("Paste") }
                }
            }

            // Message-to-Main box: talk to Main without leaving the page.
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    singleLine = true,
                    placeholder = { Text("Message Main…") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        sendMessage(messageText)
                        messageText = ""
                    }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    enabled = messageText.isNotBlank(),
                    onClick = {
                        sendMessage(messageText)
                        messageText = ""
                        keyboard?.hide()
                    },
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send to Main")
                }
            }
        }
    }

    // ---------- FAB sheet ----------
    if (showFabSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFabSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (taskBrief != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text(
                            taskBrief ?: "",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                TextButton(
                    onClick = {
                        showFabSheet = false
                        selecting = true
                        scope.launch { session.evaluateForUi(SELECT_INSTALL_JS) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Select elements", modifier = Modifier.fillMaxWidth()) }
                TextButton(
                    onClick = {
                        showFabSheet = false
                        scope.launch {
                            val bytes = session.screenshot()
                            if (bytes == null) {
                                toast(context, "Could not take a picture of the page.")
                                return@launch
                            }
                            val file = File(context.cacheDir, "browser-shot-${System.currentTimeMillis()}.png")
                            runCatching { file.writeBytes(bytes) }
                            val path = runCatching {
                                ImageStore.import(context, Uri.fromFile(file))
                            }.getOrNull()
                            briefTarget = BriefTarget(
                                preview = "Screenshot of ${currentTitle ?: currentUrl}",
                                imagePath = path,
                                url = currentUrl,
                            )
                            briefInput = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Screenshot to Main", modifier = Modifier.fillMaxWidth()) }
                TextButton(
                    onClick = {
                        showFabSheet = false
                        // Dragging a region is driving: take over first
                        // when the agent is driving, like a tap on the
                        // page does.
                        if (agentDriving) session.takeOver()
                        dragStart = null
                        dragEnd = null
                        capturing = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Screenshot part of the page", modifier = Modifier.fillMaxWidth()) }
                TextButton(
                    onClick = {
                        showFabSheet = false
                        scope.launch {
                            // Plain page text for the preview — never the
                            // ref-numbered snapshot (no technical text on
                            // phone screens, brief §7).
                            val pageText = session.getText(null).snapshotText.take(2000)
                            val preview = buildString {
                                if (currentTitle != null) append(currentTitle).append("\n")
                                if (pageText.isNotBlank()) append(pageText)
                            }.ifBlank { currentUrl }
                            briefTarget = BriefTarget(preview = preview, imagePath = null, url = currentUrl)
                            briefInput = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Brief for Main", modifier = Modifier.fillMaxWidth()) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(currentUrl))
                            toast(context, "Link copied")
                            showFabSheet = false
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy link")
                    }
                    OutlinedButton(
                        onClick = {
                            showFabSheet = false
                            scope.launch {
                                val result = if (currentUrl.isNotBlank()) {
                                    session.navigate(currentUrl, agentDriven = false)
                                } else {
                                    session.readPage()
                                }
                                if (!result.ok) toast(context, result.error ?: "Could not reload the page.")
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Reload")
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Tabs sheet ----------
    if (showTabsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTabsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEach { tab ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            showTabsSheet = false
                            scope.launch { session.switchTab(tab.id) }
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                tab.title.ifBlank { tab.url.ifBlank { "New tab" } },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (tab.isActive) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            if (tab.url.isNotBlank()) {
                                Text(
                                    tab.url,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = { scope.launch { session.closeTab(tab.id) } }) {
                            Icon(Icons.Default.Close, contentDescription = "Close tab")
                        }
                    }
                }
                Button(
                    onClick = {
                        showTabsSheet = false
                        scope.launch { session.newTab() }
                    },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                ) { Text("New tab") }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Brief preview popup: NO title, NO explanation, NO
    // suggestion chips — selected content on top, ONE input below. ----------
    briefTarget?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { briefTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .navigationBarsPadding().imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        target.preview,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                OutlinedTextField(
                    value = briefInput,
                    onValueChange = { briefInput = it },
                    placeholder = { Text("Tell AI to do something with this…") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 16.dp),
                ) {
                    TextButton(onClick = { briefTarget = null }) { Text("Back") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        val text = BrowserUiText.briefMessage(briefInput, target.preview, target.url)
                        val imagePaths = target.imagePath?.let { listOf(it) } ?: emptyList()
                        briefTarget = null
                        selecting = false
                        clearSelection()
                        scope.launch {
                            val cid = sendToMain(container, resolvedCid, text, imagePaths)
                            if (cid != null) {
                                resolvedCid = cid
                                lastSentAt = System.currentTimeMillis()
                                replyDismissed = false
                            }
                        }
                    }) { Text("Send to Main") }
                }
            }
        }
    }

    // ---------- Script approval dialog (brief §4) ----------
    pendingScript?.let { req ->
        AlertDialog(
            onDismissRequest = { /* the user must choose Run or Skip */ },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Unverified fallback (tools wave, 11/12/2026): a blank
                    // explanation shows the reason instead, so this is
                    // never empty.
                    Text(BrowserUiText.scriptDialogText(req.explanation, req.reason))
                    if (!req.verdictClean) {
                        Text(
                            "Checked independently — this step looks risky, so it can't run.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Text(
                            "Checked independently — nothing looks harmful.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        Modifier.clickable { showScriptDetails = !showScriptDetails },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "See technical details",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (showScriptDetails) {
                        Text(
                            req.code,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth()
                                .height(160.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            },
            confirmButton = {
                // A flagged verdict is blocked: only Skip is offered.
                if (BrowserUiText.isScriptRunAllowed(req.verdictClean)) {
                    Button(onClick = {
                        showScriptDetails = false
                        session.resolveScriptApproval(true)
                    }) { Text("Run it") }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showScriptDetails = false
                    session.resolveScriptApproval(false)
                }) { Text("Skip this step") }
            },
        )
    }

    // ---------- Site approval dialog (brief §5 layer 5) ----------
    pendingSite?.let { req ->
        AlertDialog(
            onDismissRequest = { session.resolveSiteApproval(SiteApproval.Denied) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Let the web agent use ${req.host}?")
                    if (req.isLookalike) {
                        Text(
                            "This address looks very similar to a site you already trust. Double-check it before allowing it.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(
                            onClick = { session.resolveSiteApproval(SiteApproval.ApprovedOnce) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Approve once") }
                        OutlinedButton(
                            onClick = { session.resolveSiteApproval(SiteApproval.ApprovedAlways) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Always allow") }
                        TextButton(
                            onClick = { session.resolveSiteApproval(SiteApproval.Denied) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Don't allow") }
                    }
                }
            },
            confirmButton = {},
        )
    }

    // ---------- Login sheet (brief §5): masked account only, never a password. ----------
    loginNeeded?.let { event ->
        ModalBottomSheet(
            onDismissRequest = {
                scope.launch { session.resolveLogin(LoginResolution.Skipped) }
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Sign in to ${event.host}", style = MaterialTheme.typography.titleMedium)
                if (event.maskedUsername != null) {
                    Text("Saved account: ${event.maskedUsername}")
                }
                if (event.isLookalike) {
                    Text(
                        "This address looks very similar to a site you already trust. Double-check it before signing in.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (event.hasVaultLogin) {
                    Button(
                        onClick = {
                            scope.launch {
                                val result = session.fillLoginFromVault()
                                if (!result.ok) toast(context, result.error ?: "Could not sign in with the saved account.")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Use saved login") }
                }
                OutlinedButton(
                    onClick = { scope.launch { session.resolveLogin(LoginResolution.Manual) } },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("I'll type it myself") }
                TextButton(
                    onClick = { scope.launch { session.resolveLogin(LoginResolution.Skipped) } },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Skip login") }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Stop confirmation: Stop ends the task, unlike Take over. ----------
    if (showStopConfirm) {
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            text = { Text("Stop the browsing task? The page stays open.") },
            confirmButton = {
                Button(
                    onClick = {
                        showStopConfirm = false
                        session.stop()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Stop") }
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirm = false }) { Text("Keep going") }
            },
        )
    }

    // ---------- Can't solve: hand back with a reason, sent to Main. ----------
    if (showCantSolve) {
        AlertDialog(
            onDismissRequest = { showCantSolve = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("What got in the way?")
                    OutlinedTextField(
                        value = cantSolveReason,
                        onValueChange = { cantSolveReason = it },
                        placeholder = { Text("For example: the page asked me to prove I'm human") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val reason = cantSolveReason.trim()
                    showCantSolve = false
                    cantSolveReason = ""
                    scope.launch {
                        handbackState = session.handBack()
                        if (reason.isNotEmpty()) {
                            val cid = sendToMain(
                                container,
                                resolvedCid,
                                "I couldn't finish this on the page ($currentUrl): $reason",
                            )
                            if (cid != null) {
                                resolvedCid = cid
                                lastSentAt = System.currentTimeMillis()
                                replyDismissed = false
                            }
                        }
                    }
                }) { Text("Hand back") }
            },
            dismissButton = {
                TextButton(onClick = { showCantSolve = false }) { Text("Cancel") }
            },
        )
    }
}
