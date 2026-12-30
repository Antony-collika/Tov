package com.example.byokchat.browser

import android.content.Context
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.text.InputType
import android.webkit.WebView

class TovWebView(context: Context) : WebView(context) {
    var onSendSelectedText: ((String) -> Unit)? = null

    var keyboardSuppressedForAgent: () -> Boolean = { false }

    override fun onCheckIsTextEditor(): Boolean =
        if (keyboardSuppressedForAgent()) false else super.onCheckIsTextEditor()

    override fun onCreateInputConnection(outAttrs: EditorInfo?): InputConnection? {
        if (keyboardSuppressedForAgent()) {
            outAttrs?.inputType = InputType.TYPE_NULL
            return null
        }
        return super.onCreateInputConnection(outAttrs)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = BrowserFunctionKeys.decide(
            keyCode = event.keyCode,
            ctrlPressed = event.isCtrlPressed,
            textEditorFocused = super.onCheckIsTextEditor(),
        )
        if (action == BrowserFunctionKeys.Action.PASS_TO_PAGE) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (action) {
                BrowserFunctionKeys.Action.PAGE_UP -> pageUp(false)
                BrowserFunctionKeys.Action.PAGE_DOWN -> pageDown(false)
                BrowserFunctionKeys.Action.SCROLL_TOP -> pageUp(true)
                BrowserFunctionKeys.Action.SCROLL_BOTTOM ->
                    pageDown(true)
                BrowserFunctionKeys.Action.SELECT_ALL ->
                    evaluateJavascript(SELECT_ALL_JS, null)
                BrowserFunctionKeys.Action.PASS_TO_PAGE -> Unit
            }
        }
        return true
    }

    var keepWindowVisible: Boolean = false
        set(value) {
            field = value
            if (value) {
                if (windowVisibility != View.VISIBLE) {
                    super.onWindowVisibilityChanged(View.VISIBLE)
                }
            } else {
                if (!attachedToWindow) super.onDetachedFromWindow()
                val real = windowVisibility
                if (real != View.VISIBLE) super.onWindowVisibilityChanged(real)
            }
        }

    private var attachedToWindow: Boolean = false

    override fun onAttachedToWindow() {
        attachedToWindow = true
        super.onAttachedToWindow()
    }

    override fun onDetachedFromWindow() {
        attachedToWindow = false
        if (shouldForwardDetach(keepWindowVisible)) super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(windowVisibilityToForward(keepWindowVisible, visibility))
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(
            changedView,
            windowVisibilityToForward(keepWindowVisible, visibility),
        )
    }

    override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback))

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(wrapSelectionCallback(callback), type)

    private fun wrapSelectionCallback(original: ActionMode.Callback): ActionMode.Callback =
        object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val created = original.onCreateActionMode(mode, menu)
                ensureSendToAi(menu)
                return created
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val prepared = original.onPrepareActionMode(mode, menu)
                ensureSendToAi(menu)
                return prepared
            }

            private fun ensureSendToAi(menu: Menu) {
                if (menu.findItem(MENU_SEND_TO_AI) == null) {
                    menu.add(Menu.NONE, MENU_SEND_TO_AI, Menu.NONE, "Send to AI")
                }
            }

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

            override fun onDestroyActionMode(mode: ActionMode) = original.onDestroyActionMode(mode)
        }

    private companion object {
        const val MENU_SEND_TO_AI = 0x7e01
                val SELECTION_TEXT_JS: String by lazy {
            JsAssets.load("js/selection-text.js")
        }
        val SELECT_ALL_JS: String by lazy {
            JsAssets.load("js/select-all-page.js")
        }
    }
}
