package com.example.byokchat.browser

import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.BrowserSessionGateway
import com.example.byokchat.tools.FreshRef
import com.example.byokchat.tools.FullPageScreenshotCapture
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.ScreenshotCapture
import com.example.byokchat.tools.Snapshot
import com.example.byokchat.tools.TabInfo as ToolsTabInfo

class BrowserSessionGatewayAdapter(
    private val session: BrowserSession,
) : BrowserSessionGateway {

    private fun toSnapshot(snapshot: BrowserSnapshot): Snapshot {
        val agentTabIds = session.agentTabs().map { it.id }.toSet()
        val fromAgentTab = snapshot.tabId == null || snapshot.tabId in agentTabIds
        return Snapshot(
            ok = snapshot.ok && fromAgentTab,
            url = if (fromAgentTab) snapshot.url else "",
            title = if (fromAgentTab) snapshot.title else "",
            error = snapshot.error ?: if (fromAgentTab) null else
                "No AI tab is open, so no page was read. The user's own tabs are never read.",
            changed = snapshot.changed,
            text = if (fromAgentTab) snapshot.snapshotText else "",
            tabs = if (snapshot.includeTabs) {
                snapshot.tabs
                    .filter { it.id in agentTabIds }
                    .map { ToolsTabInfo(it.id, it.url, it.title, it.isAgentActive) }
            } else null,
            stateLine = snapshot.stateLine,
            note = snapshot.note,
            effect = snapshot.effect.name.lowercase(),
            presentation = snapshot.presentation.label,
            longBlocks = if (fromAgentTab) snapshot.longBlocks else emptyList(),
        )
    }

    override suspend fun navigate(url: String): Snapshot =
        toSnapshot(session.navigate(url))

    override suspend fun back(): Snapshot =
        toSnapshot(session.back())

    override suspend fun forward(): Snapshot =
        toSnapshot(session.forward())

    override suspend fun reload(): Snapshot =
        toSnapshot(session.reload())

    override suspend fun stopLoading(): Snapshot =
        toSnapshot(session.stopLoading())

    override suspend fun requestClickOrSendApproval(
        ctx: ActionContext,
        actionLabel: String,
        detail: String,
    ): ApprovalOutcome =
        session.requestClickOrSendApproval(ctx, actionLabel, detail)

    override suspend fun requestFillApproval(
        host: String,
        actionLabel: String,
        detail: String,
        items: List<FillApprovalItem>,
        formApproval: Boolean,
        formPreApproved: Boolean,
    ): ApprovalOutcome = session.requestFillApproval(
        host, actionLabel, detail, items, formApproval,
        formPreApproved,
    )

    override fun lockedFieldGate(
        route: LockedRoute,
        lockedKind: String?,
    ): String? = session.lockedFieldGate(route, lockedKind)

    override fun fieldFillingRules(): List<FieldFillingRule> =
        session.fieldFillingRules()

    override suspend fun focusedField(): FieldIdentity? =
        session.focusedField()

    override suspend fun ensureCurrentSiteAccess(): ApprovalOutcome =
        session.ensureCurrentSiteAccess()

    override suspend fun requestSavedScriptGate(
        host: String,
        scriptName: String,
    ): ApprovalOutcome =
        session.requestSavedScriptGate(host, scriptName)

    override suspend fun readPage(): Snapshot =
        toSnapshot(session.readPage())

    override suspend fun find(query: String): Snapshot =
        toSnapshot(session.find(query))

    override suspend fun getText(ref: Int?): String {
        val snapshot = session.getText(ref)
        if (!snapshot.ok) {
            val cause = (snapshot.error ?: "Could not read the text.")
                .replace("\\", "\\\\").replace("\"", "'").replace("\n", " ")
            return "ok=false effect=refused error=\"$cause\""
        }
        return listOfNotNull(
            snapshot.stateLine.takeIf { it.isNotBlank() },
            snapshot.note,
            snapshot.snapshotText,
        ).joinToString("\n")
    }

    override suspend fun readDownload(id: String): String =
        session.readDownload(id)

    override suspend fun click(ref: Int): Snapshot =
        toSnapshot(session.click(ref))

    override suspend fun clickPoint(x: Int, y: Int, target: String?): Snapshot =
        toSnapshot(session.clickPoint(x, y, target))

    override suspend fun tapTargetAt(x: Int, y: Int): TapTarget =
        session.tapTargetAt(x, y)

    override suspend fun fill(ref: Int, text: String): Snapshot =
        toSnapshot(session.fill(ref, text))

    override suspend fun upload(path: String, ref: Int?): Snapshot =
        toSnapshot(session.uploadFromPlayground(path, ref))

    override suspend fun select(ref: Int, values: List<String>): Snapshot =
        toSnapshot(session.select(ref, values))

    override suspend fun scroll(direction: String, amount: Int?): Snapshot =
        toSnapshot(session.scroll(direction, amount ?: 0))

    override suspend fun scrollToY(targetY: Int): Snapshot =
        toSnapshot(session.scrollToY(targetY))

    override suspend fun key(keys: String): Snapshot =
        toSnapshot(session.key(keys))

    override suspend fun wait(seconds: Int): Snapshot =
        toSnapshot(session.wait(seconds))

    override fun autoScreenshotAfterMotionConfig(): AutoScreenshotAfterMotionConfig =
        session.autoScreenshotAfterMotionConfig()

    override suspend fun verificationPageQuiet(): Boolean =
        session.verificationPageQuiet()

    override fun quickBatchActionEnabled(): Boolean =
        session.quickBatchActionEnabled()

    override suspend fun beginQuickBatch() = session.beginQuickBatch()

    override suspend fun settleAfterQuickBatch(): Snapshot =
        toSnapshot(session.settleAfterQuickBatch())

    override fun cancelQuickBatch() = session.cancelQuickBatch()

    override suspend fun <T> withFullFinalBatchSnapshot(
        block: suspend () -> T,
    ): T = session.withFullFinalBatchSnapshot(block)

    override suspend fun freshRef(ref: Int): FreshRef? =
        session.freshRef(ref)

    override suspend fun screenshot(): ScreenshotCapture {
        val shot = session.screenshotForAgent()
        return ScreenshotCapture(
            bytes = shot.bytes,
            viewportCssWidth = shot.viewportCssWidth,
            viewportCssHeight = shot.viewportCssHeight,
            maskedFieldCount = shot.maskedFieldCount,
            presentation = shot.presentation.label,
            attempts = shot.attempts,
            waitedMs = shot.waitedMs,
            stateLine = shot.stateLine,
            captureMethod = shot.captureMethod,
            snapshotText = shot.snapshotText,
            uninspectableFrameCount = shot.uninspectableFrameCount,
        )
    }

    override suspend fun screenshotFullPage(): FullPageScreenshotCapture {
        val shot = session.screenshotFullPageForAgent()
        return FullPageScreenshotCapture(
            images = shot.images,
            pageHeightCss = shot.pageHeightCss,
            tiles = shot.tiles.map { Triple(it.number, it.yStart, it.yEnd) },
            capturedToYCss = shot.capturedToYCss,
            limitReached = shot.limitReached,
            originalYCss = shot.originalYCss,
            finalYCss = shot.finalYCss,
            maskedFieldCount = shot.maskedFieldCount,
            uninspectableFrameCount = shot.uninspectableFrameCount,
        )
    }

    override suspend fun zoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): ScreenshotCapture {
        val shot = session.zoomForAgentRegion(col0, row0, col1, row1)
        return ScreenshotCapture(shot.bytes, shot.viewportCssWidth, shot.viewportCssHeight,
            shot.maskedFieldCount, shot.presentation.label, shot.attempts, shot.waitedMs,
            shot.stateLine, shot.captureMethod, shot.snapshotText,
            shot.uninspectableFrameCount)
    }

    override suspend fun dragPoint(fromX: Int, fromY: Int, toX: Int, toY: Int, target: String?): Snapshot =
        toSnapshot(session.dragPoint(fromX, fromY, toX, toY, target))

    override suspend fun swipePoint(x: Int, y: Int, direction: String, target: String?): Snapshot =
        toSnapshot(session.swipePoint(x, y, direction, target))

    override suspend fun beginAgentRun(
        runKey: String?,
        conversationId: String?,
        explicitUserTask: Boolean,
        taskStartedAtMs: Long,
        agentId: String?,
        agentName: String,
        turnId: String,
        turnNo: Int,
    ): String? = session.beginAgentRun(
        runKey, conversationId, explicitUserTask, taskStartedAtMs,
        agentId, agentName, turnId, turnNo,
    )

    override suspend fun awaitTakeoverResumed(runKey: String): Long =
        session.awaitTakeoverResumed(runKey)

    override fun hasDirectOrders(runKey: String): Boolean =
        session.hasDirectOrders(runKey)

    override fun drainDirectOrders(
        runKey: String,
    ): List<DirectBrowserOrder> = session.drainDirectOrders(runKey)

    override fun finishDirectOrders(
        runKey: String,
    ): List<DirectBrowserOrder> = session.finishDirectOrders(runKey)

    override fun takeoverPausedSubAgent(): Pair<String, Long>? =
        session.takeoverPausedSubAgent()

    override suspend fun <T> withBrowserOperation(block: suspend () -> T): T {
        if (!session.operationMutex.tryLock()) {
            throw IllegalStateException(
                "Another agent is already driving this browser session, so this web action " +
                    "was not run. Do not retry in a loop; wait for that task to finish.",
            )
        }
        try {
            return block()
        } finally {
            session.operationMutex.unlock()
        }
    }

    override suspend fun newTab(url: String?): Snapshot =
        toSnapshot(session.newTab(url))

    override suspend fun listTabs(): Snapshot =
        toSnapshot(session.listTabs())

    override suspend fun switchTab(id: String): Snapshot =
        toSnapshot(session.switchTab(id))

    override suspend fun closeTab(id: String): Snapshot =
        toSnapshot(session.closeTab(id))

    override suspend fun runScriptApproved(
        code: String,
        continuationSites: List<String>,
        continuationAllSites: Boolean,
        continuationIncludeSubdomains: Boolean,
        savedScriptId: String?,
    ): String = session.runScriptApproved(
        code, continuationSites, continuationAllSites,
        continuationIncludeSubdomains, savedScriptId,
    )

    override suspend fun runMotion(
        script: UserScript,
        values: kotlinx.serialization.json.JsonObject,
    ): String = session.runMotion(script, values)

    override fun currentUrl(): String = session.currentUrlNow()

    override fun currentTitle(): String = session.currentTitleNow()

    override fun currentRefs(): List<RefEntry> = session.currentRefs()

    override fun auditSessionId(): String = session.auditSessionId

    override suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
        host: String,
        scriptName: String,
    ): ApprovalOutcome = session.requestScriptApproval(
        explanation, verdictClean, reason, code, host, scriptName,
    )

    override suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
    ): UserScriptApprovalOutcome =
        session.requestUserScriptApproval(
            draft, explanation, verdictClean, reason,
        )
}
