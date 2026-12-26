package com.example.byokchat.browser

import com.example.byokchat.tools.ApprovalOutcome
import com.example.byokchat.tools.BrowserSessionGateway
import com.example.byokchat.tools.FreshRef
import com.example.byokchat.tools.FullPageScreenshotCapture
import com.example.byokchat.tools.RefEntry
import com.example.byokchat.tools.ScreenshotCapture
import com.example.byokchat.tools.Snapshot
import com.example.byokchat.tools.TabInfo as ToolsTabInfo

/**
 * Adapts [BrowserSession] to the tools wave's [BrowserSessionGateway]
 * (web-session MVP, 11/12/2026). The session's own API stays as the
 * harness wave specified it ([BrowserSnapshot] with `isActive` tabs,
 * suspend `currentUrl()`/`currentTitle()`, `getText` returning a
 * snapshot); this adapter only translates shapes:
 * - [BrowserSnapshot] → tools [Snapshot] (tabs lose `isActive` — the
 *   tools only need id/url/title);
 * - `getText` → the plain text string (or the readable error text when
 *   the snapshot failed — the tools render that as the result);
 * - `newTab` → the new active AI-collab tab as a [ToolsTabInfo];
 * - `listTabs` → the AI-collab tab list ([BrowserSession.agentTabs]);
 * - `scroll` amount null → one screen (driver viewport);
 * - `currentUrl()`/`currentTitle()` → the session's cached values
 *   ([BrowserSession.currentUrlNow]/[currentTitleNow]) — the gateway
 *   calls them synchronously, so they may be stale until the next
 *   scan (e.g. the user tapped a link while driving).
 *
 * No safety logic lives here: the session already enforces the login
 * gate, the locked-field block, the site gate and the timeouts.
 *
 * Tab visibility: the agent must only see/control AI-collab tabs, so
 * every tab inventory handed to the model comes from
 * [BrowserSession.agentTabs] — [listTabs]/[newTab] read it directly
 * and [toSnapshot] filters the snapshot's tabs down to those ids
 * (a snapshot may also carry the user's own tabs).
 */
class BrowserSessionGatewayAdapter(
    private val session: BrowserSession,
) : BrowserSessionGateway {

    private fun toSnapshot(snapshot: BrowserSnapshot): Snapshot {
        // Filter to AI-collab tabs only: the snapshot may include the
        // user's own tabs, which the model must never see.
        val agentTabIds = session.agentTabs().map { it.id }.toSet()
        // Defence in depth (A13): a snapshot read from a tab that is
        // not an AI tab never reaches the model — its
        // address, title and text are dropped, whatever produced it.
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

    override suspend fun requestSensitiveApproval(
        actionLabel: String,
        detail: String,
    ): ApprovalOutcome =
        session.requestSensitiveApproval(actionLabel, detail)

    override suspend fun requestFillApproval(
        host: String,
        actionLabel: String,
        detail: String,
        items: List<FillApprovalItem>,
        formApproval: Boolean,
    ): ApprovalOutcome =
        session.requestFillApproval(host, actionLabel, detail, items, formApproval)

    override suspend fun requestUploadApproval(
        host: String,
        fileName: String,
    ): ApprovalOutcome = session.requestUploadApproval(host, fileName)

    override fun fieldFillingRules(): List<FieldFillingRule> =
        session.fieldFillingRules()

    override fun hasFillGrant(host: String): Boolean =
        session.hasFillGrant(host)

    override suspend fun focusedField(): FieldIdentity? =
        session.focusedField()

    override suspend fun requestSendApproval(
        host: String,
        actionLabel: String,
        detail: String,
    ): ApprovalOutcome =
        session.requestSendApproval(host, actionLabel, detail)

    override fun hasSendGrant(host: String): Boolean =
        session.hasSendGrant(host)

    override fun actionCheckerEnabled(): Boolean =
        session.actionCheckerEnabled()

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

    override suspend fun upload(path: String): Snapshot =
        toSnapshot(session.uploadFromPlayground(path))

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

    override suspend fun beginAgentRun(runKey: String?, conversationId: String?): String? =
        session.beginAgentRun(runKey, conversationId)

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

    // The action's own snapshot, error included (12/12/2026) — the
    // old TabInfo return swallowed newTab's error entirely.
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
    ): ApprovalOutcome = session.requestScriptApproval(explanation, verdictClean, reason, code)

    override suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
        explanation: String,
        verdictClean: Boolean,
    ): UserScriptApprovalOutcome =
        session.requestUserScriptApproval(draft, explanation, verdictClean)
}
