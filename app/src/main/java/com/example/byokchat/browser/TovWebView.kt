package com.example.byokchat.browser

import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Rect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView

class TovWebView(context: Context) : WebView(MutableContextWrapper(context)) {
    fun updateActivityContext(context: Context) {
        val activity = context.findActivity() ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        val wrapper = getContext() as? MutableContextWrapper ?: return
        if (wrapper.baseContext !== activity) {
            wrapper.baseContext = activity
        }
    }

    fun releaseActivityContext() {
        val wrapper = getContext() as? MutableContextWrapper ?: return
        wrapper.baseContext = context.applicationContext
    }

    var onSendSelectedText: ((String) -> Unit)? = null

    var overscrolledAtTop: Boolean = false
        private set

    private var touchActive: Boolean = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchActive = true
                overscrolledAtTop = false
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                touchActive = false
                overscrolledAtTop = false
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onOverScrolled(
        scrollX: Int,
        scrollY: Int,
        clampedX: Boolean,
        clampedY: Boolean,
    ) {
        if (touchActive && clampedY && scrollY <= 0) {
            overscrolledAtTop = true
        } else if (scrollY > 0) {
            overscrolledAtTop = false
        }
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
    }

    fun probeRootAllowsPull(callback: (Boolean) -> Unit) {
        evaluateJavascript(OVERSCROLL_ROOT_PROBE_JS) { result ->
            callback(result != "false")
        }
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
        object : ActionMode.Callback2() {
            override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
                if (original is ActionMode.Callback2) {
                    original.onGetContentRect(mode, view, outRect)
                } else {
                    super.onGetContentRect(mode, view, outRect)
                }
            }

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
        val OVERSCROLL_ROOT_PROBE_JS: String by lazy {
            JsAssets.load("js/overscroll-root-probe.js")
        }
    }
}
