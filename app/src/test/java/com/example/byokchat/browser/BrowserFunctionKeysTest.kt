package com.example.byokchat.browser

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserFunctionKeysTest {
    @Test
    fun pageKeysScrollThePageWhenNoEditorIsFocused() {
        assertEquals(
            BrowserFunctionKeys.Action.PAGE_UP,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_PAGE_UP,
                ctrlPressed = false,
                textEditorFocused = false,
            ),
        )
        assertEquals(
            BrowserFunctionKeys.Action.PAGE_DOWN,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_PAGE_DOWN,
                ctrlPressed = false,
                textEditorFocused = false,
            ),
        )
        assertEquals(
            BrowserFunctionKeys.Action.SCROLL_TOP,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_MOVE_HOME,
                ctrlPressed = false,
                textEditorFocused = false,
            ),
        )
        assertEquals(
            BrowserFunctionKeys.Action.SCROLL_BOTTOM,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_MOVE_END,
                ctrlPressed = false,
                textEditorFocused = false,
            ),
        )
    }

    @Test
    fun selectAllNeedsCtrlAndNoEditor() {
        assertEquals(
            BrowserFunctionKeys.Action.SELECT_ALL,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_A,
                ctrlPressed = true,
                textEditorFocused = false,
            ),
        )
        assertEquals(
            BrowserFunctionKeys.Action.PASS_TO_PAGE,
            BrowserFunctionKeys.decide(
                KeyEvent.KEYCODE_A,
                ctrlPressed = false,
                textEditorFocused = false,
            ),
        )
    }

    @Test
    fun editableFocusKeepsEveryKeyForTheField() {
        for (keyCode in listOf(
            KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
            KeyEvent.KEYCODE_A,
        )) {
            assertEquals(
                BrowserFunctionKeys.Action.PASS_TO_PAGE,
                BrowserFunctionKeys.decide(
                    keyCode,
                    ctrlPressed = true,
                    textEditorFocused = true,
                ),
            )
        }
    }
}
