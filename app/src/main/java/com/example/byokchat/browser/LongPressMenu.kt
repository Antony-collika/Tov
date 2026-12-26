package com.example.byokchat.browser

data class LongPressTarget(
    val linkUrl: String? = null,
    val imageUrl: String? = null,
    val linkText: String = "",
)

enum class LongPressAction(val label: String) {
    OPEN_LINK("Open link"),
    OPEN_LINK_NEW_TAB("Open link in new tab"),
    DOWNLOAD_LINK("Download link"),
    BOOKMARK_LINK("Bookmark link"),
    COPY_LINK_ADDRESS("Copy link address"),
    COPY_LINK_TEXT("Copy link text"),
    SHARE_LINK("Share link"),
    OPEN_IMAGE("Open image"),
    OPEN_IMAGE_NEW_TAB("Open image in new tab"),
    DOWNLOAD_IMAGE("Download image"),
    COPY_IMAGE_ADDRESS("Copy image address"),
    SHARE_IMAGE("Share image"),
}

object LongPressMenu {
    const val HIT_IMAGE = 5
    const val HIT_SRC_ANCHOR = 7
    const val HIT_SRC_IMAGE_ANCHOR = 8

    fun isHandledHitType(type: Int?): Boolean =
        type == HIT_IMAGE || type == HIT_SRC_ANCHOR || type == HIT_SRC_IMAGE_ANCHOR

    fun targetFrom(
        hitType: Int?,
        extra: String?,
        href: String?,
        anchorText: String?,
        imageSrc: String?,
    ): LongPressTarget? {
        if (!isHandledHitType(hitType)) return null
        val extraClean = clean(extra)
        val link = when (hitType) {
            HIT_IMAGE -> null
            HIT_SRC_ANCHOR -> clean(href) ?: extraClean
            else -> clean(href)
        }
        val image = when (hitType) {
            HIT_SRC_ANCHOR -> null
            else -> clean(imageSrc) ?: extraClean
        }
        if (link == null && image == null) return null
        return LongPressTarget(
            linkUrl = link,
            imageUrl = image,
            linkText = anchorText?.trim().orEmpty(),
        )
    }

    fun actions(target: LongPressTarget, allowBookmark: Boolean): List<LongPressAction> {
        val out = mutableListOf<LongPressAction>()
        target.linkUrl?.let { link ->
            out += LongPressAction.OPEN_LINK
            out += LongPressAction.OPEN_LINK_NEW_TAB
            if (isDownloadable(link)) out += LongPressAction.DOWNLOAD_LINK
            if (allowBookmark && isHttp(link)) out += LongPressAction.BOOKMARK_LINK
            out += LongPressAction.COPY_LINK_ADDRESS
            if (target.linkText.isNotBlank() && target.linkText != link) {
                out += LongPressAction.COPY_LINK_TEXT
            }
            out += LongPressAction.SHARE_LINK
        }
        target.imageUrl?.let { image ->
            out += LongPressAction.OPEN_IMAGE
            out += LongPressAction.OPEN_IMAGE_NEW_TAB
            if (isDownloadable(image)) out += LongPressAction.DOWNLOAD_IMAGE
            out += LongPressAction.COPY_IMAGE_ADDRESS
            out += LongPressAction.SHARE_IMAGE
        }
        return out
    }

    private fun clean(url: String?): String? =
        url?.trim()?.takeIf { it.isNotEmpty() }
            ?.takeUnless { it.startsWith("javascript:", ignoreCase = true) }

    private fun isHttp(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)

    private fun isDownloadable(url: String): Boolean =
        isHttp(url) ||
            url.startsWith("data:", ignoreCase = true) ||
            url.startsWith("blob:", ignoreCase = true)
}
