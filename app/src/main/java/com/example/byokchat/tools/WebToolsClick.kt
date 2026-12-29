package com.example.byokchat.tools

import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.WebConventionTable
import com.example.byokchat.browser.FieldIdentity
import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.FormFillApproval
import com.example.byokchat.browser.KeyGate
import com.example.byokchat.browser.CellGrid
import com.example.byokchat.browser.isValidRelativePoint


internal suspend fun WebTools.executeClick(
    session: BrowserSessionGateway,
    ref: Int?,
    x: Int? = null,
    y: Int? = null,
    cell: String? = null,
    cellEcho: String? = null,
): String {
    if (cell != null) {
        if (ref != null) return webError("Give either ref or a cell, not both. Use ref when the element is in the snapshot; use a cell for something you can see.")
        return when (val parsed = CellGrid.parse(cell)) {
            is CellGrid.Parsed.Error -> webError(parsed.cause)
            is CellGrid.Parsed.Ok -> {
                val dx = kotlin.random.Random.nextInt(-10, 11)
                val dy = kotlin.random.Random.nextInt(-6, 7)
                executeClick(session, null,
                    (parsed.centreX + dx).coerceIn(0, 1000),
                    (parsed.centreY + dy).coerceIn(0, 1000),
                    cellEcho = "cell ${cell.uppercase().replace(" ", "")}",
                     )
            }
        }
    }
    if (ref != null && (x != null || y != null)) {
        return webError(
            "Give either ref or a point (x and y), not both. " +
                "Use ref when the element is in the snapshot; use a point only as a visual fallback.",
        )
    }
    if (ref != null) {
        val fresh = session.freshRef(ref)
        if (fresh != null && !fresh.exists) return staleRefMessage(ref)
        val entry = fresh?.entry
            ?: session.currentRefs().firstOrNull { it.ref == ref }
        if (entry != null) {
            if (entry.element.isLocked) {
                return webError(
                    "That field is locked (password, one-time code, " +
                        "payment or identity). Locked fields cannot " +
                        "be tapped — ask the user to type it.",
                )
            }
            val valueEntry = if (
                entry.element.type.lowercase() in VALUE_CLICK_TYPES
            ) {
                entry
            } else {
                session.currentRefs().firstOrNull { other ->
                    other.element.type.lowercase() in
                        setOf("checkbox", "radio") &&
                        other.element.label.isNotBlank() &&
                        other.element.label == entry.element.label &&
                        (entry.element.formKey.isBlank() ||
                            other.element.formKey == entry.element.formKey)
                }
            }
            if (valueEntry != null) {
                fillGate(
                    session,
                    listOf(
                        FillApprovalItem(
                            identityOf(valueEntry.element), "toggle",
                        ),
                    ),
                )?.let { return it }
            }
        }
        sensitiveCheckpoint(
            session, ref,
            skipOrdinaryClick = entry?.let {
                it.element.type.lowercase() in VALUE_CLICK_TYPES
            } == true,
        )?.let { return it }
        return renderSnapshotForModel(session.click(ref))
    }
    if (x == null || y == null) {
        return webError(
            "Give ref (the element's reference number from the snapshot), " +
                "or a cell containing the target object's centre, " +
                "for example {\"cell\":\"E11\"}, " +
                "from the latest screenshot.",
        )
    }
    if (!isValidRelativePoint(x, y)) {
        return webError("Tap point ($x, $y) is outside the 0-1000 scale across the viewport width and height.")
    }
    val target = try {
        session.tapTargetAt(x, y)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        return webError("Could not tap that point: ${e.message ?: e.javaClass.simpleName}")
    }
    if (target.locked) {
        return webError(
            "That point is on a locked field (password, one-time code or payment). " +
                "Locked fields cannot be tapped — ask the user to type it.",
        )
    }
    if (target.type.lowercase() in VALUE_CLICK_TYPES) {
        fillGate(
            session,
            listOf(FillApprovalItem(target.identity, "toggle")),
        )?.let { return it }
    }
    approvalCheckpoint(
        session, tapActionContext(session, "click", target),
        target.label.ifBlank { cellEcho ?: "Tap on the page" },
        skipOrdinaryClick =
            target.type.lowercase() in VALUE_CLICK_TYPES,
    )?.let { return it }
    val echo = listOfNotNull(
        cellEcho,
        target.label.takeIf { it.isNotBlank() }?.let { "\"${it.take(120)}\"" },
    ).joinToString(" ").ifBlank { null }
    return renderSnapshotForModel(session.clickPoint(x, y, echo))
}

internal suspend fun WebTools.executeSelect(
    session: BrowserSessionGateway,
    ref: Int,
    values: List<String>,
    preApproved: List<FormFillApproval> = emptyList(),
): String {
    val fresh = session.freshRef(ref)
    if (fresh != null && !fresh.exists) return staleRefMessage(ref)
    val entry = fresh?.entry
        ?: session.currentRefs().firstOrNull { it.ref == ref }
        ?: return staleRefMessage(ref)
    if (entry.element.type == "file") {
        return webError(
            "That is a file upload input, not a dropdown. Use " +
                "web_upload with a playground path and ref=$ref.",
        )
    }
    fillGate(
        session,
        listOf(
            FillApprovalItem(
                identityOf(entry.element), values.joinToString(", "),
            ),
        ),
        preApproved = preApproved,
    )?.let { return it }
    sensitiveCheckpoint(
        session, ref,
        extraLine = "Choice: " + ApprovalContent.maskSensitiveText(
            values.joinToString(", "),
        ),
        action = "select",
        skipOrdinaryClick = true,
    )?.let { return it }
    return renderSnapshotForModel(session.select(ref, values))
}

internal suspend fun WebTools.executeKey(
    session: BrowserSessionGateway,
    keys: String,
): String {
    val focused = runCatching { session.focusedField() }.getOrNull()
    if (focused?.isLocked == true && !KeyGate.isEscape(keys)) {
        return webError(
            "That field is locked (password, one-time code, " +
                "payment or identity), so keys were not sent. " +
                "Ask the user to type it.",
        )
    }
    if (KeyGate.changesValue(keys)) {
        val identity = focused ?: FieldIdentity(type = "unknown")
        val focusedType = identity.type.lowercase()
        if (keys.trim() == " " &&
            focusedType in setOf("button", "submit", "a", "link")
        ) {
            val (host, path) = pageHostAndPath(session)
            approvalCheckpoint(
                session,
                ActionContext(
                    host = host, action = "click",
                    label = identity.displayLabel,
                    type = focusedType, pagePath = path,
                ),
                identity.displayLabel,
                            )?.let { return it }
        } else {
            fillGate(
                session,
                listOf(FillApprovalItem(identity, "key: $keys")),
            )?.let { return it }
        }
    }
    if (keys.trim().equals("Enter", ignoreCase = true)) {
        val (host, path) = pageHostAndPath(session)
        val actionLabel = "Press Enter to submit on ${host.ifBlank { "this site" }}"
        val refs = session.currentRefs()
        val ctx = ActionContext(
            host = host,
            action = "enter",
            label = "",
            pagePath = path,
            nearbyAmount = refs.firstNotNullOfOrNull {
                it.element.nearbyAmount.takeIf { amount ->
                    amount.isNotBlank()
                }
            }.orEmpty(),
            sameFormFieldKinds = refs.map { entry ->
                entry.element.sensitiveKind
                    ?: WebConventionTable.fieldKind(
                        entry.element.type,
                        entry.element.autocomplete,
                        entry.element.label,
                    )
            }.toSet(),
            inForm = refs.any { it.element.formKey.isNotBlank() },
        )
        approvalCheckpoint(
            session, ctx, actionLabel,         )?.let { return it }
    }
    return renderSnapshotForModel(session.key(keys))
}
