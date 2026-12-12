package com.example.byokchat.browser

import com.example.byokchat.tools.BrowserSessionGateway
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
 * - `scroll` amount null → one screen (600px, the session default);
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
        return Snapshot(
            ok = snapshot.ok,
            url = snapshot.url,
            title = snapshot.title,
            error = snapshot.error,
            changed = snapshot.changed,
            text = snapshot.snapshotText,
            tabs = snapshot.tabs
                .filter { it.id in agentTabIds }
                .map { ToolsTabInfo(it.id, it.url, it.title, it.isActive) },
            stateLine = snapshot.stateLine,
            note = snapshot.note,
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

    override suspend fun requestSensitiveApproval(actionLabel: String): Boolean =
        session.requestSensitiveApproval(actionLabel)

    override suspend fun endTask() {
        session.endTask()
    }

    override suspend fun readPage(): Snapshot =
        toSnapshot(session.readPage())

    override suspend fun find(query: String): Snapshot =
        toSnapshot(session.find(query))

    override suspend fun getText(ref: Int?): String {
        val snapshot = session.getText(ref)
        return if (snapshot.ok) snapshot.snapshotText
        else snapshot.error ?: "Could not read the text."
    }

    override suspend fun click(ref: Int): Snapshot =
        toSnapshot(session.click(ref))

    override suspend fun clickPoint(x: Int, y: Int): Snapshot =
        toSnapshot(session.clickPoint(x, y))

    override suspend fun tapTargetAt(x: Int, y: Int): TapTarget =
        session.tapTargetAt(x, y)

    override suspend fun fill(ref: Int, text: String): Snapshot =
        toSnapshot(session.fill(ref, text))

    override suspend fun select(ref: Int, values: List<String>): Snapshot =
        toSnapshot(session.select(ref, values))

    override suspend fun scroll(direction: String, amount: Int?): Snapshot =
        toSnapshot(session.scroll(direction, amount ?: 600))

    override suspend fun key(keys: String): Snapshot =
        toSnapshot(session.key(keys))

    override suspend fun wait(seconds: Int): Snapshot =
        toSnapshot(session.wait(seconds))

    override suspend fun screenshot(): ScreenshotCapture {
        val shot = session.screenshotForAgent()
        return ScreenshotCapture(
            bytes = shot.bytes,
            viewportCssWidth = shot.viewportCssWidth,
            viewportCssHeight = shot.viewportCssHeight,
            maskedFieldCount = shot.maskedFieldCount,
        )
    }

    override suspend fun newTab(url: String?): ToolsTabInfo {
        session.newTab(url)
        // Inventory from agentTabs() only — never fall back to the
        // snapshot's tabs, which may include the user's own tabs.
        val active = session.agentTabs().firstOrNull { it.isActive }
            ?: session.agentTabs().firstOrNull()
        return if (active != null) ToolsTabInfo(active.id, active.url, active.title, active.isActive)
        else ToolsTabInfo("", "", "")
    }

    override suspend fun listTabs(): List<ToolsTabInfo> =
        session.agentTabs().map { ToolsTabInfo(it.id, it.url, it.title, it.isActive) }

    override suspend fun switchTab(id: String): Snapshot =
        toSnapshot(session.switchTab(id))

    override suspend fun closeTab(id: String): Snapshot =
        toSnapshot(session.closeTab(id))

    override suspend fun runScriptApproved(code: String): String =
        session.runScriptApproved(code)

    override fun currentUrl(): String = session.currentUrlNow()

    override fun currentTitle(): String = session.currentTitleNow()

    override fun currentRefs(): List<RefEntry> = session.currentRefs()

    override fun auditSessionId(): String = session.auditSessionId

    override suspend fun requestScriptApproval(
        explanation: String,
        verdictClean: Boolean,
        reason: String?,
        code: String,
    ): Boolean = session.requestScriptApproval(explanation, verdictClean, reason, code)
}
