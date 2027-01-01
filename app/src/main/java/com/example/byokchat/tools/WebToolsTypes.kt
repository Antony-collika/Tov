package com.example.byokchat.tools

import com.example.byokchat.browser.AutoScreenshotAfterMotionConfig
import com.example.byokchat.browser.DirectBrowserOrder
import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.FieldFillingRule
import com.example.byokchat.browser.FieldIdentity
import com.example.byokchat.browser.FillApprovalItem
import com.example.byokchat.browser.LockedFieldGate
import com.example.byokchat.browser.LockedRoute
import com.example.byokchat.browser.TapTarget
import com.example.byokchat.browser.UserScript
import com.example.byokchat.browser.UserScriptApprovalOutcome
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScriptStore
import com.example.byokchat.data.BrowserVault
import kotlinx.serialization.json.JsonObject


data class Snapshot(
    val ok: Boolean,
    val url: String,
    val title: String,
    val error: String? = null,
    val changed: Boolean = false,
    val text: String = "",
    val tabs: List<TabInfo>? = null,
    val stateLine: String = "",
    val note: String? = null,
    val effect: String = "read",
    val presentation: String = "detached",
    val longBlocks: List<SnapshotLongBlock> = emptyList(),
)

data class ScreenshotCapture(
    val bytes: ByteArray,
    val viewportCssWidth: Int,
    val viewportCssHeight: Int,
    val maskedFieldCount: Int,
    val presentation: String = "detached",
    val attempts: Int = 1,
    val waitedMs: Long = 0,
    val stateLine: String = "",
    val captureMethod: String = "redraw",
    val snapshotText: String = "",
    val uninspectableFrameCount: Int = 0,
)

data class FullPageScreenshotCapture(
    val images: List<ByteArray>,
    val pageHeightCss: Int,
    val tiles: List<Triple<Int, Int, Int>>,
    val capturedToYCss: Int,
    val limitReached: Boolean,
    val originalYCss: Int,
    val finalYCss: Int,
    val maskedFieldCount: Int,
    val uninspectableFrameCount: Int = 0,
)

data class FreshRef(val exists: Boolean, val entry: RefEntry?)

data class TabInfo(val id: String, val url: String, val title: String, val isActive: Boolean = false)

interface BrowserSessionGateway {
    suspend fun beginAgentRun(
        runKey: String?,
        conversationId: String? = null,
        explicitUserTask: Boolean = false,
        taskStartedAtMs: Long = 0L,
        agentId: String? = null,
        agentName: String = "Main",
        turnId: String = "",
        turnNo: Int = 0,
    ): String? = null

    suspend fun awaitTakeoverResumed(runKey: String): Long = 0L

    fun hasDirectOrders(runKey: String): Boolean = false

    fun drainDirectOrders(runKey: String): List<DirectBrowserOrder> =
        emptyList()

    fun finishDirectOrders(runKey: String): List<DirectBrowserOrder> =
        emptyList()

    fun takeoverPausedSubAgent(): Pair<String, Long>? = null

    suspend fun <T> withBrowserOperation(block: suspend () -> T): T = block()

    suspend fun navigate(url: String): Snapshot

    suspend fun back(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Going back is not available in this browser session.",
    )

    suspend fun forward(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Going forward is not available in this browser session.",
    )

    suspend fun reload(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Reloading is not available in this browser session.",
    )

    suspend fun stopLoading(): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Stopping the page load is not available in this browser session.",
    )

    suspend fun requestClickOrSendApproval(
        ctx: ActionContext,
        actionLabel: String,
        detail: String = "",
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied(
            "Approval is not available in this browser session.",
        )

    suspend fun requestFillApproval(
        host: String,
        actionLabel: String,
        detail: String = "",
        items: List<FillApprovalItem> = emptyList(),
        formApproval: Boolean = false,
        formPreApproved: Boolean = false,
    ): ApprovalOutcome =
        ApprovalOutcome.SystemDenied(
            "Approval is not available in this browser session.",
        )

    fun lockedFieldGate(
        route: LockedRoute,
        lockedKind: String?,
    ): String? = lockedKind?.let {
        LockedFieldGate.message(route, it, attempt = 1)
    }

    fun fieldFillingRules(): List<FieldFillingRule> = emptyList()

    suspend fun focusedField(): FieldIdentity? = null

    suspend fun ensureCurrentSiteAccess(): ApprovalOutcome =
        ApprovalOutcome.Approved

    suspend fun requestSavedScriptGate(
        host: String,
        scriptName: String,
    ): ApprovalOutcome = ApprovalOutcome.Approved

    suspend fun readPage(): Snapshot
    suspend fun find(query: String): Snapshot
    suspend fun getText(ref: Int?): String

    suspend fun readDownload(id: String): String =
        "Reading downloads is not available in this browser session."
    suspend fun click(ref: Int): Snapshot

    suspend fun clickPoint(x: Int, y: Int, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real tap is not available in this browser session.",
    )

    suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("", false)
    suspend fun fill(ref: Int, text: String): Snapshot
    suspend fun upload(path: String, ref: Int? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Uploads are not available in this browser session.",
    )
    suspend fun select(ref: Int, values: List<String>): Snapshot
    suspend fun scroll(direction: String, amount: Int?): Snapshot

    suspend fun scrollToY(targetY: Int): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "Scrolling to a target y is not available in this browser session.",
    )
    suspend fun key(keys: String): Snapshot
    suspend fun wait(seconds: Int): Snapshot

    fun autoScreenshotAfterMotionConfig(): AutoScreenshotAfterMotionConfig =
        AutoScreenshotAfterMotionConfig(enabled = false, checkIntervalSeconds = 2.0, rechecks = 1)

    suspend fun verificationPageQuiet(): Boolean = true

    fun quickBatchActionEnabled(): Boolean = false

    suspend fun beginQuickBatch() {}

    suspend fun settleAfterQuickBatch(): Snapshot = readPage()

    fun cancelQuickBatch() {}

    suspend fun <T> withFullFinalBatchSnapshot(block: suspend () -> T): T =
        block()

    suspend fun freshRef(ref: Int): FreshRef? = null

    suspend fun screenshot(): ScreenshotCapture

    suspend fun screenshotFullPage(): FullPageScreenshotCapture =
        throw IllegalStateException(
            "A full-page screenshot is not available in this browser session.",
        )

    suspend fun zoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): ScreenshotCapture =
        throw IllegalStateException("Zoom is not available in this browser session.")
    suspend fun dragPoint(fromX: Int, fromY: Int, toX: Int, toY: Int, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real drag is not available in this browser session.",
    )
    suspend fun swipePoint(x: Int, y: Int, direction: String, target: String? = null): Snapshot = Snapshot(
        ok = false, url = currentUrl(), title = currentTitle(),
        error = "A real swipe is not available in this browser session.",
    )
    suspend fun newTab(url: String?): Snapshot
    suspend fun listTabs(): Snapshot
    suspend fun switchTab(id: String): Snapshot
    suspend fun closeTab(id: String): Snapshot
    suspend fun runScriptApproved(
        code: String,
        continuationSites: List<String> = emptyList(),
        continuationAllSites: Boolean = false,
        continuationIncludeSubdomains: Boolean = false,
        savedScriptId: String? = null,
    ): String
    suspend fun runMotion(
        script: com.example.byokchat.browser.UserScript,
        values: kotlinx.serialization.json.JsonObject,
    ): String = "Motion replay is not available in this browser session."
    fun currentUrl(): String
    fun currentTitle(): String
    fun currentRefs(): List<RefEntry>

    fun auditSessionId(): String

    suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
        host: String = "",
        scriptName: String = "",
    ): ApprovalOutcome

    suspend fun requestUserScriptApproval(
        draft: UserScriptDraft,
        explanation: String = "",
        verdictClean: Boolean = true,
        reason: String? = null,
    ): UserScriptApprovalOutcome =
        UserScriptApprovalOutcome.Denied("Approval is not available in this browser session.")
}

fun interface ScriptInterpreterDeps {
    suspend fun callModel(systemPrompt: String, userContent: String): String
}

class BrowserDeps(
    val session: BrowserSessionGateway,
    val interpreter: ScriptInterpreterDeps,
    val vault: BrowserVault,
    val audit: BrowserAuditLog,
    val userScripts: UserScriptStore? = null,
)
