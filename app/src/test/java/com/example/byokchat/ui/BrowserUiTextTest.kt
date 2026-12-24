package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.HandbackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-language text for the browser screen (wave 3, web-session MVP,
 * brief §7): the script dialog is never empty, a flagged script never
 * offers Run, and no technical wording leaks into user-facing text.
 */
class BrowserUiTextTest {

    @Test
    fun scriptDialogShowsExplanationWhenPresent() {
        assertEquals(
            "It will read the price on this page, nothing else.",
            BrowserUiText.scriptDialogText("It will read the price on this page, nothing else.", null),
        )
    }

    @Test
    fun scriptDialogFallsBackToReasonWhenExplanationIsBlank() {
        // Tools wave follow-up (11/12/2026): an unverifiable script
        // arrives with an EMPTY explanation and this reason — the dialog
        // must show the reason, never an empty box.
        assertEquals(
            "Could not verify this script.",
            BrowserUiText.scriptDialogText("", "Could not verify this script."),
        )
        assertEquals(
            "Could not verify this script.",
            BrowserUiText.scriptDialogText("   ", "Could not verify this script."),
        )
    }

    @Test
    fun scriptDialogFallsBackToGenericWhenBothAreBlank() {
        assertEquals(
            "This step could not be checked before running.",
            BrowserUiText.scriptDialogText("", null),
        )
        assertEquals(
            "This step could not be checked before running.",
            BrowserUiText.scriptDialogText("", "  "),
        )
    }

    @Test
    fun scriptRunAllowedOnlyWhenVerdictIsClean() {
        assertTrue(BrowserUiText.isScriptRunAllowed(true))
        assertFalse(BrowserUiText.isScriptRunAllowed(false))
    }

    @Test
    fun countdownFormatsMinutesAndSeconds() {
        assertEquals("10:00", BrowserUiText.formatCountdown(600))
        assertEquals("9:05", BrowserUiText.formatCountdown(545))
        assertEquals("0:00", BrowserUiText.formatCountdown(0))
        assertEquals("0:00", BrowserUiText.formatCountdown(-5))
    }

    @Test
    fun normalizeAddressInputAddsHttps() {
        assertEquals("https://example.com", BrowserUiText.normalizeAddressInput("example.com"))
        assertEquals("https://example.com/x", BrowserUiText.normalizeAddressInput("  example.com/x  "))
        assertEquals("http://example.com", BrowserUiText.normalizeAddressInput("http://example.com"))
        assertEquals("", BrowserUiText.normalizeAddressInput("   "))
    }

    private fun handback(samePage: Boolean, loginDetected: Boolean) = HandbackState(
        urlBefore = "https://a.example/",
        urlAfter = if (samePage) "https://a.example/" else "https://b.example/",
        titleBefore = "A",
        titleAfter = "B",
        samePage = samePage,
        loginDetected = loginDetected,
        resumedStepIndex = 3,
        summary = "Same page as before.",
    )

    @Test
    fun handbackLinesDescribeSamePageAndLogin() {
        assertEquals(
            listOf("Same page as before", "Picks up where it left off"),
            BrowserUiText.handbackLines(handback(samePage = true, loginDetected = false)),
        )
        assertEquals(
            listOf("The page changed while you were driving", "A sign-in form is showing", "Picks up where it left off"),
            BrowserUiText.handbackLines(handback(samePage = false, loginDetected = true)),
        )
    }

    @Test
    fun briefMessagePutsBriefFirstThenContent() {
        val msg = BrowserUiText.briefMessage("Summarise this", "Price: \$12", "https://example.com/x")
        assertEquals("Summarise this\n\nFrom this page (https://example.com/x):\nPrice: \$12", msg)
    }

    @Test
    fun briefMessageWithoutBriefStillNamesThePage() {
        val msg = BrowserUiText.briefMessage("", "Price: \$12", "https://example.com/x")
        assertEquals("From this page (https://example.com/x):\nPrice: \$12", msg)
    }

    @Test
    fun briefMessageFullContentIsUntrimmedAndUncapped() {
        val content = "  lead\n" + "x".repeat(5000) + "\ntail  "
        val msg = BrowserUiText.briefMessage(
            "", content, "https://example.com/x", fullContent = true,
        )
        assertTrue(msg.endsWith(content))
        // The default brief path still trims and caps.
        val capped = BrowserUiText.briefMessage("", content, "https://example.com/x")
        assertTrue(capped.length < msg.length)
    }

    @Test
    fun cropRectScalesDragToBitmapSize() {
        // View 1000x2000, bitmap 500x1000 (half scale).
        assertEquals(
            BrowserUiText.CropRect(50, 100, 100, 200),
            BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 100f, 200f, 300f, 600f),
        )
    }

    @Test
    fun cropRectKeepsPixelsAtSameSize() {
        assertEquals(
            BrowserUiText.CropRect(10, 20, 30, 40),
            BrowserUiText.cropRectForBitmap(400f, 800f, 400, 800, 10f, 20f, 40f, 60f),
        )
    }

    @Test
    fun cropRectNormalisesReversedDrag() {
        // Dragged bottom-right to top-left: same rectangle as the forward drag.
        assertEquals(
            BrowserUiText.CropRect(50, 100, 100, 200),
            BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 300f, 600f, 100f, 200f),
        )
    }

    @Test
    fun cropRectClampsToBitmapEdges() {
        // Drag runs off the right and bottom edges of the view.
        assertEquals(
            BrowserUiText.CropRect(450, 900, 50, 100),
            BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 900f, 1800f, 1400f, 2400f),
        )
    }

    @Test
    fun cropRectRejectsTinyDrags() {
        // A tap, not a drag — too narrow, then too short.
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 100f, 100f, 104f, 300f))
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 100f, 100f, 300f, 103f))
    }

    @Test
    fun cropRectRejectsEmptySizes() {
        assertNull(BrowserUiText.cropRectForBitmap(0f, 2000f, 500, 1000, 0f, 0f, 100f, 100f))
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 0, 1000, 0f, 0f, 100f, 100f))
    }

    // Re-layout v3 (Duy 13/12/2026): flat contextual title row and
    // slim status strip. Chrome heights: top row 48dp + strip
    // 28/40dp + bottom row 48dp, so the page keeps most of the
    // screen at any size (the nguonc drawer fix, B31).

    @Test
    fun topRowTitleShowsPageTitle() {
        assertEquals(
            "Movie site — sample page",
            BrowserUiText.topRowTitle("Movie site — sample page", "https://phim.nguonc.com/"),
        )
    }

    @Test
    fun topRowTitleFallsBackToHost() {
        assertEquals(
            "phim.nguonc.com",
            BrowserUiText.topRowTitle(null, "https://phim.nguonc.com/phim/le"),
        )
        assertEquals(
            "phim.nguonc.com",
            BrowserUiText.topRowTitle("  ", "https://phim.nguonc.com/"),
        )
    }

    @Test
    fun topRowTitleEmptyOnNewTab() {
        // Empty means the screen shows the search/address placeholder.
        assertEquals("", BrowserUiText.topRowTitle(null, ""))
        assertEquals("", BrowserUiText.topRowTitle(null, "about:blank"))
        assertEquals("", BrowserUiText.topRowTitle("New tab", "about:blank"))
    }

    @Test
    fun addressDraftStartsFromCurrentAddress() {
        assertEquals(
            "https://phim.nguonc.com/",
            BrowserUiText.addressDraftFor("https://phim.nguonc.com/"),
        )
        assertEquals("", BrowserUiText.addressDraftFor(""))
        assertEquals("", BrowserUiText.addressDraftFor("about:blank"))
    }

    @Test
    fun statusStripHeightIsFixedAt40dp() {
        // Duy, 14/12/2026: fixed in every tab and state so the page
        // viewport height never jumps when a task starts/stops.
        assertEquals(40, BrowserUiText.STATUS_STRIP_HEIGHT_DP)
    }

    @Test
    fun stripControlsKeyOnTabAndOwnership() {
        val ai = com.example.byokchat.browser.TabMode.AI_COLLAB
        val user = com.example.byokchat.browser.TabMode.USER
        val incognito = com.example.byokchat.browser.TabMode.INCOGNITO
        // AI tab + live task + takeover: Hand back.
        assertEquals(
            BrowserUiText.StripDriveControl.HAND_BACK,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.UserDriving, takeoverExpired = false,
                taskActive = true, takeoverActive = true,
            ),
        )
        // AI tab + agent driving: Take over, with Stop alongside.
        assertEquals(
            BrowserUiText.StripDriveControl.TAKE_OVER,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.AgentDriving, takeoverExpired = false,
                taskActive = true,
            ),
        )
        // Takeover expired: Hand back still offered.
        assertEquals(
            BrowserUiText.StripDriveControl.HAND_BACK,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.Paused, takeoverExpired = true,
                taskActive = true, takeoverActive = true,
            ),
        )
        // Idle AI tab: no driving control.
        assertEquals(
            BrowserUiText.StripDriveControl.NONE,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.Paused, takeoverExpired = false,
            ),
        )
        assertEquals(
            BrowserUiText.StripDriveControl.NONE,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.UserDriving, takeoverExpired = false,
                taskActive = false, takeoverActive = false,
            ),
        )
        // User/incognito tabs: never any driving control or Stop,
        // whatever the ownership.
        for (mode in listOf(user, incognito)) {
            for (ownership in BrowserOwnership.entries) {
                assertEquals(
                    BrowserUiText.StripDriveControl.NONE,
                    BrowserUiText.stripDriveControl(mode, ownership, takeoverExpired = true),
                )
            }
        }
    }

    @Test
    fun mergedMenuKeepsEveryOldItem() {
        // One merged bottom menu (22/12/2026): every function of
        // the old top overflow and AI-features sheet is present.
        val items = BrowserMenuItems.merged
        assertEquals(
            listOf("History", "Bookmarks", "Downloads", "New tab"),
            items.take(4),
        )
        for (item in listOf(
            "New incognito tab", "Bookmark page", "Add to shortcuts",
            "Share link", "Copy link", "Find in page",
            "Record script", "Reload", "Desktop site", "Block ads on this site",
            "Select elements", "Screenshot to Main",
            "Screenshot part of the page", "Brief for Main",
            "Copy page log", "Export page log", "Browser settings",
            "Clear browsing data",
        )) {
            assertEquals(true, item in items)
        }
        assertEquals(items.size, items.toSet().size)
        // Approved mockup groups, in English, in order.
        assertEquals(
            listOf(
                "FREQUENTLY USED", "THIS PAGE", "FOR THIS SITE",
                "AI FEATURES", "OTHER",
            ),
            BrowserMenuItems.groups.map { it.title },
        )
        // THIS PAGE: two rows of four, exact order (24/12/2026);
        // Open in other browser was removed.
        assertEquals(
            listOf(
                "Bookmark page", "Add to shortcuts", "Reload",
                "New incognito tab", "Find in page", "Share link",
                "Copy link", "Record script",
            ),
            BrowserMenuItems.groups[1].items,
        )
        assertEquals(false, "Open in other browser" in items)
        assertEquals(
            listOf("Desktop site", "Block ads on this site"),
            BrowserMenuItems.groups[2].items,
        )
        assertEquals("Clear browsing data", items.last())
    }

    @Test
    fun pasteButtonNeedsDrivingClipboardAndFocus() {
        assertEquals(true, BrowserUiText.pasteButtonVisible(true, true, true))
        assertEquals(false, BrowserUiText.pasteButtonVisible(false, true, true))
        assertEquals(false, BrowserUiText.pasteButtonVisible(true, false, true))
        assertEquals(false, BrowserUiText.pasteButtonVisible(true, true, false))
    }

    @Test
    fun briefCarriesTabIdentityAndSharingState() {
        val identity = BrowserUiText.briefTabIdentity(
            "Example", "https://www.example.com/x",
            com.example.byokchat.browser.TabMode.USER,
        )
        assertTrue(identity.contains("\"Example\""))
        assertTrue(identity.contains("example.com"))
        assertTrue(identity.contains("not shared with AI"))
        val msg = BrowserUiText.briefMessage("Look at this", "Price: \$12", "https://example.com/x", identity)
        assertTrue(msg.contains("Sent from tab:"))
        val shared = BrowserUiText.briefTabIdentity(
            null, "https://example.com",
            com.example.byokchat.browser.TabMode.AI_COLLAB,
        )
        assertTrue(shared.contains("shared with AI"))
    }
}
