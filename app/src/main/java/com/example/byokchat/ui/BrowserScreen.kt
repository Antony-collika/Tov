package com.example.byokchat.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.byokchat.AppContainer
import com.example.byokchat.R
import com.example.byokchat.ai.ImageStore
import com.example.byokchat.browser.AddressInput
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.BrowserScreenTransition
import com.example.byokchat.browser.BrowserSettings
import com.example.byokchat.ui.theme.TovShapes
import com.example.byokchat.browser.DownloadFolder
import com.example.byokchat.browser.ElementPickerText
import com.example.byokchat.browser.PickedElement
import com.example.byokchat.browser.DownloadFolderKind
import com.example.byokchat.browser.DownloadOwner
import com.example.byokchat.browser.HandbackState
import com.example.byokchat.browser.LongPressAction
import com.example.byokchat.browser.LongPressMenu
import com.example.byokchat.browser.LongPressTarget
import com.example.byokchat.browser.LoginResolution
import com.example.byokchat.browser.MotionRecording
import com.example.byokchat.browser.MotionScripts
import com.example.byokchat.browser.ScriptScopeLevel
import com.example.byokchat.browser.SearchEngine
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.browser.SiteApproval
import com.example.byokchat.browser.SitePermissionKind
import com.example.byokchat.browser.TabMode
import com.example.byokchat.browser.TouchLockPolicy
import com.example.byokchat.browser.TypingPlanner
import com.example.byokchat.chat.TypingLog
import com.example.byokchat.browser.restoreWebViewFullFrame
import com.example.byokchat.browser.UserAgentChoice
import androidx.core.content.FileProvider
import com.example.byokchat.chat.temporaryTitle
import com.example.byokchat.container
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.ui.theme.TovColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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
private data class BriefTarget(
    val preview: String,
    val imagePath: String?,
    val url: String,
    val tabIdentity: String = "",
    /** Send text: preview is the full content, sent untrimmed. */
    val fullContent: Boolean = false,
)

/** The selection overlay's own JS — the UI's code, never model code. Runs through [BrowserSession.evaluateForUi]. */
private const val SELECT_INSTALL_JS = """(function(){
  if (window.__tovPickInstalled) { window.__tovSelect = true; return 'ok'; }
  window.__tovPickInstalled = true;
  window.__tovSelect = true;
  window.__tovPicked = [];
  window.__tovPickSeq = 0;
  function selPath(el) {
    var parts = [], n = el;
    while (n && n.nodeType === 1 && parts.length < 12) {
      var tag = n.tagName.toLowerCase();
      if (n.id) { parts.unshift(tag + '#' + n.id); break; }
      var i = 1, sib = n.previousElementSibling;
      while (sib) { if (sib.tagName === n.tagName) i++; sib = sib.previousElementSibling; }
      parts.unshift(tag + ':nth-of-type(' + i + ')');
      n = n.parentElement;
    }
    return parts.join(' > ');
  }
  function patternOf(el) {
    var parts = [], n = el;
    while (n && n.nodeType === 1 && parts.length < 8) {
      var tag = n.tagName.toLowerCase();
      var cls = (typeof n.className === 'string' ? n.className : '').split(/\s+/)
        .filter(function(c){ return /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c); }).slice(0, 3);
      parts.unshift(cls.length ? tag + '.' + cls.join('.') : tag);
      n = n.parentElement;
    }
    return parts.join(' > ');
  }
  function roleOf(el) {
    if (el.getAttribute('role')) return el.getAttribute('role').toLowerCase();
    var tag = el.tagName.toLowerCase();
    if (tag === 'a') return 'link';
    if (tag === 'button') return 'button';
    if (tag === 'select') return 'combobox';
    if (tag === 'textarea' || el.isContentEditable) return 'textbox';
    if (tag === 'input') {
      var t = (el.getAttribute('type') || 'text').toLowerCase();
      if (t === 'checkbox' || t === 'radio') return t;
      if (t === 'submit' || t === 'button') return 'button';
      return 'textbox';
    }
    if (/^h[1-6]$/.test(tag)) return 'heading';
    if (tag === 'img') return 'img';
    return '';
  }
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
    var label = el.getAttribute('aria-label') || el.getAttribute('alt') || el.getAttribute('title') || '';
    var text = el.innerText || '';
    var selector = selPath(el);
    var occurrence = 0;
    try {
      var same = document.querySelectorAll(selector);
      for (var k = 0; k < same.length; k++) { if (same[k] === el) { occurrence = k; break; } }
    } catch (err) {}
    var link = el.closest ? el.closest('a[href]') : null;
    window.__tovPicked.push({id: id, tag: el.tagName.toLowerCase(), role: roleOf(el),
      label: label, text: text, selector: selector, occurrence: occurrence,
      pattern: patternOf(el), href: link ? link.href : ''});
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

/**
 * Paste focus tracking: the UI's own JS reports only whether an
 * editable field is focused — never the field's value, never the
 * clipboard. Password fields count as editable (paste is allowed;
 * only the AI reading the value is blocked, and this channel never
 * reaches the model).
 */
private const val FOCUS_READ_JS = """(function(){
  var el = document.activeElement;
  function editable(e){
    if (!e || !e.tagName) return false;
    if (e.isContentEditable) return true;
    var t = e.tagName.toLowerCase();
    if (t === 'textarea') return !e.disabled && !e.readOnly;
    if (t !== 'input') return false;
    var type = (e.getAttribute('type') || 'text').toLowerCase();
    var ok = ['text','search','email','password','tel','url','number','date','time','datetime-local','month','week'];
    return ok.indexOf(type) >= 0 && !e.disabled && !e.readOnly;
  }
  if (!editable(el)) return JSON.stringify({focused:false});
  window.__tovPasteEl = el;
  return JSON.stringify({focused:true});
})()"""

/** Insert text at the cursor of the tracked field, firing input
 *  events so page frameworks notice. The text is the user's own
 *  clipboard, inserted by the app at the user's tap — it is never
 *  logged and never sent to the model. */
private fun pasteInsertJs(text: String): String =
    "(function(){var el=window.__tovPasteEl||document.activeElement;" +
        "if(!el)return 'no';" +
        "try{el.focus();}catch(e){}" +
        "var t=" + JSONObject.quote(text) + ";" +
        "var done=false;" +
        "try{done=document.execCommand('insertText',false,t);}catch(e){}" +
        "if(!done){" +
        "if(typeof el.setRangeText==='function'&&typeof el.selectionStart==='number'){" +
        "el.setRangeText(t,el.selectionStart,el.selectionEnd,'end');}" +
        "else if(el.isContentEditable){document.execCommand('insertText',false,t);}" +
        "else if('value' in el){el.value=(el.value||'')+t;}" +
        "}" +
        "try{el.dispatchEvent(new InputEvent('input',{bubbles:true,inputType:'insertFromPaste',data:t}));}catch(e){" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));}" +
        "el.dispatchEvent(new Event('change',{bubbles:true}));" +
        "return 'ok';})()"

private fun parseFocusedField(json: String): Boolean = runCatching {
    JSONObject(json).optBoolean("focused")
}.getOrDefault(false)

private fun parseSelected(json: String): List<PickedElement> {
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PickedElement(
                id = o.optString("id"),
                tag = o.optString("tag"),
                role = o.optString("role"),
                label = o.optString("label"),
                text = o.optString("text"),
                selector = o.optString("selector"),
                occurrence = o.optInt("occurrence", 0),
                pattern = o.optString("pattern"),
                href = o.optString("href"),
            )
        }
    }.getOrDefault(emptyList())
}

private fun toast(context: Context, msg: String) {
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

/** Forward one synthesized touch event to the WebView (scroll viewing
 *  while the agent drives; taps never reach the page). */
private fun dispatchTouch(view: WebView, action: Int, downTime: Long, eventTime: Long, pos: Offset) {
    val ev = MotionEvent.obtain(downTime, eventTime, action, pos.x, pos.y, 0)
    try {
        view.dispatchTouchEvent(ev)
    } finally {
        ev.recycle()
    }
}

/** Forward a multi-pointer event (pinch while the agent drives). */
private fun dispatchTouchMulti(
    view: WebView,
    action: Int,
    downTime: Long,
    eventTime: Long,
    pointers: List<Pair<Int, Offset>>,
) {
    if (pointers.isEmpty()) return
    val properties = pointers.map { (id, _) ->
        MotionEvent.PointerProperties().apply {
            this.id = id
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }.toTypedArray()
    val coords = pointers.map { (_, pos) ->
        MotionEvent.PointerCoords().apply {
            x = pos.x
            y = pos.y
            pressure = 1f
            size = 1f
        }
    }.toTypedArray()
    val ev = MotionEvent.obtain(
        downTime, eventTime, action, pointers.size,
        properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0,
    )
    try {
        view.dispatchTouchEvent(ev)
    } finally {
        ev.recycle()
    }
}

/**
 * Tab-mode icon (fix round 13/12/2026): conventional glyphs only —
 * Material person / sparkle, and the glasses+hat incognito drawable
 * (Material has no incognito glyph; the eye-slash read wrong).
 */
@Composable
private fun ModeIcon(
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

private fun modeLabel(mode: TabMode): String = when (mode) {
    TabMode.USER -> "Normal tab"
    TabMode.INCOGNITO -> "Incognito"
    TabMode.AI_COLLAB -> "With AI"
}

private data class AddressSuggestion(val title: String, val url: String, val kind: String)

private fun shareLink(context: Context, url: String, title: String?) {
    if (url.isBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
        if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, "Share link")) }
        .onFailure { toast(context, "No app found to share with.") }
}

/** Write the page log to a cache file and share it as a .txt attachment
 *  (long logs are impractical to copy/paste). Same content as Copy. */
private fun exportPageLog(context: Context, log: String, name: String = "page-log", title: String = "Export page log") {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
    val dir = File(context.cacheDir, "page-log").apply { mkdirs() }
    val file = File(dir, "$name-$stamp.txt")
    val uri = runCatching {
        file.writeText(log)
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
    if (uri == null) {
        toast(context, "Could not export log.")
        return
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, title)) }
        .onFailure { toast(context, "No app found to share with.") }
}

private fun openExternally(context: Context, url: String) {
    if (url.isBlank()) return
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    runCatching { context.startActivity(intent) }
        .onFailure { toast(context, "No app found to open that link.") }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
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
        // Sending a brief supersedes the running turn; it is not a
        // Stop press, so media keeps playing.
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

/**
 * Browser-settings card, same arrangement as the main settings
 * detail screens (Duy, 20/12/2026): opaque surface, 16dp shape,
 * outline border. No card transparency/background here.
 */
private fun formatTypingSpeed(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

@Composable
private fun BrowserSettingsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = TovShapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column { content() } }
}

/** Toggle row with the main-settings metrics; description kept. */
@Composable
private fun BrowserToggleRow(
    title: String,
    description: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** One owner's download-folder row in Browser settings. */
@Composable
private fun DownloadFolderSettingsRow(
    title: String,
    folderLabel: String?,
    onUseDeviceDownloads: () -> Unit,
    onChooseFolder: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onChooseFolder() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                (folderLabel ?: "Not chosen yet — the first download will ask") +
                    ". Files already downloaded stay where they are.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onUseDeviceDownloads) { Text("Downloads") }
        TextButton(onClick = onChooseFolder) { Text("Change…") }
    }
}

@Composable
private fun BrowserSettingsFootnote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    conversationId: String?,
    onBack: () -> Unit,
    onOpenChat: () -> Unit,
    lifecycleOwner: androidx.lifecycle.LifecycleOwner? = null,
) {
    // Report the nav-entry lifecycle so the screenshot gate can
    // wait out the Chat <-> Browser crossfade instead of
    // PixelCopying both screens blended (Duy, 18/12/2026):
    // STARTED while entering, RESUMED once settled, PAUSED
    // while leaving.
    val transitionToken = remember { Any() }
    DisposableEffect(lifecycleOwner) {
        val owner = lifecycleOwner
        if (owner == null) {
            onDispose { }
        } else {
            BrowserScreenTransition.claim(transitionToken)
            val lifecycle = owner.lifecycle
            fun report() {
                BrowserScreenTransition.mark(
                    when (lifecycle.currentState) {
                        androidx.lifecycle.Lifecycle.State.RESUMED ->
                            BrowserScreenTransition.Phase.SETTLED
                        androidx.lifecycle.Lifecycle.State.STARTED ->
                            BrowserScreenTransition.Phase.ENTERING
                        else -> BrowserScreenTransition.Phase.EXITING
                    },
                    transitionToken,
                )
            }
            val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> report() }
            lifecycle.addObserver(observer)
            report()
            onDispose {
                lifecycle.removeObserver(observer)
                BrowserScreenTransition.release(transitionToken)
            }
        }
    }
    val context = LocalContext.current
    val container = context.container
    val session = container.browserSession
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current

    val ownership by session.ownership.collectAsState()
    val tabs by session.tabs.collectAsState()
    val activeTabId by session.activeTabId.collectAsState()
    val taskBrief by session.taskBrief.collectAsState()
    val taskActive by session.taskActive.collectAsState()
    val agentTap by session.agentTapIndicator.collectAsState()
    // While a visible-tab screenshot is captured, app overlays over
    // the page are hidden so PixelCopy does not bake them into the
    // image (Duy, 17/12/2026). State is preserved; they return
    // right after the capture.
    val overlaysHiddenForScreenshot by
        session.pageOverlaysHiddenForScreenshot.collectAsState()
    val takeoverActive by session.takeoverActiveFlow.collectAsState()
    val takeoverRemaining by session.takeoverSecondsRemaining.collectAsState()
    val takeoverExpired by session.takeoverExpired.collectAsState()
    val loginNeeded by session.loginNeeded.collectAsState()
    val loginManualTyping by session.loginManualTyping.collectAsState()
    val pendingScript by session.pendingScriptApproval.collectAsState()
    val pendingSite by session.pendingSiteApproval.collectAsState()
    val pendingSensitive by session.pendingSensitiveApproval.collectAsState()
    val pendingUserScript by session.pendingUserScriptApproval.collectAsState()
    val notice by session.notice.collectAsState()
    val downloadPrompt by session.downloadPrompt.collectAsState()
    val popupBlockedCard by session.popupBlockedCard.collectAsState()
    val downloads by session.downloads.collectAsState()
    val downloadProgress by session.downloadProgress.collectAsState()
    val fullscreenView by session.fullscreenView.collectAsState()
    val findResult by session.findResult.collectAsState()
    val selectedTextForAi by session.selectedTextForAi.collectAsState()
    // Motion recorder: live gesture for the floating Stop pill, and
    // the stopped recording waiting for review/save/discard.
    val motionRecording by session.motionRecording.collectAsState()
    var pendingRecording by remember { mutableStateOf<MotionRecording?>(null) }
    var lastRecorderNoticeSeq by remember { mutableStateOf(0L) }
    LaunchedEffect(motionRecording?.noticeSeq) {
        val recording = motionRecording ?: return@LaunchedEffect
        if (recording.noticeSeq > lastRecorderNoticeSeq) {
            lastRecorderNoticeSeq = recording.noticeSeq
            recording.notice?.let { toast(context, it) }
        }
    }

    // The address bar follows the ACTIVE TAB, never the agent's last
    // snapshot (which can be stale or from another tab).
    val activeTab = tabs.firstOrNull { it.isActive }
        ?: tabs.firstOrNull { it.id == activeTabId }
    val currentUrl = activeTab?.url ?: ""
    val currentTitle = activeTab?.title?.takeIf { it.isNotBlank() }
    val activeMode = activeTab?.mode ?: TabMode.USER
    val userDriving = ownership == BrowserOwnership.UserDriving
    val agentDriving = ownership == BrowserOwnership.AgentDriving
    // Paste is for whoever holds the page by hand: takeover, idle
    // browsing (Paused) and after Stop. Never while the agent drives.
    val pasteUserDriving = ownership == BrowserOwnership.UserDriving ||
        ownership == BrowserOwnership.Paused ||
        ownership == BrowserOwnership.Stopped
    val anyApprovalWaiting = pendingScript != null || pendingSite != null ||
        pendingSensitive != null || pendingUserScript != null || loginNeeded != null

    var browserSettings by remember { mutableStateOf(session.browserSettings()) }
    var bookmarkTick by remember { mutableStateOf(0) }
    var adBlockTick by remember { mutableStateOf(0) }
    val isBookmarked = remember(currentUrl, bookmarkTick) {
        currentUrl.isNotBlank() && session.store?.isBookmarked(currentUrl) == true
    }
    var webView by remember { mutableStateOf<WebView?>(null) }
    // Self-heal tick: bumped when the viewed WebView is detached
    // or hidden behind our back while Browser is on screen, so
    // AndroidView re-attaches and repaints instead of leaving a
    // white page area (Duy, 16/12/2026).
    var webViewHealTick by remember { mutableStateOf(0) }
    var webViewReleasing by remember { mutableStateOf(false) }
    val webViewGeneration by session.webViewGeneration.collectAsState()
    // B05: also re-fetch when the WebView is recreated under the
    // same tab id (incognito toggle / renderer crash), not only
    // when the active tab changes.
    LaunchedEffect(activeTabId, webViewGeneration) {
        // activeWebView() reclaims the WebView from any virtual
        // screen first, so AndroidView never tries to attach a
        // WebView whose parent is the Presentation window (blank
        // browser screen, Duy 15/12/2026).
        webView = runCatching { session.activeWebView() }.getOrNull()
    }
    // Touch lock must not consume/forward real-screen touches while
    // the WebView is virtual-hosted. Poll the cheap flag while the
    // agent drives; the virtual screen now lives only for a capture.
    var viewedVirtualHosted by remember { mutableStateOf(false) }
    LaunchedEffect(activeTabId, agentDriving) {
        viewedVirtualHosted = session.isViewedWebViewVirtualHosted()
        while (agentDriving) {
            delay(200)
            viewedVirtualHosted = session.isViewedWebViewVirtualHosted()
        }
    }

    // Contextual title row (re-layout v3, Duy 13/12/2026): browsing
    // shows the page title; tapping it turns the row into a flat
    // address editor with the current address selected, suggestions
    // over the page. No permanent address box.
    var editingAddress by remember { mutableStateOf(false) }
    var addressDraft by remember { mutableStateOf(TextFieldValue("")) }
    val addressFocus = remember { FocusRequester() }
    LaunchedEffect(editingAddress) {
        if (editingAddress) {
            runCatching { addressFocus.requestFocus() }
            keyboard?.show()
        }
    }
    LaunchedEffect(activeTabId) { editingAddress = false }

    // Resolved conversation for Main's replies: the one passed in, or
    // the one the first send created.
    var resolvedCid by remember { mutableStateOf<String?>(conversationId) }
    val generatingCids by container.engine.activeConversations.collectAsState()
    val mainGenerating = resolvedCid != null && resolvedCid in generatingCids
    val activeSubs by container.subRunner.activeSubs.collectAsState()
    val subWorking = resolvedCid != null &&
        activeSubs.keys.any { it.conversationId == resolvedCid }
    var lastSentAt by remember { mutableStateOf(0L) }
    // Agent speech heads-up (Duy, 20/12/2026): speak before acting.
    // It temporarily covers the URL topbar + status row inside that
    // safezone only — never below the status row's bottom edge, so
    // it cannot enter the page viewport or a screenshot crop. The
    // Because it never reaches the viewport, the screenshot
    // overlay-hide does not hide it either: speech stays up before
    // and during the action it announces (Duy, 21/12/2026).
    val narrationPops by container.browserNarration.visible.collectAsState()
    var dismissedNarrationId by remember { mutableStateOf<String?>(null) }
    val narrationPop = resolvedCid?.let { narrationPops[it] }
    val narrationText = narrationPop?.text
    val narrationKey = narrationPop?.key
    val narrationDismissId = narrationPop?.let { "${it.key}@${it.at}" }
    val showNarration = narrationText != null &&
        narrationDismissId != dismissedNarrationId &&
        (taskActive || agentDriving || mainGenerating || subWorking ||
            (lastSentAt > 0L && (narrationPop?.at ?: 0L) >= lastSentAt))
    // Heads-up auto-dismiss ~5s from first shown (streaming updates
    // preserve `at`, so the clock never restarts mid-round).
    LaunchedEffect(narrationKey, narrationPop?.at) {
        val pop = narrationPop ?: return@LaunchedEffect
        val remaining = 5_000L - (System.currentTimeMillis() - pop.at)
        if (remaining > 0) delay(remaining)
        dismissedNarrationId = "${pop.key}@${pop.at}"
    }
    // Notices are small toasts now: auto-dismiss, never a row that
    // pushes the status strip and shrinks the viewport.
    LaunchedEffect(notice?.at) {
        val current = notice ?: return@LaunchedEffect
        val remaining = (if (current.actionLabel != null) 10_000L else 5_000L) - (System.currentTimeMillis() - current.at)
        if (remaining > 0) delay(remaining)
        if (session.notice.value?.at == current.at) session.clearNotice()
    }

    var messageText by rememberSaveable { mutableStateOf("") }
    var showFabSheet by remember { mutableStateOf(false) }
    var showOverflowSheet by remember { mutableStateOf(false) }
    var showBriefSheet by remember { mutableStateOf(false) }
    var showModeMenu by remember { mutableStateOf(false) }
    var showAddressMenu by remember { mutableStateOf(false) }
    var addressMenuClipboard by remember { mutableStateOf<String?>(null) }
    var focusedField by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showStopConfirm by remember { mutableStateOf(false) }
    var showHandback by remember { mutableStateOf(false) }
    var handbackNote by rememberSaveable { mutableStateOf("") }
    var handbackState by remember { mutableStateOf<HandbackState?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<List<PickedElement>>(emptyList()) }
    var capturing by remember { mutableStateOf(false) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    var webAreaSize by remember { mutableStateOf(IntSize.Zero) }
    var briefTarget by remember { mutableStateOf<BriefTarget?>(null) }
    var briefInput by rememberSaveable { mutableStateOf("") }
    var clipboardText by remember { mutableStateOf<String?>(null) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showDownloadsSheet by remember { mutableStateOf(false) }
    var showBrowserSettings by remember { mutableStateOf(false) }
    var showBrowserLogSheet by remember { mutableStateOf(false) }
    var showTypingLogSheet by remember { mutableStateOf(false) }
    var showUserScriptsSheet by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var libraryTick by remember { mutableStateOf(0) }
    var longPressLink by remember { mutableStateOf<LongPressTarget?>(null) }

    // Throttled hint shown when the user tries to drive while the
    // agent is driving. Only the Take over / Hand back buttons switch
    // who drives (Duy, 12/12/2026) — touching the page or the address
    // bar never takes over by itself.
    var lastDriveHintAt by remember { mutableStateOf(0L) }
    fun showDriveHint() {
        val now = System.currentTimeMillis()
        if (now - lastDriveHintAt > 2500) {
            lastDriveHintAt = now
            toast(context, "Agent is driving. Tap Take over to drive.")
        }
    }

    fun goTo(raw: String) {
        if (agentDriving) {
            showDriveHint()
            return
        }
        val url = AddressInput.resolve(raw, browserSettings.searchEngine) ?: return
        keyboard?.hide()
        editingAddress = false
        scope.launch {
            val result = session.navigate(url, agentDriven = false)
            if (!result.ok) toast(context, result.error ?: "Could not open that page.")
        }
    }

    fun startEditingAddress() {
        val draft = BrowserUiText.addressDraftFor(currentUrl)
        addressDraft = TextFieldValue(draft, selection = TextRange(0, draft.length))
        editingAddress = true
    }

    fun goBack() {
        if (agentDriving) {
            showDriveHint()
            return
        }
        scope.launch { session.back(agentDriven = false) }
    }

    fun goForward() {
        if (agentDriving) {
            showDriveHint()
            return
        }
        scope.launch { session.forward(agentDriven = false) }
    }

    fun reloadOrStop() {
        if (activeTab?.loading == true) {
            scope.launch { session.stopLoading(agentDriven = false) }
        } else {
            scope.launch {
                val result = session.reload(agentDriven = false)
                if (!result.ok && currentUrl.isBlank()) {
                    // Nothing loaded yet — just read the page state.
                    session.readPage()
                }
            }
        }
    }

    // Download folder picker: used by the first-download ask and by
    // the Browser settings / Downloads change entry. The user's
    // and the agent's folders are separate (Duy, 20/12/2026).
    var folderPickForAsk by remember { mutableStateOf(false) }
    var promptFolder by remember { mutableStateOf<com.example.byokchat.browser.DownloadFolder?>(null) }
    var folderPickOwner by remember { mutableStateOf(DownloadOwner.USER) }
    var downloadFolderTick by remember { mutableStateOf(0) }
    val downloadFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val forAsk = folderPickForAsk
        folderPickForAsk = false
        if (uri == null) {
            // Picker cancelled: an ask stays open so the user can
            // still choose Downloads or cancel the download itself.
            if (!forAsk) toast(context, "Download folder unchanged.")
        } else {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val label = runCatching {
                androidx.documentfile.provider.DocumentFile
                    .fromTreeUri(context, uri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Chosen folder"
            val folder = DownloadFolder(
                DownloadFolderKind.CHOSEN_FOLDER, uri.toString(), label,
            )
            if (session.downloadPrompt.value != null) {
                promptFolder = folder
            } else if (forAsk) {
                session.resolveDownloadFolderAsk(folder)
            } else {
                session.setDownloadFolder(folder, folderPickOwner)
                toast(
                    context,
                    if (folderPickOwner == DownloadOwner.AGENT) {
                        "Agent downloads will save to $label."
                    } else "Your downloads will save to $label.",
                )
            }
            downloadFolderTick++
            libraryTick++
        }
    }
    fun chooseDownloadFolder(
        forAsk: Boolean,
        owner: DownloadOwner = DownloadOwner.USER,
    ) {
        folderPickForAsk = forAsk
        folderPickOwner = owner
        runCatching { downloadFolderLauncher.launch(null) }
            .onFailure {
                folderPickForAsk = false
                toast(context, "Could not open the folder picker.")
            }
    }
    fun useDeviceDownloads(
        forAsk: Boolean,
        owner: DownloadOwner = DownloadOwner.USER,
    ) {
        val folder = DownloadFolder(DownloadFolderKind.DEVICE_DOWNLOADS)
        if (forAsk) session.resolveDownloadFolderAsk(folder)
        else {
            session.setDownloadFolder(folder, owner)
            toast(
                context,
                if (owner == DownloadOwner.AGENT) {
                    "Agent downloads will save to Downloads."
                } else "Your downloads will save to Downloads.",
            )
        }
        downloadFolderTick++
        libraryTick++
    }

    // Long-press on a link or image offers the standard menu
    // (Chrome/Firefox). Only link / image hits are handled, so
    // normal text selection (Copy / Share / Select all / Web
    // search from Android, plus Send to AI) still works. While
    // the agent drives, or while picking elements / capturing a
    // region, the gesture is left alone entirely.
    LaunchedEffect(webView, agentDriving, selecting, capturing) {
        val wv = webView ?: return@LaunchedEffect
        wv.setOnLongClickListener {
            if (agentDriving || selecting || capturing) {
                return@setOnLongClickListener false
            }
            val hit = runCatching { wv.hitTestResult }.getOrNull()
            val type = hit?.type
            if (!LongPressMenu.isHandledHitType(type)) {
                return@setOnLongClickListener false
            }
            val extra = hit?.extra
            // requestFocusNodeHref is the standard way to get all
            // three pieces at the tapped point: "url" = link,
            // "title" = link text, "src" = image. The hit-test
            // extra alone cannot do it: for an image inside a
            // link it holds the image address, not the link.
            val handler = Handler(Looper.getMainLooper()) { msg: Message ->
                longPressLink = LongPressMenu.targetFrom(
                    type, extra,
                    msg.data?.getString("url"),
                    msg.data?.getString("title"),
                    msg.data?.getString("src"),
                )
                true
            }
            runCatching { wv.requestFocusNodeHref(handler.obtainMessage()) }
                .onFailure {
                    longPressLink = LongPressMenu.targetFrom(type, extra, null, null, null)
                }
            true
        }
    }

    BackHandler {
        when {
            showBrowserSettings -> showBrowserSettings = false
            editingAddress -> {
                editingAddress = false
                keyboard?.hide()
            }
            fullscreenView != null -> session.exitFullscreen()
            showFindBar -> {
                showFindBar = false
                scope.launch { session.clearFind() }
            }
            activeTab?.canGoBack == true -> goBack()
            else -> onBack()
        }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            val withIdentity = trimmed + "\n\n" +
                BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode)
            val cid = sendToMain(container, resolvedCid, withIdentity)
            if (cid != null) {
                resolvedCid = cid
                lastSentAt = System.currentTimeMillis()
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
            // Let the selection rectangle leave the composited frame
            // before PixelCopy, so it is not baked into the crop.
            delay(80)
            // User's own capture (B01): this exact tab, no agent task.
            val bytes = runCatching { session.screenshotForUser() }.getOrElse { e ->
                toast(context, e.message ?: "Could not take a picture of the page.")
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
                tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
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
    // brief popup as element selection. It is a brief to Main, not
    // driving, so it never takes over (Duy, 12/12/2026).
    LaunchedEffect(selectedTextForAi) {
        val text = selectedTextForAi ?: return@LaunchedEffect
        session.consumeSelectedTextForAi()
        briefTarget = BriefTarget(
            preview = text, imagePath = null, url = currentUrl,
            tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
        )
        briefInput = ""
    }

    // Clipboard text for the manual layer: refreshed while the user
    // holds the page by hand (takeover or idle browsing).
    LaunchedEffect(ownership) {
        while (pasteUserDriving) {
            clipboardText = runCatching { clipboard.getText()?.text }.getOrNull()?.takeIf { it.isNotBlank() }
            delay(2000)
        }
        if (!pasteUserDriving) clipboardText = null
    }

    // Paste (Duy, 14/12/2026): the text 'Paste' sits in the status
    // strip's fixed right slot, not floating inside the focused
    // field. While the user drives and the clipboard has text, poll
    // whether an editable field is focused. Only focus geometry
    // crosses this channel — never field values, never clipboard
    // content.
    LaunchedEffect(ownership, clipboardText, activeTabId) {
        if (!pasteUserDriving || clipboardText == null) {
            focusedField = false
            return@LaunchedEffect
        }
        while (true) {
            focusedField = parseFocusedField(
                runCatching { session.evaluateForUi(FOCUS_READ_JS) }
                    .getOrDefault("null"),
            )
            delay(400)
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            // Contextual top block (re-layout v5, Duy 13/12/2026):
            // top bar + status row share one background by tab
            // mode, theme tokens only — Normal: flat
            // surface/onSurface; With AI: vertical gradient
            // primary (deep, top-left) -> primaryContainer
            // (lighter, bottom-right), diagonal like the Members
            // header's themed depth;
            // top-row content uses onPrimary (readable on the
            // deep stop), status-row content onPrimaryContainer
            // (readable on the light stop). Incognito: flat
            // inverseSurface/inverseOnSurface (dark with light
            // content whatever the app theme). The URL box itself
            // stays surface/onSurface in every mode so its text
            // always contrasts. (Members' own header art is a
            // full-screen scene drawable, not a reusable gradient
            // token, so the gradient is built from colorScheme.)
            val topRowContainer = when (activeMode) {
                TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseSurface
                TabMode.AI_COLLAB -> Color.Transparent
                TabMode.USER -> MaterialTheme.colorScheme.surface
            }
            val topRowContent = when (activeMode) {
                TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseOnSurface
                TabMode.AI_COLLAB -> MaterialTheme.colorScheme.onPrimary
                TabMode.USER -> MaterialTheme.colorScheme.onSurface
            }
            val statusRowContent = when (activeMode) {
                TabMode.INCOGNITO -> MaterialTheme.colorScheme.inverseOnSurface
                TabMode.AI_COLLAB -> MaterialTheme.colorScheme.onPrimaryContainer
                TabMode.USER -> MaterialTheme.colorScheme.onSurface
            }
            val topBlockModifier = if (activeMode == TabMode.AI_COLLAB) {
                Modifier.background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.primaryContainer,
                        ),
                    ),
                )
            } else {
                Modifier.background(topRowContainer)
            }
            Box {
            Column(topBlockModifier) {
                Surface(color = Color.Transparent, contentColor = topRowContent) {
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding()
                            .height(48.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (editingAddress) {
                            // Search-engine logo (Soul-style): the
                            // engine that will handle a search.
                            Box(
                                Modifier.size(28.dp)
                                    .background(
                                        MaterialTheme.colorScheme.surface,
                                        CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (browserSettings.searchEngine ==
                                        com.example.byokchat.browser.SearchEngine.GOOGLE
                                    ) "G" else "D",
                                    fontWeight = FontWeight.Bold,
                                    color = if (browserSettings.searchEngine ==
                                        com.example.byokchat.browser.SearchEngine.GOOGLE
                                    ) Color(0xFF4285F4) else Color(0xFFDE5833),
                                )
                            }
                            Box(
                                Modifier.weight(1f).fillMaxHeight()
                                    .padding(horizontal = 8.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (addressDraft.text.isEmpty()) {
                                    Text(
                                        "Search or enter a web address",
                                        fontSize = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = topRowContent.copy(alpha = 0.6f),
                                    )
                                }
                                BasicTextField(
                                    value = addressDraft,
                                    onValueChange = { addressDraft = it },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = topRowContent,
                                        fontSize = 16.sp,
                                    ),
                                    cursorBrush = SolidColor(
                                        MaterialTheme.colorScheme.primary,
                                    ),
                                    keyboardOptions = KeyboardOptions(
                                        imeAction = ImeAction.Go,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onGo = { goTo(addressDraft.text) },
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                        .focusRequester(addressFocus),
                                )
                            }
                            if (addressDraft.text.isNotEmpty()) {
                                IconButton(
                                    onClick = { addressDraft = TextFieldValue("") },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Cancel,
                                        contentDescription = "Clear address",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        clipboard.setText(
                                            AnnotatedString(addressDraft.text),
                                        )
                                        toast(context, "Address copied")
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = "Copy address",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        val text = addressDraft.text
                                        val sel = addressDraft.selection
                                        addressDraft = if (!sel.collapsed) {
                                            TextFieldValue(
                                                text.removeRange(sel.min, sel.max),
                                                selection = TextRange(sel.min),
                                            )
                                        } else if (sel.start > 0) {
                                            TextFieldValue(
                                                text.removeRange(sel.start - 1, sel.start),
                                                selection = TextRange(sel.start - 1),
                                            )
                                        } else {
                                            addressDraft
                                        }
                                    },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Delete",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            // Tab-mode icon: person / sparkle /
                            // glasses. Tap opens the mode dropdown.
                            // The sparkle appears only here.
                            Box {
                                IconButton(
                                    onClick = { showModeMenu = true },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    ModeIcon(
                                        activeMode,
                                        contentDescription =
                                            "Tab mode: ${modeLabel(activeMode)}",
                                        modifier = Modifier.size(21.dp),
                                    )
                                }
                                DropdownMenu(
                                    expanded = showModeMenu,
                                    onDismissRequest = { showModeMenu = false },
                                ) {
                                    listOf(
                                        TabMode.USER,
                                        TabMode.AI_COLLAB,
                                        TabMode.INCOGNITO,
                                    ).forEach { mode ->
                                        DropdownMenuItem(
                                            text = { Text(modeLabel(mode)) },
                                            leadingIcon = {
                                                ModeIcon(
                                                    mode,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            },
                                            trailingIcon = if (mode == activeMode) {
                                                {
                                                    Icon(
                                                        Icons.Default.Check,
                                                        contentDescription = "Current mode",
                                                        modifier = Modifier.size(18.dp),
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                            enabled = mode != TabMode.INCOGNITO ||
                                                session.incognitoSupported,
                                            onClick = {
                                                showModeMenu = false
                                                val tabId = activeTab?.id
                                                if (tabId != null && mode != activeMode) {
                                                    scope.launch {
                                                        session.setTabMode(tabId, mode)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    if (!session.incognitoSupported) {
                                        Text(
                                            "Incognito tabs are not available on this device.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                            modifier = Modifier.padding(
                                                horizontal = 12.dp, vertical = 6.dp,
                                            ),
                                        )
                                    }
                                }
                            }
                            // URL box: lock inside left, tap to edit.
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f).height(40.dp)
                                    .clickable { startEditingAddress() },
                            ) {
                                Row(
                                    Modifier.fillMaxSize()
                                        .padding(start = 4.dp, end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // Lock (or warning on http) opens the
                                    // address menu, Soul-style (Duy,
                                    // 19/12/2026): copy / share / paste /
                                    // open copied URL, clear browsing
                                    // data. Tapping the rest of the pill
                                    // still edits the address.
                                    Box {
                                        Box(
                                            Modifier.size(32.dp).clickable {
                                                addressMenuClipboard =
                                                    clipboard.getText()?.text?.trim()
                                                        ?.takeIf { it.isNotEmpty() }
                                                showAddressMenu = true
                                            },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            when {
                                                currentUrl.startsWith("https://") ->
                                                    Icon(
                                                        Icons.Default.Lock,
                                                        contentDescription =
                                                            "Secure connection. Address menu",
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                currentUrl.startsWith("http://") ->
                                                    Icon(
                                                        Icons.Default.Warning,
                                                        contentDescription =
                                                            "Not secure. Address menu",
                                                        tint = MaterialTheme
                                                            .colorScheme.error,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                else -> Icon(
                                                    Icons.Default.Lock,
                                                    contentDescription = "Address menu",
                                                    tint = MaterialTheme.colorScheme
                                                        .onSurfaceVariant
                                                        .copy(alpha = 0.5f),
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        }
                                        DropdownMenu(
                                            expanded = showAddressMenu,
                                            onDismissRequest = {
                                                showAddressMenu = false
                                            },
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Copy URL") },
                                                enabled = currentUrl.isNotBlank(),
                                                onClick = {
                                                    showAddressMenu = false
                                                    clipboard.setText(
                                                        AnnotatedString(currentUrl),
                                                    )
                                                    toast(context, "URL copied")
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Share URL") },
                                                enabled = currentUrl.isNotBlank(),
                                                onClick = {
                                                    showAddressMenu = false
                                                    shareLink(
                                                        context, currentUrl,
                                                        currentTitle,
                                                    )
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Paste URL") },
                                                enabled = addressMenuClipboard != null,
                                                onClick = {
                                                    showAddressMenu = false
                                                    val clip = addressMenuClipboard
                                                        ?: return@DropdownMenuItem
                                                    addressDraft = TextFieldValue(
                                                        clip,
                                                        selection = TextRange(
                                                            clip.length, clip.length,
                                                        ),
                                                    )
                                                    editingAddress = true
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Open copied URL") },
                                                enabled = addressMenuClipboard != null,
                                                onClick = {
                                                    showAddressMenu = false
                                                    addressMenuClipboard?.let { goTo(it) }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Clear browsing data") },
                                                onClick = {
                                                    showAddressMenu = false
                                                    showClearDataDialog = true
                                                },
                                            )
                                        }
                                    }
                                    val rowTitle = BrowserUiText.topRowTitle(
                                        currentTitle, currentUrl,
                                    )
                                    Text(
                                        rowTitle.ifBlank {
                                            "Search or enter a web address"
                                        },
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (rowTitle.isBlank()) {
                                            MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                }
                            }
                            Spacer(Modifier.width(4.dp))
                            // Square tab-count chip.
                            Box(
                                Modifier.size(36.dp)
                                    .clickable { showTabsSheet = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(22.dp)
                                        .border(
                                            2.dp,
                                            topRowContent,
                                            RoundedCornerShape(4.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "${tabs.size}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = topRowContent,
                                    )
                                }
                            }
                            IconButton(
                                onClick = { showOverflowSheet = true },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Default.MoreVert,
                                    contentDescription = "Browser menu",
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }
                // Load failures show ONE friendly error page inside
                // the WebView itself (Retry + Search, B07) — no
                // banner stacked over it any more.
                // Find-in-page bar.
                if (showFindBar) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier.weight(1f).height(40.dp),
                            ) {
                                Box(
                                    Modifier.fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (findQuery.isEmpty()) {
                                        Text(
                                            "Find on this page",
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    }
                                    BasicTextField(
                                        value = findQuery,
                                        onValueChange = { value ->
                                            findQuery = value
                                            scope.launch {
                                                if (value.isBlank()) {
                                                    session.clearFind()
                                                } else {
                                                    session.findInPage(value)
                                                }
                                            }
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = MaterialTheme.colorScheme
                                                .onSurface,
                                            fontSize = 15.sp,
                                        ),
                                        cursorBrush = SolidColor(
                                            MaterialTheme.colorScheme.primary,
                                        ),
                                        keyboardOptions = KeyboardOptions(
                                            imeAction = ImeAction.Search,
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onSearch = {
                                                scope.launch {
                                                    session.findNext(true)
                                                }
                                            },
                                        ),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            val matches = findResult
                            Text(
                                when {
                                    findQuery.isBlank() -> ""
                                    matches == null || matches.second == 0 -> "0 found"
                                    else -> "${matches.first} of ${matches.second}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            IconButton(
                                onClick = { scope.launch { session.findNext(false) } },
                                enabled = (findResult?.second ?: 0) > 0,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowUp,
                                    contentDescription = "Previous match",
                                )
                            }
                            IconButton(
                                onClick = { scope.launch { session.findNext(true) } },
                                enabled = (findResult?.second ?: 0) > 0,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = "Next match",
                                )
                            }
                            IconButton(
                                onClick = {
                                    showFindBar = false
                                    findQuery = ""
                                    scope.launch { session.clearFind() }
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close find")
                            }
                        }
                    }
                }
                // Status strip (Duy, 14/12/2026): FIXED 40dp in
                // every tab and state, so the page viewport height
                // never jumps when a task starts or stops. Layout
                // left to right: who is driving | Stop | Take over
                // or Hand back | Paste, anchored from the right with
                // reserved slots — Stop appears/disappears with the
                // agent awake/asleep and must never shift Hand back
                // or Paste; the status text flexes to absorb change.
                // Driving controls key on the active tab + ownership,
                // not on an active task: an AI tab the user is
                // driving always offers Hand back (the takeover lock
                // fix), a user/incognito tab never offers any of
                // them. Only Take over / Hand back switch driving.
                Surface(color = Color.Transparent, contentColor = statusRowContent) {
                    Row(
                        Modifier.fillMaxWidth()
                            .height(BrowserUiText.STATUS_STRIP_HEIGHT_DP.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (agentDriving ||
                            ownership == BrowserOwnership.CheckingChanges
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            when {
                                ownership == BrowserOwnership.Stopped ->
                                    "Task stopped"
                                takeoverExpired && !userDriving && !agentDriving ->
                                    "Your time driving ran out."
                                agentDriving && anyApprovalWaiting ->
                                    "Waiting for your approval"
                                agentDriving && activeTab?.loading == true ->
                                    "Loading page…"
                                agentDriving -> "Web agent is working…"
                                ownership ==
                                    BrowserOwnership.CheckingChanges ->
                                    "Checking what changed…"
                                userDriving && takeoverActive ->
                                    "You're driving · " +
                                        BrowserUiText.formatCountdown(
                                            takeoverRemaining,
                                        )
                                else -> "You're driving"
                            },
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        // Stop slot (reserved while hidden): only
                        // while the agent drives an AI tab. Stop ends
                        // the task — a different kind of action from
                        // Take over, so it keeps its red text style.
                        Box(
                            Modifier.width(BrowserUiText.STRIP_STOP_SLOT_DP.dp)
                                .height(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (BrowserUiText.stripStopVisible(activeMode, ownership, taskActive, activeTab?.isAgentActive == true)) {
                                TextButton(
                                    onClick = { showStopConfirm = true },
                                    colors = ButtonDefaults.textButtonColors(
                                        contentColor = MaterialTheme
                                            .colorScheme.error,
                                    ),
                                    modifier = Modifier.fillMaxWidth().height(32.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp, vertical = 0.dp,
                                    ),
                                ) { Text("Stop", fontSize = 13.sp, maxLines = 1) }
                            }
                        }
                        // Take over / Hand back slot (reserved while
                        // hidden), fixed next to Paste.
                        Box(
                            Modifier.width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                .height(32.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when (BrowserUiText.stripDriveControl(
                                activeMode, ownership, takeoverExpired,
                                taskActive, takeoverActive,
                                activeTab?.isAgentActive == true,
                            )) {
                                BrowserUiText.StripDriveControl.TAKE_OVER -> {
                                    Button(
                                        onClick = { session.takeOver() },
                                        modifier = Modifier.fillMaxWidth().height(32.dp),
                                        contentPadding = PaddingValues(
                                            horizontal = 12.dp, vertical = 0.dp,
                                        ),
                                    ) { Text("Take over", fontSize = 13.sp, maxLines = 1) }
                                }
                                BrowserUiText.StripDriveControl.HAND_BACK -> {
                                    Button(
                                        onClick = { showHandback = true },
                                        modifier = Modifier.fillMaxWidth().height(32.dp),
                                        contentPadding = PaddingValues(
                                            horizontal = 12.dp, vertical = 0.dp,
                                        ),
                                    ) { Text("Hand back", fontSize = 13.sp, maxLines = 1) }
                                }
                                BrowserUiText.StripDriveControl.REOPEN -> {
                                    Button(
                                        onClick = { session.reopenAfterStop() },
                                        modifier = Modifier.fillMaxWidth().height(32.dp),
                                        contentPadding = PaddingValues(
                                            horizontal = 4.dp, vertical = 0.dp,
                                        ),
                                    ) { Text("Reopen session", fontSize = 13.sp, maxLines = 1) }
                                }
                                BrowserUiText.StripDriveControl.NONE -> Unit
                            }
                        }
                        // Paste slot (reserved while hidden): the
                        // text 'Paste', its last character ending
                        // where Stop's used to — same right inset
                        // (row padding 8dp + 8dp here), never flush
                        // to the screen edge.
                        val pasteClip = clipboardText
                        if (BrowserUiText.pasteButtonVisible(
                                pasteUserDriving,
                                pasteClip != null,
                                focusedField,
                            ) && pasteClip != null && !selecting && !capturing
                        ) {
                            Box(
                                Modifier.width(BrowserUiText.STRIP_PASTE_SLOT_DP.dp)
                                    .height(32.dp)
                                    .clickable(role = Role.Button) {
                                        focusedField = false
                                        scope.launch {
                                            session.evaluateForUi(
                                                pasteInsertJs(pasteClip),
                                            )
                                        }
                                    }
                                    .padding(end = 8.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Text(
                                    "Paste",
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    color = statusRowContent,
                                )
                            }
                        } else {
                            Spacer(
                                Modifier.width(BrowserUiText.STRIP_PASTE_SLOT_DP.dp),
                            )
                        }
                    }
                }
                if (loginManualTyping && loginNeeded != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Finish signing in on the page, then tap Done. The agent is paused.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch { session.resolveLogin(LoginResolution.Skipped) }
                            }) { Text("Skip") }
                            Button(onClick = {
                                scope.launch { session.resolveLogin(LoginResolution.Manual) }
                            }) { Text("Done") }
                        }
                    }
                }
                // Selection bar (Duy, 21/12/2026): x picked |
                // Send text | Send elements. The user chooses the
                // send type before sending: full text content, or
                // element identity resolved to scan refs.
                if (selecting) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val labels = ElementPickerText.pickedBarLabels(selected.size)
                            Text(
                                if (selected.isEmpty()) "Tap items on the page" else labels[0],
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected.isNotEmpty()) {
                                TextButton(
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp, vertical = 0.dp,
                                    ),
                                    onClick = {
                                        briefTarget = BriefTarget(
                                            preview = ElementPickerText.contentText(selected),
                                            imagePath = null, url = currentUrl,
                                            tabIdentity = BrowserUiText.briefTabIdentity(
                                                currentTitle, currentUrl, activeMode,
                                            ),
                                            fullContent = true,
                                        )
                                        briefInput = ""
                                    },
                                ) { Text(labels[1], fontSize = 13.sp, maxLines = 1) }
                                Button(
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 12.dp, vertical = 0.dp,
                                    ),
                                    onClick = {
                                        val picked = selected
                                        val url = currentUrl
                                        val identity = BrowserUiText.briefTabIdentity(
                                            currentTitle, currentUrl, activeMode,
                                        )
                                        scope.launch {
                                            val refs = session.resolvePickedRefs(picked)
                                            briefTarget = BriefTarget(
                                                preview = ElementPickerText.identityText(
                                                    picked, url, refs,
                                                ),
                                                imagePath = null, url = url,
                                                tabIdentity = identity,
                                            )
                                            briefInput = ""
                                        }
                                    },
                                ) { Text(labels[2], fontSize = 13.sp, maxLines = 1) }
                            } else {
                                TextButton(onClick = {
                                    selecting = false
                                    clearSelection()
                                    scope.launch { session.evaluateForUi(SELECT_STOP_JS) }
                                }) { Text("Done") }
                            }
                        }
                    }
                }
                // Capture bar (drag a screenshot region), only while capturing.
                if (capturing) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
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
            // Heads-up safezone: status inset + 48dp URL row + 40dp
            // status row. Height is capped to that zone (content
            // ellipsises to fit, no fixed line count), so the card
            // can never reach the viewport below.
            if (showNarration && narrationText != null && narrationPop != null) {
                val member = if (narrationPop.owner == "main") {
                    defaultMembers().first { it.id == "main" }
                } else {
                    subAgentMember(narrationPop.owner)
                }.copy(status = MemberStatus.WORKING)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .fillMaxWidth()
                        .heightIn(max = 80.dp)
                        .clickable {
                            dismissedNarrationId = narrationDismissId
                            onOpenChat()
                        },
                ) {
                    Row(
                        Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MemberAvatar(member, size = 44.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                member.name,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                narrationText,
                                style = MaterialTheme.typography.bodyMedium,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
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
                    // Self-healing invariant: while Browser is on
                    // screen the viewed WebView must stay attached
                    // and opaque. Anything that detaches/hides it
                    // outside the release path (parking steal,
                    // virtual-screen race, renderer hiccup) bumps
                    // the heal tick and AndroidView re-attaches it.
                    DisposableEffect(wv) {
                        val listener = object : View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: View) {
                                if (v.alpha != 1f) v.alpha = 1f
                                // Detach was suppressed while media
                                // played, so Chromium may hold a dead
                                // surface and paint white until poked:
                                // resume + relayout + repaint on every
                                // real attach (Duy, 16/12/2026).
                                (v as? WebView)?.onResume()
                                v.requestLayout()
                                v.post { v.invalidate() }
                            }

                            override fun onViewDetachedFromWindow(v: View) {
                                if (!webViewReleasing) {
                                    // Only heal if still homeless when
                                    // the post runs — a normal
                                    // re-attach (key change) must not
                                    // loop the tick.
                                    v.post {
                                        if (v.parent == null && !webViewReleasing) {
                                            webViewHealTick++
                                        }
                                    }
                                }
                            }
                        }
                        wv.addOnAttachStateChangeListener(listener)
                        onDispose { wv.removeOnAttachStateChangeListener(listener) }
                    }
                    LaunchedEffect(agentDriving, wv) {
                        // Driving handover (agent done -> user):
                        // surface can be white until Chromium is
                        // resumed and asked for a fresh frame.
                        wv.onResume()
                        wv.post { wv.invalidate() }
                    }
                    key(wv, webViewHealTick) {
                        AndroidView(
                            factory = {
                                webViewReleasing = false
                                // Reclaim from the playback parking
                                // spot behind Chat, if it was parked.
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                wv.alpha = 1f
                                wv.visibility = View.VISIBLE
                                if (!session.isViewedWebViewVirtualHosted()) {
                                    wv.scaleX = 1f
                                    wv.scaleY = 1f
                                    // Full current frame, no stale
                                    // parked size/margins: the frame
                                    // may have changed while parked
                                    // (keyboard, rotation, tab
                                    // switch), and the old geometry
                                    // left the page offset/clipped
                                    // (Duy, 17/12/2026).
                                    restoreWebViewFullFrame(wv)
                                }
                                wv
                            },
                            onRelease = { view ->
                                webViewReleasing = true
                                // Leaving Browser for Chat while media
                                // plays: park the WebView in the window
                                // instead of detaching it, or Chromium
                                // pauses the video (Duy, 15/12/2026).
                                session.parkWebViewForPlayback(view)
                            },
                            update = { view ->
                                // Re-attached after Chat / parking /
                                // virtual capture: make sure it is
                                // visible and paints a fresh frame
                                // instead of a blank surface
                                // (Duy, 16/12/2026).
                                if (view.alpha != 1f) view.alpha = 1f
                                if (view.visibility != View.VISIBLE) {
                                    view.visibility = View.VISIBLE
                                }
                                // Same full-frame invariant on every
                                // recomposition: a no-op when already
                                // full-frame, so this cannot loop or
                                // hitch playback.
                                if (!session.isViewedWebViewVirtualHosted()) {
                                    restoreWebViewFullFrame(view)
                                }
                                // No onResume here: update runs on
                                // every recomposition, and poking
                                // Chromium that often can hitch
                                // playing media. Attach and the
                                // driving-handover effect below
                                // resume + repaint instead.
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // Agent cursor (Duy, 19/12/2026): a solid dot +
                    // ring at the agent touch point on the viewed
                    // tab, following motion updates. Drawn only,
                    // no pointer input, so it never blocks touches
                    // or covers the target. Hidden-tab taps are
                    // filtered out by tab id; nothing replays later.
                    agentTap?.takeIf {
                        !overlaysHiddenForScreenshot &&
                            it.tabId == activeTabId &&
                            System.currentTimeMillis() - it.atMs < 900
                    }?.let { tap ->
                        key(tap.seq) {
                            val progress = remember { Animatable(0f) }
                            val context = LocalContext.current
                            val reducedMotion = remember {
                                android.provider.Settings.Global.getFloat(
                                    context.contentResolver,
                                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                                    1f,
                                ) == 0f
                            }
                            LaunchedEffect(tap.seq) {
                                progress.animateTo(
                                    1f,
                                    tween(if (reducedMotion) 1 else 500),
                                )
                            }
                            if (progress.value < 1f) {
                                // Solid cursor (Duy, 19/12/2026): clear
                                // filled dot + ring following the touch
                                // point through motion; fades only at
                                // the very end after the last update.
                                val ringColor = MaterialTheme.colorScheme.primary
                                val fade = if (progress.value < 0.75f) 1f
                                    else 1f - (progress.value - 0.75f) / 0.25f
                                Canvas(Modifier.fillMaxSize()) {
                                    val centre = Offset(
                                        size.width * tap.x / 1000f,
                                        size.height * tap.y / 1000f,
                                    )
                                    drawCircle(
                                        color = ringColor.copy(alpha = 0.25f * fade),
                                        radius = 22.dp.toPx(),
                                        center = centre,
                                    )
                                    drawCircle(
                                        color = ringColor.copy(alpha = 0.95f * fade),
                                        radius = 16.dp.toPx(),
                                        center = centre,
                                        style = Stroke(width = 3.dp.toPx()),
                                    )
                                    drawCircle(
                                        color = ringColor.copy(alpha = fade),
                                        radius = 7.dp.toPx(),
                                        center = centre,
                                    )
                                    drawCircle(
                                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = fade),
                                        radius = 2.5.dp.toPx(),
                                        center = centre,
                                    )
                                }
                            }
                        }
                    }
                    // Touch lock while the agent drives (Duy,
                    // 12/12/2026): touching the page never takes
                    // over — only the Take over / Hand back buttons
                    // switch who drives. Taps are swallowed with a
                    // small hint so links are not hit by accident;
                    // drags are forwarded to the WebView so the user
                    // can scroll and watch. Not shown while picking,
                    // where taps go to the page's own picker.
                    if (TouchLockPolicy.shouldShow(agentDriving, selecting, viewedVirtualHosted)) {
                        Box(
                            Modifier.fillMaxSize().pointerInput(wv) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        val downTime = down.uptimeMillis
                                        val downPos = down.position
                                        var forwarding = false
                                        var pinch = false
                                        // Pointer ids are assigned in
                                        // arrival order and kept for
                                        // the whole gesture, so the
                                        // WebView sees one coherent
                                        // multi-touch stream.
                                        val pointerIds = mutableMapOf(down.id to 0)
                                        fun pointers(
                                            changes: List<androidx.compose.ui.input.pointer.PointerInputChange>,
                                        ): List<Pair<Int, Offset>> = changes.map { change ->
                                            val id = pointerIds.getOrPut(change.id) {
                                                pointerIds.size
                                            }
                                            id to change.position
                                        }
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            event.changes.forEach { it.consume() }
                                            val pressed = event.changes.filter { it.pressed }
                                            val lifted = event.changes.filter {
                                                it.previousPressed && !it.pressed
                                            }
                                            if (pressed.size > 1 || pinch) {
                                                // Pinch: forward the real
                                                // two-finger stream so the
                                                // user can zoom while
                                                // watching the agent drive.
                                                // A one-finger tap still
                                                // never reaches the page.
                                                if (!forwarding) {
                                                    forwarding = true
                                                    pinch = true
                                                    val first = pressed.first()
                                                    dispatchTouch(
                                                        wv, MotionEvent.ACTION_DOWN,
                                                        downTime, first.uptimeMillis,
                                                        first.position,
                                                    )
                                                    val second = pressed[1]
                                                    val all = pointers(pressed)
                                                    val index = all.indexOfFirst {
                                                        it.first == pointerIds[second.id]
                                                    }
                                                    dispatchTouchMulti(
                                                        wv,
                                                        MotionEvent.ACTION_POINTER_DOWN or
                                                            (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                                                        downTime, second.uptimeMillis, all,
                                                    )
                                                } else if (lifted.isNotEmpty()) {
                                                    val all = pointers(event.changes)
                                                    lifted.forEach { change ->
                                                        val index = all.indexOfFirst {
                                                            it.first == pointerIds[change.id]
                                                        }
                                                        if (pressed.isEmpty()) {
                                                            dispatchTouchMulti(
                                                                wv, MotionEvent.ACTION_UP,
                                                                downTime, change.uptimeMillis, all,
                                                            )
                                                        } else {
                                                            dispatchTouchMulti(
                                                                wv,
                                                                MotionEvent.ACTION_POINTER_UP or
                                                                    (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                                                                downTime, change.uptimeMillis, all,
                                                            )
                                                        }
                                                    }
                                                    if (pressed.size <= 1) pinch = false
                                                } else if (pressed.isNotEmpty()) {
                                                    dispatchTouchMulti(
                                                        wv, MotionEvent.ACTION_MOVE,
                                                        downTime,
                                                        pressed.first().uptimeMillis,
                                                        pointers(pressed),
                                                    )
                                                }
                                                if (pressed.isEmpty()) break
                                                continue
                                            }
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: pressed.firstOrNull()
                                                ?: break
                                            if (!forwarding &&
                                                (change.position - downPos).getDistance() >
                                                viewConfiguration.touchSlop
                                            ) {
                                                forwarding = true
                                                dispatchTouch(
                                                    wv, MotionEvent.ACTION_DOWN,
                                                    downTime, downTime, downPos,
                                                )
                                            }
                                            if (forwarding && change.pressed) {
                                                dispatchTouch(
                                                    wv, MotionEvent.ACTION_MOVE,
                                                    downTime, change.uptimeMillis, change.position,
                                                )
                                            }
                                            if (change.previousPressed && !change.pressed) {
                                                if (forwarding) {
                                                    dispatchTouch(
                                                        wv,
                                                        if (change.changedToUp()) {
                                                            MotionEvent.ACTION_UP
                                                        } else {
                                                            MotionEvent.ACTION_CANCEL
                                                        },
                                                        downTime, change.uptimeMillis, change.position,
                                                    )
                                                } else if (change.changedToUp()) {
                                                    showDriveHint()
                                                }
                                                break
                                            }
                                        }
                                    }
                                }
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
                            if (!overlaysHiddenForScreenshot && s != null && e != null) {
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
                    // New-tab start page over the (blank) WebView:
                    // search, bookmarks and recent pages.
                    // Not while loading: a foreground about:blank
                    // popup writing its own content must stay visible.
                    if ((currentUrl.isBlank() || currentUrl == "about:blank") &&
                        activeTab?.loading != true
                    ) {
                        var startQuery by rememberSaveable { mutableStateOf("") }
                        val startBookmarks = remember(libraryTick, bookmarkTick) {
                            session.store?.bookmarks().orEmpty()
                        }
                        val startHistory = remember(libraryTick) {
                            session.store?.history().orEmpty().take(8)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Column(
                                Modifier.fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    if (activeMode == TabMode.INCOGNITO) {
                                        "Incognito tab"
                                    } else {
                                        "New tab"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                if (activeMode == TabMode.INCOGNITO) {
                                    Text(
                                        "Pages you open here are not saved to history.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                OutlinedTextField(
                                    value = startQuery,
                                    onValueChange = { startQuery = it },
                                    singleLine = true,
                                    placeholder = {
                                        Text("Search with ${browserSettings.searchEngine.label} or enter a web address")
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Default.Search, contentDescription = null)
                                    },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(
                                        onGo = { goTo(startQuery) },
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (startBookmarks.isNotEmpty()) {
                                    Text(
                                        "Bookmarks",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        startBookmarks.take(12).forEach { bookmark ->
                                            AssistChip(
                                                onClick = { goTo(bookmark.url) },
                                                label = {
                                                    Text(
                                                        bookmark.title.ifBlank {
                                                            AddressInput.hostOf(bookmark.url)
                                                        },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        Icons.Default.Star,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                                if (startHistory.isNotEmpty()) {
                                    Text(
                                        "Recent pages",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    startHistory.forEach { entry ->
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable { goTo(entry.url) }
                                                .padding(vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                Icons.Default.History,
                                                contentDescription = null,
                                                modifier = Modifier.size(20.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    entry.title.ifBlank { entry.url },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Text(
                                                    AddressInput.hostOf(entry.url)
                                                        .ifBlank { entry.url },
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Opening the browser…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // Loading progress: a thin line over the top of the
                // page, never permanent chrome height.
                if (!overlaysHiddenForScreenshot && activeTab?.loading == true) {
                    val progress = activeTab.progress
                    if (progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(3.dp)
                                .align(Alignment.TopCenter),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(3.dp)
                                .align(Alignment.TopCenter),
                        )
                    }
                }
                // Bottom snackbar for downloads and background tabs:
                // its own channel at the bottom with a real action,
                // never competing with agent speech in the top
                // safezone (Chrome/Firefox convention).
                if (!overlaysHiddenForScreenshot) {
                    notice?.let { currentNotice ->
                        Surface(
                            color = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shape = MaterialTheme.shapes.medium,
                            shadowElevation = 6.dp,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(start = 12.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    currentNotice.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                        .padding(vertical = 10.dp),
                                )
                                currentNotice.actionLabel?.let { label ->
                                    TextButton(onClick = {
                                        when {
                                            currentNotice.tabId != null ->
                                                scope.launch {
                                                    session.switchTabByUser(
                                                        currentNotice.tabId,
                                                    )
                                                }
                                            label == "Open" &&
                                                currentNotice.downloadId != null ->
                                                downloads.firstOrNull {
                                                    it.id == currentNotice.downloadId
                                                }?.let { openDownload(context, it) }
                                            else -> showDownloadsSheet = true
                                        }
                                        session.clearNotice()
                                    }) { Text(label) }
                                }
                                IconButton(onClick = { session.clearNotice() }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Dismiss",
                                    )
                                }
                            }
                        }
                    }
                }
                // Popup ask card (Soul-style): page loads in a
                // background tab, + foregrounds it once laid
                // out, x ignores it and closes that tab.
                if (!overlaysHiddenForScreenshot) {
                    popupBlockedCard?.let { card ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.large,
                            shadowElevation = 8.dp,
                            modifier = Modifier.align(Alignment.BottomCenter)
                                .padding(
                                    horizontal = 12.dp,
                                    vertical = if (notice != null) 76.dp else 12.dp,
                                )
                                .fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Default.Block,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        if (card.tabId != null) {
                                            "Open in new tab?"
                                        } else {
                                            "Popup blocked"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { session.ignorePopupCard() },
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Ignore",
                                        )
                                    }
                                }
                                HorizontalDivider()
                                Row(
                                    Modifier.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.size(40.dp).background(
                                            MaterialTheme.colorScheme.surfaceContainerHigh,
                                            CircleShape,
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            card.host.firstOrNull()
                                                ?.uppercase() ?: "?",
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            card.host.ifBlank { "This site" },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (card.loading) {
                                            Text(
                                                if (card.waitingForeground) {
                                                    "Loading… opens when ready"
                                                } else {
                                                    "Loading in background…"
                                                },
                                                style = MaterialTheme
                                                    .typography.bodySmall,
                                                color = MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { session.openPopupCard() },
                                        enabled = card.tabId != null ||
                                            card.url.isNotBlank(),
                                    ) {
                                        Icon(
                                            Icons.Default.Add,
                                            contentDescription = "Open in foreground",
                                        )
                                    }
                                    Box {
                                        var showPopupGearMenu by remember(
                                            card.at, card.sourceHost,
                                        ) { mutableStateOf(false) }
                                        IconButton(
                                            onClick = {
                                                showPopupGearMenu = true
                                            },
                                        ) {
                                            Icon(
                                                Icons.Default.Settings,
                                                contentDescription =
                                                    "Pop-up settings",
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = showPopupGearMenu,
                                            onDismissRequest = {
                                                showPopupGearMenu = false
                                            },
                                        ) {
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            "Always allow " +
                                                                "pop-ups from " +
                                                                "this site",
                                                        )
                                                        Text(
                                                            card.sourceHost
                                                                .ifBlank {
                                                                    card.host
                                                                },
                                                            style = MaterialTheme
                                                                .typography
                                                                .bodySmall,
                                                            color = MaterialTheme
                                                                .colorScheme
                                                                .onSurfaceVariant,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    showPopupGearMenu = false
                                                    session
                                                        .alwaysAllowPopupsFromCard()
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Address suggestions while editing: an overlay over
                // the page (mockup v3), tap outside to cancel.
                // Current page first, then a search line, then
                // history / bookmarks / open tabs matching the draft.
                if (editingAddress && !overlaysHiddenForScreenshot) {
                    Box(
                        Modifier.fillMaxSize()
                            .background(
                                MaterialTheme.colorScheme.scrim
                                    .copy(alpha = 0.25f),
                            )
                            .clickable(
                                interactionSource = remember {
                                    MutableInteractionSource()
                                },
                                indication = null,
                            ) {
                                editingAddress = false
                                keyboard?.hide()
                            },
                    )
                    val draft = addressDraft.text.trim()
                    val suggestions = remember(draft, tabs, libraryTick) {
                        if (draft.isBlank()) {
                            emptyList()
                        } else {
                            val store = session.store
                            val fromHistory = store?.searchHistory(draft)
                                .orEmpty()
                                .map {
                                    AddressSuggestion(
                                        it.title.ifBlank { it.url },
                                        it.url, "History",
                                    )
                                }
                            val fromBookmarks = store?.bookmarks().orEmpty()
                                .filter {
                                    it.title.contains(
                                        draft, ignoreCase = true,
                                    ) || it.url.contains(
                                        draft, ignoreCase = true,
                                    )
                                }
                                .map {
                                    AddressSuggestion(
                                        it.title.ifBlank { it.url },
                                        it.url, "Bookmark",
                                    )
                                }
                            val fromTabs = tabs
                                .filter {
                                    it.url.isNotBlank() && (
                                        it.title.contains(
                                            draft, ignoreCase = true,
                                        ) || it.url.contains(
                                            draft, ignoreCase = true,
                                        )
                                        )
                                }
                                .map {
                                    AddressSuggestion(it.name, it.url, "Open tab")
                                }
                            (fromBookmarks + fromHistory + fromTabs)
                                .distinctBy { it.url }
                                .filter { it.url != currentUrl }
                                .take(6)
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth()
                            .align(Alignment.TopCenter),
                    ) {
                        Column(
                            Modifier.fillMaxWidth()
                                .heightIn(max = 340.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            // Soul-style: copied text (paste + enter)
                            // and saved / frequent sites.
                            val copied = remember(editingAddress) {
                                runCatching { clipboard.getText()?.text }
                                    .getOrNull()?.trim()
                                    ?.takeIf { it.isNotBlank() }
                            }
                            var copiedRevealed by remember(editingAddress) {
                                mutableStateOf(false)
                            }
                            if (copied != null) {
                                // Soul-style: the whole row is the
                                // paste + enter target; only the eye
                                // is its own button (show/hide).
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { goTo(copied) }
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        if (copiedRevealed) copied else "Copied text",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(
                                        onClick = { copiedRevealed = !copiedRevealed },
                                    ) {
                                        Icon(
                                            if (copiedRevealed) {
                                                Icons.Default.VisibilityOff
                                            } else {
                                                Icons.Default.Visibility
                                            },
                                            contentDescription = if (copiedRevealed) {
                                                "Hide copied text"
                                            } else {
                                                "Show copied text"
                                            },
                                        )
                                    }
                                    Icon(
                                        Icons.Default.NorthWest,
                                        contentDescription = "Paste and go",
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                HorizontalDivider()
                            }
                            val frequentSites = remember(libraryTick) {
                                val store = session.store
                                val saved = store?.bookmarks().orEmpty()
                                    .map { it.title.ifBlank { it.url } to it.url }
                                val frequent = store?.history().orEmpty()
                                    .groupBy { AddressInput.hostOf(it.url) }
                                    .filterKeys { it.isNotBlank() }
                                    .entries.sortedByDescending { it.value.size }
                                    .map { (_, entries) ->
                                        val first = entries.first()
                                        first.title.ifBlank { first.url } to first.url
                                    }
                                (saved + frequent)
                                    .distinctBy { AddressInput.hostOf(it.second) }
                                    .take(8)
                            }
                            if (frequentSites.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    frequentSites.forEach { (label, url) ->
                                        Column(
                                            Modifier.width(64.dp)
                                                .clickable { goTo(url) },
                                            horizontalAlignment =
                                                Alignment.CenterHorizontally,
                                        ) {
                                            Box(
                                                Modifier.size(48.dp).background(
                                                    MaterialTheme.colorScheme
                                                        .surfaceContainerHigh,
                                                    CircleShape,
                                                ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    label.trim().firstOrNull()
                                                        ?.uppercase() ?: "?",
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                label,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                                HorizontalDivider()
                            }
                            if (currentUrl.isNotBlank() &&
                                currentUrl != "about:blank"
                            ) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable {
                                            editingAddress = false
                                            keyboard?.hide()
                                        }
                                        .padding(
                                            horizontal = 16.dp,
                                            vertical = 10.dp,
                                        ),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Default.OpenInBrowser,
                                        contentDescription = "Current page",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            currentTitle ?: currentUrl,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography
                                                .bodyMedium,
                                        )
                                        Text(
                                            currentUrl,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography
                                                .bodySmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    }
                                }
                                HorizontalDivider()
                            }
                            if (draft.isNotBlank() && draft != currentUrl) {
                                // B07: both readings of the draft are
                                // offered — Search and Open <address> —
                                // with the likely one first (node.js
                                // searches by default, but can be opened).
                                val openUrl = AddressInput.forcedAddressUrl(draft)
                                val likelyAddress = AddressInput.isLikelyAddress(draft) ||
                                    draft.startsWith("http://", true) ||
                                    draft.startsWith("https://", true)
                                val actions = buildList {
                                    if (openUrl != null && likelyAddress) add(true)
                                    add(false)
                                    if (openUrl != null && !likelyAddress) add(true)
                                }
                                actions.forEach { isOpen ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                if (isOpen && openUrl != null) {
                                                    goTo(openUrl)
                                                } else {
                                                    goTo(
                                                        browserSettings.searchEngine
                                                            .searchUrl(draft),
                                                    )
                                                }
                                            }
                                            .padding(
                                                horizontal = 16.dp,
                                                vertical = 12.dp,
                                            ),
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            if (isOpen) {
                                                Icons.Default.OpenInBrowser
                                            } else {
                                                Icons.Default.Search
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            if (isOpen) {
                                                "Open $draft"
                                            } else {
                                                "Search for \u201c$draft\u201d"
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography
                                                .bodyMedium,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                            suggestions.forEach { suggestion ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { goTo(suggestion.url) }
                                        .padding(
                                            horizontal = 16.dp,
                                            vertical = 10.dp,
                                        ),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        when (suggestion.kind) {
                                            "Bookmark" -> Icons.Default.Star
                                            "Open tab" ->
                                                Icons.Default.OpenInBrowser
                                            else -> Icons.Default.History
                                        },
                                        contentDescription = suggestion.kind,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            suggestion.title,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography
                                                .bodyMedium,
                                        )
                                        Text(
                                            suggestion.url,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography
                                                .bodySmall,
                                            color = MaterialTheme.colorScheme
                                                .onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                // Main's reply card floats
                // above the bottom row instead of pushing the page
                // (re-layout v3).
                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Motion recorder Stop pill (Duy, 17/12/2026):
                    // floats over the page, gesture live, and
                    // blocks nothing but its own small area. Hidden
                    // during a screenshot capture like every overlay.
                    motionRecording?.takeIf { !overlaysHiddenForScreenshot }
                        ?.let { recording ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(24.dp),
                                shadowElevation = 4.dp,
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Row(
                                    Modifier.padding(
                                        start = 14.dp, end = 6.dp,
                                        top = 4.dp, bottom = 4.dp,
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Box(
                                        Modifier.size(10.dp).background(
                                            MaterialTheme.colorScheme.error,
                                            CircleShape,
                                        ),
                                    )
                                    Text(
                                        recording.profile?.let {
                                            "Recording · ${it.effectiveSegments().size} segment(s) captured"
                                        } ?: "Recording · do the whole manipulation",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Button(onClick = {
                                        pendingRecording =
                                            session.stopMotionRecording()
                                    }) {
                                        Icon(
                                            Icons.Default.Stop,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("Stop")
                                    }
                                }
                            }
                        }
                }
            }

            // Bottom bar (re-layout v5, Duy 13/12/2026): five
            // equal thumb zones, icon centred in each zone —
            // Previous | Next | Brief | Back to Chat | hamburger
            // (AI-features menu). Corner icons are not flush to
            // the edge. Normal surface in every tab mode.
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(onClick = { goBack() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous page",
                                modifier = Modifier.size(26.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                                    .copy(
                                        alpha = if (activeTab?.canGoBack == true) {
                                            1f
                                        } else {
                                            0.35f
                                        },
                                    ),
                            )
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(onClick = { goForward() }) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next page",
                                modifier = Modifier.size(26.dp),
                                tint = MaterialTheme.colorScheme.onSurface
                                    .copy(
                                        alpha = if (activeTab?.canGoForward == true) {
                                            1f
                                        } else {
                                            0.35f
                                        },
                                    ),
                            )
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(width = 52.dp, height = 36.dp)
                                .clickable { showBriefSheet = true },
                        ) {
                            Box(
                                Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.EditNote,
                                    contentDescription = "Brief for Main",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        IconButton(onClick = onOpenChat) {
                            Icon(
                                Icons.Outlined.ChatBubbleOutline,
                                contentDescription = "Back to chat",
                                modifier = Modifier.size(24.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box {
                            IconButton(onClick = { showFabSheet = true }) {
                                Icon(
                                    Icons.Default.Menu,
                                    contentDescription = "AI features",
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            if (agentDriving) {
                                Box(
                                    Modifier.size(10.dp)
                                        .align(Alignment.TopEnd)
                                        .background(
                                            TovColors.StatusAvailable,
                                            CircleShape,
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- AI features sheet (bottom hamburger) ----------
    // AI-only actions; basic-browser items live in the overflow
    // sheet, tab mode in the top-bar mode dropdown (re-layout v5).
    if (showFabSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFabSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding().imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "AI features",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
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
                            // Let the sheet leave the composited frame
                            // before PixelCopy captures the page region.
                            delay(400)
                            val bytes = runCatching { session.screenshotForUser() }.getOrElse { e ->
                                toast(context, e.message ?: "Could not take a picture of the page.")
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
                                tabIdentity = BrowserUiText.briefTabIdentity(
                                    currentTitle, currentUrl, activeMode,
                                ),
                            )
                            briefInput = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Screenshot to Main", modifier = Modifier.fillMaxWidth()) }
                TextButton(
                    onClick = {
                        showFabSheet = false
                        // Capturing a region is a brief to Main, not
                        // driving, so it never takes over
                        // (Duy, 12/12/2026).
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
                            val pageText = runCatching { session.pageTextForUser() }
                                .getOrElse { e ->
                                    toast(context, e.message ?: "Could not read this page.")
                                    ""
                                }.take(2000)
                            val preview = buildString {
                                if (currentTitle != null) append(currentTitle).append("\n")
                                if (pageText.isNotBlank()) append(pageText)
                            }.ifBlank { currentUrl }
                            briefTarget = BriefTarget(
                                        preview = preview, imagePath = null, url = currentUrl,
                                        tabIdentity = BrowserUiText.briefTabIdentity(currentTitle, currentUrl, activeMode),
                                    )
                            briefInput = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Brief for Main", modifier = Modifier.fillMaxWidth()) }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Brief sheet (bottom Brief button) ----------
    // One input + Send, same send-to-Main path as the old inline
    // Message Main box. The draft survives dismissing the sheet
    // (messageText is saveable screen state); sending clears it.
    if (showBriefSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBriefSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    placeholder = {
                        Text("Tell Main what to do with this page")
                    },
                    minLines = 3,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = {
                        sendMessage(messageText)
                        messageText = ""
                        showBriefSheet = false
                        keyboard?.hide()
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 16.dp),
                ) {
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            sendMessage(messageText)
                            messageText = ""
                            showBriefSheet = false
                            keyboard?.hide()
                        },
                        enabled = messageText.isNotBlank(),
                    ) { Text("Send") }
                }
            }
        }
    }

    // ---------- Overflow sheet (top-bar three dots) ----------
    // Basic-browser menu, Chrome-style: round icon row on top
    // (back / forward / bookmark / downloads / reload), then rows.
    if (showOverflowSheet) {
        ModalBottomSheet(
            onDismissRequest = { showOverflowSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding().imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = {
                                showOverflowSheet = false
                                goBack()
                            },
                            enabled = activeTab?.canGoBack == true,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Previous page",
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = {
                                showOverflowSheet = false
                                goForward()
                            },
                            enabled = activeTab?.canGoForward == true,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Next page",
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = {
                                val store = session.store
                                if (store != null && currentUrl.isNotBlank()) {
                                    if (isBookmarked) {
                                        store.removeBookmark(currentUrl)
                                        toast(context, "Bookmark removed")
                                    } else {
                                        store.addBookmark(
                                            currentUrl,
                                            currentTitle ?: currentUrl,
                                        )
                                        toast(context, "Bookmarked")
                                    }
                                    bookmarkTick++
                                    libraryTick++
                                }
                                showOverflowSheet = false
                            },
                            enabled = currentUrl.isNotBlank() &&
                                currentUrl != "about:blank",
                        ) {
                            Icon(
                                if (isBookmarked) {
                                    Icons.Default.Star
                                } else {
                                    Icons.Default.BookmarkBorder
                                },
                                contentDescription = if (isBookmarked) {
                                    "Remove bookmark"
                                } else {
                                    "Bookmark this page"
                                },
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = {
                                showOverflowSheet = false
                                showDownloadsSheet = true
                            },
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = "Downloads",
                            )
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(48.dp),
                    ) {
                        IconButton(
                            onClick = {
                                showOverflowSheet = false
                                reloadOrStop()
                            },
                        ) {
                            if (activeTab?.loading == true) {
                                Icon(
                                    Icons.Default.Stop,
                                    contentDescription = "Stop loading",
                                )
                            } else {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Reload",
                                )
                            }
                        }
                    }
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        scope.launch { session.openUserTab(TabMode.USER) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("New tab", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        scope.launch { session.openUserTab(TabMode.INCOGNITO) }
                    },
                    enabled = session.incognitoSupported,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_incognito),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("New incognito tab", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        shareLink(context, currentUrl, currentTitle)
                    },
                    enabled = currentUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Share link", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(currentUrl))
                        toast(context, "Link copied")
                        showOverflowSheet = false
                    },
                    enabled = currentUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Copy link", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        openExternally(context, currentUrl)
                    },
                    enabled = currentUrl.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Default.OpenInBrowser,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Open in other browser", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        showFindBar = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Find in page", modifier = Modifier.weight(1f))
                }
                // Record script = record motion (Duy, 17/12/2026 evening):
                // immediately above
                // Desktop site. While recording it stops instead,
                // same as the floating pill.
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        if (motionRecording != null) {
                            pendingRecording = session.stopMotionRecording()
                        } else {
                            session.startMotionRecording()?.let { cause ->
                                toast(context, cause)
                            } ?: toast(
                                context,
                                "Recording. Do the whole manipulation, then tap Stop.",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        Modifier.size(20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(12.dp).background(
                                MaterialTheme.colorScheme.error,
                                CircleShape,
                            ),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (motionRecording != null) {
                                "Stop recording"
                            } else {
                                "Record script"
                            },
                        )
                        Text(
                            if (motionRecording != null) {
                                motionRecording?.profile?.let {
                                    "${it.effectiveSegments().size} segment(s) captured — tap to stop"
                                } ?: "Do the whole manipulation, then tap to stop"
                            } else {
                                "Record the whole manipulation; it replays exactly"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.DesktopWindows,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Desktop site")
                        Text(
                            "Overrides the user agent setting while on",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = activeTab?.desktopSite == true,
                        onCheckedChange = { enabled ->
                            val tabId = activeTab?.id ?: return@Switch
                            scope.launch { session.setDesktopSite(tabId, enabled) }
                        },
                    )
                }
                val adBlockHost = AddressInput.hostOf(currentUrl)
                if (adBlockHost.isNotBlank()) {
                    val siteAllowlisted = remember(adBlockHost, adBlockTick) {
                        session.isAdBlockAllowlisted(adBlockHost)
                    }
                    val blockedCount = remember(adBlockHost, adBlockTick) {
                        session.blockedCountOnActivePage()
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Block,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Block ads on this site")
                            Text(
                                when {
                                    siteAllowlisted -> "Off for $adBlockHost"
                                    blockedCount > 0 ->
                                        "$blockedCount blocked on this page"
                                    else -> "On for $adBlockHost"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = !siteAllowlisted,
                            onCheckedChange = { enabled ->
                                session.setAdBlockAllowlisted(adBlockHost, !enabled)
                                adBlockTick++
                                showOverflowSheet = false
                                reloadOrStop()
                            },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        showHistorySheet = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("History", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        showBookmarksSheet = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Bookmarks", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        showDownloadsSheet = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Downloads", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        val log = session.pageLogText()
                        if (log.isBlank()) {
                            toast(context, "No page log yet — turn on Browser log in Browser settings to record it")
                        } else {
                            clipboard.setText(AnnotatedString(log))
                            toast(context, "Page log copied")
                        }
                        showOverflowSheet = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Copy page log", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        val log = session.pageLogText()
                        if (log.isBlank()) {
                            toast(context, "No page log yet — turn on Browser log in Browser settings to record it")
                        } else {
                            exportPageLog(context, log)
                        }
                        showOverflowSheet = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Export page log", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        browserSettings = session.browserSettings()
                        showBrowserSettings = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Browser settings", modifier = Modifier.weight(1f))
                }
                TextButton(
                    onClick = {
                        showOverflowSheet = false
                        showClearDataDialog = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Clear browsing data", modifier = Modifier.weight(1f))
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
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Tabs", style = MaterialTheme.typography.titleMedium)
                tabs.forEach { tab ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            showTabsSheet = false
                            scope.launch { session.switchTabByUser(tab.id) }
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ModeIcon(
                            tab.mode,
                            contentDescription = modeLabel(tab.mode),
                            modifier = Modifier.size(20.dp),
                            tint = if (tab.isActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tab.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (tab.isActive) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                            )
                            Text(
                                AddressInput.hostOf(tab.url).ifBlank {
                                    if (tab.mode == TabMode.INCOGNITO) {
                                        "Incognito"
                                    } else {
                                        "New tab"
                                    }
                                } + if (tab.discarded) {
                                    " · Paused to save memory"
                                } else {
                                    ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (tab.loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            onClick = {
                                scope.launch { session.closeTabByUser(tab.id) }
                                libraryTick++
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close tab")
                        }
                    }
                }
                if (session.hasClosedTab()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Tab closed",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch { session.reopenClosedTab() }
                                libraryTick++
                            }) { Text("Undo") }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            showTabsSheet = false
                            scope.launch { session.openUserTab(TabMode.USER) }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New tab")
                    }
                    OutlinedButton(
                        onClick = {
                            showTabsSheet = false
                            scope.launch { session.openUserTab(TabMode.INCOGNITO) }
                        },
                        enabled = session.incognitoSupported,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_incognito),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Incognito", maxLines = 1)
                    }
                }
                if (!session.incognitoSupported) {
                    Text(
                        "Incognito tabs are not available on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (session.hasClosedTab()) {
                    TextButton(
                        onClick = {
                            showTabsSheet = false
                            scope.launch { session.reopenClosedTab() }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Reopen closed tab", modifier = Modifier.fillMaxWidth()) }
                }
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
                        val text = BrowserUiText.briefMessage(
                            briefInput, target.preview, target.url, target.tabIdentity,
                            fullContent = target.fullContent,
                        )
                        val imagePaths = target.imagePath?.let { listOf(it) } ?: emptyList()
                        briefTarget = null
                        selecting = false
                        clearSelection()
                        scope.launch {
                            val cid = sendToMain(container, resolvedCid, text, imagePaths)
                            if (cid != null) {
                                resolvedCid = cid
                                lastSentAt = System.currentTimeMillis()
                            }
                        }
                    }) { Text("Send to Main") }
                }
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

    // ---------- Hand back popup (Duy, 14/12/2026): pressing Hand
    // back always opens this. Empty note hands back silently; a
    // note is sent to Main with the handback (this replaces the old
    // separate "Can't solve" button). Cancel keeps the user driving.
    if (showHandback) {
        AlertDialog(
            onDismissRequest = { showHandback = false },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Hand back to the agent?")
                    OutlinedTextField(
                        value = handbackNote,
                        onValueChange = { handbackNote = it },
                        placeholder = {
                            Text("Add a note for Main (optional) — for example, what got in the way")
                        },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val note = handbackNote.trim()
                    showHandback = false
                    handbackNote = ""
                    scope.launch {
                        handbackState = session.handBack()
                        if (note.isNotEmpty()) {
                            val cid = sendToMain(
                                container,
                                resolvedCid,
                                "Handing the browser back to the agent " +
                                    "from this page ($currentUrl): $note",
                            )
                            if (cid != null) {
                                resolvedCid = cid
                                lastSentAt = System.currentTimeMillis()
                            }
                        }
                    }
                }) { Text("Hand back") }
            },
            dismissButton = {
                TextButton(onClick = { showHandback = false }) { Text("Cancel") }
            },
        )
    }

    // ---------- History sheet ----------
    if (showHistorySheet) {
        var historyQuery by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding().imePadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "History",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        session.store?.clearHistory(0)
                        libraryTick++
                    }) { Text("Clear all") }
                }
                OutlinedTextField(
                    value = historyQuery,
                    onValueChange = { historyQuery = it },
                    singleLine = true,
                    placeholder = { Text("Search history") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
                val entries = remember(historyQuery, libraryTick) {
                    val store = session.store
                    if (historyQuery.isBlank()) {
                        store?.history().orEmpty()
                    } else {
                        store?.searchHistory(historyQuery).orEmpty()
                    }
                }
                if (entries.isEmpty()) {
                    Text(
                        "No pages here yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    entries.forEach { entry ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    showHistorySheet = false
                                    goTo(entry.url)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.title.ifBlank { entry.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    entry.url,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    session.store?.deleteHistory(entry.url, entry.visitedAt)
                                    libraryTick++
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Remove from history",
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Bookmarks sheet ----------
    if (showBookmarksSheet) {
        var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
        ModalBottomSheet(
            onDismissRequest = { showBookmarksSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("Bookmarks", style = MaterialTheme.typography.titleMedium)
                val bookmarks = remember(libraryTick, bookmarkTick) {
                    session.store?.bookmarks().orEmpty()
                }
                if (bookmarks.isEmpty()) {
                    Text(
                        "No bookmarks yet. Use \"Bookmark this page\" to save one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    bookmarks.forEach { bookmark ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    showBookmarksSheet = false
                                    goTo(bookmark.url)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    bookmark.title.ifBlank { bookmark.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    AddressInput.hostOf(bookmark.url).ifBlank { bookmark.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { renameTarget = bookmark.url to bookmark.title },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename bookmark")
                            }
                            IconButton(
                                onClick = {
                                    session.store?.removeBookmark(bookmark.url)
                                    bookmarkTick++
                                    libraryTick++
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete bookmark")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        renameTarget?.let { (url, oldTitle) ->
            var newTitle by remember(url) { mutableStateOf(oldTitle) }
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text("Rename bookmark") },
                text = {
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        singleLine = true,
                        label = { Text("Name") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        session.store?.renameBookmark(url, newTitle.trim())
                        renameTarget = null
                        libraryTick++
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
                },
            )
        }
    }

    // ---------- Soul-style download sheet ----------
    downloadPrompt?.let { req ->
        var promptName by remember(req) { mutableStateOf(req.fileName) }
        val selectedFolder = promptFolder ?: req.defaultFolder
        ModalBottomSheet(
            onDismissRequest = {
                promptFolder = null
                session.resolveDownloadPrompt(null)
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Name",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (req.totalBytes > 0) {
                        Text(
                            com.example.byokchat.browser.DownloadPresentation
                                .sizeText(req.totalBytes),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedTextField(
                    value = promptName,
                    onValueChange = { promptName = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { chooseDownloadFolder(forAsk = false) }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Download location",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(selectedFolder.displayPath)
                    }
                    IconButton(onClick = { chooseDownloadFolder(forAsk = false) }) {
                        Icon(Icons.Default.Folder, contentDescription = "Choose folder")
                    }
                    IconButton(onClick = {
                        toast(context, "Saved to ${selectedFolder.displayPath}")
                    }) {
                        Icon(Icons.Default.Info, contentDescription = "Location info")
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth()) {
                    TextButton(
                        onClick = {
                            val choice = com.example.byokchat.browser
                                .DownloadPromptChoice(
                                    promptName.ifBlank { req.fileName },
                                    selectedFolder,
                                )
                            promptFolder = null
                            session.resolveDownloadPrompt(choice)
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Download") }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    // ---------- Downloads sheet ----------
    if (showDownloadsSheet) {
        val currentFolder = remember(libraryTick, downloadFolderTick) {
            session.downloadFolder()
        }
        DownloadsSheet(
            downloads = downloads,
            progress = downloadProgress,
            folderLabel = currentFolder?.label,
            onDismiss = { showDownloadsSheet = false },
            onChooseFolder = { chooseDownloadFolder(forAsk = false) },
            onUseDeviceDownloads = { useDeviceDownloads(forAsk = false) },
            onCancel = { entry ->
                if (!session.cancelDownload(entry.id)) {
                    toast(context, "That download is no longer running.")
                }
            },
            onRetry = { entry ->
                if (!session.retryDownload(entry.id)) {
                    toast(
                        context,
                        "This download cannot be retried here. " +
                            "Download it again from the page.",
                    )
                }
            },
            onRemove = { entry ->
                if (session.removeDownloadRecord(entry.id)) {
                    toast(context, "Removed from the list. The file stays on your device.")
                }
            },
            onClearFinished = {
                session.clearFinishedDownloads()
                toast(context, "Finished downloads cleared. The files stay on your device.")
            },
        )
    }

    if (showBrowserLogSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBrowserLogSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            ) {
                Text("Browser log", style = MaterialTheme.typography.titleMedium)
                val logText = session.browserLogText()
                Text(
                    if (logText.isBlank()) "No browser log yet. Turn Browser log on, then tap a page."
                    else logText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                )
            }
        }
    }

    if (showTypingLogSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTypingLogSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
            ) {
                Text("Typing log", style = MaterialTheme.typography.titleMedium)
                val logText = TypingLog.text(context)
                Text(
                    if (logText.isBlank()) {
                        "No typing log yet. Turn Typing log on, then " +
                            "write messages in chat as usual."
                    } else {
                        logText
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                )
            }
        }
    }
    // ---------- Saved scripts sheet (from Browser settings) ----------
    if (showUserScriptsSheet) {
        session.store?.let { store ->
            UserScriptsSheet(
                store = store,
                onDismiss = {
                    showUserScriptsSheet = false
                    // Auto-run switches, edits and deletions in
                    // the sheet take effect from the next load;
                    // runs living on open pages whose script was
                    // switched off stop now.
                    session.refreshAutoRunScripts(stopCurrentRuns = true)
                },
            )
        }
    }

    // ---------- Recorded motion review sheet ----------
    // Stop lands here: the captured gesture in plain words, then the
    // same form as a hand-written entry — name, description, scope
    // and the editable motion profile — saved tagged "motion".
    // Cancel or swipe away discards; nothing saves until Save.
    pendingRecording?.let { recording ->
        val store = session.store
        if (store == null) {
            LaunchedEffect(recording) {
                toast(context, "Saved scripts are not available here, so the recording was discarded.")
                pendingRecording = null
            }
        } else {
            ModalBottomSheet(
                onDismissRequest = {
                    pendingRecording = null
                    toast(context, "Recording discarded.")
                },
                sheetState = rememberModalBottomSheetState(
                    skipPartiallyExpanded = true,
                ),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .navigationBarsPadding().imePadding()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val profile = recording.profile
                    if (profile == null) {
                        Text(
                            "Nothing was captured. Cancel and record " +
                                "again: do the whole manipulation on " +
                                "the page, then tap Stop.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { pendingRecording = null }) {
                            Text("Cancel")
                        }
                    } else {
                        Text(
                            "Captured ${profile.effectiveSegments().size} touch " +
                                "segment(s), ${profile.durationMs} ms. It replays " +
                                "exactly as recorded; the agent only chooses " +
                                "the start coordinate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val host = AddressInput.hostOf(recording.startUrl)
                            .removePrefix("www.")
                        val initial = remember(recording) {
                            UserScript(
                                id = "",
                                name = MotionScripts.uniqueName(
                                    MotionScripts.suggestedName(profile, host),
                                    store.list().map { it.name },
                                ),
                                description =
                                    MotionScripts.suggestedDescription(profile),
                                code = MotionScripts.encode(profile),
                                params = MotionScripts.defaultParams(profile.gesture),
                                sites = UserScripts.normalizeSites(listOf(host)),
                                enabled = true,
                                kind = MotionScripts.KIND_MOTION,
                            )
                        }
                        key("motion-${recording.startedAtMs}") {
                            UserScriptForm(
                                title = "Save recorded motion",
                                saveLabel = "Save",
                                fullScreen = false,
                                initial = initial,
                                onCancel = {
                                    pendingRecording = null
                                    toast(context, "Recording discarded.")
                                },
                                onSave = { draft, enabled, _, _ ->
                                    val (script, cause) =
                                        UserScripts.buildManualScript(
                                            draft = draft,
                                            existingNames =
                                                store.list().map { it.name },
                                            enabled = enabled,
                                            id = UUID.randomUUID().toString(),
                                            createdAt = System.currentTimeMillis(),
                                        )
                                    if (script == null) {
                                        cause
                                    } else {
                                        store.upsert(script)
                                        pendingRecording = null
                                        libraryTick++
                                        toast(
                                            context,
                                            "Saved motion \"${script.name}\". " +
                                                "The agent can run it on " +
                                                "${script.scopeSummary()}.",
                                        )
                                        null
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }

    // ---------- Clear browsing data dialog ----------
    if (showClearDataDialog) {
        var clearHistory by remember { mutableStateOf(true) }
        var clearCookies by remember { mutableStateOf(false) }
        var clearCache by remember { mutableStateOf(false) }
        var clearPermissions by remember { mutableStateOf(false) }
        var clearDownloads by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showClearDataDialog = false },
            title = { Text("Clear browsing data") },
            text = {
                Column {
                    Row(
                        Modifier.fillMaxWidth().clickable { clearHistory = !clearHistory },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = clearHistory, onCheckedChange = { clearHistory = it })
                        Text("History")
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { clearCookies = !clearCookies },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = clearCookies, onCheckedChange = { clearCookies = it })
                        Text("Cookies and site data")
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { clearCache = !clearCache },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = clearCache, onCheckedChange = { clearCache = it })
                        Text("Saved page files (cache)")
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { clearPermissions = !clearPermissions },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = clearPermissions,
                            onCheckedChange = { clearPermissions = it },
                        )
                        Text("Site permissions")
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { clearDownloads = !clearDownloads },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = clearDownloads,
                            onCheckedChange = { clearDownloads = it },
                        )
                        Text("Downloads list")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        session.clearBrowsingData(
                            history = clearHistory,
                            cookiesAndSiteData = clearCookies,
                            cache = clearCache,
                            sitePermissions = clearPermissions,
                            downloadsList = clearDownloads,
                        )
                        libraryTick++
                        bookmarkTick++
                        showClearDataDialog = false
                        toast(context, "Browsing data cleared")
                    },
                    enabled = clearHistory || clearCookies || clearCache ||
                        clearPermissions || clearDownloads,
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDataDialog = false }) { Text("Cancel") }
            },
        )
    }

    // ---------- Long-press link / image menu ----------
    longPressLink?.let { target ->
        val link = target.linkUrl
        val image = target.imageUrl
        ModalBottomSheet(
            onDismissRequest = { longPressLink = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                    .navigationBarsPadding().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    listOfNotNull(link, image).distinct().joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                // A new tab keeps this tab's mode: a link from a
                // With AI tab opens With AI, from incognito stays
                // incognito (origin-persistent ownership).
                val actions = LongPressMenu.actions(
                    target,
                    allowBookmark = activeMode != TabMode.INCOGNITO,
                )
                actions.forEachIndexed { index, action ->
                    if (action == LongPressAction.OPEN_IMAGE && index > 0) {
                        HorizontalDivider()
                    }
                    TextButton(
                        onClick = {
                            longPressLink = null
                            when (action) {
                                LongPressAction.OPEN_LINK -> link?.let { goTo(it) }
                                LongPressAction.OPEN_LINK_NEW_TAB -> link?.let {
                                    scope.launch { session.openUserTab(activeMode, it) }
                                }
                                LongPressAction.DOWNLOAD_LINK ->
                                    link?.let { session.downloadFromLongPress(it) }
                                LongPressAction.BOOKMARK_LINK -> link?.let {
                                    session.store?.addBookmark(
                                        it,
                                        target.linkText.ifBlank { AddressInput.hostOf(it) },
                                    )
                                    bookmarkTick++
                                    toast(context, "Bookmark saved")
                                }
                                LongPressAction.COPY_LINK_ADDRESS -> link?.let {
                                    clipboard.setText(AnnotatedString(it))
                                    toast(context, "Link copied")
                                }
                                LongPressAction.COPY_LINK_TEXT -> {
                                    clipboard.setText(AnnotatedString(target.linkText))
                                    toast(context, "Link text copied")
                                }
                                LongPressAction.SHARE_LINK -> link?.let {
                                    shareLink(context, it, target.linkText.ifBlank { null })
                                }
                                LongPressAction.OPEN_IMAGE -> image?.let { goTo(it) }
                                LongPressAction.OPEN_IMAGE_NEW_TAB -> image?.let {
                                    scope.launch { session.openUserTab(activeMode, it) }
                                }
                                LongPressAction.DOWNLOAD_IMAGE ->
                                    image?.let { session.downloadFromLongPress(it) }
                                LongPressAction.COPY_IMAGE_ADDRESS -> image?.let {
                                    clipboard.setText(AnnotatedString(it))
                                    toast(context, "Image address copied")
                                }
                                LongPressAction.SHARE_IMAGE ->
                                    image?.let { shareLink(context, it, null) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(action.label, modifier = Modifier.fillMaxWidth()) }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---------- Fullscreen page content (video etc.) ----------
    fullscreenView?.let { view ->
        Surface(
            color = MaterialTheme.colorScheme.scrim,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                key(view) {
                    AndroidView(
                        factory = {
                            (view.parent as? ViewGroup)?.removeView(view)
                            view
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (!overlaysHiddenForScreenshot) IconButton(
                    onClick = { session.exitFullscreen() },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Exit fullscreen",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
    }
    // ---------- Browser settings screen ----------
    // Its own full screen (not a sheet): layout follows the
    // main chat settings detail screens (Duy, 20/12/2026):
    // section titles, opaque cards, title + value + chevron
    // rows, choices edited in sheets. Arrangement only — no
    // settings background or theme art here. Every change
    // saves immediately (saveSettings), as before; Back
    // returns to the browser page underneath.
    if (showBrowserSettings) {
        var draft by remember { mutableStateOf(session.browserSettings()) }
        var settingsChoice by remember { mutableStateOf<String?>(null) }
        fun saveSettings(updated: BrowserSettings) {
            draft = updated
            browserSettings = updated
            session.saveBrowserSettings(updated)
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxSize()) {
                TovTopBar(
                    title = { Text("Browser settings") },
                    navigationIcon = {
                        IconButton(onClick = { showBrowserSettings = false }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                            )
                        }
                    },
                )
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .padding(top = 8.dp, bottom = 16.dp)
                    .navigationBarsPadding().imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val savedScriptCount = remember(libraryTick, showUserScriptsSheet) {
                    session.store?.list()?.size ?: 0
                }
                val settingsFolder = remember(libraryTick, downloadFolderTick) {
                    session.downloadFolder(DownloadOwner.USER)
                }
                val agentSettingsFolder = remember(libraryTick, downloadFolderTick) {
                    session.downloadFolder(DownloadOwner.AGENT)
                }
                val downloadGrants = remember(libraryTick) { session.downloadGrants() }
                val grantHosts = downloadGrants.first
                    .map { it.removePrefix("www.") }.toSortedSet()
                val approved = remember(libraryTick) { session.approvedHosts().sorted() }
                val subdomainHosts = remember(libraryTick) { session.subdomainOptIns() }
                var whitelistText by remember { mutableStateOf("") }
                var whitelistResult by remember { mutableStateOf<String?>(null) }
                val sitePermissions = remember(libraryTick) {
                    session.store?.sitePermissions().orEmpty()
                }
                val fillGrants = remember(libraryTick) { session.fillGrants() }
                val fillGrantHosts = fillGrants.first
                    .map { it.removePrefix("www.") }.toSortedSet()
                val sendGrants = remember(libraryTick) { session.sendGrants() }
                val sendGrantHosts = sendGrants.first
                    .map { it.removePrefix("www.") }.toSortedSet()
                var typingLogEnabled by remember {
                    mutableStateOf(TypingLog.isEnabled(context))
                }

                SectionTitle("Browsing")
                BrowserSettingsCard {
                    SettingsRow("Search engine", draft.searchEngine.label) {
                        settingsChoice = "search"
                    }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Restore tabs", "Reopen your tabs next time",
                        draft.restoreTabs,
                    ) { saveSettings(draft.copy(restoreTabs = it)) }
                    SettingsRowDivider()
                    SettingsRow(
                        "Home page",
                        draft.homePage.ifBlank { "Leave empty for the start page" },
                    ) { settingsChoice = "home" }
                    SettingsRowDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            "Text size: ${draft.textZoom}%",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Slider(
                            value = draft.textZoom.toFloat(),
                            onValueChange = { value ->
                                draft = draft.copy(textZoom = value.toInt())
                            },
                            onValueChangeFinished = { saveSettings(draft) },
                            valueRange = 75f..200f,
                            steps = 24,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Desktop site by default", null, draft.desktopDefault,
                    ) { saveSettings(draft.copy(desktopDefault = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Force enable zoom",
                        "Allow pinch zoom even when a page tries to disable it",
                        draft.forceEnableZoom,
                    ) { saveSettings(draft.copy(forceEnableZoom = it)) }
                    SettingsRowDivider()
                    SettingsRow("User agent", draft.userAgent.label) {
                        settingsChoice = "ua"
                    }
                    BrowserSettingsFootnote(
                        "How sites see this browser. Desktop site overrides " +
                            "this choice while it is on. Applies to new page " +
                            "loads — reload a page to see the change there.",
                    )
                }

                SectionTitle("Privacy & media")
                BrowserSettingsCard {
                    BrowserToggleRow(
                        "Cookies from other sites",
                        "Let other sites save cookies while you browse",
                        draft.thirdPartyCookies,
                    ) { saveSettings(draft.copy(thirdPartyCookies = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Block pop-ups", null, draft.blockPopups,
                    ) { saveSettings(draft.copy(blockPopups = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Background playback",
                        "Keep music and video playing with the screen off",
                        draft.backgroundPlayback,
                    ) { saveSettings(draft.copy(backgroundPlayback = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Video autoplay",
                        "Muted video can start by itself, like Chrome. Turn this on to also let video with sound start by itself. Ad videos can autoplay too.",
                        draft.videoAutoplay,
                    ) { saveSettings(draft.copy(videoAutoplay = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Block YouTube ads",
                        "Skip ads in YouTube videos so playback is not interrupted",
                        draft.youtubeAdBlock,
                    ) { saveSettings(draft.copy(youtubeAdBlock = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Block ads and trackers",
                        "Community filter lists (uBlock Origin, EasyList), updated automatically",
                        draft.adBlock,
                    ) { saveSettings(draft.copy(adBlock = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Hide cookie and pop-up notices",
                        "Hide consent banners and pop-up notices by filter list; never accepts for you",
                        draft.hideNotices,
                    ) { saveSettings(draft.copy(hideNotices = it)) }
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Browser log",
                        "Record touch behaviour, yours and the agent's, to compare. " +
                            "Metadata only, never page content. Stays on this device.",
                        draft.browserLog,
                    ) { saveSettings(draft.copy(browserLog = it)) }
                    SettingsRowDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        TextButton(onClick = { showBrowserLogSheet = true }) { Text("View log") }
                        TextButton(onClick = {
                            val log = session.browserLogText()
                            if (log.isBlank()) toast(context, "No browser log yet")
                            else {
                                clipboard.setText(AnnotatedString(log))
                                toast(context, "Browser log copied")
                            }
                        }) { Text("Copy") }
                        TextButton(onClick = {
                            val log = session.browserLogText()
                            if (log.isBlank()) toast(context, "No browser log yet")
                            else exportPageLog(context, log, "browser-log", "Export browser log")
                        }) { Text("Export") }
                        TextButton(onClick = {
                            session.clearBrowserLog()
                            toast(context, "Browser log cleared")
                        }) { Text("Clear") }
                    }
                }

                val popupAllowSites = remember(libraryTick) {
                    session.popupAllowSites()
                }
                SectionTitle("Sites allowed to open pop-ups")
                BrowserSettingsCard {
                    BrowserSettingsFootnote(
                        "Pop-ups from these sites open without asking. " +
                            "Remove a site to be asked again.",
                    )
                    if (popupAllowSites.isEmpty()) {
                        BrowserSettingsFootnote(
                            "No sites allowed yet. Use the gear on the " +
                                "pop-up card to always allow a site.",
                        )
                    }
                    popupAllowSites.forEachIndexed { index, host ->
                        if (index > 0) SettingsRowDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                host,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                session.revokePopupAllow(host)
                                libraryTick++
                            }) { Text("Remove") }
                        }
                    }
                }

                SectionTitle("Saved scripts")
                BrowserSettingsCard {
                    SettingsRow(
                        when {
                            savedScriptCount == 0 -> "No saved scripts yet"
                            savedScriptCount == 1 -> "1 saved script"
                            else -> "$savedScriptCount saved scripts"
                        },
                        "Open",
                    ) { showUserScriptsSheet = true }
                    BrowserSettingsFootnote(
                        "The agent runs an enabled script without asking " +
                            "again, only on its sites.",
                    )
                    SettingsRowDivider()
                    SettingsRow("AI written script scope", draft.scriptScope.label) {
                        settingsChoice = "scope"
                    }
                }


                SectionTitle("Typing")
                BrowserSettingsCard {
                    SettingsRow(
                        "Auto-typing gap speed",
                        "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}",
                    ) { settingsChoice = "typingGapSpeed" }
                    BrowserSettingsFootnote(
                        "Ordinary gaps between characters when the agent fills " +
                            "a field. x2 halves each gap.",
                    )
                    SettingsRowDivider()
                    SettingsRow(
                        "Auto-typing hesitation speed",
                        "x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}",
                    ) { settingsChoice = "typingHesitationSpeed" }
                    BrowserSettingsFootnote(
                        "Longer hesitation pauses while typing. x2 halves " +
                            "each pause, without rushing ordinary gaps.",
                    )
                    SettingsRowDivider()
                    BrowserToggleRow(
                        "Typing log",
                        "Record your typing rhythm in the chat input, " +
                            "to analyse together. Timings and counts " +
                            "only, never the text. Stays on this device.",
                        typingLogEnabled,
                    ) {
                        typingLogEnabled = it
                        TypingLog.setEnabled(context, it)
                    }
                    SettingsRowDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        TextButton(onClick = { showTypingLogSheet = true }) {
                            Text("View log")
                        }
                        TextButton(onClick = {
                            val log = TypingLog.text(context)
                            if (log.isBlank()) toast(context, "No typing log yet")
                            else {
                                clipboard.setText(AnnotatedString(log))
                                toast(context, "Typing log copied")
                            }
                        }) { Text("Copy") }
                        TextButton(onClick = {
                            val log = TypingLog.text(context)
                            if (log.isBlank()) toast(context, "No typing log yet")
                            else exportPageLog(
                                context, log, "typing-log", "Export typing log",
                            )
                        }) { Text("Export") }
                        TextButton(onClick = {
                            TypingLog.clear(context)
                            toast(context, "Typing log cleared")
                        }) { Text("Clear") }
                    }
                }

                SectionTitle("Sites the web agent may fill")
                BrowserSettingsCard {
                    BrowserSettingsFootnote(
                        "Ordinary fields on these sites fill without asking. " +
                            "Personal fields still ask every time; password, " +
                            "one-time-code and payment fields stay locked; " +
                            "submitting still asks separately.",
                    )
                    if (fillGrantHosts.isEmpty()) {
                        BrowserSettingsFootnote(
                            "No fill sites approved yet. The agent asks before " +
                                "filling, with an Always allow choice.",
                        )
                    }
                    fillGrantHosts.forEachIndexed { index, host ->
                        if (index > 0) SettingsRowDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(host, style = MaterialTheme.typography.bodyMedium)
                                if (host in fillGrants.second) {
                                    Text(
                                        "Including subdomains",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TextButton(onClick = {
                                session.revokeFillGrant(host)
                                libraryTick++
                            }) { Text("Remove") }
                        }
                    }
                }

                SectionTitle("Sites the web agent may send or submit on")
                BrowserSettingsCard {
                    BrowserSettingsFootnote(
                        "Sending and submitting on these sites happens without " +
                            "asking. Payment, delete and other sensitive actions " +
                            "still ask every time.",
                    )
                    if (sendGrantHosts.isEmpty()) {
                        BrowserSettingsFootnote(
                            "No send sites approved yet. The agent asks before " +
                                "sending or submitting, with an Always allow choice.",
                        )
                    }
                    sendGrantHosts.forEachIndexed { index, host ->
                        if (index > 0) SettingsRowDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(host, style = MaterialTheme.typography.bodyMedium)
                                if (host in sendGrants.second) {
                                    Text(
                                        "Including subdomains",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TextButton(onClick = {
                                session.revokeSendGrant(host)
                                libraryTick++
                            }) { Text("Remove") }
                        }
                    }
                }

                SectionTitle("Downloads")
                BrowserSettingsCard {
                    DownloadFolderSettingsRow(
                        title = "Save your downloads to",
                        folderLabel = settingsFolder?.label,
                        onUseDeviceDownloads = {
                            useDeviceDownloads(forAsk = false, owner = DownloadOwner.USER)
                        },
                        onChooseFolder = {
                            chooseDownloadFolder(forAsk = false, owner = DownloadOwner.USER)
                        },
                    )
                    SettingsRowDivider()
                    DownloadFolderSettingsRow(
                        title = "Save agent downloads to",
                        folderLabel = agentSettingsFolder?.label,
                        onUseDeviceDownloads = {
                            useDeviceDownloads(forAsk = false, owner = DownloadOwner.AGENT)
                        },
                        onChooseFolder = {
                            chooseDownloadFolder(forAsk = false, owner = DownloadOwner.AGENT)
                        },
                    )
                    SettingsRowDivider()
                    Text(
                        "Sites the web agent may download from",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                    if (grantHosts.isEmpty()) {
                        BrowserSettingsFootnote(
                            "No download sites approved yet. The agent asks before each download.",
                        )
                    }
                    grantHosts.forEachIndexed { index, host ->
                        if (index > 0) SettingsRowDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(host, style = MaterialTheme.typography.bodyMedium)
                                if (host in downloadGrants.second) {
                                    Text(
                                        "Including subdomains",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TextButton(onClick = {
                                session.revokeDownloadGrant(host)
                                libraryTick++
                            }) { Text("Remove") }
                        }
                    }
                }

                SectionTitle("Sites the web agent may use")
                BrowserSettingsCard {
                    if (approved.isEmpty()) {
                        BrowserSettingsFootnote("No sites approved yet.")
                    }
                    approved.forEachIndexed { index, host ->
                        if (index > 0) SettingsRowDivider()
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(host, style = MaterialTheme.typography.bodyMedium)
                                if (host in subdomainHosts) {
                                    Text(
                                        "Including subdomains",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TextButton(onClick = {
                                session.revokeHostApproval(host)
                                libraryTick++
                            }) { Text("Remove") }
                        }
                    }
                    SettingsRowDivider()
                    // Whitelist as text: paste to import, copy out to back up.
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Paste a list of sites, one per line. Start a line with *. to include subdomains.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = whitelistText,
                            onValueChange = { whitelistText = it },
                            placeholder = { Text("example.com\n*.wikipedia.org") },
                            minLines = 3,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val result = session.importApprovedHosts(whitelistText)
                                    whitelistResult = buildString {
                                        append("Added ${result.imported.size} site(s).")
                                        if (result.invalid.isNotEmpty()) {
                                            append("\nCould not read these lines:\n")
                                            append(result.invalid.joinToString("\n"))
                                        }
                                    }
                                    if (result.invalid.isEmpty()) whitelistText = ""
                                    libraryTick++
                                },
                                enabled = whitelistText.isNotBlank(),
                            ) { Text("Import list") }
                            OutlinedButton(onClick = {
                                whitelistText = session.exportApprovedHosts()
                                whitelistResult = null
                            }) { Text("Show current list") }
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(session.exportApprovedHosts()))
                                toast(context, "Site list copied")
                            }) { Text("Copy list") }
                        }
                        whitelistResult?.let { result ->
                            Text(result, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { SectionTitle("Site permissions") }
                    TextButton(onClick = {
                        session.store?.clearSitePermissions()
                        libraryTick++
                    }) { Text("Clear") }
                }
                BrowserSettingsCard {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (sitePermissions.isEmpty()) {
                            Text(
                                "No site permissions saved.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        sitePermissions.forEach { permission ->
                            Text(
                                "${permission.host} · " + when (permission.kind) {
                                    SitePermissionKind.CAMERA -> "Camera"
                                    SitePermissionKind.MICROPHONE -> "Microphone"
                                    SitePermissionKind.LOCATION -> "Location"
                                    SitePermissionKind.NOTIFICATIONS -> "Notifications"
                                    SitePermissionKind.PROTECTED_MEDIA -> "Protected media (DRM)"
                                } + if (permission.allowed) " · Allowed" else " · Not allowed",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            }
        }
        when (settingsChoice) {
            "search" -> SettingsChoiceSheet(
                title = "Search engine",
                options = SearchEngine.entries.map { it.label },
                selected = draft.searchEngine.label,
                onSelect = { label ->
                    SearchEngine.entries.firstOrNull { it.label == label }?.let {
                        saveSettings(draft.copy(searchEngine = it))
                    }
                    settingsChoice = null
                },
                onDismiss = { settingsChoice = null },
            )
            "ua" -> SettingsChoiceSheet(
                title = "User agent",
                options = UserAgentChoice.entries.map { it.label },
                selected = draft.userAgent.label,
                onSelect = { label ->
                    UserAgentChoice.entries.firstOrNull { it.label == label }?.let {
                        saveSettings(draft.copy(userAgent = it))
                    }
                    settingsChoice = null
                },
                onDismiss = { settingsChoice = null },
            )
            "scope" -> SettingsChoiceSheet(
                title = "AI written script scope",
                options = ScriptScopeLevel.entries.map { it.label },
                selected = draft.scriptScope.label,
                onSelect = { label ->
                    ScriptScopeLevel.entries.firstOrNull { it.label == label }?.let {
                        saveSettings(draft.copy(scriptScope = it))
                    }
                    settingsChoice = null
                },
                onDismiss = { settingsChoice = null },
            )
            "typingGapSpeed" -> SettingsChoiceSheet(
                title = "Auto-typing gap speed",
                options = TypingPlanner.SPEED_MULTIPLIERS.map {
                    "x${formatTypingSpeed(it)}"
                },
                selected = "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}",
                onSelect = { label ->
                    TypingPlanner.SPEED_MULTIPLIERS.firstOrNull {
                        "x${formatTypingSpeed(it)}" == label
                    }?.let {
                        saveSettings(draft.copy(autoTypingGapSpeedMultiplier = it))
                    }
                    settingsChoice = null
                },
                onDismiss = { settingsChoice = null },
            )
            "typingHesitationSpeed" -> SettingsChoiceSheet(
                title = "Auto-typing hesitation speed",
                options = TypingPlanner.SPEED_MULTIPLIERS.map {
                    "x${formatTypingSpeed(it)}"
                },
                selected =
                    "x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}",
                onSelect = { label ->
                    TypingPlanner.SPEED_MULTIPLIERS.firstOrNull {
                        "x${formatTypingSpeed(it)}" == label
                    }?.let {
                        saveSettings(
                            draft.copy(autoTypingHesitationSpeedMultiplier = it),
                        )
                    }
                    settingsChoice = null
                },
                onDismiss = { settingsChoice = null },
            )
            "home" -> SettingsTextFieldSheet(
                title = "Home page",
                initialText = draft.homePage,
                label = "Home page",
                password = false,
                onSave = { text ->
                    saveSettings(draft.copy(homePage = text.trim()))
                    settingsChoice = null
                    toast(context, "Home page saved")
                },
                onDismiss = { settingsChoice = null },
            )
        }
    }
}
