package com.example.byokchat.tools

import java.net.URI


internal suspend fun WebTools.executeNewTab(session: BrowserSessionGateway, url: String?): String =
    renderSnapshotForModel(session.newTab(url?.trim()?.takeIf { it.isNotEmpty() }))

internal suspend fun WebTools.executeListTabs(session: BrowserSessionGateway): String {
    val snap = session.listTabs()
    if (!snap.ok) return renderSnapshotForModel(snap)
    val tabs = snap.tabs ?: emptyList()
    val header = buildString {
        append("ok=true effect=read presentation=${snap.presentation} url=${snap.url.take(300)} title=\"${snap.title.take(200)}\" changed=false")
        if (!snap.note.isNullOrBlank()) append("\n").append(snap.note)
        if (snap.stateLine.isNotBlank()) append("\n").append(snap.stateLine)
    }
    return header + "\n" + LongContent.page(
        label = "AI tab list (${tabs.size} tabs)",
        text = renderTabs(tabs),
        continuation = ContinuationCall("web_tab", "\"action\":\"list\","),
        noScopeNote = "Call web_tab action 'list' again.",
        untrusted = UntrustedKind.WEB,
    )
}

internal suspend fun WebTools.executeSwitchTab(session: BrowserSessionGateway, id: String): String =
    renderSnapshotForModel(session.switchTab(id))

internal suspend fun WebTools.executeCloseTab(session: BrowserSessionGateway, id: String): String =
    renderSnapshotForModel(session.closeTab(id))

internal suspend fun WebTools.executeNavigate(
    session: BrowserSessionGateway,
    rawUrl: String?,
): String {
    val url = normalizeNavigateUrl(rawUrl)
        ?: return webError("Give a valid https:// URL to open.")
    try {
        URI(url).host?.lowercase()
    } catch (e: Exception) {
        null
    } ?: return webError("Could not read a host from '$url'.")
    return renderSnapshotForModel(session.navigate(url))
}

internal fun WebTools.normalizeNavigateUrl(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("//")) return "https:$trimmed"
    val schemeWithSlashes = Regex("""^([A-Za-z][A-Za-z0-9+.-]*)://""").find(trimmed)
    if (schemeWithSlashes != null) {
        if (!schemeWithSlashes.groupValues[1].equals("https", ignoreCase = true)) return null
        return trimmed
    }
    val bareScheme = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):""").find(trimmed)
    if (bareScheme != null && '.' !in bareScheme.groupValues[1]) return null
    if (trimmed.contains("://")) return null
    return "https://$trimmed"
}

internal suspend fun WebTools.executeGetText(
    session: BrowserSessionGateway,
    ref: Int?,
    marker: String? = null,
    offset: Int = 0,
): String {
    val cleanMarker = marker?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanMarker != null) {
        return try {
            LongContent.continuePage(cleanMarker, offset)
        } catch (e: ToolException) {
            webError(e.message ?: "Unknown marker.")
        }
    }
    if (ref != null) {
        session.currentRefs().firstOrNull { it.ref == ref } ?: return staleRefMessage(ref)
    }
    val text = session.getText(ref)
    if (text.startsWith("ok=false") || ApprovalText.classificationOf(text) != null) {
        return text
    }
    val label = if (ref != null) "text of element ref $ref" else "page text"
    val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
    return "$label: ${text.length} characters, $lines lines.\n" + LongContent.page(
        label = label,
        text = text,
        continuation = ContinuationCall("web_get_text"),
        noScopeNote = "Read one element by ref, or scroll and read again.",
        untrusted = UntrustedKind.WEB,
    )
}

internal suspend fun WebTools.executeReadDownload(
    session: BrowserSessionGateway,
    downloadId: String?,
    marker: String? = null,
    offset: Int = 0,
): String {
    val cleanMarker = marker?.trim()?.takeIf { it.isNotEmpty() }
    if (cleanMarker != null) {
        return try {
            LongContent.continuePage(cleanMarker, offset)
        } catch (e: ToolException) {
            webError(e.message ?: "Unknown marker.")
        }
    }
    val id = downloadId?.trim()?.takeIf { it.isNotEmpty() }
        ?: return webError(
            "Missing parameter 'download_id' (or give a marker from a partial result).",
        )
    val text = session.readDownload(id)
    if (text.startsWith("ok=false") || ApprovalText.classificationOf(text) != null) {
        return text
    }
    if (text.startsWith("Download ") || text.startsWith("Downloaded file ") ||
        text.startsWith("Downloads are not available") ||
        text.startsWith("The downloaded file ") || text.startsWith("Could not read ")
    ) {
        return text
    }
    val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
    return "Downloaded text: ${text.length} characters, $lines lines.\n" + LongContent.page(
        label = "downloaded file text",
        text = text,
        continuation = ContinuationCall("web_read_download"),
        noScopeNote = "Read the download again; it does not change.",
        untrusted = UntrustedKind.DOWNLOAD,
    )
}
