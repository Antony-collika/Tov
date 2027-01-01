package com.example.byokchat.browser

import com.example.byokchat.tools.DistilledElement
import com.example.byokchat.tools.RefEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElementPickerTest {

    private fun entry(ref: Int, selector: String) =
        RefEntry(ref, DistilledElement(selector = selector, role = "link", label = "x"))

    @Test
    fun barIsCountSendTextSendElements() {
        assertEquals(
            listOf("3 picked", "Send text", "Send elements"),
            ElementPickerText.pickedBarLabels(3),
        )
    }

    @Test
    fun contentTextIsFullAndUntrimmed() {
        val long = "  lead\n" + "x".repeat(2000) + "\ntail  "
        val picked = listOf(
            PickedElement(id = "p1", tag = "div", text = long),
            PickedElement(id = "p2", tag = "img", label = "Alt text"),
        )
        assertEquals(long + "\n\nAlt text", ElementPickerText.contentText(picked))
    }

    @Test
    fun identityTextCarriesRefPatternAndPageUrl() {
        val picked = listOf(
            PickedElement(
                id = "p1", tag = "a", role = "link", label = "Play",
                text = "Play\nwhole card content",
                selector = "div:nth-of-type(1) > a:nth-of-type(2)",
                pattern = "body > div.card > a.title",
                href = "https://example.com/watch",
            ),
        )
        val text = ElementPickerText.identityText(
            picked, "https://example.com/feed", mapOf("p1" to 12),
        )
        assertTrue(text.contains("a role=link \"Play\" [ref=12]"))
        assertTrue(text.contains("href: https://example.com/watch"))
        assertTrue(text.contains("pattern: body > div.card > a.title"))
        assertTrue(text.contains("Page URL: https://example.com/feed"))
        assertTrue(!text.contains("whole card content"))
        val unresolved = ElementPickerText.identityText(picked, "https://example.com/feed")
        assertTrue(unresolved.contains("[ref=unresolved]"))
    }

    @Test
    fun resolveRefExactDuplicateDescendantAncestor() {
        val entries = listOf(
            entry(1, "div:nth-of-type(1) > a:nth-of-type(1)"),
            entry(2, "div:nth-of-type(1) > a:nth-of-type(1)::tov-nth(1)"),
            entry(3, "div:nth-of-type(2) > span:nth-of-type(1) > button:nth-of-type(1)"),
        )
        assertEquals(
            1,
            ElementPickerText.resolveRef(
                PickedElement(
                    id = "p1", tag = "a",
                    selector = "div:nth-of-type(1) > a:nth-of-type(1)", occurrence = 0,
                ),
                entries,
            ),
        )
        assertEquals(
            2,
            ElementPickerText.resolveRef(
                PickedElement(
                    id = "p2", tag = "a",
                    selector = "div:nth-of-type(1) > a:nth-of-type(1)", occurrence = 1,
                ),
                entries,
            ),
        )
        assertEquals(
            3,
            ElementPickerText.resolveRef(
                PickedElement(id = "p3", tag = "div", selector = "div:nth-of-type(2)"),
                entries,
            ),
        )
        assertEquals(
            1,
            ElementPickerText.resolveRef(
                PickedElement(
                    id = "p4", tag = "span",
                    selector = "div:nth-of-type(1) > a:nth-of-type(1) > span:nth-of-type(1)",
                ),
                entries,
            ),
        )
        assertNull(
            ElementPickerText.resolveRef(
                PickedElement(id = "p5", tag = "div", selector = "main:nth-of-type(1)"),
                entries,
            ),
        )
    }

    @Test
    fun resolveRefNeverReturnsLockedFieldRef() {
        val entries = listOf(
            RefEntry(
                7,
                DistilledElement(
                    selector = "input#pw", role = "textbox",
                    label = "Password", type = "password",
                    isPassword = true, isLocked = true,
                    sensitiveKind = "password",
                ),
            ),
        )
        assertNull(
            ElementPickerText.resolveRef(
                PickedElement(id = "p1", tag = "input", selector = "input#pw"),
                entries,
            ),
        )
    }
}
