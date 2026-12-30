package com.example.byokchat.ui

import com.example.byokchat.browser.BrowserOwnership
import com.example.byokchat.browser.HandbackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
        val capped = BrowserUiText.briefMessage("", content, "https://example.com/x")
        assertTrue(capped.length < msg.length)
    }

    @Test
    fun cropRectScalesDragToBitmapSize() {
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
        assertEquals(
            BrowserUiText.CropRect(50, 100, 100, 200),
            BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 300f, 600f, 100f, 200f),
        )
    }

    @Test
    fun cropRectClampsToBitmapEdges() {
        assertEquals(
            BrowserUiText.CropRect(450, 900, 50, 100),
            BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 900f, 1800f, 1400f, 2400f),
        )
    }

    @Test
    fun cropRectRejectsTinyDrags() {
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 100f, 100f, 104f, 300f))
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 500, 1000, 100f, 100f, 300f, 103f))
    }

    @Test
    fun cropRectRejectsEmptySizes() {
        assertNull(BrowserUiText.cropRectForBitmap(0f, 2000f, 500, 1000, 0f, 0f, 100f, 100f))
        assertNull(BrowserUiText.cropRectForBitmap(1000f, 2000f, 0, 1000, 0f, 0f, 100f, 100f))
    }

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
        assertEquals(40, BrowserUiText.STATUS_STRIP_HEIGHT_DP)
    }

    @Test
    fun stripControlsKeyOnTabAndOwnership() {
        val ai = com.example.byokchat.browser.TabMode.AI_COLLAB
        val user = com.example.byokchat.browser.TabMode.USER
        val incognito = com.example.byokchat.browser.TabMode.INCOGNITO
        assertEquals(
            BrowserUiText.StripDriveControl.HAND_BACK,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.UserDriving, takeoverExpired = false,
                taskActive = true, takeoverActive = true,
            ),
        )
        assertEquals(
            BrowserUiText.StripDriveControl.TAKE_OVER,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.AgentDriving, takeoverExpired = false,
                taskActive = true,
            ),
        )
        assertEquals(
            BrowserUiText.StripDriveControl.HAND_BACK,
            BrowserUiText.stripDriveControl(
                ai, BrowserOwnership.Paused, takeoverExpired = true,
                taskActive = true, takeoverActive = true,
            ),
        )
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
    fun driveStatusDistinguishesWhoDrivesWhichTab() {
        fun status(
            ownership: BrowserOwnership,
            taskActive: Boolean = true,
            viewedIsAgentTab: Boolean = true,
            waitingLabel: String? = null,
            takeoverActive: Boolean = false,
            takeoverExpired: Boolean = false,
            remaining: Int = 545,
        ) = BrowserUiText.driveStatusText(
            ownership,
            taskActive,
            viewedIsAgentTab,
            waitingLabel,
            takeoverActive,
            takeoverExpired,
            remaining,
        )
        assertEquals(
            "Agent is driving this tab",
            status(BrowserOwnership.AgentDriving),
        )
        assertEquals(
            "Agent is driving another tab",
            status(
                BrowserOwnership.AgentDriving,
                viewedIsAgentTab = false,
            ),
        )
        assertEquals(
            "You are driving this tab · 9:05",
            status(
                BrowserOwnership.UserDriving,
                takeoverActive = true,
            ),
        )
        assertEquals(
            "Takeover ended · you are driving",
            status(
                BrowserOwnership.Paused,
                takeoverActive = true,
                takeoverExpired = true,
                remaining = 0,
            ),
        )
        assertEquals(
            "Agent is waiting for your approval to use example.com",
            status(
                BrowserOwnership.AgentDriving,
                waitingLabel = "your approval to use example.com",
            ),
        )
        assertEquals(
            "Agent is waiting for you to sign in manually",
            status(
                BrowserOwnership.UserDriving,
                waitingLabel = "you to sign in manually",
                takeoverActive = true,
            ),
        )
        assertEquals(
            "Checking what changed…",
            status(BrowserOwnership.CheckingChanges),
        )
        assertNull(
            status(
                BrowserOwnership.AgentDriving,
                taskActive = false,
            ),
        )
        assertNull(
            status(
                BrowserOwnership.UserDriving,
                taskActive = false,
            ),
        )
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

    @Test
    fun sessionTurnLabelTruncatesTitleToTwentyChars() {
        assertEquals(
            "\"A very long session …\" · turn 4",
            BrowserUiText.sessionTurnLabel(
                "A very long session title here", 4,
            ),
        )
        assertEquals(
            "\"Short\" · turn 1",
            BrowserUiText.sessionTurnLabel("Short", 1),
        )
        assertEquals(
            "\"New chat\"",
            BrowserUiText.sessionTurnLabel(null, 0),
        )
    }
}
