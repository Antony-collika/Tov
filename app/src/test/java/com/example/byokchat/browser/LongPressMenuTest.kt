package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LongPressMenuTest {

    @Test
    fun `plain link offers the standard link menu`() {
        val target = LongPressMenu.targetFrom(
            LongPressMenu.HIT_SRC_ANCHOR,
            extra = "https://example.com/file.pdf",
            href = "https://example.com/file.pdf",
            anchorText = "Read the file",
            imageSrc = null,
        )!!
        assertEquals(
            listOf(
                LongPressAction.OPEN_LINK,
                LongPressAction.OPEN_LINK_NEW_TAB,
                LongPressAction.DOWNLOAD_LINK,
                LongPressAction.BOOKMARK_LINK,
                LongPressAction.COPY_LINK_ADDRESS,
                LongPressAction.COPY_LINK_TEXT,
                LongPressAction.SHARE_LINK,
            ),
            LongPressMenu.actions(target, allowBookmark = true),
        )
    }

    @Test
    fun `plain image offers the standard image menu`() {
        val target = LongPressMenu.targetFrom(
            LongPressMenu.HIT_IMAGE,
            extra = "https://example.com/cat.jpg",
            href = null,
            anchorText = null,
            imageSrc = "https://example.com/cat.jpg",
        )!!
        assertNull(target.linkUrl)
        assertEquals(
            listOf(
                LongPressAction.OPEN_IMAGE,
                LongPressAction.OPEN_IMAGE_NEW_TAB,
                LongPressAction.DOWNLOAD_IMAGE,
                LongPressAction.COPY_IMAGE_ADDRESS,
                LongPressAction.SHARE_IMAGE,
            ),
            LongPressMenu.actions(target, allowBookmark = true),
        )
    }

    @Test
    fun `linked image keeps link and image apart`() {
        // Hit-test extra for a linked image is the image address;
        // the real link only comes from requestFocusNodeHref.
        val target = LongPressMenu.targetFrom(
            LongPressMenu.HIT_SRC_IMAGE_ANCHOR,
            extra = "https://example.com/thumb.jpg",
            href = "https://example.com/story",
            anchorText = "",
            imageSrc = "https://example.com/thumb.jpg",
        )!!
        assertEquals("https://example.com/story", target.linkUrl)
        assertEquals("https://example.com/thumb.jpg", target.imageUrl)
        val actions = LongPressMenu.actions(target, allowBookmark = false)
        assertEquals(LongPressAction.OPEN_LINK, actions.first())
        assertEquals(LongPressAction.SHARE_IMAGE, actions.last())
        // No bookmark in incognito, no copy-text without anchor text.
        assertEquals(false, LongPressAction.BOOKMARK_LINK in actions)
        assertEquals(false, LongPressAction.COPY_LINK_TEXT in actions)
    }

    @Test
    fun `linked image without href falls back to image only`() {
        val target = LongPressMenu.targetFrom(
            LongPressMenu.HIT_SRC_IMAGE_ANCHOR,
            extra = "https://example.com/thumb.jpg",
            href = "",
            anchorText = null,
            imageSrc = null,
        )!!
        assertNull(target.linkUrl)
        assertEquals("https://example.com/thumb.jpg", target.imageUrl)
    }

    @Test
    fun `non downloadable and javascript addresses are trimmed`() {
        val mail = LongPressMenu.targetFrom(
            LongPressMenu.HIT_SRC_ANCHOR,
            extra = "mailto:a@example.com",
            href = "mailto:a@example.com",
            anchorText = "Mail us",
            imageSrc = null,
        )!!
        val actions = LongPressMenu.actions(mail, allowBookmark = true)
        assertEquals(false, LongPressAction.DOWNLOAD_LINK in actions)
        assertEquals(false, LongPressAction.BOOKMARK_LINK in actions)

        assertNull(
            LongPressMenu.targetFrom(
                LongPressMenu.HIT_SRC_ANCHOR,
                extra = "javascript:alert(1)",
                href = "javascript:alert(1)",
                anchorText = "x",
                imageSrc = null,
            ),
        )
        assertNull(LongPressMenu.targetFrom(0, "https://example.com", null, null, null))
        assertNull(LongPressMenu.targetFrom(LongPressMenu.HIT_IMAGE, " ", null, null, null))
    }
}
