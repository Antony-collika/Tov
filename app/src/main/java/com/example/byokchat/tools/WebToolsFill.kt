package com.example.byokchat.tools

import com.example.byokchat.browser.FieldIdentity
import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.FormFillApproval
import com.example.byokchat.browser.LockedRoute
import java.net.URI


internal fun WebTools.identityOf(element: DistilledElement): FieldIdentity =
    FieldIdentity(
        label = element.label,
        placeholder = element.placeholder,
        name = element.fieldName,
        id = element.fieldId,
        autocomplete = element.autocomplete,
        ariaLabel = element.ariaLabel,
        type = element.type,
        lockedKind = element.sensitiveKind,
        formKey = element.formKey,
        selector = element.selector,
    )

internal fun WebTools.lockedKindOf(element: DistilledElement): String? =
    if (element.isLocked) element.sensitiveKind ?: "password" else null

internal fun WebTools.lockedGate(
    session: BrowserSessionGateway,
    route: LockedRoute,
    lockedKind: String?,
): String? = session.lockedFieldGate(route, lockedKind)
    ?.let { webError(it) }

internal fun WebTools.hostOf(session: BrowserSessionGateway): String =
    runCatching { URI(session.currentUrl()).host?.lowercase() }
        .getOrNull().orEmpty()

internal suspend fun WebTools.fillGate(
    session: BrowserSessionGateway,
    items: List<FillApprovalItem>,
    formApproval: Boolean = false,
    preApproved: List<FormFillApproval> = emptyList(),
    route: LockedRoute = LockedRoute.FILL,
): String? {
    if (items.isEmpty()) return null
    val host = hostOf(session)
    val locked = items.firstOrNull { it.identity.isLocked }
    if (locked != null) {
        return lockedGate(session, route, locked.identity.lockedKind)
    }
    val formPreApproved = preApproved.any { approval ->
        items.all { approval.covers(host, it) }
    }
    val actionLabel = if (formApproval || items.size > 1) {
        "Fill this form on ${host.ifBlank { "this site" }}"
    } else {
        "Fill field \"${items.single().identity.displayLabel}\" " +
            "on ${host.ifBlank { "this site" }}"
    }
    val detail = if (items.size > 1) {
        ApprovalContent.formFillDetail(host, items)
    } else {
        ApprovalContent.fillDetail(
            host, items.single().identity.displayLabel,
            items.single().value,
        )
    }
    return session.requestFillApproval(
        host, actionLabel, detail, items,
        formApproval = formApproval || items.size > 1,
        formPreApproved = formPreApproved,
    ).resultText()
}

internal suspend fun WebTools.executeFill(
    session: BrowserSessionGateway,
    ref: Int,
    text: String,
    preApproved: List<FormFillApproval> = emptyList(),
): String {
    val fresh = session.freshRef(ref)
    if (fresh != null && !fresh.exists) return staleRefMessage(ref)
    val entry = fresh?.entry
        ?: session.currentRefs().firstOrNull { it.ref == ref }
        ?: return staleRefMessage(ref)
    if (entry.element.type == "file") {
        return webError(
            "That is a file upload input, so text cannot be typed " +
                "into it. Use web_upload with a playground path " +
                "and ref=$ref.",
        )
    }
    fillGate(
        session,
        listOf(FillApprovalItem(identityOf(entry.element), text)),
        preApproved = preApproved,
    )?.let { return it }
    return renderSnapshotForModel(session.fill(ref, text))
}

internal suspend fun WebTools.executeUpload(
    session: BrowserSessionGateway,
    path: String,
    ref: Int? = null,
): String = renderSnapshotForModel(session.upload(path, ref))
