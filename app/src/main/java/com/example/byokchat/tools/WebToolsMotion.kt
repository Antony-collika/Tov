package com.example.byokchat.tools

import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.LockedRoute
import com.example.byokchat.browser.CellGrid


internal fun WebTools.validateScrollArgs(
    direction: String?,
    amount: Int?,
    targetY: Int?,
): String? {
    val dir = direction?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    return when {
        targetY != null && dir != null ->
            "Give either direction or target_y, not both. " +
                "target_y already decides the direction from the current y."
        targetY != null && amount != null ->
            "Give target_y on its own, without amount. " +
                "The app computes the distance from the current y."
        targetY != null && targetY < 0 ->
            "target_y cannot be negative. Give the absolute page y, 0 or more."
        targetY != null -> null
        dir == null ->
            "Choose one of three: direction \"down\", direction \"up\", " +
                "or target_y, the absolute page y to scroll to."
        dir !in setOf("up", "down") ->
            "Scroll direction must be up or down, or give target_y instead."
        amount != null && amount < 0 ->
            "Scroll amount cannot be negative."
        else -> null
    }
}

internal suspend fun WebTools.executeScroll(
    session: BrowserSessionGateway,
    direction: String?,
    amount: Int?,
    targetY: Int?,
): String {
    validateScrollArgs(direction, amount, targetY)?.let { return webError(it) }
    return if (targetY != null) {
        renderSnapshotForModel(session.scrollToY(targetY))
    } else {
        renderSnapshotForModel(
            session.scroll(direction!!.trim().lowercase(), amount),
        )
    }
}

internal suspend fun WebTools.executeDrag(
    session: BrowserSessionGateway,
    from: String,
    to: String,
): String {
    val start = when (val p = CellGrid.parse(from)) {
        is CellGrid.Parsed.Error -> return webError("Drag start: ${p.cause}")
        is CellGrid.Parsed.Ok -> p
    }
    val end = when (val p = CellGrid.parse(to)) {
        is CellGrid.Parsed.Error -> return webError("Drag end: ${p.cause}")
        is CellGrid.Parsed.Ok -> p
    }
    val target = try { session.tapTargetAt(start.centreX, start.centreY) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { return webError("Could not drag from $from: ${e.message ?: e.javaClass.simpleName}") }
    if (target.locked) {
        lockedGate(
            session, LockedRoute.DRAG_START,
            target.identity.lockedKind ?: "password",
        )?.let { return it }
    }
    val destination = try { session.tapTargetAt(end.centreX, end.centreY) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { return webError("Could not check the drag destination: ${e.message ?: e.javaClass.simpleName}") }
    if (destination.locked) {
        lockedGate(
            session, LockedRoute.DRAG_END,
            destination.identity.lockedKind ?: "password",
        )?.let { return it }
    }
    val dragItems = listOf(target, destination)
        .filter { it.type.lowercase() in VALUE_CLICK_TYPES }
        .map { FillApprovalItem(it.identity, "drag") }
    if (dragItems.isNotEmpty()) {
        fillGate(session, dragItems, route = LockedRoute.DRAG_START)?.let { return it }
    }
    val startContext = tapActionContext(session, "click", target)
    val endContext = tapActionContext(session, "click", destination)
    val endFixed = com.example.byokchat.browser.FixedAskClassifier
        .classify(endContext) != null ||
        com.example.byokchat.browser.FixedAskClassifier
            .actionFor(endContext) ==
            com.example.byokchat.browser.SiteAction.SEND
    val checkpointContext = if (endFixed) endContext else startContext
    val checkpointTarget = if (endFixed) destination else target
    approvalCheckpoint(
        session, checkpointContext,
        checkpointTarget.label.ifBlank { "Drag from $from to $to" },
    )?.let { return it }
    return renderSnapshotForModel(session.dragPoint(start.centreX, start.centreY, end.centreX, end.centreY, "from ${from.uppercase().replace(" ", "")} to ${to.uppercase().replace(" ", "")}"))
}

internal suspend fun WebTools.executeSwipe(
    session: BrowserSessionGateway,
    from: String,
    direction: String,
): String {
    val dir = direction.lowercase()
    if (dir !in setOf("up", "down", "left", "right")) {
        return webError("Swipe direction must be up, down, left or right.")
    }
    val start = when (val p = CellGrid.parse(from)) {
        is CellGrid.Parsed.Error -> return webError("Swipe start: ${p.cause}")
        is CellGrid.Parsed.Ok -> p
    }
    val target = try { session.tapTargetAt(start.centreX, start.centreY) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: Exception) { return webError("Could not swipe from $from: ${e.message ?: e.javaClass.simpleName}") }
    if (target.locked) {
        lockedGate(
            session, LockedRoute.SWIPE,
            target.identity.lockedKind ?: "password",
        )?.let { return it }
    }
    if (target.type.lowercase() in VALUE_CLICK_TYPES) {
        fillGate(
            session,
            listOf(FillApprovalItem(target.identity, "swipe")),
            route = LockedRoute.SWIPE,
        )?.let { return it }
    }
    approvalCheckpoint(
        session, tapActionContext(session, "click", target),
        target.label.ifBlank { "Swipe $dir from $from" },

    )?.let { return it }
    return renderSnapshotForModel(session.swipePoint(start.centreX, start.centreY, dir, from.uppercase().replace(" ", "")))
}
