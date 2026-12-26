package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadTargetingTest {

    private fun input(
        ref: Int,
        label: String,
        accept: String = "",
        multiple: Boolean = false,
        disabled: Boolean = false,
        hidden: Boolean = false,
    ) = UploadInputInfo(
        ref = ref,
        selector = "input:nth-of-type($ref)",
        label = label,
        accept = accept,
        multiple = multiple,
        disabled = disabled,
        hidden = hidden,
    )

    @Test
    fun describeAndListingNameRefLabelAndState() {
        val http = input(4, "HTTP upload", accept = ".pdf", hidden = true)
        val https = input(9, "HTTPS upload", accept = "image/*", multiple = true)
        assertEquals(
            "ref=4 \"HTTP upload\" [accept=.pdf] [hidden input]",
            UploadTargeting.describe(http),
        )
        val listing = UploadTargeting.listing(listOf(http, https))
        assertTrue(listing.contains("- ref=4 \"HTTP upload\""))
        assertTrue(listing.contains("- ref=9 \"HTTPS upload\" [accept=image/*] [multiple]"))
        assertTrue(
            UploadTargeting.describe(input(2, "Off", disabled = true))
                .contains("[disabled]"),
        )
    }

    @Test
    fun acceptMatchesExtensionMimeAndWildcard() {
        assertTrue(UploadTargeting.acceptMatches("", "a.bin", "application/octet-stream"))
        assertTrue(UploadTargeting.acceptMatches(".pdf", "Report.PDF", "application/octet-stream"))
        assertFalse(UploadTargeting.acceptMatches(".pdf", "photo.png", "image/png"))
        assertTrue(UploadTargeting.acceptMatches("image/*", "photo.png", "image/png"))
        assertFalse(UploadTargeting.acceptMatches("image/*", "report.pdf", "application/pdf"))
        assertTrue(
            UploadTargeting.acceptMatches(
                "application/pdf,.txt", "notes.txt", "text/plain",
            ),
        )
        assertTrue(UploadTargeting.acceptMatches("*/*", "a.bin", "application/octet-stream"))
    }

    @Test
    fun mimeFallsBackToExtensionWhenDeclaredIsGeneric() {
        assertEquals(
            "image/png",
            UploadTargeting.mimeForFile("photo.png", "application/octet-stream"),
        )
        assertEquals(
            "application/pdf",
            UploadTargeting.mimeForFile("report.pdf", null),
        )
        assertEquals(
            "image/jpeg",
            UploadTargeting.mimeForFile("photo.png", "image/jpeg"),
        )
    }

    @Test
    fun chooserMatchNeedsUniqueAcceptAndMultiple() {
        val http = input(4, "HTTP upload", accept = ".pdf")
        val https = input(9, "HTTPS upload", accept = "image/*", multiple = true)
        assertEquals(
            https,
            UploadTargeting.uniqueChooserMatch(
                listOf(http, https), listOf("image/*"), allowMultiple = true,
            ),
        )
        assertNull(
            UploadTargeting.uniqueChooserMatch(
                listOf(http, input(5, "Other", accept = ".pdf")),
                listOf(".pdf"),
                allowMultiple = false,
            ),
        )
        assertNull(
            UploadTargeting.uniqueChooserMatch(
                listOf(http, https), listOf(".zip"), allowMultiple = false,
            ),
        )
    }

    @Test
    fun attachAndProbeResolveTheChosenSelectorOnly() {
        val attach = UploadTargeting.attachJs(
            "form > input:nth-of-type(2)", "report.pdf", "application/pdf", "AA==",
        )
        assertTrue(attach.contains("__tovResolve(\"form > input:nth-of-type(2)\")"))
        assertTrue(attach.contains("dispatchEvent(new Event('change'"))
        assertFalse(attach.contains("querySelector('input[type=file]')"))
        val probe = UploadTargeting.probeJs("form > input:nth-of-type(2)")
        assertTrue(probe.contains("__tovResolve(\"form > input:nth-of-type(2)\")"))
        assertTrue(probe.contains("accept"))
        assertTrue(probe.contains("disabled"))
    }

    @Test
    fun pickHookRemembersClickedFileInputAndItsLabel() {
        val hook = UploadTargeting.PICK_HOOK_JS
        assertTrue(hook.contains("__tovPendingFileInput"))
        assertTrue(hook.contains("closest('label')"))
        assertTrue(hook.contains("lab.control"))
        assertTrue(UploadTargeting.READ_PENDING_JS.contains("__tovPendingFileInput=''"))
    }
}
