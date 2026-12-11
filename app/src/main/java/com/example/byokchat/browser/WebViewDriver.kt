package com.example.byokchat.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.byokchat.tools.DistilledPage
import com.example.byokchat.tools.WebDomDistiller
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromString
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/** How long a page load (or back/forward) may take before it counts as failed (brief §6). */
const val LOAD_TIMEOUT_MS = 30_000L

/** Result of a page load: the final URL + title, or [error] when it failed/timed out. */
data class LoadResult(
    val url: String,
    val title: String,
    val ok: Boolean,
    val error: String?,
)

/**
 * The thin WebView wrapper (wave 2, web-session MVP, brief §8).
 *
 * One instance owns ONE tab's WebView. The WebView is created lazily on
 * the Main thread — every method here switches to [Dispatchers.Main]
 * before touching it, so callers (tool calls on IO) never have to.
 *
 * Security posture (brief §5): JavaScript on (the distiller and the
 * harness fills need it), DOM storage on, file/content access OFF, and
 * NO `addJavascriptInterface` — the model never gets a JS bridge into
 * the app. Non-http(s) navigations triggered by the page (tel:,
 * intent:, file:, ...) are blocked in [WebViewClient].
 *
 * The distiller JS runs through [WebDomDistiller] and is parsed with
 * [WebDomDistiller.parse]; the driver never sees input values — only
 * the `valuePresent` flag (brief §3).
 */
interface BrowserDriver {
    suspend fun loadUrl(url: String): LoadResult
    suspend fun loadBlank()
    suspend fun currentUrl(): String
    suspend fun currentTitle(): String

    /** Runs JS and returns the raw [evaluateJavascript] result ("null" when the script returns null). */
    suspend fun evaluateJs(script: String): String

    /** Runs the distiller JS in the page and parses the result. */
    suspend fun scanPage(): DistilledPage
    suspend fun getPageText(): String
    suspend fun getElementText(selector: String): String
    suspend fun clickElement(selector: String)

    /**
     * Sets a field's value with the harness's own JS (native setter +
     * input/change events, so framework pages notice). NEVER called with
     * model code and NEVER logged with the value — see [BrowserSession].
     */
    suspend fun fillField(selector: String, value: String)
    suspend fun selectOptions(selector: String, values: List<String>)
    suspend fun scroll(direction: String, amount: Int)
    suspend fun pressKeys(keys: String)
    suspend fun goBack(): Boolean
    suspend fun goForward(): Boolean
    suspend fun canGoBack(): Boolean
    suspend fun canGoForward(): Boolean
    suspend fun screenshot(): ByteArray?

    /**
     * Destroys the owned WebView. Must only be called for a tab that is
     * NOT currently displayed by the UI (destroying an attached WebView
     * is unsafe); [BrowserSession] guarantees this.
     */
    suspend fun destroy()
}

/** Escape a Kotlin string as a double-quoted JS string literal (no logging, no interpolation). */
internal fun jsString(value: String): String {
    val sb = StringBuilder("\"")
    for (ch in value) {
        when (ch) {
            '\\' -> sb.append("\\\\")
            '"' -> sb.append("\\\"")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            // Avoid `</script>` breakouts if the literal ever lands in inline JS.
            '<' -> sb.append("\\u003c")
            else -> sb.append(ch)
        }
    }
    return sb.append('"').toString()
}

/**
 * Unquote one [evaluateJavascript] result: a JS string comes back
 * JSON-encoded (`"hello"`), everything else comes back raw. Null/blank
 * means the script returned nothing → "null".
 */
internal fun unquoteJsResult(result: String?): String {
    if (result.isNullOrBlank()) return "null"
    val trimmed = result.trim()
    if (!trimmed.startsWith("\"")) return trimmed
    return runCatching {
        Json.decodeFromString<JsonPrimitive>(trimmed).content
    }.getOrDefault(trimmed)
}

/**
 * The WebView the browser screen shows (web-session MVP, brief §7):
 * a plain [WebView] plus a "Send to AI" item in Android's
 * text-selection toolbar.
 *
 * The seam: Android builds that toolbar through [startActionMode],
 * so both overloads wrap the platform's [ActionMode.Callback] and add
 * the item in `onCreateActionMode` (the floating toolbar on API 23+
 * and the old contextual bar both come through here). A WebView
 * exposes selected text no other way, so tapping the item reads it
 * back with plain JS (`window.getSelection()`) and hands it to
 * [onSendSelectedText]; the session surfaces it to the UI, which
 * opens the same brief popup the element picker uses. The mode is
 * finished only after the selection has been read — finishing first
 * would clear the selection before the JS runs. A tap with no text
 * selected does nothing. No model involvement, no checkpoint, no
 * audit entry — a UI-owned action.
 */
class TovWebView(context: Context) : WebView(context) {

    /** Called with the selected text when the user taps "Send to AI". */
    var onSendSelectedText: ((String) -> Unit)? = null

    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback))

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback), type)

    private fun wrapSelectionCallback(original: ActionMode.Callback): ActionMode.Callback =
        object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val created = original.onCreateActionMode(mode, menu)
                if (menu.findItem(MENU_SEND_TO_AI) == null) {
                    menu.add(Menu.NONE, MENU_SEND_TO_AI, Menu.NONE, "Send to AI")
                }
                return created
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean =
                original.onPrepareActionMode(mode, menu)

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                if (item.itemId == MENU_SEND_TO_AI) {
                    evaluateJavascript(SELECTION_TEXT_JS) { result ->
                        val text = unquoteJsResult(result).trim()
                        if (text.isNotEmpty()) onSendSelectedText?.invoke(text)
                        mode.finish()
                    }
                    return true
                }
                return original.onActionItemClicked(mode, item)
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                original.onDestroyActionMode(mode)
            }
        }

    private companion object {
        const val MENU_SEND_TO_AI = 0x7e01
        const val SELECTION_TEXT_JS =
            "(function(){var s=window.getSelection();return s?s.toString():'';})()"
    }
}

class WebViewDriver(private val context: Context) : BrowserDriver {

    private var webView: WebView? = null

    /**
     * Called with the selected text when the user taps "Send to AI" in
     * the page's text-selection toolbar ([TovWebView]). Set by
     * [BrowserSession]; UI-owned, no model involvement, no checkpoint,
     * no audit entry.
     */
    var onSendSelectedText: ((String) -> Unit)? = null

    /**
     * The load the client is currently waiting for. [onPageFinished]
     * fires for subframes too, so the FIRST finish wins — an
     * approximation that is good enough for the MVP (a still-loading
     * page is re-scanned by the session afterwards anyway).
     */
    private val pendingLoad = AtomicReference<CompletableDeferred<LoadResult>?>(null)

    /** The owned WebView, null until first use. The UI wave displays it with AndroidView — call [ensureCreated] first (Main thread). */
    fun webViewOrNull(): WebView? = webView

    /** Creates the WebView if needed and returns it. Main thread. */
    suspend fun ensureCreated(): WebView = withContext(Dispatchers.Main) { getOrCreate() }

    /** Main thread only. */
    private fun getOrCreate(): WebView {
        webView?.let { return it }
        val wv = TovWebView(context.applicationContext).apply {
            onSendSelectedText = { text -> this@WebViewDriver.onSendSelectedText?.invoke(text) }
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // NO addJavascriptInterface — the model never gets a JS bridge
            // into the app (brief §5 layer 1/3).
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    pendingLoad.getAndSet(null)?.complete(
                        LoadResult(url, view.title ?: "", true, null),
                    )
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        pendingLoad.getAndSet(null)?.complete(
                            LoadResult(
                                view.url ?: "",
                                view.title ?: "",
                                false,
                                "Could not load the page: ${error.description}",
                            ),
                        )
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    // Keep http(s) inside the WebView; block other schemes
                    // (tel:, intent:, file:, ...) from escaping the app.
                    return request.url.scheme?.lowercase() !in setOf("http", "https")
                }
            }
        }
        webView = wv
        return wv
    }

    /** Waits for the load [deferred] to finish, or times out after [LOAD_TIMEOUT_MS]. */
    private suspend fun awaitLoad(deferred: CompletableDeferred<LoadResult>, url: String): LoadResult {
        return withTimeoutOrNull(LOAD_TIMEOUT_MS) { deferred.await() }
            ?: run {
                // A late onPageFinished must not complete this stale wait.
                pendingLoad.compareAndSet(deferred, null)
                LoadResult(url, "", false, "Timed out after 30 seconds while loading $url.")
            }
    }

    override suspend fun loadUrl(url: String): LoadResult {
        val deferred = CompletableDeferred<LoadResult>()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            getOrCreate().loadUrl(url)
        }
        return awaitLoad(deferred, url)
    }

    override suspend fun loadBlank() {
        runCatching { loadUrl("about:blank") }
    }

    override suspend fun currentUrl(): String =
        withContext(Dispatchers.Main) { webView?.url ?: "" }

    override suspend fun currentTitle(): String =
        withContext(Dispatchers.Main) { webView?.title ?: "" }

    override suspend fun evaluateJs(script: String): String = withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { result ->
                if (cont.isActive) cont.resume(result ?: "null")
            }
            // A cancelled JS evaluation cannot be recalled from the page;
            // the callback is ignored once the continuation is gone.
        }
    }

    override suspend fun scanPage(): DistilledPage =
        WebDomDistiller.parse(evaluateJs(WebDomDistiller.DISTILLER_JS))

    override suspend fun getPageText(): String =
        unquoteJsResult(
            evaluateJs("(function(){return document.body ? (document.body.innerText || '') : '';})()"),
        )

    override suspend fun getElementText(selector: String): String =
        unquoteJsResult(
            evaluateJs(
                "(function(){var el=document.querySelector(${jsString(selector)});" +
                    "return el ? (el.innerText || '') : '';})()",
            ),
        )

    override suspend fun clickElement(selector: String) {
        val result = evaluateJs(
            "(function(){var el=document.querySelector(${jsString(selector)});" +
                "if(!el) return 'not-found';" +
                "el.scrollIntoView({block:'center'}); el.click(); return 'ok';})()",
        )
        if (unquoteJsResult(result) != "ok") {
            throw IllegalStateException("Element not found on the page.")
        }
    }

    override suspend fun fillField(selector: String, value: String) {
        // Native value setter (not `el.value = ...`) so React/framework
        // pages notice the change; input/change events follow. The value
        // travels only in this JS string — it is never logged anywhere.
        val result = evaluateJs(
            "(function(){var el=document.querySelector(${jsString(selector)});" +
                "if(!el) return 'not-found';" +
                "try {" +
                "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;" +
                "if (el.tagName==='TEXTAREA') setter=Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype,'value').set;" +
                "setter.call(el, ${jsString(value)});" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));" +
                "return 'ok';} catch(e) { return 'error'; }})()",
        )
        if (unquoteJsResult(result) != "ok") {
            throw IllegalStateException("Could not fill the field on the page.")
        }
    }

    override suspend fun selectOptions(selector: String, values: List<String>) {
        val valuesJson = values.joinToString(",", "[", "]") { jsString(it) }
        val result = evaluateJs(
            "(function(){var el=document.querySelector(${jsString(selector)});" +
                "if(!el || !el.options) return 'not-found';" +
                "var want=$valuesJson;" +
                "for(var i=0;i<el.options.length;i++){" +
                "var o=el.options[i];" +
                "o.selected = want.indexOf(o.value)!==-1 || want.indexOf(o.text)!==-1;}" +
                "el.dispatchEvent(new Event('input',{bubbles:true}));" +
                "el.dispatchEvent(new Event('change',{bubbles:true}));" +
                "return 'ok';})()",
        )
        if (unquoteJsResult(result) != "ok") {
            throw IllegalStateException("Element not found on the page.")
        }
    }

    override suspend fun scroll(direction: String, amount: Int) {
        val (dx, dy) = when (direction.lowercase()) {
            "up" -> 0 to -amount
            "down" -> 0 to amount
            "left" -> -amount to 0
            "right" -> amount to 0
            else -> 0 to amount
        }
        evaluateJs("window.scrollBy($dx, $dy); 'ok'")
    }

    /**
     * Single well-known keys go through as REAL [KeyEvent]s (so Enter
     * submits a form and Tab moves focus like a user pressing the key);
     * anything else is dispatched as synthetic KeyboardEvents on the
     * focused element — the page may ignore those, which the session
     * reports as "no change" rather than a crash.
     */
    override suspend fun pressKeys(keys: String) {
        val code = REAL_KEYS[keys.trim().lowercase()]
        if (code != null) {
            withContext(Dispatchers.Main) {
                val wv = getOrCreate()
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            }
            return
        }
        evaluateJs(
            "(function(){var t=document.activeElement||document.body;" +
                "['keydown','keypress','keyup'].forEach(function(type){" +
                "t.dispatchEvent(new KeyboardEvent(type,{key:${jsString(keys)},bubbles:true,cancelable:true}));});" +
                "return 'ok';})()",
        )
    }

    override suspend fun goBack(): Boolean {
        val can = withContext(Dispatchers.Main) { getOrCreate().canGoBack() }
        if (!can) return false
        val deferred = CompletableDeferred<LoadResult>()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            getOrCreate().goBack()
        }
        awaitLoad(deferred, currentUrl())
        return true
    }

    override suspend fun goForward(): Boolean {
        val can = withContext(Dispatchers.Main) { getOrCreate().canGoForward() }
        if (!can) return false
        val deferred = CompletableDeferred<LoadResult>()
        withContext(Dispatchers.Main) {
            pendingLoad.set(deferred)
            getOrCreate().goForward()
        }
        awaitLoad(deferred, currentUrl())
        return true
    }

    override suspend fun canGoBack(): Boolean =
        withContext(Dispatchers.Main) { getOrCreate().canGoBack() }

    override suspend fun canGoForward(): Boolean =
        withContext(Dispatchers.Main) { getOrCreate().canGoForward() }

    override suspend fun screenshot(): ByteArray? = withContext(Dispatchers.Main) {
        val wv = getOrCreate()
        runCatching {
            // A detached WebView (not on screen yet) reports 0 size; fall
            // back to the screen width and the page's content height so
            // the capture is still a real picture of the page.
            val width = if (wv.width > 0) wv.width else context.resources.displayMetrics.widthPixels
            val height = if (wv.height > 0) wv.height else (wv.contentHeight * wv.scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            wv.draw(Canvas(bitmap))
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }.getOrNull()
    }

    override suspend fun destroy() {
        withContext(Dispatchers.Main) {
            val wv = webView ?: return@withContext
            webView = null
            // Caller guarantees this WebView is not attached to the UI
            // (see [BrowserDriver.destroy]); stop first so no load
            // finishes into a destroyed view.
            runCatching { wv.stopLoading(); wv.destroy() }
        }
    }

    private companion object {
        val REAL_KEYS = mapOf(
            "enter" to KeyEvent.KEYCODE_ENTER,
            "tab" to KeyEvent.KEYCODE_TAB,
            "escape" to KeyEvent.KEYCODE_ESCAPE,
            "esc" to KeyEvent.KEYCODE_ESCAPE,
            "backspace" to KeyEvent.KEYCODE_DEL,
            "delete" to KeyEvent.KEYCODE_FORWARD_DEL,
            "arrowup" to KeyEvent.KEYCODE_DPAD_UP,
            "arrowdown" to KeyEvent.KEYCODE_DPAD_DOWN,
            "arrowleft" to KeyEvent.KEYCODE_DPAD_LEFT,
            "arrowright" to KeyEvent.KEYCODE_DPAD_RIGHT,
            " " to KeyEvent.KEYCODE_SPACE,
            "pageup" to KeyEvent.KEYCODE_PAGE_UP,
            "pagedown" to KeyEvent.KEYCODE_PAGE_DOWN,
            "home" to KeyEvent.KEYCODE_MOVE_HOME,
            "end" to KeyEvent.KEYCODE_MOVE_END,
        )
    }
}
