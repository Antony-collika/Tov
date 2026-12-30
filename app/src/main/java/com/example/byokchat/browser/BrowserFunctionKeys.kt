package com.example.byokchat.browser

import android.view.KeyEvent

object BrowserFunctionKeys {
    enum class Action {
        PASS_TO_PAGE,
        PAGE_UP,
        PAGE_DOWN,
        SCROLL_TOP,
        SCROLL_BOTTOM,
        SELECT_ALL,
    }

    fun decide(
        keyCode: Int,
        ctrlPressed: Boolean,
        textEditorFocused: Boolean,
    ): Action {
        if (textEditorFocused) return Action.PASS_TO_PAGE
        return when {
            keyCode == KeyEvent.KEYCODE_PAGE_UP -> Action.PAGE_UP
            keyCode == KeyEvent.KEYCODE_PAGE_DOWN -> Action.PAGE_DOWN
            keyCode == KeyEvent.KEYCODE_MOVE_HOME -> Action.SCROLL_TOP
            keyCode == KeyEvent.KEYCODE_MOVE_END -> Action.SCROLL_BOTTOM
            ctrlPressed && keyCode == KeyEvent.KEYCODE_A ->
                Action.SELECT_ALL
            else -> Action.PASS_TO_PAGE
        }
    }
}
