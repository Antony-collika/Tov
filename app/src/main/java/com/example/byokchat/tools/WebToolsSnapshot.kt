package com.example.byokchat.tools

internal fun WebTools.renderSnapshot(snapshot: Snapshot, tabs: List<TabInfo>? = null): String {
    val effectiveTabs = tabs ?: snapshot.tabs
    return buildString {
        val effectiveOk = snapshot.ok && snapshot.effect != "refused"
        append("ok=$effectiveOk")
        append(" effect=${snapshot.effect}")
        append(" presentation=${snapshot.presentation}")
        append(" url=${snapshot.url.take(300)}")
        if (snapshot.url.length > 300) {
            append(" [address cut for length: ${snapshot.url.length} characters in full]")
        }
        append(
            " title=\"" + UntrustedContent.escape(
                snapshot.title.take(200)
                    .replace("\\", "\\\\").replace("\"", "'")
                    .replace("\n", " ").replace("\r", " "),
            ) + "\"",
        )
        if (snapshot.title.length > 200) {
            append(" [title cut for length: ${snapshot.title.length} characters in full]")
        }
        if (snapshot.error != null) append(" error=\"${snapshot.error}\"")
        append(" changed=${snapshot.changed}")
        if (!snapshot.note.isNullOrBlank()) append("\n").append(snapshot.note)
        if (snapshot.stateLine.isNotBlank()) append("\n").append(snapshot.stateLine)
        append("\n")
        val body = buildString {
            append(
                LONG_BLOCK_PLACEHOLDER.replace(snapshot.text) {
                    "[stored copy held by the app; read it through the marker " +
                        "in the model-facing snapshot]"
                },
            )
            if (effectiveTabs != null) {
                if (isNotEmpty()) append("\n")
                append(renderTabs(effectiveTabs))
            }
        }
        append(
            if (body.isBlank()) body
            else UntrustedContent.wrap(UntrustedKind.WEB, body),
        )
    }
}

internal suspend fun WebTools.renderSnapshotForModel(
    snapshot: Snapshot,
    tabs: List<TabInfo>? = null,
): String {
    var text = snapshot.text
    for (block in snapshot.longBlocks) {
        if (block.placeholder !in text) continue
        val entry = LongContent.hold(
            label = block.label,
            text = block.text,
            continuation = ContinuationCall("web_get_text"),
            totalChars = block.totalChars,
            notHeldNote = block.notHeldNote,
            untrusted = UntrustedKind.WEB,
        )
        val replacement = if (entry != null) {
            "[stored copy: " + entry.continuation.render(entry.marker, 0) +
                " to read it in full (${block.totalChars} characters)]"
        } else {
            "[the stored copy could not be held (no conversation scope); " +
                "read the page text with web_get_text]"
        }
        text = text.replace(block.placeholder, replacement)
    }
    text = LONG_BLOCK_PLACEHOLDER.replace(text) {
        "[stored copy no longer available; read the page text with web_get_text]"
    }
    return renderSnapshot(snapshot.copy(text = text), tabs)
}

internal val LONG_BLOCK_PLACEHOLDER = Regex("⟦long-block:[^⟧]*⟧")

internal fun WebTools.renderTabs(tabs: List<TabInfo>): String =
    BrowserGlance.render(
        tabs.map { Triple(it.id, it.url, it.title) },
        tabs.firstOrNull { it.isActive }?.id,
    )

internal fun WebTools.webError(message: String): String =
    "ok=false effect=refused error=\"" +
        message.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ") + "\""

internal fun WebTools.staleRefMessage(ref: Int): String = webError(
    "ref $ref is stale or not found on the current page. Re-read the page to get fresh references.",
)

internal fun WebTools.lockedLabel(kind: String): String = when (kind) {
    "otp" -> "One-time code"
    "payment" -> "Payment"
    "identity" -> "Identity document"
    else -> "Password"
}

internal fun WebTools.maskingNote(masked: Int, uninspectableFrames: Int): String =
    buildString {
        if (masked > 0) {
            append(" $masked sensitive field(s) were covered before capture.")
        }
        if (uninspectableFrames > 0) {
            append(
                " $uninspectableFrames embedded frame(s) from another " +
                    "site could not be checked for sensitive fields, " +
                    "so a sensitive field inside one would not be covered.",
            )
        }
    }

internal fun WebTools.lockedDescription(kind: String): String = when (kind) {
    "otp" -> "Locked one-time-code field"
    "payment" -> "Locked payment field"
    "identity" -> "Locked identity-document field"
    else -> "Locked password field"
}

internal fun WebTools.describeElement(el: DistilledElement): String =
    el.label.takeIf { it.isNotEmpty() } ?: el.role
