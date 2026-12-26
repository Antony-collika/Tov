package com.example.byokchat.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.os.Message
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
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
import com.example.byokchat.browser.AutoScreenshotAfterMotionPolicy
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.BlankBrowserHealPolicy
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
import com.example.byokchat.browser.SitePermissionKind
import com.example.byokchat.browser.GrantExpiry
import com.example.byokchat.browser.HostFamily
import com.example.byokchat.browser.AdBlockManager
import com.example.byokchat.browser.AdBlockingPolicy
import com.example.byokchat.browser.AdFilterLists
import com.example.byokchat.browser.FilterEngineBucket
import com.example.byokchat.browser.ClearCategory
import com.example.byokchat.browser.FilterListGroup
import com.example.byokchat.browser.FilterListPolicy
import com.example.byokchat.browser.NormalRulesSearch
import com.example.byokchat.browser.PrivacyMode
import com.example.byokchat.browser.SiteDataPolicy
import com.example.byokchat.browser.SiteDataSite
import com.example.byokchat.browser.StrictSiteToggle
import com.example.byokchat.browser.TimedGrant
import com.example.byokchat.browser.BookmarkEntry
import com.example.byokchat.browser.HistoryEntry
import com.example.byokchat.browser.ShortcutAddResult
import com.example.byokchat.browser.ShortcutEditResult
import com.example.byokchat.browser.ShortcutEntry
import com.example.byokchat.browser.Shortcuts
import com.example.byokchat.browser.TabGridPolicy
import com.example.byokchat.browser.TabMode
import com.example.byokchat.browser.SystemBackAction
import com.example.byokchat.browser.TouchLockPolicy
import com.example.byokchat.browser.TypingPlanner
import com.example.byokchat.browser.restoreWebViewFullFrame
import com.example.byokchat.browser.UserAgentChoice
import androidx.core.content.FileProvider
import com.example.byokchat.chat.temporaryTitle
import com.example.byokchat.container
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.ui.theme.TovColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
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


/**
 * Swipe-to-dismiss for heads-up notifications (Duy, 22/12/2026):
 * drag sideways past the threshold to dismiss at once; a short
 * drag springs back. Tap handling on the card keeps working —
 * the detector only claims the gesture after horizontal slop.
 */
@Composable
private fun Modifier.swipeToDismissHeadsUp(
    key: Any?,
    onDismiss: () -> Unit,
): Modifier {
    var offsetX by remember(key) { mutableFloatStateOf(0f) }
    val dismiss = rememberUpdatedState(onDismiss)
    return this
        .offset { IntOffset(offsetX.roundToInt(), 0) }
        .pointerInput(key) {
            detectHorizontalDragGestures(
                onDragEnd = {
                    if (abs(offsetX) > 120f) dismiss.value() else offsetX = 0f
                },
                onDragCancel = { offsetX = 0f },
            ) { change, dragAmount ->
                change.consume()
                offsetX += dragAmount
            }
        }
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

/**
 * Tab/shortcut icon: the site's favicon when one is known
 * (live from the tab, else the saved copy), otherwise a
 * letter in a circle. No page thumbnail this round — a
 * truthful thumbnail needs capture/masking/storage rules of
 * its own, so the card never fakes one.
 */
@Composable
private fun FaviconOrLetter(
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

/** Saved favicon for [url] decoded, or null (letter icon). */
private fun storedFavicon(
    store: com.example.byokchat.browser.BrowserStore?,
    url: String,
): Bitmap? {
    val entry = store?.faviconForUrl(url) ?: return null
    val bytes = runCatching {
        Base64.decode(entry.pngBase64, Base64.NO_WRAP)
    }.getOrNull() ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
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

private fun formatVerificationSecondsSetting(value: Double): String =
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
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                },
            )
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = if (enabled) onChange else null,
            enabled = enabled,
        )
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


/**
 * Swipe detector for the top/bottom bars (Duy, 22/12/2026). It
 * watches in the Initial pass without consuming anything, so taps
 * on the buttons underneath still land exactly as before; only
 * once a drag crosses the threshold in a clear direction does it
 * fire once and consume the rest of that gesture. While the
 * address is being edited the caller disables it, so text cursor
 * drags are never stolen.
 */
@Composable
private fun Modifier.browserSwipe(
    enabled: Boolean,
    onSwipe: (BrowserSwipe) -> Unit,
): Modifier {
    val callback by rememberUpdatedState(onSwipe)
    return this.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        val thresholdPx = BrowserGestures.THRESHOLD_DP.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.changedToDown() }
                    ?: continue
                var fired = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                        ?: break
                    if (fired) {
                        event.changes.forEach { it.consume() }
                        if (!change.pressed) break
                        continue
                    }
                    if (!change.pressed) break
                    val swipe = BrowserGestures.classify(
                        change.position.x - down.position.x,
                        change.position.y - down.position.y,
                        thresholdPx,
                    )
                    if (swipe != null) {
                        fired = true
                        event.changes.forEach { it.consume() }
                        callback(swipe)
                    }
                }
            }
        }
    }
}

/** Group heading in the merged menu, exactly as the mockup. */
@Composable
private fun BrowserMenuGroupTitle(title: String) {
    Text(
        title,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 14.dp, bottom = 8.dp),
    )
}

/**
 * One cell of the merged bottom menu grid, kept light like Soul's
 * menu: just an icon and a small title below, with no heavy circle
 * surface per cell. Only the frequently-used row keeps its filled
 * circle from the mockup; Clear browsing data is destructive (red).
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.BrowserMenuCell(
    title: String,
    enabled: Boolean = true,
    prominent: Boolean = false,
    destructive: Boolean = false,
    subtitle: String? = null,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
        destructive -> MaterialTheme.colorScheme.error
        prominent -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.primary
    }
    Column(
        Modifier.weight(1f)
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(if (prominent) 64.dp else 48.dp)
                .then(
                    when {
                        prominent -> Modifier.background(
                            MaterialTheme.colorScheme.primary,
                            CircleShape,
                        )
                        destructive -> Modifier.background(
                            MaterialTheme.colorScheme.errorContainer,
                            CircleShape,
                        )
                        else -> Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                icon()
            }
        }
        Text(
            title,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = if (prominent) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = if (destructive && enabled) {
                MaterialTheme.colorScheme.error
            } else if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
            },
        )
        if (subtitle != null) {
            Text(
                subtitle,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * A per-site toggle card in the FOR THIS SITE group, arranged as the
 * mockup: icon left + switch right on the top row, bold title and a
 * small description below — never a loose icon and switch in a grid
 * cell.
 */
@Composable
private fun androidx.compose.foundation.layout.RowScope.BrowserMenuToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.weight(1f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(28.dp), contentAlignment = Alignment.CenterStart) {
                    icon()
                }
                Spacer(Modifier.weight(1f))
                Switch(
                    checked = checked,
                    onCheckedChange = if (enabled) onCheckedChange else null,
                    enabled = enabled,
                )
            }
            Text(
                title,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                },
            )
            Text(
                description,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One selectable option row on a settings sub-screen. */
@Composable
private fun BrowserChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}


/** One agent site-list card: footnote, hosts, per-site Remove. */
@Composable
private fun AgentSiteListCard(
    footnote: String,
    emptyText: String,
    hosts: Collection<String>,
    subdomainHosts: Set<String>,
    onRemove: (String) -> Unit,
    expiryByHost: Map<String, String> = emptyMap(),
) {
    BrowserSettingsCard {
        BrowserSettingsFootnote(footnote)
        if (hosts.isEmpty()) {
            BrowserSettingsFootnote(emptyText)
        }
        hosts.forEachIndexed { index, host ->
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
                    expiryByHost[host]?.let { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.bodySmall,
                            color = if ("expiring soon" in label) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                TextButton(onClick = { onRemove(host) }) { Text("Remove") }
            }
        }
    }
}

/** Shortcut being added (id null) or edited in the Shortcuts screen. */
private data class ShortcutDraft(
    val id: String?,
    val name: String,
    val url: String,
)

/**
 * The shortcut board (Duy, 24/12/2026): five columns of round
 * favicon icons with a one-line name, and a + cell at the end.
 * Shared by the new-tab page and the address editor. Long
 * press opens edit / delete / reorder.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutGrid(
    shortcuts: List<ShortcutEntry>,
    faviconFor: (ShortcutEntry) -> Bitmap?,
    refreshKey: Int,
    onOpen: (ShortcutEntry) -> Unit,
    onAdd: () -> Unit,
    onLongPress: (ShortcutEntry) -> Unit,
) {
    val cells: List<ShortcutEntry?> = shortcuts + listOf(null)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.chunked(5).forEach { rowCells ->
            Row(Modifier.fillMaxWidth()) {
                rowCells.forEach { entry ->
                  key(entry?.id ?: "add-shortcut") {
                    Box(
                        Modifier.weight(1f),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        if (entry == null) {
                            Column(
                                Modifier.combinedClickable(
                                    onClick = onAdd,
                                ).padding(vertical = 2.dp),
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
                                    Icon(
                                        Icons.Default.Add,
                                        contentDescription = "Add shortcut",
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Add",
                                    maxLines = 1,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                )
                            }
                        } else {
                            val favicon = remember(
                                entry.id, entry.url, refreshKey,
                            ) { faviconFor(entry) }
                            Column(
                                Modifier.combinedClickable(
                                    onClick = { onOpen(entry) },
                                    onLongClick = { onLongPress(entry) },
                                ).padding(vertical = 2.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                            ) {
                                FaviconOrLetter(
                                    bitmap = favicon,
                                    label = entry.name,
                                    size = 48.dp,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    entry.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                )
                            }
                        }
                    }
                  }
                }
                repeat(5 - rowCells.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * The Shortcuts screen behind the + cell: display name, URL,
 * and Bookmark / History quick-pick lists that fill both
 * fields. Short rows, one short description, search to pick
 * fast (Duy's settings style, 24/12/2026).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortcutEditorSheet(
    draft: ShortcutDraft,
    bookmarks: List<BookmarkEntry>,
    history: List<HistoryEntry>,
    duplicateOf: (String) -> ShortcutEntry?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String) -> Unit,
) {
    var name by remember(draft) { mutableStateOf(draft.name) }
    var url by remember(draft) { mutableStateOf(draft.url) }
    var pickHistory by remember(draft) { mutableStateOf(false) }
    var pickQuery by remember(draft) { mutableStateOf("") }
    val normalized = Shortcuts.normalizeUrl(url)
    val duplicate = normalized?.let { duplicateOf(it) }
        ?.takeIf { it.id != draft.id }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (draft.id == null) "Shortcuts" else "Edit shortcut",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "Shown on the new-tab page and when you tap the address.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Display name") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                singleLine = true,
                label = { Text("Web address") },
                placeholder = { Text("example.com") },
                isError = url.isNotBlank() && normalized == null,
                supportingText = when {
                    url.isNotBlank() && normalized == null -> {
                        { Text("Enter a web address, like example.com") }
                    }
                    duplicate != null -> {
                        {
                            Text(
                                "This address already has a shortcut " +
                                    "(${duplicate.name}). Saving updates it.",
                            )
                        }
                    }
                    else -> null
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onSave(name, url) },
                    enabled = normalized != null,
                ) { Text("Save") }
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { pickHistory = false },
                    label = { Text("Bookmarks") },
                    leadingIcon = if (!pickHistory) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
                AssistChip(
                    onClick = { pickHistory = true },
                    label = { Text("History") },
                    leadingIcon = if (pickHistory) {
                        {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            OutlinedTextField(
                value = pickQuery,
                onValueChange = { pickQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        if (pickHistory) {
                            "Search history"
                        } else {
                            "Search bookmarks"
                        },
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            val picks: List<Pair<String, String>> = if (pickHistory) {
                history.map { it.title.ifBlank { it.url } to it.url }
            } else {
                bookmarks.map { it.title.ifBlank { it.url } to it.url }
            }.filter { (title, pickUrl) ->
                pickQuery.isBlank() ||
                    title.contains(pickQuery, ignoreCase = true) ||
                    pickUrl.contains(pickQuery, ignoreCase = true)
            }.take(30)
            if (picks.isEmpty()) {
                Text(
                    if (pickHistory) {
                        "No history pages match."
                    } else {
                        "No bookmarks match."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            picks.forEach { (title, pickUrl) ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            name = title
                            url = pickUrl
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (pickHistory) {
                            Icons.Default.History
                        } else {
                            Icons.Default.Star
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            AddressInput.hostOf(pickUrl)
                                .ifBlank { pickUrl },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    // Blank-browser self-heal (Duy, 24/12/2026): paint is only
    // requested and confirmed once Browser has settled (RESUMED),
    // never mid-transition. resumeSeq marks each fresh settle so
    // the check runs again on every return from Chat.
    var browserResumed by remember { mutableStateOf(lifecycleOwner == null) }
    var browserResumeSeq by remember { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val owner = lifecycleOwner
        if (owner == null) {
            onDispose { }
        } else {
            BrowserScreenTransition.claim(transitionToken)
            val lifecycle = owner.lifecycle
            var wasResumed = false
            fun report() {
                val resumedNow =
                    lifecycle.currentState ==
                        androidx.lifecycle.Lifecycle.State.RESUMED
                browserResumed = resumedNow
                if (resumedNow && !wasResumed) browserResumeSeq++
                wasResumed = resumedNow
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
    val passwordBoxes by session.passwordBoxes.collectAsState()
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
    val agentWaitingPasswordBox = passwordBoxes.values
        .firstOrNull { it.agentWaiting }
    val anyApprovalWaiting = pendingScript != null || pendingSite != null ||
        pendingSensitive != null || pendingUserScript != null ||
        agentWaitingPasswordBox != null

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
    // Bumped on every real attach so the paint-confirmation check
    // runs again for the fresh surface.
    var webViewAttachSeq by remember { mutableStateOf(0) }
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
    // Three-mode agent status (Duy, 22/12/2026): ANY active agent
    // run counts, even before its first web tool — Main generating
    // (engine.activeConversations) or a sub running. The browser
    // task/ownership then splits working into web vs non-web.
    val agentRunActive = generatingCids.isNotEmpty() || activeSubs.isNotEmpty()
    val agentStatusMode = AgentStatus.mode(
        agentRunActive = agentRunActive,
        taskActive = taskActive,
        ownership = ownership,
        takeoverActive = takeoverActive,
    )
    // Live tool status, shared with chat: a running tool shows its
    // own held phrase; only non-tool thinking phrases rotate, on a
    // shared time bucket so both screens agree. Sleeping shows the
    // one idle phrase chosen for this idle stretch — no rotation.
    val activeTools by container.agentActivity.activeTools.collectAsState()
    val idlePhrase by container.agentActivity.idlePhrase.collectAsState()
    // Held tool phrases only show while a run is actually working;
    // sleeping/pausing never wear a stale tool phrase.
    val activeTool = com.example.byokchat.chat.AgentActivityStatus.latest(activeTools)
        ?.takeIf {
            agentStatusMode == AgentStatusMode.WORKING ||
                agentStatusMode == AgentStatusMode.WORKING_WEB
        }
    var statusWordTick by remember {
        mutableStateOf(AgentStatus.tickAt(System.currentTimeMillis()))
    }
    var previousStatusMode by remember { mutableStateOf(agentStatusMode) }
    LaunchedEffect(agentStatusMode) {
        if (agentStatusMode == AgentStatusMode.SLEEPING &&
            previousStatusMode != AgentStatusMode.SLEEPING
        ) {
            container.agentActivity.refreshIdlePhrase()
        }
        previousStatusMode = agentStatusMode
        while (agentStatusMode == AgentStatusMode.WORKING ||
            agentStatusMode == AgentStatusMode.WORKING_WEB
        ) {
            statusWordTick = AgentStatus.tickAt(System.currentTimeMillis())
            delay(AgentStatus.ROTATION_MS)
        }
    }
    var lastSentAt by remember { mutableStateOf(0L) }
    // Agent speech heads-up (Duy, 20/12/2026): speak before acting.
    // It temporarily covers the URL topbar + status row inside that
    // safezone only — never below the status row's bottom edge, so
    // it cannot enter the page viewport or a screenshot crop. The
    // Because it never reaches the viewport, the screenshot
    // overlay-hide does not hide it either: speech stays up before
    // and during the action it announces (Duy, 21/12/2026).
    val narrationPops by container.browserNarration.visible.collectAsState()
    val narrationPop = resolvedCid?.let { narrationPops[it] }
    val narrationText = narrationPop?.text
    val narrationKey = narrationPop?.key
    // Dismissal/expiry are owned by the gate, not remembered here:
    // this screen is disposed in chat, so a locally remembered
    // dismissal was forgotten on return and the old heads-up
    // reappeared. An expired pop never shows, even for one frame.
    val showNarration = narrationPop != null &&
        !container.browserNarration.isExpired(narrationPop) &&
        (taskActive || agentDriving || mainGenerating || subWorking ||
            (lastSentAt > 0L && narrationPop.at >= lastSentAt))
    // Heads-up auto-dismiss ~5s from first shown (streaming updates
    // preserve `at`, so the clock never restarts mid-round). On
    // expiry the pop is removed from the gate for good.
    LaunchedEffect(resolvedCid, narrationKey, narrationPop?.at) {
        val pop = narrationPop ?: return@LaunchedEffect
        val cid = resolvedCid ?: return@LaunchedEffect
        val remaining = BrowserNarrationGate.AUTO_DISMISS_MS -
            (System.currentTimeMillis() - pop.at)
        if (remaining > 0) delay(remaining)
        container.browserNarration.dismiss(cid, pop.key, pop.at)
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
    var showMenuSheet by remember { mutableStateOf(false) }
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
    // Blank-browser self-heal (Duy, 24/12/2026): after Browser
    // settles, after every re-attach, and after the web area
    // settles at a new size, ask Chromium to paint AND confirm
    // the frame with postVisualStateCallback. No confirmation in
    // time = the paint was dropped: repaint once, then re-attach
    // the WebView once (the manual Chat round-trip, automated),
    // then stop and log. One incident = one tab + one settle +
    // one size; the re-attach itself must not start a new loop.
    var paintHealIncident by remember { mutableStateOf("") }
    var paintHealReattached by remember { mutableStateOf(false) }
    LaunchedEffect(
        webView, browserResumed, browserResumeSeq,
        webViewAttachSeq, webAreaSize, viewedVirtualHosted,
    ) {
        val wv = webView ?: return@LaunchedEffect
        if (!browserResumed) return@LaunchedEffect
        // Let size changes (keyboard, rotation) settle first.
        delay(BlankBrowserHealPolicy.SIZE_SETTLE_MS)
        val incident = "$activeTabId|$browserResumeSeq|" +
            "${webAreaSize.width}x${webAreaSize.height}"
        if (incident != paintHealIncident) {
            paintHealIncident = incident
            paintHealReattached = false
        }
        suspend fun confirmPaint(): Boolean {
            if (!BlankBrowserHealPolicy.shouldCheck(
                    browserResumed = browserResumed,
                    attached = wv.isAttachedToWindow,
                    shown = wv.isShown &&
                        wv.windowVisibility == View.VISIBLE,
                    widthPx = wv.width,
                    heightPx = wv.height,
                    virtualHosted = session.isViewedWebViewVirtualHosted(),
                )
            ) return true // nothing to heal right now
            if (wv.alpha != 1f) wv.alpha = 1f
            if (wv.visibility != View.VISIBLE) {
                wv.visibility = View.VISIBLE
            }
            wv.onResume()
            wv.requestLayout()
            wv.invalidate()
            return withTimeoutOrNull(
                BlankBrowserHealPolicy.CONFIRM_TIMEOUT_MS,
            ) {
                suspendCancellableCoroutine<Boolean> { cont ->
                    wv.postVisualStateCallback(
                        System.nanoTime(),
                        object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) {
                                if (cont.isActive) cont.resume(true)
                            }
                        },
                    )
                }
            } ?: false
        }
        var repaintTried = false
        while (true) {
            val confirmed = confirmPaint()
            when (BlankBrowserHealPolicy.nextStep(
                confirmed = confirmed,
                repaintTried = repaintTried,
                reattachTried = paintHealReattached,
            )) {
                BlankBrowserHealPolicy.Step.CONFIRMED -> return@LaunchedEffect
                BlankBrowserHealPolicy.Step.REPAINT -> {
                    repaintTried = true
                    session.logBlankBrowserHeal("repaint", incident)
                }
                BlankBrowserHealPolicy.Step.REATTACH -> {
                    paintHealReattached = true
                    session.logBlankBrowserHeal("reattach", incident)
                    webViewHealTick++
                    return@LaunchedEffect
                }
                BlankBrowserHealPolicy.Step.GIVE_UP -> {
                    session.logBlankBrowserHeal("unresolved", incident)
                    return@LaunchedEffect
                }
            }
        }
    }
    // Pull-to-reload progress (px) for the indicator; 0 = idle.
    var pullDyPx by remember { mutableFloatStateOf(0f) }
    var briefTarget by remember { mutableStateOf<BriefTarget?>(null) }
    var briefInput by rememberSaveable { mutableStateOf("") }
    var clipboardText by remember { mutableStateOf<String?>(null) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showDownloadsSheet by remember { mutableStateOf(false) }
    var showBrowserSettings by remember { mutableStateOf(false) }
    var settingsPage by remember {
        mutableStateOf(BrowserSettingsPage.ROOT)
    }
    var passwordsNav by remember {
        mutableStateOf<PasswordsNav>(PasswordsNav.List)
    }
    var showUserScriptsSheet by remember { mutableStateOf(false) }
    var showClearDataDialog by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by rememberSaveable { mutableStateOf("") }
    var libraryTick by remember { mutableStateOf(0) }
    // Keep the saved favicon fresh for shortcut/tab icons.
    // Normal tabs only; the session enforces that.
    LaunchedEffect(currentUrl, activeTab?.loading, showTabsSheet) {
        if (currentUrl.startsWith("http") &&
            activeTab?.loading != true
        ) {
            delay(800)
            session.captureViewedFavicon()
        }
    }
    var longPressLink by remember { mutableStateOf<LongPressTarget?>(null) }
    var shortcutTick by remember { mutableStateOf(0) }
    var shortcutDraft by remember { mutableStateOf<ShortcutDraft?>(null) }
    var shortcutMenuFor by remember { mutableStateOf<ShortcutEntry?>(null) }

    val shortcuts = remember(shortcutTick, libraryTick) {
        session.store?.shortcuts().orEmpty()
    }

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
        // Bottom-bar Back is history only: at the start of
        // history it does nothing (dimmed), never closes the
        // tab — closing to the opener is system Back's job.
        if (agentDriving) {
            showDriveHint()
            return
        }
        if (activeTab?.canGoBack != true) return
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
            showBrowserSettings &&
                settingsPage == BrowserSettingsPage.PASSWORDS &&
                passwordsNav != PasswordsNav.List ->
                passwordsNav = passwordsBackTarget(passwordsNav)
            // Settings Back goes one level up before closing.
            showBrowserSettings && settingsPage != BrowserSettingsPage.ROOT ->
                settingsPage = BrowserSettingsHierarchy.parentOf(settingsPage)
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
            // System Back (Duy, 24/12/2026): history first; a
            // child tab closes back to its opener; a root tab
            // goes to Chat and stays untouched.
            else -> scope.launch {
                when (session.systemBack()) {
                    SystemBackAction.GO_TO_CHAT -> onBack()
                    SystemBackAction.BLOCKED_AGENT_DRIVING ->
                        showDriveHint()
                    else -> Unit
                }
            }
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
                            .height(48.dp).padding(horizontal = 4.dp)
                            // Gestures (Duy, 22/12/2026): swipe down
                            // from the URL bar opens the tab list;
                            // swipe left/right switches to the
                            // adjacent tab. Disabled while editing
                            // the address, so cursor drags are safe;
                            // taps still land as before.
                            .browserSwipe(enabled = !editingAddress) { swipe ->
                                when (swipe) {
                                    BrowserSwipe.DOWN -> showTabsSheet = true
                                    BrowserSwipe.LEFT, BrowserSwipe.RIGHT -> {
                                        val target = BrowserGestures
                                            .adjacentTabId(
                                                tabs.map { it.id },
                                                activeTab?.id,
                                                swipe,
                                            )
                                        if (target != null) {
                                            scope.launch {
                                                session.switchTabByUser(target)
                                            }
                                        }
                                    }
                                    BrowserSwipe.UP -> Unit
                                }
                            },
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
                            // Settings gear (Duy, 24/12/2026):
                            // the familiar gear opens Browser
                            // settings; Reload lives in the
                            // bottom hamburger (THIS PAGE) and
                            // on pull-to-reload in the web area.
                            IconButton(
                                onClick = {
                                    settingsPage =
                                        BrowserSettingsPage.ROOT
                                    showBrowserSettings = true
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Default.Settings,
                                    contentDescription =
                                        "Browser settings",
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }
                // Load failures show ONE friendly error page inside
                // the WebView itself (Retry + Search, B07) — no
                // banner stacked over it any more.
                // Status strip (Duy, 14/12/2026): FIXED 40dp in
                // every tab and state, so the page viewport height
                // never jumps when a task starts or stops. Layout
                // left to right: status phrase | Stop | Take over
                // or Hand back, the control block pushed to the
                // right edge so the phrase shows in full (Duy,
                // 22/12/2026); Paste floats near the bottom.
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
                        if (agentStatusMode == AgentStatusMode.WORKING ||
                            agentStatusMode == AgentStatusMode.WORKING_WEB
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            // Three modes (Duy, 22/12/2026): sleeping
                            // while idle, playful verb-ing while the
                            // agent works (web-flavoured on the web),
                            // pausing during takeover. Approval and
                            // stopped stay plain — the user must act
                            // or know the task ended.
                            when {
                                ownership == BrowserOwnership.Stopped ->
                                    "Task stopped"
                                anyApprovalWaiting ||
                                    activeTool?.phase ==
                                    com.example.byokchat.chat.ActiveToolPhase.WAITING_APPROVAL ->
                                    "Waiting for your approval"
                                ownership ==
                                    BrowserOwnership.CheckingChanges ->
                                    "Checking what changed…"
                                agentStatusMode == AgentStatusMode.PAUSING ->
                                    AgentStatus.wordAt(
                                        agentStatusMode, statusWordTick,
                                    ) + if (takeoverExpired) {
                                        ""
                                    } else {
                                        " · " + BrowserUiText.formatCountdown(
                                            takeoverRemaining,
                                        )
                                    }
                                activeTool != null -> activeTool.phrase
                                agentStatusMode == AgentStatusMode.SLEEPING ->
                                    idlePhrase
                                else -> AgentStatus.wordAt(
                                    agentStatusMode, statusWordTick,
                                )
                            },
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        // Stop | Take over/Hand back block pushed to
                        // the right edge (Duy, 22/12/2026): no
                        // reserved Paste slot any more — Paste floats
                        // near the bottom — so the status phrase
                        // gets the full remaining width.
                        if (AgentStatus.stopVisible(agentStatusMode)) {
                            TextButton(
                                onClick = { showStopConfirm = true },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme
                                        .colorScheme.error,
                                ),
                                modifier = Modifier
                                    .width(BrowserUiText.STRIP_STOP_SLOT_DP.dp)
                                    .height(32.dp),
                                contentPadding = PaddingValues(
                                    horizontal = 8.dp, vertical = 0.dp,
                                ),
                            ) { Text("Stop", fontSize = 13.sp, maxLines = 1) }
                        }
                        when (BrowserUiText.stripDriveControl(
                            activeMode, ownership, takeoverExpired,
                            taskActive, takeoverActive,
                            activeTab?.isAgentActive == true,
                        )) {
                            BrowserUiText.StripDriveControl.TAKE_OVER -> {
                                Button(
                                    onClick = { session.takeOver() },
                                    modifier = Modifier
                                        .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                        .height(32.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 12.dp, vertical = 0.dp,
                                    ),
                                ) { Text("Take over", fontSize = 13.sp, maxLines = 1) }
                            }
                            BrowserUiText.StripDriveControl.HAND_BACK -> {
                                Button(
                                    onClick = { showHandback = true },
                                    modifier = Modifier
                                        .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                        .height(32.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 12.dp, vertical = 0.dp,
                                    ),
                                ) { Text("Hand back", fontSize = 13.sp, maxLines = 1) }
                            }
                            BrowserUiText.StripDriveControl.REOPEN -> {
                                Button(
                                    onClick = { session.reopenAfterStop() },
                                    modifier = Modifier
                                        .width(BrowserUiText.STRIP_DRIVE_SLOT_DP.dp)
                                        .height(32.dp),
                                    contentPadding = PaddingValues(
                                        horizontal = 4.dp, vertical = 0.dp,
                                    ),
                                ) { Text("Reopen session", fontSize = 13.sp, maxLines = 1) }
                            }
                            BrowserUiText.StripDriveControl.NONE -> Unit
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
                        .swipeToDismissHeadsUp(narrationPop.key to narrationPop.at) {
                            resolvedCid?.let { cid ->
                                container.browserNarration.dismiss(
                                    cid, narrationPop.key, narrationPop.at,
                                )
                            }
                        }
                        .clickable {
                            resolvedCid?.let { cid ->
                                container.browserNarration.dismiss(
                                    cid, narrationPop.key, narrationPop.at,
                                )
                            }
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
            // WebView area. Pull-to-reload (Duy, 24/12/2026)
            // observes touches that START in this web area
            // only — a swipe down from the top bar opens the
            // tab grid and never reaches here. The observer
            // never consumes: the page keeps every touch, and
            // releasing an armed pull at the very top reloads.
            // Locked only while the AI is driving the web.
            val pullEnabled = PullToReloadPolicy.enabled(ownership) &&
                !selecting && !capturing && !editingAddress &&
                fullscreenView == null && !showTabsSheet &&
                !showHistorySheet && shortcutDraft == null &&
                (currentUrl.startsWith("http://") ||
                    currentUrl.startsWith("https://"))
            val pullThresholdPx = with(LocalDensity.current) {
                PullToReloadPolicy.THRESHOLD_DP.dp.toPx()
            }
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .onSizeChanged { webAreaSize = it }
                    .pointerInput(pullEnabled, webView, activeTab?.loading) {
                        if (!pullEnabled) {
                            pullDyPx = 0f
                            return@pointerInput
                        }
                        val wv = webView ?: return@pointerInput
                        awaitPointerEventScope {
                            var downPos: Offset? = null
                            var startedAtTop = false
                            var scrolledDuring = false
                            while (true) {
                                val event = awaitPointerEvent(
                                    PointerEventPass.Initial,
                                )
                                val pressed = event.changes
                                    .filter { it.pressed }
                                val change = event.changes.firstOrNull()
                                    ?: continue
                                when {
                                    pressed.size > 1 -> {
                                        downPos = null
                                        pullDyPx = 0f
                                    }
                                    change.changedToDown() -> {
                                        downPos = change.position
                                        startedAtTop = wv.scrollY <= 0
                                        scrolledDuring = false
                                        pullDyPx = 0f
                                    }
                                    downPos != null && change.pressed -> {
                                        if (wv.scrollY > 0) {
                                            scrolledDuring = true
                                        }
                                        val dy = change.position.y -
                                            downPos!!.y
                                        pullDyPx = if (
                                            startedAtTop &&
                                            !scrolledDuring && dy > 0f
                                        ) {
                                            dy
                                        } else {
                                            0f
                                        }
                                    }
                                    downPos != null &&
                                        change.changedToUp() -> {
                                        val dy = change.position.y -
                                            downPos!!.y
                                        val dx = change.position.x -
                                            downPos!!.x
                                        if (PullToReloadPolicy
                                                .shouldReload(
                                                    pullDyPx = dy,
                                                    pullDxPx = dx,
                                                    thresholdPx =
                                                        pullThresholdPx,
                                                    startedAtTop =
                                                        startedAtTop,
                                                    pageScrolledDuringPull =
                                                        scrolledDuring ||
                                                        wv.scrollY > 0,
                                                    loading =
                                                        activeTab
                                                            ?.loading ==
                                                            true,
                                                )
                                        ) {
                                            reloadOrStop()
                                        }
                                        downPos = null
                                        pullDyPx = 0f
                                    }
                                    !change.pressed -> {
                                        downPos = null
                                        pullDyPx = 0f
                                    }
                                }
                            }
                        }
                    },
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
                                // Fresh surface: the paint check
                                // confirms this attach really drew.
                                webViewAttachSeq++
                            }

                            override fun onViewDetachedFromWindow(v: View) {
                                if (!webViewReleasing) {
                                    // Only heal if still homeless when
                                    // the check runs — a normal
                                    // re-attach (key change) must not
                                    // loop the tick. Scheduled on the
                                    // main looper, NOT v.post: a
                                    // detached view's queue does not
                                    // run until re-attach, which is
                                    // exactly what never happens in
                                    // the blank case (Duy, 24/12/2026).
                                    Handler(Looper.getMainLooper())
                                        .postDelayed({
                                            if (v.parent == null &&
                                                !webViewReleasing
                                            ) {
                                                session.logBlankBrowserHeal(
                                                    "detached_reattach",
                                                    "attach_seq=$webViewAttachSeq",
                                                )
                                                webViewHealTick++
                                            }
                                        }, BlankBrowserHealPolicy.DETACH_CHECK_MS)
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
                    // the shortcut board only (Duy, 24/12/2026) —
                    // no big search box, no Recent pages; the
                    // address bar above is the search entry.
                    // Not while loading: a foreground about:blank
                    // popup writing its own content must stay visible.
                    if ((currentUrl.isBlank() || currentUrl == "about:blank") &&
                        activeTab?.loading != true
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Column(
                                Modifier.fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement =
                                    Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    if (activeMode == TabMode.INCOGNITO) {
                                        "Incognito tab"
                                    } else {
                                        "New tab"
                                    },
                                    style = MaterialTheme.typography
                                        .titleLarge,
                                )
                                if (activeMode == TabMode.INCOGNITO) {
                                    Text(
                                        "Pages you open here are not saved to history.",
                                        style = MaterialTheme.typography
                                            .bodyMedium,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant,
                                    )
                                }
                                Text(
                                    "Shortcuts",
                                    style = MaterialTheme.typography
                                        .titleSmall,
                                )
                                ShortcutGrid(
                                    shortcuts = shortcuts,
                                    faviconFor = { entry ->
                                        storedFavicon(
                                            session.store, entry.url,
                                        )
                                    },
                                    refreshKey = shortcutTick,
                                    onOpen = { goTo(it.url) },
                                    onAdd = {
                                        shortcutDraft =
                                            ShortcutDraft(null, "", "")
                                    },
                                    onLongPress = {
                                        shortcutMenuFor = it
                                    },
                                )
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

                // Pull-to-reload indicator: follows the pull,
                // fills toward the armed threshold.
                if (!overlaysHiddenForScreenshot && pullDyPx > 24f) {
                    val density = LocalDensity.current
                    Surface(
                        color = MaterialTheme.colorScheme
                            .surfaceContainerHigh,
                        shape = CircleShape,
                        shadowElevation = 4.dp,
                        modifier = Modifier.align(Alignment.TopCenter)
                            .offset {
                                IntOffset(
                                    0,
                                    (pullDyPx * 0.45f).toInt()
                                        .coerceAtMost(
                                            with(density) {
                                                56.dp.roundToPx()
                                            },
                                        ),
                                )
                            }
                            .size(40.dp),
                    ) {
                        Box(
                            Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                progress = {
                                    (pullDyPx / pullThresholdPx)
                                        .coerceIn(0f, 1f)
                                },
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                            )
                        }
                    }
                }

                // Temporary bars are OVERLAYS over the page (Duy,
                // 22/12/2026): only the address bar + status strip
                // take fixed height, so Find / sign-in / selecting /
                // capturing never shrink the viewport or reflow the
                // page. They cover the top of the page briefly.
                if (!overlaysHiddenForScreenshot) {
                    Column(
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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
                if (loginManualTyping && agentWaitingPasswordBox != null) {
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
                    }
                }
                // Hand-back result as a heads-up (Duy, 22/12/2026):
                // overlay, auto-dismiss, swipe to dismiss — never a
                // header card the user must X away.
                LaunchedEffect(handbackState) {
                    if (handbackState != null) {
                        delay(6_000)
                        handbackState = null
                    }
                }
                if (!overlaysHiddenForScreenshot) {
                    handbackState?.let { hb ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.medium,
                            shadowElevation = 6.dp,
                            modifier = Modifier.align(Alignment.TopCenter)
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .fillMaxWidth()
                                .swipeToDismissHeadsUp(hb) {
                                    handbackState = null
                                },
                        ) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                BrowserUiText.handbackLines(hb).forEach { line ->
                                    Text(line, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                // Floating Paste (Duy, 22/12/2026): near the bottom
                // while the user drives and a text field is focused;
                // unfocus and it disappears. No status-strip slot.
                val pasteClip = clipboardText
                if (!overlaysHiddenForScreenshot &&
                    BrowserUiText.pasteButtonVisible(
                        pasteUserDriving,
                        pasteClip != null,
                        focusedField,
                    ) && pasteClip != null && !selecting && !capturing
                ) {
                    Button(
                        onClick = {
                            focusedField = false
                            scope.launch {
                                session.evaluateForUi(pasteInsertJs(pasteClip))
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(
                                end = 16.dp,
                                bottom = if (notice != null) 84.dp else 16.dp,
                            ),
                        contentPadding = PaddingValues(
                            horizontal = 20.dp, vertical = 10.dp,
                        ),
                    ) { Text("Paste", fontSize = 14.sp, maxLines = 1) }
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
                                .fillMaxWidth()
                                .swipeToDismissHeadsUp(currentNotice.at) {
                                    session.clearNotice()
                                },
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
                                            currentNotice.openUrl != null ->
                                                session.openNotice(currentNotice)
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
                if (!overlaysHiddenForScreenshot && !showBrowserSettings) {
                    activeTabId?.let { passwordBoxes[it] }
                        ?.takeIf { !it.agentWaiting }
                        ?.let { box ->
                            PasswordBoxCard(
                                box = box,
                                session = session,
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .padding(
                                        horizontal = 12.dp,
                                        vertical = when {
                                            notice != null &&
                                                popupBlockedCard != null -> 220.dp
                                            notice != null -> 76.dp
                                            popupBlockedCard != null -> 170.dp
                                            else -> 12.dp
                                        },
                                    )
                                    .fillMaxWidth()
                                    .imePadding(),
                            )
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
                                .heightIn(max = 440.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            // Copied text (paste + enter) above
                            // the shortcut board.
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
                            // Shortcut board, same as the new-tab
                            // page (Duy, 24/12/2026), replacing the
                            // old recent/frequent row. Copied text
                            // stays above it.
                            Column(
                                Modifier.fillMaxWidth()
                                    .padding(
                                        horizontal = 12.dp, vertical = 10.dp,
                                    ),
                            ) {
                                Text(
                                    "Shortcuts",
                                    style = MaterialTheme.typography
                                        .titleSmall,
                                )
                                Spacer(Modifier.height(8.dp))
                                ShortcutGrid(
                                    shortcuts = shortcuts,
                                    faviconFor = { entry ->
                                        storedFavicon(
                                            session.store, entry.url,
                                        )
                                    },
                                    refreshKey = shortcutTick,
                                    onOpen = { goTo(it.url) },
                                    onAdd = {
                                        editingAddress = false
                                        keyboard?.hide()
                                        shortcutDraft =
                                            ShortcutDraft(null, "", "")
                                    },
                                    onLongPress = {
                                        shortcutMenuFor = it
                                    },
                                )
                            }
                            HorizontalDivider()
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
            // (the one merged menu). Corner icons are not flush to
            // the edge. Normal surface in every tab mode. Swipe
            // right anywhere on the bar goes to Chat; long-press
            // Previous opens History (Duy, 22/12/2026). Taps are
            // unchanged — the swipe watcher never eats them.
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .height(52.dp)
                        .browserSwipe(enabled = true) { swipe ->
                            if (swipe == BrowserSwipe.RIGHT) onOpenChat()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(48.dp).combinedClickable(
                                onClick = { goBack() },
                                onLongClick = { showHistorySheet = true },
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous page. Long press for history",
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
                            IconButton(onClick = { showMenuSheet = !showMenuSheet }) {
                                Icon(
                                    Icons.Default.Menu,
                                    contentDescription = "Browser menu",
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

    // ---------- Merged menu sheet (bottom hamburger) ----------
    // One menu for everything (Duy, 22/12/2026), presented exactly as
    // the approved mockup, in English: FREQUENTLY USED, THIS PAGE,
    // FOR THIS SITE (two toggle cards), AI FEATURES, OTHER. The sheet
    // is composed ONLY when opened (kept through the close slide,
    // then disposed) — never prebuilt off-screen, so a closed sheet
    // cannot cover or block the bottom bar. Cells are kept light
    // (icon + title, Soul-style) so composing on open stays smooth.
    // One offset drives open, drag and close, so releasing a
    // drag never resets the sheet to the open position before
    // animating (that reset was the swipe-down judder). The
    // drag is velocity-aware: a fast downward fling dismisses
    // with its own velocity, a short slow drag springs back.
    val menuDensity = LocalDensity.current
    val menuClearancePx = with(menuDensity) { 16.dp.roundToPx() }
    var menuHeightPx by remember { mutableStateOf(0) }
    var menuComposed by remember { mutableStateOf(false) }
    var menuHasOpened by remember { mutableStateOf(false) }
    val menuOffsetY = remember { mutableFloatStateOf(Float.MAX_VALUE) }
    var menuCloseVelocity by remember { mutableFloatStateOf(0f) }
    var menuAnimationJob by remember { mutableStateOf<Job?>(null) }
    val menuTravelPx = menuHeightPx + menuClearancePx
    val menuProgress = if (menuTravelPx > 0) {
        (1f - menuOffsetY.floatValue / menuTravelPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    suspend fun animateMenuOffsetTo(target: Float, velocity: Float = 0f) {
        Animatable(
            menuOffsetY.floatValue.coerceIn(
                0f, menuTravelPx.toFloat().coerceAtLeast(0f),
            ),
        ).animateTo(
            targetValue = target,
            animationSpec = if (velocity != 0f) {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            } else {
                tween(220)
            },
            initialVelocity = velocity,
        ) {
            menuOffsetY.floatValue = value
        }
    }
    LaunchedEffect(showMenuSheet) {
        menuAnimationJob = coroutineContext[Job]
        if (showMenuSheet) {
            menuComposed = true
            // Re-opened mid-close (hamburger toggle): slide back
            // up from wherever the sheet currently is.
            if (menuHasOpened &&
                menuOffsetY.floatValue > 0f &&
                menuOffsetY.floatValue != Float.MAX_VALUE
            ) {
                animateMenuOffsetTo(0f)
            }
        } else if (menuComposed) {
            val travel = menuTravelPx.toFloat()
            if (travel > 0f && menuOffsetY.floatValue < travel) {
                animateMenuOffsetTo(travel, menuCloseVelocity)
            }
            menuComposed = false
            menuHasOpened = false
            menuHeightPx = 0
            menuOffsetY.floatValue = Float.MAX_VALUE
            menuCloseVelocity = 0f
        }
    }
    LaunchedEffect(menuComposed, menuHeightPx, showMenuSheet) {
        if (showMenuSheet && menuComposed &&
            menuHeightPx > 0 && !menuHasOpened
        ) {
            menuHasOpened = true
            menuOffsetY.floatValue = menuTravelPx.toFloat()
            animateMenuOffsetTo(0f)
        }
    }
    BackHandler(enabled = showMenuSheet) { showMenuSheet = false }
    if (menuComposed) {
    Box(
        Modifier.fillMaxSize()
            .then(
                if (!showMenuSheet) {
                    Modifier.clearAndSetSemantics { }
                } else {
                    Modifier
                },
            ),
    ) {
        // Scrim, stopping above the bottom bar as in the mockup. It
        // is only clickable while the menu is open: a disabled
        // clickable would still swallow touches meant for the page.
        Box(
            Modifier.fillMaxSize()
                .padding(bottom = BrowserMenuSheet.BOTTOM_BAR_DP.dp)
                .navigationBarsPadding()
                .background(Color.Black.copy(alpha = 0.32f * menuProgress))
                .then(
                    if (showMenuSheet) {
                        Modifier.clickable { showMenuSheet = false }
                    } else {
                        Modifier
                    },
                ),
        )
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
            modifier = Modifier.align(Alignment.BottomCenter)
                // Measure BEFORE the bottom padding: menuHeightPx is
                // the whole footprint (sheet + bottom bar + nav-bar
                // inset), so the closed offset travels all of it and
                // no strip of the closing sheet covers the bottom
                // bar. Measuring after the padding was the bug that
                // hid the bottom bar behind the sheet's top edge.
                .onSizeChanged { menuHeightPx = it.height }
                .padding(bottom = BrowserMenuSheet.BOTTOM_BAR_DP.dp)
                .navigationBarsPadding()
                .fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.88f).dp)
                // Translation in the draw phase, not layout: a
                // drag frame never re-measures the sheet.
                .graphicsLayer {
                    translationY = if (menuHeightPx == 0) {
                        0f
                    } else {
                        menuOffsetY.floatValue.coerceIn(
                            0f, menuTravelPx.toFloat(),
                        )
                    }
                    alpha = if (menuHeightPx == 0) 0f else 1f
                }
                // Closed (or closing) sheet takes no touches at all:
                // cells, scroll and switches must never swallow taps
                // meant for the page or the bottom bar.
                .then(
                    if (BrowserMenuSheet.interactive(showMenuSheet)) {
                        Modifier
                    } else {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                        .changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                ),
        ) {
            Column(
                Modifier.fillMaxWidth().imePadding(),
            ) {
                // Drag handle: pull down to dismiss.
                Box(
                    Modifier.fillMaxWidth().height(28.dp)
                        .draggable(
                            state = rememberDraggableState { delta ->
                                menuOffsetY.floatValue =
                                    (menuOffsetY.floatValue + delta).coerceIn(
                                        0f,
                                        menuTravelPx.toFloat()
                                            .coerceAtLeast(0f),
                                    )
                            },
                            orientation = Orientation.Vertical,
                            enabled = showMenuSheet,
                            onDragStarted = { menuAnimationJob?.cancel() },
                            onDragStopped = { velocity ->
                                val positionalThreshold =
                                    with(menuDensity) { 96.dp.toPx() }
                                val velocityThreshold =
                                    with(menuDensity) { 125.dp.toPx() }
                                if (BrowserMenuSheet.shouldCloseOnRelease(
                                        dragYPx = menuOffsetY.floatValue,
                                        velocityYPxPerSec = velocity,
                                        positionalThresholdPx =
                                            positionalThreshold,
                                        velocityThresholdPxPerSec =
                                            velocityThreshold,
                                    )
                                ) {
                                    menuCloseVelocity = velocity
                                    showMenuSheet = false
                                } else {
                                    menuAnimationJob = scope.launch {
                                        animateMenuOffsetTo(0f, velocity)
                                    }
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(width = 36.dp, height = 4.dp)
                            .background(
                                MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(2.dp),
                            ),
                    )
                }
                Column(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (taskBrief != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        ) {
                            Text(
                                taskBrief ?: "",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    BrowserMenuGroupTitle("FREQUENTLY USED")
                    Row(Modifier.fillMaxWidth()) {
                        BrowserMenuCell(
                            title = "History",
                            prominent = true,
                            onClick = {
                                showMenuSheet = false
                                showHistorySheet = true
                            },
                        ) {
                            Icon(Icons.Outlined.History, contentDescription = null, modifier = Modifier.size(28.dp))
                        }
                        BrowserMenuCell(
                            title = "Bookmarks",
                            prominent = true,
                            onClick = {
                                showMenuSheet = false
                                showBookmarksSheet = true
                            },
                        ) {
                            Icon(Icons.Outlined.StarBorder, contentDescription = null, modifier = Modifier.size(28.dp))
                        }
                        BrowserMenuCell(
                            title = "Downloads",
                            prominent = true,
                            onClick = {
                                showMenuSheet = false
                                showDownloadsSheet = true
                            },
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(28.dp))
                        }
                        BrowserMenuCell(
                            title = "New tab",
                            prominent = true,
                            onClick = {
                                showMenuSheet = false
                                scope.launch { session.openUserTab(TabMode.USER) }
                            },
                        ) {
                            Icon(Icons.Outlined.AddBox, contentDescription = null, modifier = Modifier.size(28.dp))
                        }
                    }
                    BrowserMenuGroupTitle("THIS PAGE")
                    // Two rows of four (Duy, 24/12/2026):
                    // Bookmark page, Add to shortcuts, Reload,
                    // New incognito / Find in page, Share link,
                    // Copy link, Record script.
                    Row(Modifier.fillMaxWidth()) {
                        BrowserMenuCell(
                            title = if (isBookmarked) "Remove bookmark" else "Bookmark page",
                            enabled = currentUrl.isNotBlank() && currentUrl != "about:blank",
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
                                showMenuSheet = false
                            },
                        ) {
                            Icon(
                                if (isBookmarked) Icons.Default.Star else Icons.Outlined.BookmarkBorder,
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        BrowserMenuCell(
                            title = "Add to shortcuts",
                            enabled = currentUrl.startsWith("http://") ||
                                currentUrl.startsWith("https://"),
                            onClick = {
                                showMenuSheet = false
                                val existing = shortcuts.firstOrNull {
                                    it.url == Shortcuts.normalizeUrl(
                                        currentUrl,
                                    )
                                }
                                shortcutDraft = if (existing != null) {
                                    ShortcutDraft(
                                        existing.id,
                                        existing.name,
                                        existing.url,
                                    )
                                } else {
                                    ShortcutDraft(
                                        null,
                                        currentTitle
                                            ?: AddressInput
                                                .hostOf(currentUrl),
                                        currentUrl,
                                    )
                                }
                            },
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        BrowserMenuCell(
                            title = if (activeTab?.loading == true) "Stop loading" else "Reload",
                            onClick = {
                                showMenuSheet = false
                                reloadOrStop()
                            },
                        ) {
                            Icon(
                                if (activeTab?.loading == true) {
                                    Icons.Default.Stop
                                } else {
                                    Icons.Outlined.Refresh
                                },
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        BrowserMenuCell(
                            title = "New incognito tab",
                            enabled = session.incognitoSupported,
                            onClick = {
                                showMenuSheet = false
                                scope.launch { session.openUserTab(TabMode.INCOGNITO) }
                            },
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_incognito),
                                contentDescription = null,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        BrowserMenuCell(
                            title = "Find in page",
                            onClick = {
                                showMenuSheet = false
                                showFindBar = true
                            },
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Share link",
                            enabled = currentUrl.isNotBlank(),
                            onClick = {
                                showMenuSheet = false
                                shareLink(context, currentUrl, currentTitle)
                            },
                        ) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Copy link",
                            enabled = currentUrl.isNotBlank(),
                            onClick = {
                                clipboard.setText(AnnotatedString(currentUrl))
                                toast(context, "Link copied")
                                showMenuSheet = false
                            },
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = if (motionRecording != null) "Stop recording" else "Record script",
                            subtitle = if (motionRecording != null) {
                                motionRecording?.profile?.let {
                                    "${it.effectiveSegments().size} segment(s) captured"
                                } ?: "Tap to stop"
                            } else {
                                null
                            },
                            onClick = {
                                showMenuSheet = false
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
                        ) {
                            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.size(24.dp)
                                        .border(
                                            2.dp,
                                            MaterialTheme.colorScheme.primary,
                                            CircleShape,
                                        ),
                                )
                                Box(
                                    Modifier.size(8.dp)
                                        .background(
                                            MaterialTheme.colorScheme.primary,
                                            CircleShape,
                                        ),
                                )
                                Box(
                                    Modifier.size(9.dp)
                                        .align(Alignment.TopEnd)
                                        .background(
                                            MaterialTheme.colorScheme.error,
                                            CircleShape,
                                        ),
                                )
                            }
                        }
                    }
                    BrowserMenuGroupTitle("FOR THIS SITE")
                    val adBlockHost = AddressInput.hostOf(currentUrl)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BrowserMenuToggleCard(
                            title = "Desktop site",
                            description = "Overrides the user agent setting while on",
                            checked = activeTab?.desktopSite == true,
                            onCheckedChange = { enabled ->
                                val tabId = activeTab?.id
                                if (tabId != null) {
                                    scope.launch { session.setDesktopSite(tabId, enabled) }
                                }
                            },
                        ) {
                            Icon(
                                Icons.Outlined.DesktopWindows,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        val siteAllowlisted = remember(adBlockHost, adBlockTick) {
                            adBlockHost.isNotBlank() &&
                                session.isAdBlockAllowlisted(adBlockHost)
                        }
                        val blockedCount = remember(adBlockHost, adBlockTick) {
                            if (adBlockHost.isBlank()) 0
                            else session.blockedCountOnActivePage()
                        }
                        BrowserMenuToggleCard(
                            title = "Block ads on this site",
                            description = when {
                                adBlockHost.isBlank() -> "Open a page first"
                                !browserSettings.adBlock ->
                                    "Block ads and trackers is off"
                                siteAllowlisted -> "Off for $adBlockHost"
                                else -> "$blockedCount blocked on this page"
                            },
                            checked = AdBlockingPolicy.siteCardChecked(
                                browserSettings.adBlock,
                                adBlockHost.isNotBlank(),
                                siteAllowlisted,
                            ),
                            enabled = AdBlockingPolicy.siteCardEnabled(
                                browserSettings.adBlock,
                                adBlockHost.isNotBlank(),
                            ),
                            onCheckedChange = { enabled ->
                                session.setAdBlockAllowlisted(adBlockHost, !enabled)
                                adBlockTick++
                                showMenuSheet = false
                                reloadOrStop()
                            },
                        ) {
                            Icon(
                                Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    // Strict state for this site, under the two
                    // cards. Always shown for a real site; the
                    // switch only flips while Strict is on for
                    // the whole browser.
                    if (StrictSiteToggle.visible(adBlockHost)) {
                        val strictEnabled = StrictSiteToggle.enabled(
                            browserSettings.privacyMode,
                        )
                        val normalHosts = remember(
                            adBlockHost, adBlockTick, showMenuSheet,
                        ) {
                            session.strictWhitelistHosts().toSet()
                        }
                        val strictOn = StrictSiteToggle.checked(
                            browserSettings.privacyMode,
                            adBlockHost, normalHosts,
                        )
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(top = 12.dp)
                                .background(
                                    MaterialTheme.colorScheme
                                        .surfaceContainerLowest,
                                    RoundedCornerShape(16.dp),
                                )
                                .border(
                                    BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme
                                            .outlineVariant,
                                    ),
                                    RoundedCornerShape(16.dp),
                                )
                                .clickable(enabled = strictEnabled) {
                                    session.setStrictWhitelistHost(
                                        adBlockHost, strictOn,
                                    )
                                    adBlockTick++
                                    showMenuSheet = false
                                    scope.launch {
                                        session.reload(agentDriven = false)
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Strict for this site",
                                    fontSize = 15.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    when {
                                        strictOn ->
                                            "Strict rules on $adBlockHost"
                                        !strictEnabled ->
                                            "Normal rules · Strict " +
                                                "is off in Settings"
                                        else ->
                                            "Normal rules on $adBlockHost"
                                    },
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = strictOn,
                                enabled = strictEnabled,
                                onCheckedChange = { on ->
                                    session.setStrictWhitelistHost(
                                        adBlockHost, !on,
                                    )
                                    adBlockTick++
                                    showMenuSheet = false
                                    scope.launch {
                                        session.reload(agentDriven = false)
                                    }
                                },
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 16.dp))
                    BrowserMenuGroupTitle("AI FEATURES")
                    Row(Modifier.fillMaxWidth()) {
                        BrowserMenuCell(
                            title = "Select elements",
                            onClick = {
                                showMenuSheet = false
                                selecting = true
                                scope.launch { session.evaluateForUi(SELECT_INSTALL_JS) }
                            },
                        ) {
                            Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Screenshot to Main",
                            onClick = {
                                showMenuSheet = false
                                scope.launch {
                                    // Let the sheet leave the composited
                                    // frame before PixelCopy captures.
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
                        ) {
                            Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Screenshot part of the page",
                            onClick = {
                                showMenuSheet = false
                                // Capturing a region is a brief to Main,
                                // not driving, so it never takes over.
                                dragStart = null
                                dragEnd = null
                                capturing = true
                            },
                        ) {
                            Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Brief for Main",
                            onClick = {
                                showMenuSheet = false
                                scope.launch {
                                    // Plain page text for the preview —
                                    // never the ref-numbered snapshot.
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
                        ) {
                            Icon(Icons.Outlined.EditNote, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                    BrowserMenuGroupTitle("OTHER")
                    Row(Modifier.fillMaxWidth()) {
                        BrowserMenuCell(
                            title = "Copy page log",
                            onClick = {
                                val log = session.pageLogText()
                                if (log.isBlank()) {
                                    toast(context, "No page log yet")
                                } else {
                                    clipboard.setText(AnnotatedString(log))
                                    toast(context, "Page log copied")
                                }
                                showMenuSheet = false
                            },
                        ) {
                            Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Export page log",
                            onClick = {
                                val log = session.pageLogText()
                                if (log.isBlank()) {
                                    toast(context, "No page log yet")
                                } else {
                                    exportPageLog(context, log)
                                }
                                showMenuSheet = false
                            },
                        ) {
                            Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Browser settings",
                            onClick = {
                                showMenuSheet = false
                                browserSettings = session.browserSettings()
                                settingsPage = BrowserSettingsPage.ROOT
                                showBrowserSettings = true
                            },
                        ) {
                            Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                        BrowserMenuCell(
                            title = "Clear browsing data",
                            destructive = true,
                            onClick = {
                                showMenuSheet = false
                                showClearDataDialog = true
                            },
                        ) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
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

    // ---------- Tab grid (full screen, Duy 24/12/2026) ----------
    // Two-column cards: title, favicon or letter, mode icon,
    // close button that stays in the grid with Undo, a border
    // on the viewed tab, "Search your tabs", + for a new tab
    // and the Incognito button. History is its own screen,
    // never part of this grid.
    if (showTabsSheet) {
        var tabQuery by remember { mutableStateOf("") }
        // Undo belongs to the tab closed in this grid visit
        // only; an incognito/blank close records nothing and
        // must not resurrect an older Undo bar.
        var undoClosedUrl by remember { mutableStateOf<String?>(null) }
        BackHandler { showTabsSheet = false }
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                Modifier.fillMaxSize().statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Tabs",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        showTabsSheet = false
                        scope.launch { session.openUserTab(TabMode.USER) }
                    }) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "New tab",
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            showTabsSheet = false
                            scope.launch {
                                session.openUserTab(TabMode.INCOGNITO)
                            }
                        },
                        enabled = session.incognitoSupported,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_incognito),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Incognito", maxLines = 1)
                    }
                    IconButton(onClick = { showTabsSheet = false }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close tab list",
                        )
                    }
                }
                if (!session.incognitoSupported) {
                    Text(
                        "Incognito tabs are not available on this device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = tabQuery,
                    onValueChange = { tabQuery = it },
                    singleLine = true,
                    placeholder = { Text("Search your tabs") },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null)
                    },
                    trailingIcon = if (tabQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { tabQuery = "" }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Clear search",
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                val shownTabs = TabGridPolicy.filterTabs(tabs, tabQuery)
                if (shownTabs.isEmpty()) {
                    Text(
                        "No tabs match.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(shownTabs, key = { it.id }) { tab ->
                        val favicon = remember(tab.id, tab.url, libraryTick) {
                            session.tabFavicon(tab.id)
                                ?: storedFavicon(session.store, tab.url)
                        }
                        Surface(
                            color = MaterialTheme.colorScheme
                                .surfaceContainerLow,
                            shape = MaterialTheme.shapes.large,
                            border = if (tab.isActive) {
                                BorderStroke(
                                    2.dp,
                                    MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    showTabsSheet = false
                                    scope.launch {
                                        session.switchTabByUser(tab.id)
                                    }
                                },
                        ) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    FaviconOrLetter(
                                        bitmap = favicon,
                                        label = tab.name,
                                        size = 36.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    ModeIcon(
                                        tab.mode,
                                        contentDescription =
                                            modeLabel(tab.mode),
                                        modifier = Modifier.size(18.dp),
                                        tint = if (tab.isActive) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme
                                                .onSurfaceVariant
                                        },
                                    )
                                    Spacer(Modifier.weight(1f))
                                    if (tab.loading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            // Stay in the grid; Undo
                                            // below brings it back.
                                            scope.launch {
                                                val before =
                                                    session.lastClosedTab()
                                                session.closeTabByUser(tab.id)
                                                val after =
                                                    session.lastClosedTab()
                                                undoClosedUrl =
                                                    if (after != null &&
                                                        after != before
                                                    ) {
                                                        after.url
                                                    } else {
                                                        null
                                                    }
                                                libraryTick++
                                            }
                                        },
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Close tab",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Text(
                                    tab.name,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (tab.isActive) {
                                        FontWeight.SemiBold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    style = MaterialTheme.typography
                                        .bodyMedium,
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
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                val closedTab = session.lastClosedTab()
                    ?.takeIf { it.url == undoClosedUrl }
                if (closedTab != null) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme
                            .surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(
                                horizontal = 12.dp, vertical = 4.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Closed " + closedTab.title.ifBlank {
                                    AddressInput.hostOf(closedTab.url)
                                        .ifBlank { closedTab.url }
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    // Undo stays in the grid: the
                                    // card returns, viewed tab
                                    // does not change.
                                    session.reopenClosedTab(activate = false)
                                    undoClosedUrl = null
                                    libraryTick++
                                }
                            }) { Text("Undo") }
                        }
                    }
                }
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

    // ---------- Stop confirmation: Stop ends the run, unlike Take over. ----------
    if (showStopConfirm) {
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            text = {
                Text(
                    if (agentStatusMode == AgentStatusMode.WORKING_WEB) {
                        "Stop the browsing task? The page stays open."
                    } else {
                        "Stop the agent? It is not using the browser right now."
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStopConfirm = false
                        if (agentStatusMode == AgentStatusMode.WORKING_WEB) {
                            // Ends the browser task and, through
                            // onUserStopBrowser, the driving run.
                            session.stop()
                        } else {
                            // Non-web run: stop it through the same
                            // engine/sub mechanisms Chat uses. The
                            // resolved conversation when it is the
                            // one running, otherwise every active
                            // run the status strip is reporting.
                            val cid = resolvedCid
                            val resolvedRunning = cid != null &&
                                (cid in generatingCids ||
                                    activeSubs.keys.any {
                                        it.conversationId == cid
                                    })
                            val targets = if (resolvedRunning) {
                                setOf(cid!!)
                            } else {
                                generatingCids +
                                    activeSubs.keys.map { it.conversationId }
                            }
                            targets.forEach { target ->
                                if (target in generatingCids) {
                                    container.engine.stop(target)
                                }
                                activeSubs.keys
                                    .filter { it.conversationId == target }
                                    .forEach { key ->
                                        container.subRunner.stopSub(
                                            key.conversationId, key.agentId,
                                        )
                                    }
                            }
                        }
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

    // ---------- History (full-screen bottom sheet, separate
    // from the tab grid, Duy 24/12/2026): search, tap to open.
    // Swipe down or Back closes it. ----------
    if (showHistorySheet) {
        var historyQuery by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
            ),
        ) {
            Column(
                Modifier.fillMaxWidth().fillMaxHeight(0.96f)
                    .navigationBarsPadding().imePadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "History",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        session.store?.clearHistory(0)
                        libraryTick++
                    }) { Text("Clear all") }
                    IconButton(onClick = { showHistorySheet = false }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close history",
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = historyQuery,
                    onValueChange = { historyQuery = it },
                    singleLine = true,
                    placeholder = { Text("Search history") },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null)
                    },
                    trailingIcon = if (historyQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { historyQuery = "" }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Clear search",
                                )
                            }
                        }
                    } else {
                        null
                    },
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
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(
                        entries,
                        key = { it.url + "|" + it.visitedAt },
                    ) { entry ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    showHistorySheet = false
                                    goTo(entry.url)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val favicon = remember(entry.url, libraryTick) {
                                storedFavicon(session.store, entry.url)
                            }
                            FaviconOrLetter(
                                bitmap = favicon,
                                label = entry.title.ifBlank { entry.url },
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.title.ifBlank { entry.url },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography
                                        .bodyMedium,
                                )
                                Text(
                                    entry.url,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    session.store?.deleteHistory(
                                        entry.url, entry.visitedAt,
                                    )
                                    libraryTick++
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription =
                                        "Remove from history",
                                )
                            }
                        }
                    }
                }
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
                if (req.warning != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        req.warning,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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

    // ---------- Shortcuts editor + long-press menu ----------
    shortcutDraft?.let { draft ->
        ShortcutEditorSheet(
            draft = draft,
            bookmarks = remember(libraryTick, shortcutTick) {
                session.store?.bookmarks().orEmpty()
            },
            history = remember(libraryTick, shortcutTick) {
                session.store?.history().orEmpty()
            },
            duplicateOf = { url -> session.store?.shortcutForUrl(url) },
            onDismiss = { shortcutDraft = null },
            onSave = { name, url ->
                val store = session.store
                if (store == null) {
                    toast(context, "Shortcuts are not available.")
                } else if (draft.id == null) {
                    when (store.addShortcut(name, url)) {
                        ShortcutAddResult.ADDED ->
                            toast(context, "Shortcut added")
                        ShortcutAddResult.UPDATED_EXISTING ->
                            toast(context, "Shortcut updated")
                        ShortcutAddResult.INVALID ->
                            toast(context, "Enter a web address, like example.com")
                    }
                } else {
                    when (store.editShortcut(draft.id, name, url)) {
                        ShortcutEditResult.UPDATED ->
                            toast(context, "Shortcut saved")
                        ShortcutEditResult.MERGED_DUPLICATE ->
                            toast(
                                context,
                                "Saved. The duplicate shortcut was removed.",
                            )
                        ShortcutEditResult.NOT_FOUND ->
                            toast(context, "That shortcut is gone.")
                        ShortcutEditResult.INVALID ->
                            toast(context, "Enter a web address, like example.com")
                    }
                }
                shortcutTick++
                shortcutDraft = null
            },
        )
    }
    shortcutMenuFor?.let { entry ->
        val index = shortcuts.indexOfFirst { it.id == entry.id }
        AlertDialog(
            onDismissRequest = { shortcutMenuFor = null },
            title = { Text(entry.name, maxLines = 1) },
            text = {
                Column {
                    Text(
                        AddressInput.hostOf(entry.url).ifBlank { entry.url },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            shortcutMenuFor = null
                            shortcutDraft = ShortcutDraft(
                                entry.id, entry.name, entry.url,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Edit", modifier = Modifier.fillMaxWidth()) }
                    TextButton(
                        onClick = {
                            session.store?.moveShortcut(entry.id, -1)
                            shortcutTick++
                            shortcutMenuFor = null
                        },
                        enabled = index > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Move earlier",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TextButton(
                        onClick = {
                            session.store?.moveShortcut(entry.id, 1)
                            shortcutTick++
                            shortcutMenuFor = null
                        },
                        enabled = index in 0 until shortcuts.lastIndex,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Move later",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    TextButton(
                        onClick = {
                            session.store?.removeShortcut(entry.id)
                            shortcutTick++
                            shortcutMenuFor = null
                            toast(context, "Shortcut deleted")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "Delete",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { shortcutMenuFor = null }) {
                    Text("Cancel")
                }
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
                                    scope.launch {
                                        session.openUserTab(
                                            activeMode, it, activeTab?.id,
                                        )
                                    }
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
                                    scope.launch {
                                        session.openUserTab(
                                            activeMode, it, activeTab?.id,
                                        )
                                    }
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
    // Its own full screen (not a sheet), grouped Basics / Advanced
    // / Agent (Duy, 22/12/2026): tapping an item opens its own
    // sub-screen, Back goes one level. No Diagnostics anywhere —
    // Browser log and Typing log were removed from the app. Every
    // change saves immediately, as before.
    if (showBrowserSettings) {
        var draft by remember { mutableStateOf(session.browserSettings()) }
        fun saveSettings(updated: BrowserSettings) {
            draft = updated
            browserSettings = updated
            session.saveBrowserSettings(updated)
        }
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
        val popupAllowSites = remember(libraryTick) {
            session.popupAllowSites()
        }
        val popupGrantEntries = remember(libraryTick) {
            session.popupAllowGrantEntries()
        }
        val strictWhitelist = remember(libraryTick) {
            session.strictWhitelistHosts()
        }
        val currentSiteHost = remember(libraryTick) {
            session.currentSiteHost()
        }
        val filterStatuses by AdBlockManager.statuses.collectAsState()
        val customFilterLists by AdBlockManager.customLists.collectAsState()
        val userFiltersEnabled by
            AdBlockManager.userFiltersEnabled.collectAsState()
        val knownHosts = remember(libraryTick) { session.knownHosts() }
        val savedPasswordCount = remember(libraryTick, settingsPage) {
            container.browserVault.listHosts().size
        }
        var showStrictPopup by remember { mutableStateOf(false) }
        var filterSearch by remember { mutableStateOf("") }
        var showAddFilterUrl by remember { mutableStateOf(false) }
        var addFilterUrlText by remember { mutableStateOf("") }
        var addFilterError by remember { mutableStateOf<String?>(null) }
        var addingFilterList by remember { mutableStateOf(false) }
        var userFiltersDraft by remember { mutableStateOf("") }
        var normalRulesSearch by remember { mutableStateOf("") }
        var clearSearch by remember { mutableStateOf("") }
        var clearSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
        var clearCategories by remember {
            mutableStateOf(ClearCategory.entries.toSet())
        }
        var showClearPopup by remember { mutableStateOf(false) }
        var siteDataSites by remember {
            mutableStateOf<List<SiteDataSite>?>(null)
        }
        var sharedCacheBytes by remember { mutableStateOf(0L) }
        LaunchedEffect(settingsPage) {
            if (settingsPage == BrowserSettingsPage.FILTER_LISTS ||
                settingsPage == BrowserSettingsPage.USER_FILTERS
            ) {
                session.ensureFilterListsReady()
            }
            if (settingsPage == BrowserSettingsPage.USER_FILTERS) {
                userFiltersDraft = AdBlockManager.userFiltersText()
            }
            if (settingsPage == BrowserSettingsPage.CLEAR_SITE_DATA) {
                session.siteDataSites { sites ->
                    Handler(Looper.getMainLooper()).post {
                        siteDataSites = sites
                    }
                }
                sharedCacheBytes = withContext(Dispatchers.IO) {
                    session.sharedCacheBytes()
                }
            }
        }
        // Import a filter list from a file the user picks.
        val importFilterFile = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            if (uri != null) {
                addingFilterList = true
                addFilterError = null
                scope.launch {
                    val read = withContext(Dispatchers.IO) {
                        runCatching {
                            var name = uri.lastPathSegment ?: "Imported list"
                            context.contentResolver.query(
                                uri, null, null, null, null,
                            )?.use { cursor ->
                                val index = cursor.getColumnIndex(
                                    OpenableColumns.DISPLAY_NAME,
                                )
                                if (index >= 0 && cursor.moveToFirst()) {
                                    cursor.getString(index)?.let { name = it }
                                }
                            }
                            val bytes = context.contentResolver
                                .openInputStream(uri)?.use { input ->
                                    val out = ByteArrayOutputStream()
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        out.write(buffer, 0, count)
                                        if (out.size() >
                                            AdFilterLists.MAX_LIST_BYTES
                                        ) break
                                    }
                                    out.toByteArray()
                                } ?: error("the file could not be opened")
                            name to String(bytes, Charsets.UTF_8)
                        }
                    }
                    read.onSuccess { (name, text) ->
                        AdBlockManager.addCustomListFromFile(name, text) { error ->
                            Handler(Looper.getMainLooper()).post {
                                addingFilterList = false
                                addFilterError = error
                                if (error == null) {
                                    toast(context, "Filter list added.")
                                }
                            }
                        }
                    }.onFailure { e ->
                        addingFilterList = false
                        addFilterError =
                            "The file could not be read: ${e.message}"
                    }
                }
            }
        }
        fun expiryLabels(entries: List<TimedGrant>): Map<String, String> {
            val now = System.currentTimeMillis()
            return entries.filter { it.grantedAt > 0 }
                .flatMap { entry ->
                    val label = GrantExpiry.expiryLabel(entry.grantedAt, now)
                    listOf(entry.host to label, "www.${entry.host}" to label)
                }.toMap()
        }
        val agentUseExpiry = remember(libraryTick) {
            expiryLabels(session.agentUseGrantEntries())
        }
        val fillExpiry = remember(libraryTick) {
            expiryLabels(session.fillGrantEntries())
        }
        val sendExpiry = remember(libraryTick) {
            expiryLabels(session.sendGrantEntries())
        }
        val downloadExpiry = remember(libraryTick) {
            expiryLabels(session.downloadGrantEntries())
        }
        val fillGrants = remember(libraryTick) { session.fillGrants() }
        val fillGrantHosts = fillGrants.first
            .map { it.removePrefix("www.") }.toSortedSet()
        val sendGrants = remember(libraryTick) { session.sendGrants() }
        val sendGrantHosts = sendGrants.first
            .map { it.removePrefix("www.") }.toSortedSet()
        val uploadGrants = remember(libraryTick) { session.uploadGrants() }
        val uploadGrantHosts = uploadGrants.first
            .map { it.removePrefix("www.") }.toSortedSet()
        val uploadExpiry = remember(libraryTick) {
            expiryLabels(session.uploadGrantEntries())
        }
        val fieldFillingRules = remember(libraryTick) {
            session.fieldFillingRules()
        }
        var homeDraft by remember { mutableStateOf(draft.homePage) }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxSize()) {
                TovTopBar(
                    title = { Text(settingsPage.title) },
                    navigationIcon = {
                        IconButton(onClick = {
                            if (settingsPage == BrowserSettingsPage.PASSWORDS &&
                                passwordsNav != PasswordsNav.List
                            ) {
                                passwordsNav = passwordsBackTarget(passwordsNav)
                            } else if (settingsPage == BrowserSettingsPage.ROOT) {
                                showBrowserSettings = false
                            } else {
                                settingsPage =
                                    BrowserSettingsHierarchy.parentOf(settingsPage)
                            }
                        }) {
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
                    when (settingsPage) {
                        BrowserSettingsPage.ROOT -> {
                            BrowserSettingsHierarchy.groups.forEach { group ->
                                SectionTitle(group.title)
                                BrowserSettingsCard {
                                    group.pages.forEachIndexed { index, page ->
                                        if (index > 0) SettingsRowDivider()
                                        SettingsRow(
                                            page.title,
                                            when (page) {
                                                BrowserSettingsPage.SEARCH_ENGINE ->
                                                    draft.searchEngine.label
                                                BrowserSettingsPage.PRIVACY ->
                                                    draft.privacyMode.label
                                                BrowserSettingsPage.DOWNLOADS ->
                                                    settingsFolder?.label ?: ""
                                                BrowserSettingsPage.HOMEPAGE ->
                                                    draft.homePage
                                                BrowserSettingsPage.TABS ->
                                                    if (draft.restoreTabs) "On" else "Off"
                                                BrowserSettingsPage.DISPLAY ->
                                                    "${draft.textZoom}%"
                                                BrowserSettingsPage.USER_AGENT ->
                                                    draft.userAgent.label
                                                BrowserSettingsPage.AGENT_DOWNLOADS ->
                                                    agentSettingsFolder?.label ?: ""
                                                BrowserSettingsPage.SAVED_SCRIPTS ->
                                                    when (savedScriptCount) {
                                                        0 -> "None yet"
                                                        1 -> "1 saved"
                                                        else -> "$savedScriptCount saved"
                                                    }
                                                BrowserSettingsPage.TYPING ->
                                                    if (draft.typingSimulationEnabled) {
                                                        "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}" +
                                                            " / x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}"
                                                    } else {
                                                        "Off"
                                                    }
                                                BrowserSettingsPage.AGENT_ACTION_CHECKER ->
                                                    if (draft.actionCheckerEnabled) {
                                                        "On"
                                                    } else {
                                                        "Off"
                                                    }
                                                BrowserSettingsPage.AGENT_EFFICIENCY ->
                                                    "Image " +
                                                        (if (draft.autoScreenshotAfterMotionEnabled) {
                                                            "on"
                                                        } else {
                                                            "off"
                                                        }) +
                                                        " · Quick batch " +
                                                        (if (draft.quickBatchActionEnabled) {
                                                            "on"
                                                        } else {
                                                            "off"
                                                        })
                                                else -> ""
                                            },
                                        ) { settingsPage = page }
                                    }
                                }
                            }
                        }
                        BrowserSettingsPage.SEARCH_ENGINE -> {
                            BrowserSettingsCard {
                                SearchEngine.entries.forEachIndexed { index, engine ->
                                    if (index > 0) SettingsRowDivider()
                                    BrowserChoiceRow(
                                        engine.label,
                                        selected = draft.searchEngine == engine,
                                    ) { saveSettings(draft.copy(searchEngine = engine)) }
                                }
                            }
                        }
                        BrowserSettingsPage.PRIVACY -> {
                            BrowserSettingsCard {
                                SettingsRow(
                                    "Passwords",
                                    passwordCountLabel(savedPasswordCount),
                                ) {
                                    passwordsNav = PasswordsNav.List
                                    settingsPage =
                                        BrowserSettingsPage.PASSWORDS
                                }
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Offer to save passwords", null,
                                    draft.offerToSavePasswords,
                                ) {
                                    saveSettings(
                                        draft.copy(offerToSavePasswords = it),
                                    )
                                }
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Autofill", null,
                                    draft.passwordAutofill,
                                ) {
                                    saveSettings(
                                        draft.copy(passwordAutofill = it),
                                    )
                                }
                            }
                            SectionTitle("Privacy mode")
                            BrowserSettingsCard {
                                BrowserChoiceRow(
                                    "Normal",
                                    selected = draft.privacyMode ==
                                        PrivacyMode.NORMAL,
                                ) {
                                    saveSettings(
                                        draft.copy(
                                            privacyMode = PrivacyMode.NORMAL,
                                        ),
                                    )
                                }
                                SettingsRowDivider()
                                BrowserChoiceRow(
                                    "Strict",
                                    selected = draft.privacyMode ==
                                        PrivacyMode.STRICT,
                                ) {
                                    if (draft.privacyMode !=
                                        PrivacyMode.STRICT
                                    ) {
                                        showStrictPopup = true
                                    }
                                }
                                if (draft.privacyMode == PrivacyMode.STRICT) {
                                    SettingsRowDivider()
                                    SettingsRow(
                                        "Sites using Normal rules",
                                        if (strictWhitelist.isEmpty()) {
                                            "None"
                                        } else {
                                            "${strictWhitelist.size} sites"
                                        },
                                    ) {
                                        settingsPage =
                                            BrowserSettingsPage
                                                .SITES_NORMAL_RULES
                                    }
                                }
                            }
                            if (showStrictPopup) {
                                AlertDialog(
                                    onDismissRequest = {
                                        showStrictPopup = false
                                    },
                                    title = { Text("Turn on Strict?") },
                                    text = {
                                        Column(
                                            verticalArrangement =
                                                Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                "• Other sites' cookies " +
                                                    "are blocked",
                                            )
                                            Text(
                                                "• HTTP addresses are " +
                                                    "upgraded to HTTPS",
                                            )
                                            Text(
                                                "• Mixed content is blocked",
                                            )
                                            Text(
                                                "• The Global Privacy " +
                                                    "Control signal is sent",
                                            )
                                            Text(
                                                "• Tracking parameters " +
                                                    "are removed from " +
                                                    "addresses",
                                            )
                                            Text(
                                                "Some sites may not work " +
                                                    "correctly. You can " +
                                                    "let a site keep " +
                                                    "Normal rules.",
                                            )
                                        }
                                    },
                                    confirmButton = {
                                        Button(onClick = {
                                            showStrictPopup = false
                                            saveSettings(
                                                draft.copy(
                                                    privacyMode =
                                                        PrivacyMode.STRICT,
                                                ),
                                            )
                                        }) { Text("Turn on Strict") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = {
                                            showStrictPopup = false
                                        }) { Text("Cancel") }
                                    },
                                )
                            }
                            SectionTitle("Blocking")
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    "Block ads and trackers", null,
                                    draft.adBlock,
                                ) { saveSettings(draft.copy(adBlock = it)) }
                                SettingsRowDivider()
                                SettingsRow(
                                    "Filter lists",
                                    AdBlockingPolicy.filterListsLabel(
                                        draft.adBlock,
                                        AdBlockManager.enabledListCount(),
                                    ),
                                ) {
                                    settingsPage =
                                        BrowserSettingsPage.FILTER_LISTS
                                }
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Block pop-ups", null, draft.blockPopups,
                                ) {
                                    saveSettings(
                                        draft.copy(blockPopups = it),
                                    )
                                }
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Block tab-under redirects", null,
                                    draft.blockTabUnderRedirects,
                                ) {
                                    saveSettings(
                                        draft.copy(
                                            blockTabUnderRedirects = it,
                                        ),
                                    )
                                }
                            }
                            SectionTitle("Cookies")
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    "Hide cookie notices",
                                    if (draft.adBlock) {
                                        null
                                    } else {
                                        "Block ads and trackers is off"
                                    },
                                    AdBlockingPolicy.effectiveHideNotices(
                                        draft.adBlock, draft.hideNotices,
                                    ),
                                    enabled = draft.adBlock,
                                ) {
                                    saveSettings(
                                        draft.copy(hideNotices = it),
                                    )
                                }
                                SettingsRowDivider()
                                if (draft.privacyMode == PrivacyMode.STRICT) {
                                    BrowserToggleRow(
                                        "Block other site's cookies",
                                        "Blocked by Strict",
                                        checked = AdBlockingPolicy
                                            .blockOtherSiteCookiesChecked(
                                                strict = true,
                                                blockSelected = draft
                                                    .blockThirdPartyCookies,
                                            ),
                                        enabled = false,
                                    ) {}
                                } else {
                                    BrowserToggleRow(
                                        "Block other site's cookies", null,
                                        AdBlockingPolicy
                                            .blockOtherSiteCookiesChecked(
                                                strict = false,
                                                blockSelected = draft
                                                    .blockThirdPartyCookies,
                                            ),
                                    ) {
                                        saveSettings(
                                            draft.copy(
                                                blockThirdPartyCookies = it,
                                            ),
                                        )
                                    }
                                }
                            }
                            SectionTitle("Site data and permissions")
                            BrowserSettingsCard {
                                SettingsRow(
                                    "Clear site data",
                                    "${knownHosts.size} sites",
                                ) {
                                    settingsPage =
                                        BrowserSettingsPage.CLEAR_SITE_DATA
                                }
                                SettingsRowDivider()
                                SettingsRow(
                                    "Site permissions",
                                    "${
                                        (sitePermissions.map { it.host } +
                                            popupAllowSites).distinct().size
                                    } sites",
                                ) {
                                    settingsPage =
                                        BrowserSettingsPage.SITE_PERMISSIONS
                                }
                            }
                        }
                        BrowserSettingsPage.PASSWORDS -> {
                            BrowserPasswordsScreen(
                                vault = container.browserVault,
                                nav = passwordsNav,
                                onNavChange = { passwordsNav = it },
                                faviconForHost = { host ->
                                    storedFavicon(
                                        session.store, "https://$host",
                                    )
                                },
                            )
                        }
                        BrowserSettingsPage.FILTER_LISTS -> {
                            if (!draft.adBlock) {
                                BrowserSettingsFootnote(
                                    "Block ads and trackers is off",
                                )
                            }
                            val nowMs = System.currentTimeMillis()
                            val deviceLanguage = remember {
                                java.util.Locale.getDefault().language
                            }
                            BrowserSettingsCard {
                                OutlinedTextField(
                                    value = filterSearch,
                                    onValueChange = { filterSearch = it },
                                    label = { Text("Search lists") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            for (group in FilterListGroup.entries) {
                                val defs = AdFilterLists.inGroup(group)
                                    .filter {
                                        FilterListPolicy.matches(
                                            it, filterSearch,
                                        )
                                    }
                                if (defs.isEmpty()) continue
                                SectionTitle(group.title)
                                BrowserSettingsCard {
                                    defs.forEachIndexed { index, def ->
                                        if (index > 0) SettingsRowDivider()
                                        val status = filterStatuses[def.id]
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 8.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    def.name + if (
                                                        FilterListPolicy
                                                            .isSuggested(
                                                                def,
                                                                deviceLanguage,
                                                            )
                                                    ) {
                                                        " · Suggested"
                                                    } else {
                                                        ""
                                                    },
                                                    style = MaterialTheme
                                                        .typography.bodyLarge,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                Text(
                                                    def.description,
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                )
                                                if (status != null) {
                                                    Text(
                                                        FilterListPolicy
                                                            .metaLine(
                                                                status, nowMs,
                                                            ),
                                                        style = MaterialTheme
                                                            .typography
                                                            .bodySmall,
                                                        color = MaterialTheme
                                                            .colorScheme
                                                            .onSurfaceVariant,
                                                    )
                                                    val waitingFor = when {
                                                        !status.enabled ||
                                                            !draft.adBlock ->
                                                            null
                                                        def.bucket ==
                                                            FilterEngineBucket
                                                                .NOTICES &&
                                                            !draft.hideNotices ->
                                                            "Waiting for Hide " +
                                                                "cookie notices"
                                                        else -> null
                                                    }
                                                    if (waitingFor != null) {
                                                        Text(
                                                            waitingFor,
                                                            style = MaterialTheme
                                                                .typography
                                                                .bodySmall,
                                                            color = MaterialTheme
                                                                .colorScheme
                                                                .onSurfaceVariant,
                                                        )
                                                    }
                                                    status.lastError?.let { error ->
                                                        Text(
                                                            error,
                                                            style =
                                                                MaterialTheme
                                                                    .typography
                                                                    .bodySmall,
                                                            color =
                                                                MaterialTheme
                                                                    .colorScheme
                                                                    .error,
                                                        )
                                                    }
                                                }
                                            }
                                            if (status?.downloading == true) {
                                                CircularProgressIndicator(
                                                    Modifier.size(20.dp),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                            } else if (
                                                draft.adBlock &&
                                                status?.lastError != null &&
                                                status.enabled
                                            ) {
                                                TextButton(onClick = {
                                                    AdBlockManager
                                                        .updateListNow(def.id)
                                                }) { Text("Retry") }
                                            }
                                            Switch(
                                                checked = AdBlockingPolicy
                                                    .listChecked(
                                                        draft.adBlock,
                                                        status?.enabled
                                                            ?: def
                                                                .defaultEnabled,
                                                    ),
                                                onCheckedChange = { on ->
                                                    AdBlockManager
                                                        .setListEnabled(
                                                            def.id, on,
                                                        )
                                                },
                                                enabled = draft.adBlock,
                                            )
                                        }
                                    }
                                }
                            }
                            val visibleCustom = customFilterLists.filter {
                                filterSearch.isBlank() ||
                                    it.name.contains(
                                        filterSearch, ignoreCase = true,
                                    ) || (it.url?.contains(
                                        filterSearch, ignoreCase = true,
                                    ) == true)
                            }
                            if (visibleCustom.isNotEmpty()) {
                                SectionTitle("Your lists")
                                BrowserSettingsCard {
                                    visibleCustom.forEachIndexed { index, custom ->
                                        if (index > 0) SettingsRowDivider()
                                        val status = filterStatuses[custom.id]
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 8.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    custom.name,
                                                    style = MaterialTheme
                                                        .typography.bodyLarge,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                Text(
                                                    custom.url
                                                        ?: "Imported from file",
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow =
                                                        TextOverflow.Ellipsis,
                                                )
                                                if (status != null) {
                                                    Text(
                                                        FilterListPolicy
                                                            .metaLine(
                                                                status, nowMs,
                                                            ),
                                                        style = MaterialTheme
                                                            .typography
                                                            .bodySmall,
                                                        color = MaterialTheme
                                                            .colorScheme
                                                            .onSurfaceVariant,
                                                    )
                                                    status.lastError?.let { error ->
                                                        Text(
                                                            error,
                                                            style =
                                                                MaterialTheme
                                                                    .typography
                                                                    .bodySmall,
                                                            color =
                                                                MaterialTheme
                                                                    .colorScheme
                                                                    .error,
                                                        )
                                                    }
                                                }
                                            }
                                            TextButton(onClick = {
                                                AdBlockManager
                                                    .removeCustomList(custom.id)
                                            }) { Text("Remove") }
                                            Switch(
                                                checked = AdBlockingPolicy
                                                    .listChecked(
                                                        draft.adBlock,
                                                        custom.enabled,
                                                    ),
                                                onCheckedChange = { on ->
                                                    AdBlockManager
                                                        .setListEnabled(
                                                            custom.id, on,
                                                        )
                                                },
                                                enabled = draft.adBlock,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(16.dp))
                            if (filterSearch.isBlank() ||
                                "user filters".contains(
                                    filterSearch.lowercase(),
                                )
                            ) {
                            BrowserSettingsCard {
                                if (filterSearch.isBlank() &&
                                    draft.adBlock
                                ) {
                                SettingsActionRow("+ Add from URL") {
                                    addFilterError = null
                                    showAddFilterUrl = true
                                }
                                SettingsRowDivider()
                                SettingsActionRow("+ Add from file") {
                                    addFilterError = null
                                    importFilterFile.launch(arrayOf("*/*"))
                                }
                                SettingsRowDivider()
                                }
                                SettingsRow(
                                    "User filters",
                                    (if (!draft.adBlock) {
                                        "Off"
                                    } else if (userFiltersEnabled) {
                                        "On"
                                    } else {
                                        "Off"
                                    }) + (
                                        filterStatuses[
                                            AdBlockManager.USER_FILTERS_ID
                                        ]?.let { status ->
                                            " · " + FilterListPolicy
                                                .metaLine(status, nowMs)
                                        } ?: ""
                                        ),
                                ) {
                                    settingsPage =
                                        BrowserSettingsPage.USER_FILTERS
                                }
                            }
                            }
                            if (addingFilterList) {
                                BrowserSettingsFootnote("Adding list…")
                            }
                            addFilterError?.let { error ->
                                Text(
                                    error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp, vertical = 8.dp,
                                    ),
                                )
                            }
                            if (showAddFilterUrl) {
                                AlertDialog(
                                    onDismissRequest = {
                                        if (!addingFilterList) {
                                            showAddFilterUrl = false
                                        }
                                    },
                                    title = { Text("Add from URL") },
                                    text = {
                                        Column(
                                            verticalArrangement =
                                                Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                "Paste the address of a " +
                                                    "filter list.",
                                            )
                                            OutlinedTextField(
                                                value = addFilterUrlText,
                                                onValueChange = {
                                                    addFilterUrlText = it
                                                },
                                                label = {
                                                    Text("https://…")
                                                },
                                                singleLine = true,
                                                modifier =
                                                    Modifier.fillMaxWidth(),
                                            )
                                            addFilterError?.let { error ->
                                                Text(
                                                    error,
                                                    color = MaterialTheme
                                                        .colorScheme.error,
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                )
                                            }
                                        }
                                    },
                                    confirmButton = {
                                        Button(
                                            onClick = {
                                                addingFilterList = true
                                                addFilterError = null
                                                AdBlockManager
                                                    .addCustomListFromUrl(
                                                        addFilterUrlText,
                                                    ) { error ->
                                                        Handler(
                                                            Looper
                                                                .getMainLooper(),
                                                        ).post {
                                                            addingFilterList =
                                                                false
                                                            if (error == null) {
                                                                showAddFilterUrl =
                                                                    false
                                                                addFilterUrlText =
                                                                    ""
                                                                toast(
                                                                    context,
                                                                    "Filter " +
                                                                        "list " +
                                                                        "added.",
                                                                )
                                                            } else {
                                                                addFilterError =
                                                                    error
                                                            }
                                                        }
                                                    }
                                            },
                                            enabled = !addingFilterList &&
                                                addFilterUrlText.isNotBlank(),
                                        ) { Text("Add") }
                                    },
                                    dismissButton = {
                                        TextButton(
                                            onClick = {
                                                showAddFilterUrl = false
                                            },
                                            enabled = !addingFilterList,
                                        ) { Text("Cancel") }
                                    },
                                )
                            }
                        }
                        BrowserSettingsPage.USER_FILTERS -> {
                            if (!draft.adBlock) {
                                BrowserSettingsFootnote(
                                    "Block ads and trackers is off",
                                )
                            }
                            BrowserSettingsCard {
                                BrowserSettingsFootnote(
                                    "One rule per line, Adblock Plus syntax.",
                                )
                                OutlinedTextField(
                                    value = userFiltersDraft,
                                    onValueChange = {
                                        userFiltersDraft = it
                                    },
                                    placeholder = {
                                        Text("||ads.example.com^")
                                    },
                                    minLines = 8,
                                    maxLines = 16,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Use my rules", null,
                                    AdBlockingPolicy.listChecked(
                                        draft.adBlock, userFiltersEnabled,
                                    ),
                                    enabled = draft.adBlock,
                                ) {
                                    AdBlockManager.setUserFiltersEnabled(it)
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            AdBlockManager.saveUserFilters(
                                                userFiltersDraft,
                                            ) { error ->
                                                Handler(
                                                    Looper.getMainLooper(),
                                                ).post {
                                                    toast(
                                                        context,
                                                        error
                                                            ?: "Rules saved.",
                                                    )
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Save") }
                                }
                            }
                        }
                        BrowserSettingsPage.SITES_NORMAL_RULES -> {
                            BrowserSettingsFootnote(
                                "These sites keep Normal rules while " +
                                    "Strict is on.",
                            )
                            if (strictWhitelist.isEmpty()) {
                                BrowserSettingsCard {
                                    BrowserSettingsFootnote(
                                        "No sites yet. Every site uses " +
                                            "Strict rules.",
                                    )
                                }
                            } else {
                                BrowserSettingsCard {
                                    strictWhitelist.forEachIndexed { index, host ->
                                        if (index > 0) SettingsRowDivider()
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 8.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                host,
                                                style = MaterialTheme
                                                    .typography.bodyMedium,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(onClick = {
                                                session
                                                    .setStrictWhitelistHost(
                                                        host, false,
                                                    )
                                                libraryTick++
                                            }) { Text("Remove") }
                                        }
                                    }
                                }
                            }
                            SectionTitle("Add a site")
                            BrowserSettingsCard {
                                OutlinedTextField(
                                    value = normalRulesSearch,
                                    onValueChange = {
                                        normalRulesSearch = it
                                    },
                                    label = { Text("Search sites") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                                val candidates = NormalRulesSearch.candidates(
                                    knownHosts, strictWhitelist,
                                    normalRulesSearch,
                                )
                                if (candidates.isEmpty()) {
                                    BrowserSettingsFootnote(
                                        if (normalRulesSearch.isBlank()) {
                                            "No more known sites."
                                        } else {
                                            "No sites match " +
                                                "“$normalRulesSearch”."
                                        },
                                    )
                                }
                                candidates.forEach { host ->
                                    SettingsRowDivider()
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                session
                                                    .setStrictWhitelistHost(
                                                        host, true,
                                                    )
                                                libraryTick++
                                            }
                                            .padding(
                                                horizontal = 16.dp,
                                                vertical = 8.dp,
                                            ),
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                host,
                                                style = MaterialTheme
                                                    .typography.bodyMedium,
                                            )
                                            if (HostFamily.bare(
                                                    currentSiteHost,
                                                ) == host
                                            ) {
                                                Text(
                                                    "Current site",
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Text(
                                            "Add",
                                            style = MaterialTheme
                                                .typography.bodyMedium,
                                            color = MaterialTheme
                                                .colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                        BrowserSettingsPage.CLEAR_SITE_DATA -> {
                            val sites = siteDataSites
                            BrowserSettingsCard {
                                OutlinedTextField(
                                    value = clearSearch,
                                    onValueChange = { clearSearch = it },
                                    label = { Text("Search sites") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            if (sites == null) {
                                BrowserSettingsFootnote("Loading sites…")
                            } else if (sites.isEmpty()) {
                                BrowserSettingsCard {
                                    BrowserSettingsFootnote(
                                        "No site data yet.",
                                    )
                                }
                            } else {
                                val visible = SiteDataPolicy.search(
                                    sites, clearSearch,
                                )
                                val totalBytes = sites.sumOf {
                                    it.totalBytes
                                } + sharedCacheBytes
                                SectionTitle("Sites")
                                BrowserSettingsCard {
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                clearSelected =
                                                    if (clearSelected.size ==
                                                        sites.size
                                                    ) {
                                                        emptySet()
                                                    } else {
                                                        sites.map { it.host }
                                                            .toSet()
                                                    }
                                            }
                                            .padding(
                                                horizontal = 16.dp,
                                                vertical = 8.dp,
                                            ),
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = clearSelected.size ==
                                                sites.size &&
                                                sites.isNotEmpty(),
                                            onCheckedChange = { on ->
                                                clearSelected = if (on) {
                                                    sites.map { it.host }
                                                        .toSet()
                                                } else {
                                                    emptySet()
                                                }
                                            },
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "Select all",
                                                style = MaterialTheme
                                                    .typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            Text(
                                                "${sites.size} sites · " +
                                                    FilterListPolicy
                                                        .formatBytes(
                                                            totalBytes,
                                                        ) + " in total",
                                                style = MaterialTheme
                                                    .typography.bodySmall,
                                                color = MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (visible.isEmpty()) {
                                        SettingsRowDivider()
                                        BrowserSettingsFootnote(
                                            "No sites match " +
                                                "“$clearSearch”.",
                                        )
                                    }
                                    visible.forEach { site ->
                                        SettingsRowDivider()
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable {
                                                    clearSelected =
                                                        if (site.host in
                                                            clearSelected
                                                        ) {
                                                            clearSelected -
                                                                site.host
                                                        } else {
                                                            clearSelected +
                                                                site.host
                                                        }
                                                }
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 8.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Checkbox(
                                                checked = site.host in
                                                    clearSelected,
                                                onCheckedChange = { on ->
                                                    clearSelected = if (on) {
                                                        clearSelected +
                                                            site.host
                                                    } else {
                                                        clearSelected -
                                                            site.host
                                                    }
                                                },
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    site.host,
                                                    style = MaterialTheme
                                                        .typography
                                                        .bodyMedium,
                                                )
                                                Text(
                                                    FilterListPolicy
                                                        .formatBytes(
                                                            site.totalBytes,
                                                        ) + " · " +
                                                        "${site.visits} " +
                                                        "visits" +
                                                        if (site.isCurrentSite) {
                                                            " · Current site"
                                                        } else {
                                                            ""
                                                        },
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (showClearPopup) {
                                    val selectedSites = sites.filter {
                                        it.host in clearSelected
                                    }
                                    AlertDialog(
                                        onDismissRequest = {
                                            showClearPopup = false
                                        },
                                        title = {
                                            Text(
                                                "What do you want " +
                                                    "to clear?",
                                            )
                                        },
                                        text = {
                                            Column {
                                                Text(
                                                    "${selectedSites.size} " +
                                                        "sites selected",
                                                    style = MaterialTheme
                                                        .typography.bodySmall,
                                                    color = MaterialTheme
                                                        .colorScheme
                                                        .onSurfaceVariant,
                                                )
                                                for (category in
                                                    ClearCategory.entries
                                                ) {
                                                    Row(
                                                        Modifier.fillMaxWidth()
                                                            .clickable {
                                                                clearCategories =
                                                                    if (category in
                                                                        clearCategories
                                                                    ) {
                                                                        clearCategories -
                                                                            category
                                                                    } else {
                                                                        clearCategories +
                                                                            category
                                                                    }
                                                            }
                                                            .padding(
                                                                vertical = 4.dp,
                                                            ),
                                                        verticalAlignment =
                                                            Alignment
                                                                .CenterVertically,
                                                    ) {
                                                        Checkbox(
                                                            checked =
                                                                category in
                                                                    clearCategories,
                                                            onCheckedChange =
                                                                { on ->
                                                                    clearCategories =
                                                                        if (on) {
                                                                            clearCategories +
                                                                                category
                                                                        } else {
                                                                            clearCategories -
                                                                                category
                                                                        }
                                                                },
                                                        )
                                                        Column(
                                                            Modifier
                                                                .weight(1f),
                                                        ) {
                                                            Text(
                                                                category.label,
                                                                style =
                                                                    MaterialTheme
                                                                        .typography
                                                                        .bodyLarge,
                                                            )
                                                            if (category ==
                                                                ClearCategory
                                                                    .CACHED_FILES
                                                            ) {
                                                                Text(
                                                                    "For all " +
                                                                        "sites",
                                                                    style =
                                                                        MaterialTheme
                                                                            .typography
                                                                            .bodySmall,
                                                                    color =
                                                                        MaterialTheme
                                                                            .colorScheme
                                                                            .onSurfaceVariant,
                                                                )
                                                            }
                                                        }
                                                        Text(
                                                            FilterListPolicy
                                                                .formatBytes(
                                                                    SiteDataPolicy
                                                                        .categoryBytes(
                                                                            category,
                                                                            selectedSites,
                                                                            sharedCacheBytes,
                                                                        ),
                                                                ),
                                                            style =
                                                                MaterialTheme
                                                                    .typography
                                                                    .bodyMedium,
                                                            color =
                                                                MaterialTheme
                                                                    .colorScheme
                                                                    .onSurfaceVariant,
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        confirmButton = {
                                            Button(
                                                onClick = {
                                                    session.clearSiteData(
                                                        clearSelected,
                                                        clearCategories,
                                                    )
                                                    showClearPopup = false
                                                    clearSelected = emptySet()
                                                    siteDataSites = null
                                                    libraryTick++
                                                    session.siteDataSites {
                                                        refreshed ->
                                                        Handler(
                                                            Looper
                                                                .getMainLooper(),
                                                        ).post {
                                                            siteDataSites =
                                                                refreshed
                                                        }
                                                    }
                                                    toast(
                                                        context,
                                                        "Site data cleared.",
                                                    )
                                                },
                                                enabled =
                                                    clearCategories
                                                        .isNotEmpty(),
                                            ) { Text("Clear") }
                                        },
                                        dismissButton = {
                                            TextButton(onClick = {
                                                showClearPopup = false
                                            }) { Text("Cancel") }
                                        },
                                    )
                                }
                            }
                        }
                        BrowserSettingsPage.SITE_PERMISSIONS -> {
                            Row(
                                Modifier.fillMaxWidth().padding(end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f)) { SectionTitle("Site permissions") }
                                if (sitePermissions.isNotEmpty()) {
                                    TextButton(onClick = {
                                        session.store?.clearSitePermissions()
                                        libraryTick++
                                    }) { Text("Clear all") }
                                }
                            }
                            BrowserSettingsCard {
                                if (sitePermissions.isEmpty()) {
                                    BrowserSettingsFootnote(
                                        "No site permissions saved.",
                                    )
                                }
                                sitePermissionsByKind(sitePermissions)
                                    .forEachIndexed { groupIndex, (kind, entries) ->
                                        if (groupIndex > 0) SettingsRowDivider()
                                        Text(
                                            when (kind) {
                                                SitePermissionKind.CAMERA -> "Camera"
                                                SitePermissionKind.MICROPHONE -> "Microphone"
                                                SitePermissionKind.LOCATION -> "Location"
                                                SitePermissionKind.NOTIFICATIONS -> "Notifications"
                                                SitePermissionKind.PROTECTED_MEDIA -> "Protected media (DRM)"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.padding(
                                                start = 16.dp, top = 12.dp, bottom = 4.dp,
                                            ),
                                        )
                                        entries.forEach { permission ->
                                            Row(
                                                Modifier.fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        permission.host,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                    )
                                                    Text(
                                                        (if (permission.allowed) {
                                                            "Allowed"
                                                        } else {
                                                            "Not allowed"
                                                        }) + if (permission.profile == "incognito") {
                                                            " · Incognito"
                                                        } else {
                                                            ""
                                                        },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                    if (permission.allowed &&
                                                        permission.grantedAt > 0
                                                    ) {
                                                        val label = GrantExpiry.expiryLabel(
                                                            permission.grantedAt,
                                                            System.currentTimeMillis(),
                                                        )
                                                        Text(
                                                            label,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = if (
                                                                "expiring soon" in label
                                                            ) {
                                                                MaterialTheme.colorScheme.error
                                                            } else {
                                                                MaterialTheme.colorScheme
                                                                    .onSurfaceVariant
                                                            },
                                                        )
                                                    }
                                                }
                                                TextButton(onClick = {
                                                    session.store?.removeSitePermission(
                                                        permission.host,
                                                        permission.kind,
                                                        permission.profile,
                                                    )
                                                    libraryTick++
                                                }) { Text("Remove") }
                                            }
                                        }
                                    }
                            }
                            SectionTitle("Sites allowed to open pop-ups")
                            BrowserSettingsCard {
                                BrowserSettingsFootnote(
"Remove a site to be asked again.",
                                )
                                if (popupAllowSites.isEmpty()) {
                                    BrowserSettingsFootnote(
                                        "No sites allowed yet.",
                                    )
                                }
                                popupGrantEntries.forEachIndexed { index, entry ->
                                    if (index > 0) SettingsRowDivider()
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                entry.host,
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            if (entry.grantedAt > 0) {
                                                val label = GrantExpiry.expiryLabel(
                                                    entry.grantedAt,
                                                    System.currentTimeMillis(),
                                                )
                                                Text(
                                                    label,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (
                                                        "expiring soon" in label
                                                    ) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        MaterialTheme.colorScheme
                                                            .onSurfaceVariant
                                                    },
                                                )
                                            }
                                        }
                                        TextButton(onClick = {
                                            session.revokePopupAllow(entry.host)
                                            libraryTick++
                                        }) { Text("Remove") }
                                    }
                                }
                            }
                        }
                        BrowserSettingsPage.MEDIA -> {
                            BrowserSettingsCard {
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
                            }
                        }
                        BrowserSettingsPage.DOWNLOADS -> {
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
                                // The same single agent-folder setting
                                // as Agent downloads — changing it
                                // here changes it there.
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
                            }
                        }
                        BrowserSettingsPage.HOMEPAGE -> {
                            BrowserSettingsCard {
                                Column(
                                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedTextField(
                                        value = homeDraft,
                                        onValueChange = { homeDraft = it },
                                        label = { Text("Home page") },
                                        placeholder = { Text("Leave empty for the start page") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Button(
                                        onClick = {
                                            saveSettings(
                                                draft.copy(homePage = homeDraft.trim()),
                                            )
                                            toast(context, "Home page saved")
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Save") }
                                }
                            }
                        }
                        BrowserSettingsPage.TABS -> {
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    "Restore tabs", "Reopen your tabs next time",
                                    draft.restoreTabs,
                                ) { saveSettings(draft.copy(restoreTabs = it)) }
                            }
                        }
                        BrowserSettingsPage.DISPLAY -> {
                            BrowserSettingsCard {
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
                                    "Force enable zoom",
                                    "Allow pinch zoom even when a page tries to disable it",
                                    draft.forceEnableZoom,
                                ) { saveSettings(draft.copy(forceEnableZoom = it)) }
                                SettingsRowDivider()
                                BrowserToggleRow(
                                    "Desktop site by default", null, draft.desktopDefault,
                                ) { saveSettings(draft.copy(desktopDefault = it)) }
                            }
                        }
                        BrowserSettingsPage.USER_AGENT -> {
                            BrowserSettingsCard {
                                UserAgentChoice.entries.forEachIndexed { index, choice ->
                                    if (index > 0) SettingsRowDivider()
                                    BrowserChoiceRow(
                                        choice.label,
                                        selected = draft.userAgent == choice,
                                    ) { saveSettings(draft.copy(userAgent = choice)) }
                                }
                                BrowserSettingsFootnote(
                                    "How sites see this browser. Desktop site overrides " +
                                        "this choice while it is on. Applies to new page " +
                                        "loads — reload a page to see the change there.",
                                )
                            }
                        }
                        BrowserSettingsPage.AGENT_PERMISSIONS -> {
                            BrowserSettingsCard {
                                BrowserSettingsHierarchy.agentPermissionPages
                                    .forEachIndexed { index, page ->
                                        if (index > 0) SettingsRowDivider()
                                        SettingsRow(
                                            page.title,
                                            when (page) {
                                                BrowserSettingsPage.AGENT_USE_SITES ->
                                                    "${approved.size}"
                                                BrowserSettingsPage.AGENT_FILL_SITES ->
                                                    "${fillGrantHosts.size}"
                                                BrowserSettingsPage.AGENT_SEND_SITES ->
                                                    "${sendGrantHosts.size}"
                                                BrowserSettingsPage.AGENT_DOWNLOAD_SITES ->
                                                    "${grantHosts.size}"
                                                BrowserSettingsPage.AGENT_UPLOAD_SITES ->
                                                    "${uploadGrantHosts.size}"
                                                BrowserSettingsPage.AGENT_FIELD_RULES ->
                                                    "${fieldFillingRules.size}"
                                                BrowserSettingsPage.AGENT_SENSITIVE_ACTIONS ->
                                                    "Always ask"
                                                BrowserSettingsPage.SAVED_SCRIPTS ->
                                                    when (savedScriptCount) {
                                                        0 -> "None yet"
                                                        1 -> "1 saved"
                                                        else -> "$savedScriptCount saved"
                                                    }
                                                BrowserSettingsPage.AGENT_ACTION_CHECKER ->
                                                    if (draft.actionCheckerEnabled) {
                                                        "On"
                                                    } else {
                                                        "Off"
                                                    }
                                                else -> ""
                                            },
                                        ) { settingsPage = page }
                                    }
                            }
                        }
                        BrowserSettingsPage.AGENT_USE_SITES -> {
                            AgentSiteListCard(
                                footnote = "The agent may use these sites without asking. " +
                                    "Always allow lasts 90 days, then you are " +
                                    "asked again. Remove a site to be asked again.",
                                emptyText = "No sites approved yet.",
                                hosts = approved,
                                subdomainHosts = subdomainHosts,
                                onRemove = { host ->
                                    session.revokeHostApproval(host)
                                    libraryTick++
                                },
                                expiryByHost = agentUseExpiry,
                            )
                            BrowserSettingsCard {
                                // Whitelist as text: paste to import,
                                // copy out to back up.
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
                        }
                        BrowserSettingsPage.AGENT_FILL_SITES -> {
                            AgentSiteListCard(
                                footnote = "Fields on these sites fill without asking, " +
                                    "unless a field filling rule says ask or never. " +
                                    "Password, one-time-code, payment and identity " +
                                    "fields stay locked; submitting asks separately.",
                                emptyText = "No fill sites approved yet. The agent asks before " +
                                    "filling.",
                                hosts = fillGrantHosts,
                                subdomainHosts = fillGrants.second,
                                onRemove = { host ->
                                    session.revokeFillGrant(host)
                                    libraryTick++
                                },
                                expiryByHost = fillExpiry,
                            )
                        }
                        BrowserSettingsPage.AGENT_SEND_SITES -> {
                            AgentSiteListCard(
                                footnote = "Sending and submitting on these sites happens without " +
                                    "asking. Payment, delete and other sensitive actions " +
                                    "still ask every time.",
                                emptyText = "No send sites approved yet. The agent asks before " +
                                    "sending or submitting, with an Always allow choice.",
                                hosts = sendGrantHosts,
                                subdomainHosts = sendGrants.second,
                                onRemove = { host ->
                                    session.revokeSendGrant(host)
                                    libraryTick++
                                },
                                expiryByHost = sendExpiry,
                            )
                        }
                        BrowserSettingsPage.AGENT_DOWNLOAD_SITES -> {
                            AgentSiteListCard(
                                footnote = "The agent may download from these sites without asking. " +
                                    "Always allow lasts 90 days, then you are asked again. " +
                                    "Risky files still warn every time.",
                                emptyText = "No download sites approved yet. The agent asks before each download.",
                                hosts = grantHosts,
                                subdomainHosts = downloadGrants.second,
                                onRemove = { host ->
                                    session.revokeDownloadGrant(host)
                                    libraryTick++
                                },
                                expiryByHost = downloadExpiry,
                            )
                        }
                        BrowserSettingsPage.AGENT_UPLOAD_SITES -> {
                            AgentSiteListCard(
                                footnote = "The agent may upload playground files to " +
                                    "these sites without asking. Always allow " +
                                    "lasts 90 days, then you are asked again.",
                                emptyText = "No upload sites approved yet. The agent asks before " +
                                    "uploading.",
                                hosts = uploadGrantHosts,
                                subdomainHosts = uploadGrants.second,
                                onRemove = { host ->
                                    session.revokeUploadGrant(host)
                                    libraryTick++
                                },
                                expiryByHost = uploadExpiry,
                            )
                        }
                        BrowserSettingsPage.AGENT_FIELD_RULES -> {
                            FieldFillingRulesCard(
                                rules = fieldFillingRules,
                                onAdd = { label, action ->
                                    session.saveFieldFillingRule(
                                        com.example.byokchat.browser.FieldFillingRule(
                                            id = java.util.UUID.randomUUID()
                                                .toString(),
                                            label = label,
                                            action = action,
                                            createdAt = System
                                                .currentTimeMillis(),
                                        ),
                                    )
                                    libraryTick++
                                },
                                onDelete = { id ->
                                    session.deleteFieldFillingRule(id)
                                    libraryTick++
                                },
                            )
                        }
                        BrowserSettingsPage.AGENT_SENSITIVE_ACTIONS -> {
                            SensitiveActionsCard()
                        }
                        BrowserSettingsPage.AGENT_DOWNLOADS -> {
                            BrowserSettingsCard {
                                // The same single agent-folder setting
                                // as Downloads — changing it here
                                // changes it there.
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
                            }
                        }
                        BrowserSettingsPage.SAVED_SCRIPTS -> {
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
                                    "Approval covers the exact code, sites and " +
                                        "parameters. Tap a script to modify, " +
                                        "revoke or reapprove it.",
                                )
                            }
                            SectionTitle("AI written script scope")
                            BrowserSettingsCard {
                                ScriptScopeLevel.entries.forEachIndexed { index, level ->
                                    if (index > 0) SettingsRowDivider()
                                    BrowserChoiceRow(
                                        level.label,
                                        selected = draft.scriptScope == level,
                                    ) { saveSettings(draft.copy(scriptScope = level)) }
                                }
                            }
                        }
                        BrowserSettingsPage.AGENT_EFFICIENCY -> {
                            // Outside name stays short and tool-suggesting;
                            // the explanation lives in here (audit item 5).
                            SectionTitle("Image in tool result")
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    title = "Screenshot after motion",
                                    description = "When a cell click, drag, swipe or scroll " +
                                        "follows a result that included an image, attach " +
                                        "a verification screenshot to its result.",
                                    checked = draft.autoScreenshotAfterMotionEnabled,
                                ) { enabled ->
                                    saveSettings(
                                        draft.copy(
                                            autoScreenshotAfterMotionEnabled = enabled,
                                        ),
                                    )
                                }
                                SettingsRowDivider()
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(
                                        "Check page every: " +
                                            "${formatVerificationSecondsSetting(draft.autoScreenshotCheckIntervalSeconds)} seconds",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Wait this long after the motion, then check " +
                                            "whether the page has gone quiet.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Slider(
                                        value = draft.autoScreenshotCheckIntervalSeconds.toFloat(),
                                        onValueChange = { value ->
                                            draft = draft.copy(
                                                autoScreenshotCheckIntervalSeconds =
                                                    AutoScreenshotAfterMotionPolicy
                                                        .normalizeIntervalSeconds(
                                                            value.toDouble(),
                                                        ),
                                            )
                                        },
                                        onValueChangeFinished = { saveSettings(draft) },
                                        valueRange = AutoScreenshotAfterMotionPolicy
                                            .INTERVAL_MIN_SECONDS.toFloat()..
                                            AutoScreenshotAfterMotionPolicy
                                                .INTERVAL_MAX_SECONDS.toFloat(),
                                        steps = 8,
                                        enabled = draft.autoScreenshotAfterMotionEnabled,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                SettingsRowDivider()
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(
                                        "Rechecks: ${draft.autoScreenshotRechecks}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "How many wait-and-check rounds before the " +
                                            "final 3-second wait. Longest wait: " +
                                            "${formatVerificationSecondsSetting(draft.autoScreenshotCheckIntervalSeconds)}" +
                                            " x ${draft.autoScreenshotRechecks} + 3 = " +
                                            "${formatVerificationSecondsSetting(AutoScreenshotAfterMotionPolicy.timeoutSeconds(draft.autoScreenshotCheckIntervalSeconds, draft.autoScreenshotRechecks))}" +
                                            " seconds.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Slider(
                                        value = draft.autoScreenshotRechecks.toFloat(),
                                        onValueChange = { value ->
                                            draft = draft.copy(
                                                autoScreenshotRechecks =
                                                    AutoScreenshotAfterMotionPolicy
                                                        .normalizeRechecks(
                                                            value.toInt(),
                                                        ),
                                            )
                                        },
                                        onValueChangeFinished = { saveSettings(draft) },
                                        valueRange = AutoScreenshotAfterMotionPolicy
                                            .RECHECKS_MIN.toFloat()..
                                            AutoScreenshotAfterMotionPolicy
                                                .RECHECKS_MAX.toFloat(),
                                        steps = AutoScreenshotAfterMotionPolicy.RECHECKS_MAX -
                                            AutoScreenshotAfterMotionPolicy.RECHECKS_MIN - 1,
                                        enabled = draft.autoScreenshotAfterMotionEnabled,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                BrowserSettingsFootnote(
                                    "If the page goes quiet at a check, the screenshot " +
                                        "is taken then. If not, the app waits the final " +
                                        "3 seconds and captures anyway, noting the page " +
                                        "may still be changing.",
                                )
                            }
                            SectionTitle("Quick batch action")
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    title = "Quick batch action",
                                    description = "Run the actions in one web_batch " +
                                        "call back to back, and settle and check " +
                                        "the page once after the last action. " +
                                        "Faster, but a page change mid-batch can " +
                                        "move later targets; a failure names its " +
                                        "step and later steps do not run. " +
                                        "Approval prompts and quick checks, such " +
                                        "as the element existing or text landing " +
                                        "in a field, still run at each step.",
                                    checked = draft.quickBatchActionEnabled,
                                ) { enabled ->
                                    saveSettings(
                                        draft.copy(
                                            quickBatchActionEnabled = enabled,
                                        ),
                                    )
                                }
                            }
                        }
                        BrowserSettingsPage.AGENT_ACTION_CHECKER -> {
                            SectionTitle("Action checker")
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    title = "Check unclear actions with AI",
                                    description = "Unclear actions are judged " +
                                        "ordinary, ask, or block. The checker " +
                                        "never grants rights.",
                                    checked = draft.actionCheckerEnabled,
                                ) { enabled ->
                                    saveSettings(
                                        draft.copy(
                                            actionCheckerEnabled = enabled,
                                        ),
                                    )
                                }
                                BrowserSettingsFootnote(
                                    "Checker verdicts are written to " +
                                        "the agent log.",
                                )
                            }
                        }
                        BrowserSettingsPage.AGENT_LOG -> {
                            // What the agent did, kept 30 days with a
                            // size cap (chunk 2). Secrets are masked
                            // before writing; content is not recorded.
                            var logTick by remember { mutableStateOf(0) }
                            var confirmClearLog by remember {
                                mutableStateOf(false)
                            }
                            val entries = remember(logTick) {
                                session.agentLogEntries()
                            }
                            val logBytes = remember(logTick) {
                                session.agentLogBytes()
                            }
                            SectionTitle("Agent log")
                            BrowserSettingsCard {
                                BrowserSettingsFootnote(
                                    "Actions the agent took in the browser " +
                                        "and files it read. Kept for 30 days, " +
                                        "up to 5 MB; older entries are " +
                                        "removed automatically. Passwords, " +
                                        "codes and page content are not " +
                                        "recorded. Size now: " +
                                        "${logBytes / 1024} KB.",
                                )
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                ) {
                                    TextButton(onClick = {
                                        confirmClearLog = true
                                    }) { Text("Clear log") }
                                }
                            }
                            BrowserSettingsCard {
                                if (entries.isEmpty()) {
                                    BrowserSettingsFootnote("No entries yet.")
                                } else {
                                    Column(
                                        Modifier.padding(
                                            horizontal = 16.dp, vertical = 8.dp,
                                        ),
                                        verticalArrangement =
                                            Arrangement.spacedBy(6.dp),
                                    ) {
                                        entries.forEach { entry ->
                                            Text(
                                                entry.displayLine(),
                                                style = MaterialTheme
                                                    .typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                            if (confirmClearLog) {
                                AlertDialog(
                                    onDismissRequest = {
                                        confirmClearLog = false
                                    },
                                    title = { Text("Clear agent log") },
                                    text = {
                                        Text(
                                            "Delete every agent log entry? " +
                                                "This cannot be undone.",
                                        )
                                    },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            session.clearAgentLog()
                                            logTick++
                                            confirmClearLog = false
                                        }) { Text("Clear log") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = {
                                            confirmClearLog = false
                                        }) { Text("Cancel") }
                                    },
                                )
                            }
                        }
                        BrowserSettingsPage.TYPING -> {
                            BrowserSettingsCard {
                                BrowserToggleRow(
                                    title = "Typing simulation",
                                    description = "Type character by character at a " +
                                        "human rhythm. Off inserts the text at once.",
                                    checked = draft.typingSimulationEnabled,
                                ) { enabled ->
                                    saveSettings(
                                        draft.copy(
                                            typingSimulationEnabled = enabled,
                                        ),
                                    )
                                }
                                SettingsRowDivider()
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(
                                        "Auto-typing gap speed: " +
                                            "x${formatTypingSpeed(draft.autoTypingGapSpeedMultiplier)}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Ordinary gaps between characters when the agent " +
                                            "fills a field. x2 halves each gap.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Slider(
                                        value = draft.autoTypingGapSpeedMultiplier.toFloat(),
                                        onValueChange = { value ->
                                            draft = draft.copy(
                                                autoTypingGapSpeedMultiplier =
                                                    TypingPlanner.normalizeSpeedMultiplier(
                                                        value.toDouble(),
                                                    ),
                                            )
                                        },
                                        onValueChangeFinished = { saveSettings(draft) },
                                        valueRange = TypingPlanner.SPEED_MIN.toFloat()..
                                            TypingPlanner.SPEED_MAX.toFloat(),
                                        steps = TypingPlanner.SPEED_MAX -
                                            TypingPlanner.SPEED_MIN - 1,
                                        enabled = draft.typingSimulationEnabled,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                SettingsRowDivider()
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    Text(
                                        "Auto-typing hesitation speed: " +
                                            "x${formatTypingSpeed(draft.autoTypingHesitationSpeedMultiplier)}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Longer hesitation pauses while typing. x2 halves " +
                                            "each pause, without rushing ordinary gaps.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Slider(
                                        value = draft.autoTypingHesitationSpeedMultiplier.toFloat(),
                                        onValueChange = { value ->
                                            draft = draft.copy(
                                                autoTypingHesitationSpeedMultiplier =
                                                    TypingPlanner.normalizeSpeedMultiplier(
                                                        value.toDouble(),
                                                    ),
                                            )
                                        },
                                        onValueChangeFinished = { saveSettings(draft) },
                                        valueRange = TypingPlanner.SPEED_MIN.toFloat()..
                                            TypingPlanner.SPEED_MAX.toFloat(),
                                        steps = TypingPlanner.SPEED_MAX -
                                            TypingPlanner.SPEED_MIN - 1,
                                        enabled = draft.typingSimulationEnabled,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                if (settingsPage ==
                    BrowserSettingsPage.CLEAR_SITE_DATA
                ) {
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (clearSelected.isEmpty()) {
                                "Select sites to clear"
                            } else {
                                "${clearSelected.size} sites selected"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = { showClearPopup = true },
                            enabled = clearSelected.isNotEmpty(),
                        ) { Text("Clear…") }
                    }
                }
            }
        }
    }
}
