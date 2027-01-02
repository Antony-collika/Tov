package com.example.byokchat.browser

import com.example.byokchat.data.BrowserVault
import com.example.byokchat.data.BrowserVaultStore
import com.example.byokchat.tools.BrowserAuditLog
import com.example.byokchat.tools.DistilledElement
import com.example.byokchat.tools.DistilledPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

private class FakeVaultStore : BrowserVaultStore {
    private val map = mutableMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        map[key] = value
    }

    override fun remove(key: String) {
        map.remove(key)
    }

    override fun keys(): Set<String> = map.keys.toSet()
}

private class FakeDriver : BrowserDriver {
    var pageElements: List<DistilledElement> = listOf(
        DistilledElement(
            selector = "button:nth-of-type(1)", role = "button", label = "Search", type = "button",
            bounds = com.example.byokchat.tools.DistilledBounds(10, 10, 120, 44),
        ),
        DistilledElement(
            selector = "h1:nth-of-type(1)", role = "heading", label = "Welcome", type = "h1",
            bounds = com.example.byokchat.tools.DistilledBounds(10, 70, 300, 40),
        ),
    )
    var pageUrl = "https://example.com"
    var pageTitle = "Example"
    var pageText = "Welcome to the example page."
    var loadOk = true
    var loadError: String? = null
    var evaluateResult = "null"
    var probeHook: ((String) -> String)? = null
    var probeCalls = 0
    var scanCalls = 0
    var hangProbe = false
    var hangScan = false
    var scanReadyState = "complete"
    var scanViewportWidth = 392
    var scanViewportHeight = 708
    val selects = mutableListOf<Pair<String, List<String>>>()
    val scrolls = mutableListOf<Pair<String, Int>>()
    val keysPressed = mutableListOf<String>()
    var screenshotBytes: ByteArray? = byteArrayOf(1, 2, 3)
    var presentationValue: BrowserPresentation = BrowserPresentation.OFFSCREEN_LAYOUT
    var screenshotError: Exception? = null
    var screenshotCheckedCalls = 0
    var screenshotVirtualCalls = 0
    var screenshotLoadingImages = 0
    var screenshotImageRetakes = 0
    var screenshotHorizontalScroll = 0
    var overlayHiddenAtCapture: MutableList<Boolean>? = null
    var overlayHiddenProbe: (() -> Boolean)? = null
    var virtualReleased = false
    var virtualHostedValue = false
    override val virtualHostedNow: Boolean get() = virtualHostedValue
    var probeValue = ActionProbe()
    var probeAfterClick: ActionProbe? = null

    var autoplayAllowed = false
    val mediaAutoplayAtLoad = mutableListOf<Boolean>()
    val loads = mutableListOf<String>()
    val fills = mutableListOf<Pair<String, String>>()
    val clicks = mutableListOf<String>()
    val taps = mutableListOf<Pair<Int, Int>>()
    var tapError: Exception? = null
    var destroyed = false
    private var doneAdded = false

    override fun setMediaAutoplayPolicy(policy: MediaAutoplayPolicy) {
        autoplayAllowed = policy == MediaAutoplayPolicy.SOUND_ALLOWED
    }

    override suspend fun loadUrl(url: String): LoadResult {
        loads += url
        mediaAutoplayAtLoad += autoplayAllowed
        if (!loadOk) return LoadResult(url, "", false, loadError ?: "Could not load the page.")
        pageUrl = url
        return LoadResult(url, pageTitle, true, null)
    }

    override suspend fun loadBlank() {
        pageUrl = "about:blank"
    }

    override suspend fun currentUrl(): String = pageUrl
    override suspend fun currentTitle(): String = pageTitle
    val evaluated = mutableListOf<String>()
    override suspend fun evaluateJs(script: String, timeoutMs: Long): String {
        evaluated += script
        if (script.contains("__tovSettle")) {
            probeCalls++
            if (hangProbe) delay(Long.MAX_VALUE)
            probeHook?.let { return it(script) }
        }
        return evaluateResult
    }

    override suspend fun scanPage(): DistilledPage {
        scanCalls++
        if (hangScan) delay(Long.MAX_VALUE)
        return DistilledPage(pageElements, viewportWidth = scanViewportWidth, viewportHeight = scanViewportHeight, readyState = scanReadyState)
    }
    override suspend fun getPageText(): String = pageText

    override suspend fun getElementText(selector: String): String =
        pageElements.firstOrNull { it.selector == selector }?.label ?: ""

    override suspend fun clickElement(selector: String) {
        if (pageElements.none { it.selector == selector }) {
            throw IllegalStateException("Element not found on the page.")
        }
        clicks += selector
        probeAfterClick?.let { probeValue = it }
        if (!doneAdded) {
            doneAdded = true
            pageElements = pageElements + DistilledElement(
                selector = "p:nth-of-type(1)", role = "text", label = "Done", type = "text",
            )
        }
    }

    override suspend fun tapRelativePoint(x: Int, y: Int) {
        tapError?.let { throw it }
        taps += x to y
    }

    override suspend fun tapTargetAt(x: Int, y: Int): TapTarget = TapTarget("Play", locked = false)

    var fillTransform: (String) -> String = { it }
    override suspend fun fillField(selector: String, value: String): String? {
        if (pageElements.none { it.selector == selector }) {
            throw IllegalStateException("Could not fill the field on the page.")
        }
        fills += selector to value
        return fillTransform(value)
    }

    override suspend fun selectOptions(selector: String, values: List<String>) {
        selects += selector to values
    }

    var scrollPositionValue = ScrollPosition(0, 600, 360, 640, 360, 2040)
    override suspend fun scroll(direction: String, amount: Int): ScrollPosition {
        scrolls += direction to amount
        return scrollPositionValue
    }
    var keptScreenshotFake = false
    var discardKeptCalls = 0
    override fun discardKeptScreenshot() {
        discardKeptCalls++
        keptScreenshotFake = false
    }
    override suspend fun screenshotZoomRegion(col0: Int, row0: Int, col1: Int, row1: Int): DriverScreenshot {
        if (!keptScreenshotFake) throw IllegalStateException(
            "No screenshot is kept to zoom into. Call web_screenshot first, then zoom a cell from it.",
        )
        return DriverScreenshot(byteArrayOf(7), 0, 0, 0, captureMethod = "zoom")
    }

    override suspend fun pressKeys(keys: String) {
        keysPressed += keys
    }
    override suspend fun goBack(): Boolean = false
    override suspend fun goForward(): Boolean = false
    override suspend fun canGoBack(): Boolean = false
    override suspend fun canGoForward(): Boolean = false
    override suspend fun screenshot(): ByteArray? = screenshotBytes
    override suspend fun presentation(): BrowserPresentation = presentationValue
    override suspend fun screenshotChecked(allowRedraw: Boolean, drawGrid: Boolean, maskSensitiveFields: Boolean): DriverScreenshot {
        screenshotCheckedCalls++
        if (drawGrid) keptScreenshotFake = true
        overlayHiddenProbe?.let { overlayHiddenAtCapture?.add(it()) }
        screenshotError?.let { throw it }
        val bytes = screenshotBytes
            ?: throw IllegalStateException("The drawn screenshot was blank or incomplete, so no image was sent.")
        if (!allowRedraw && presentationValue != BrowserPresentation.FULL) {
            throw IllegalStateException("The AI tab is ${presentationValue.label}, so PixelCopy cannot capture it.")
        }
        return DriverScreenshot(
            bytes = bytes,
            viewportCssWidth = scanViewportWidth,
            viewportCssHeight = scanViewportHeight,
            maskedFieldCount = 0,
            presentation = presentationValue,
            captureMethod = if (presentationValue == BrowserPresentation.FULL) "pixelcopy" else "redraw",
            loadingImageCount = screenshotLoadingImages,
            imageRetakes = screenshotImageRetakes,
            horizontalScrollCss = screenshotHorizontalScroll,
        )
    }
    override suspend fun screenshotVirtual(maskSensitiveFields: Boolean, drawGrid: Boolean): DriverScreenshot {
        screenshotVirtualCalls++
        keptScreenshotFake = true
        overlayHiddenProbe?.let { overlayHiddenAtCapture?.add(it()) }
        screenshotError?.let { throw it }
        return DriverScreenshot(
            bytes = screenshotBytes ?: byteArrayOf(1),
            viewportCssWidth = scanViewportWidth,
            viewportCssHeight = scanViewportHeight,
            maskedFieldCount = 1,
            presentation = presentationValue,
            captureMethod = "virtual",
            loadingImageCount = screenshotLoadingImages,
            imageRetakes = screenshotImageRetakes,
            horizontalScrollCss = screenshotHorizontalScroll,
        )
    }
    override fun releaseVirtualScreen() { virtualReleased = true; virtualHostedValue = false }
    override suspend fun actionProbe(): ActionProbe = probeValue
    override suspend fun destroy() {
        destroyed = true
    }
}

private fun passwordEl() = DistilledElement(
    selector = "input#pw", role = "textbox", label = "Password", type = "password",
    isPassword = true, isLocked = true, sensitiveKind = "password",
)

private fun usernameEl() = DistilledElement(
    selector = "input#user", role = "textbox", label = "Email", type = "email",
)

class BrowserSessionTest {

    private val fakeDriver = FakeDriver()
    private val vault = BrowserVault(FakeVaultStore())

    private fun newSession(
        approvalTimeoutMs: Long = 10_000L,
        settleTimeoutMs: Long = 10_000L,
        settleQuietMs: Long = 50L,
        settleUnknownMs: Long = 100L,
        settleLoadedAcceptMs: Long = 300L,
        userScriptStore: UserScriptStore? = null,
    ): BrowserSession {
        val dir = Files.createTempDirectory("browser-session-test").toFile()
        return BrowserSession(
            vault = vault,
            auditLog = BrowserAuditLog(dir),
            driverFactory = { fakeDriver },
            userScriptStore = userScriptStore,
            scope = CoroutineScope(Dispatchers.Default),
            autoTickTimer = false,
            approvalTimeoutMs = approvalTimeoutMs,
            settleTimeoutMs = settleTimeoutMs,
            settlePollMs = 20L,
            settleQuietMs = settleQuietMs,
            settleUnknownMs = settleUnknownMs,
            settleLoadedAcceptMs = settleLoadedAcceptMs,
        )
    }

    private fun approveExample(session: BrowserSession) {
        session.markAgentWebOnboardingDone()
        session.updateSitePermissionProfile(
            "example.com",
            SiteModeChoice(
                mode = SiteMode.RELAXED,
                includeSubdomains = true,
            ),
        )
    }

    @Test
    fun `quick batch defers settle and snapshot to one final check`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("quick batch")
        val opened = session.navigate("https://example.com")
        assertTrue(opened.ok)
        assertTrue(opened.snapshotText.contains("Search"))

        fakeDriver.scanCalls = 0
        fakeDriver.probeCalls = 0
        session.beginQuickBatch()
        val clicked = session.click(1)
        val scrolled = session.scroll("down", 0)
        val keyed = session.key("Tab")
        assertEquals(1, fakeDriver.clicks.size)
        assertEquals(1, fakeDriver.scrolls.size)
        assertEquals(listOf("Tab"), fakeDriver.keysPressed)
        assertEquals(0, fakeDriver.scanCalls)
        assertEquals(0, fakeDriver.probeCalls)
        assertTrue(clicked.ok)
        assertEquals("", clicked.snapshotText)
        assertTrue(clicked.stateLine.contains("deferred to the end of the batch"))
        assertTrue(scrolled.ok)
        assertTrue(keyed.ok)

        val finalPage = session.settleAfterQuickBatch()
        assertTrue(fakeDriver.probeCalls > 0)
        assertEquals(1, fakeDriver.scanCalls)
        assertTrue(finalPage.ok)
        assertTrue(finalPage.snapshotText.contains("Done"))

        fakeDriver.scanCalls = 0
        val normal = session.click(1)
        assertTrue(normal.ok)
        assertEquals(1, fakeDriver.scanCalls)
        assertTrue(normal.snapshotText.isNotBlank())
    }

    @Test
    fun `takeover freezes mid-run and handback resumes from the recorded step`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("find the price")
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        session.navigate("https://example.com")
        assertEquals(1, session.stepIndex.value)

        session.takeOver()
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        assertEquals(TAKEOVER_SECONDS, session.takeoverSecondsRemaining.value)

        val pendingClick = async { session.click(1) }
        delay(150)
        assertFalse(pendingClick.isCompleted)
        assertTrue(fakeDriver.clicks.isEmpty())

        val handback = session.handBack()
        val resumed = withTimeoutOrNull(5_000) { pendingClick.await() }
        assertNotNull(resumed)
        assertTrue(resumed!!.ok)
        assertEquals(1, fakeDriver.clicks.size)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        assertTrue(handback.samePage)
        assertEquals(1, handback.resumedStepIndex)
        assertTrue(handback.summary.contains("Same page"))
    }

    @Test
    fun `manual navigation while agent drives never takes over`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("find the price")
        session.navigate("https://example.com")
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)

        session.navigate("https://example.com/other", agentDriven = false)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        session.back(agentDriven = false)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        session.forward(agentDriven = false)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        session.reload(agentDriven = false)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)

        session.takeOver()
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        session.handBack()
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
    }

    @Test
    fun `stop terminates and later actions refuse`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        session.stop()
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertNull(session.taskBrief.value)

        val refused = session.navigate("https://example.com")
        assertFalse(refused.ok)
        assertTrue(refused.error!!.contains("stopped"))
        assertFalse(session.readPage().ok)
    }

    @Test
    fun `normal run end returns to idle with tabs kept`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        session.endAgentRun(null, com.example.byokchat.browser.AgentRunEnd.NORMAL)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertNull(session.taskBrief.value)
        assertEquals(2, session.tabs.value.size)
        assertTrue(session.tabs.value.any { it.mode == TabMode.AI_COLLAB })
        assertTrue(session.tabs.value.any { it.url == "https://example.com" })
    }

    @Test
    fun `takeover timer expiry pauses without auto-resume`() = runBlocking {
        val session = newSession()
        session.startTask("browse")
        session.takeOver()
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        repeat(TAKEOVER_SECONDS) { session.tickTimerOnce() }
        assertEquals(0, session.takeoverSecondsRemaining.value)
        assertTrue(session.takeoverExpired.value)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
    }

    @Test
    fun `handback after timeout resumes explicitly`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        session.takeOver()
        repeat(TAKEOVER_SECONDS) { session.tickTimerOnce() }
        assertTrue(session.takeoverExpired.value)
        val handback = session.handBack()
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        assertTrue(handback.samePage)
    }

    @Test
    fun `takeover pauses only the web owner run until handback`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("sub:web:1", "chat-a")
        session.navigate("https://example.com")
        session.takeOver()

        val owner = async { session.awaitTakeoverResumed("sub:web:1") }
        delay(100)
        assertFalse(owner.isCompleted)
        assertNotNull(withTimeoutOrNull(1_000) {
            session.awaitTakeoverResumed("sub:files:1")
        })

        repeat(TAKEOVER_SECONDS) { session.tickTimerOnce() }
        assertTrue(session.takeoverExpired.value)
        delay(100)
        assertFalse(owner.isCompleted)

        session.handBack()
        assertNotNull(withTimeoutOrNull(1_000) { owner.await() })
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
    }

    @Test
    fun `wake main run does not cancel takeover but explicit main task supersedes it`() = runBlocking {
        val session = newSession()
        approveExample(session)
        var stoppedRun: String? = null
        session.onUserStopBrowser = { stoppedRun = it; true }
        session.beginAgentRun("sub:web:1", "chat-a")
        session.navigate("https://example.com")
        session.takeOver()

        val wake = async {
            session.beginAgentRun("main:wake", "chat-a", explicitUserTask = false)
        }
        delay(100)
        assertFalse(wake.isCompleted)
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        assertTrue(session.takeoverActiveFlow.value)
        assertNull(stoppedRun)

        val oldTask = async {
            session.beginAgentRun(
                "main:old", "chat-a", explicitUserTask = true,
                taskStartedAtMs = 1L,
            )
        }
        delay(100)
        assertFalse(oldTask.isCompleted)
        assertNull(stoppedRun)

        assertNull(
            session.beginAgentRun(
                "main:new", "chat-a", explicitUserTask = true,
                taskStartedAtMs = System.currentTimeMillis() + 1_000L,
            ),
        )
        assertNull(withTimeoutOrNull(1_000) { wake.await() })
        assertNull(withTimeoutOrNull(1_000) { oldTask.await() })
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        assertFalse(session.takeoverActiveFlow.value)
        assertEquals("sub:web:1", stoppedRun)
    }

    @Test
    fun `explicit main task in another conversation cannot steal takeover`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("main:1", "chat-a")
        session.navigate("https://example.com")
        session.takeOver()

        val waiting = async {
            session.beginAgentRun(
                "main:2", "chat-b", explicitUserTask = true,
                taskStartedAtMs = System.currentTimeMillis() + 1_000L,
            )
        }
        delay(100)
        assertFalse(waiting.isCompleted)
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        assertTrue(session.takeoverActiveFlow.value)
        session.handBack()
        val blocked = withTimeoutOrNull(1_000) { waiting.await() }
        assertTrue(blocked!!.contains("The browser is held by Main"))
    }

    @Test
    fun `agent stopping ends takeover and new main message drives again`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("main:1", "chat-a")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.takeOver()
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        assertTrue(session.takeoverActiveFlow.value)

        session.endAgentRun(null, com.example.byokchat.browser.AgentRunEnd.NORMAL)
        assertNull(session.taskBrief.value)
        assertFalse(session.taskActive.value)
        assertFalse(session.takeoverActiveFlow.value)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        val handback = session.handBack()
        assertTrue(handback.summary.contains("nothing to hand back"))

        session.beginAgentRun("main:2", "chat-a")
        assertTrue(session.navigate("https://example.com").ok)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
    }
    @Test
    fun `repeating the same click with no page change reports changed false and counts`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val first = session.click(1)
        assertTrue(first.ok)
        assertTrue(first.changed)
        assertEquals(0, session.noChangeRepeatCount.value)
        val second = session.click(1)
        assertTrue(second.ok)
        assertFalse(second.changed)
        assertEquals(1, session.noChangeRepeatCount.value)
        val third = session.scroll("down")
        assertTrue(third.ok)
        assertEquals(0, session.noChangeRepeatCount.value)
    }

    @Test
    fun `scheme-less url becomes https and other schemes are refused`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val ok = session.navigate("example.com")
        assertTrue(ok.ok)
        assertEquals("https://example.com", fakeDriver.loads.last())
        val refused = session.navigate("ftp://example.com/file")
        assertFalse(refused.ok)
        assertTrue(refused.error!!.contains("https"))
    }

    @Test
    fun `page load failure is a readable error snapshot not a crash`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.loadOk = false
        fakeDriver.loadError = "Could not load the page: net::ERR_NAME_NOT_RESOLVED"
        val snap = session.navigate("https://example.com")
        assertFalse(snap.ok)
        assertTrue(snap.error!!.contains("ERR_NAME_NOT_RESOLVED"))
    }

    @Test
    fun `stale ref is a readable error`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val snap = session.click(99)
        assertFalse(snap.ok)
        assertTrue(snap.error!!.contains("stale"))
    }

    @Test
    fun `filling a locked password field is blocked and never touches the driver`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.navigate("https://example.com")
        assertNotNull(session.passwordBoxes.value.values.firstOrNull { it.agentWaiting })
        session.resolveLogin(LoginResolution.Skipped)
        val snap = session.fill(2, "hunter2")
        assertFalse(snap.ok)
        assertTrue(snap.error!!.contains("locked"))
        assertTrue(fakeDriver.fills.isEmpty())
    }

    @Test
    fun `third locked attempt stops run and new run resets`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.beginAgentRun("run-1", "chat-a")
        session.navigate("https://example.com/login")
        session.resolveLogin(LoginResolution.Skipped)
        val first = session.fill(2, "hunter2")
        assertTrue(first.error!!.contains("blocked attempt 1 of 3"))
        val second = session.fill(2, "hunter2")
        assertTrue(second.error!!.contains("blocked attempt 2 of 3"))
        val third = session.fill(2, "hunter2")
        assertFalse(third.ok)
        assertTrue(third.error!!.contains("run was stopped"))
        assertTrue(
            session.notice.value!!.message.contains("3 times"),
        )
        assertEquals(
            BrowserOwnership.Paused, session.ownership.value,
        )
        assertNull(session.taskBrief.value)
        assertTrue(fakeDriver.fills.isEmpty())
        session.beginAgentRun("run-2", "chat-a")
        session.navigate("https://example.com/login")
        session.resolveLogin(LoginResolution.Skipped)
        val fresh = session.fill(2, "hunter2")
        assertTrue(fresh.error!!.contains("blocked attempt 1 of 3"))
    }

    @Test
    fun `sensitive query asks masked and denial does not load`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("open link")
        val ordinary = session.navigate(
            "https://example.com/search?q=shoes&page=2",
        )
        assertTrue(ordinary.ok)
        assertNull(session.pendingSensitiveApproval.value)
        val loadsBefore = fakeDriver.loads.size
        val deniedJob = async {
            session.navigate(
                "https://example.com/reset?token=abc123&q=shoes",
            )
        }
        delay(200)
        val ask = session.pendingSensitiveApproval.value
        assertNotNull(ask)
        assertTrue(ask!!.detail.contains("token=•••"))
        assertFalse(ask.detail.contains("abc123"))
        session.resolveSensitiveApproval(false)
        val denied = deniedJob.await()
        assertFalse(denied.ok)
        assertEquals(loadsBefore, fakeDriver.loads.size)
        val approvedJob = async {
            session.newTab(
                "https://example.com/reset?otp=123456",
            )
        }
        delay(200)
        val tabAsk = session.pendingSensitiveApproval.value
        assertNotNull(tabAsk)
        assertTrue(tabAsk!!.detail.contains("otp=•••"))
        assertFalse(tabAsk.detail.contains("123456"))
        session.resolveSensitiveApproval(true)
        val approved = approvedJob.await()
        assertTrue(approved.ok)
        assertTrue(
            fakeDriver.loads.any { it.contains("otp=123456") },
        )
    }

    @Test
    fun `snapshot hides locked ref and handback uses structured login signal`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.startTask("sign in")
        val snap = session.navigate("https://example.com/login")
        assertTrue(snap.ok)
        assertTrue(snap.needsLoginDetails)
        assertTrue(
            snap.snapshotText.contains(
                com.example.byokchat.tools.SnapshotBuilder
                    .LOGIN_DETAILS_SIGNAL,
            ),
        )
        assertFalse(snap.snapshotText.contains("[locked]"))
        assertFalse(snap.snapshotText.contains("ref=2"))
        session.resolveLogin(LoginResolution.Skipped)
        session.takeOver()
        val handback = session.handBack()
        assertTrue(handback.loginDetected)
        assertTrue(handback.summary.contains("sign-in form"))
    }

    @Test
    fun `login field pauses the loop until the user resolves it`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(
            usernameEl(),
            passwordEl(),
            DistilledElement(selector = "button:nth-of-type(1)", role = "button", label = "Sign in", type = "button"),
        )
        session.startTask("sign in and read the inbox")
        val snap = session.navigate("https://example.com/login")
        assertTrue(snap.ok)
        val event = session.passwordBoxes.value.values.firstOrNull { it.agentWaiting }
        assertNotNull(event)
        assertEquals("example.com", event?.host)
        assertFalse(event!!.hasVaultLogin)
        assertTrue(event!!.usernames.isEmpty())

        val job = launch { session.click(3) }
        delay(200)
        assertFalse("click must suspend while login is unresolved", job.isCompleted)
        session.beginManualLogin()
        delay(200)
        assertFalse("manual typing must keep the gate shut", job.isCompleted)
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        session.takeOver()
        session.resolveLogin(LoginResolution.Manual)
        delay(200)
        assertFalse("takeover during manual login must keep the agent paused", job.isCompleted)
        session.handBack()
        withTimeoutOrNull(2000) { job.join() }
        assertTrue("click must resume after login resolution", job.isCompleted)
        assertEquals(listOf("button:nth-of-type(1)"), fakeDriver.clicks)
    }

    @Test
    fun `vault auto-fills on a previously approved host and never pauses`() = runBlocking {
        val session = newSession()
        approveExample(session)
        vault.saveLogin("example.com", "alice@example.com", "s3cr3t!")
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.startTask("sign in")
        val snap = session.navigate("https://example.com/login")
        assertTrue(snap.ok)
        assertNull("auto-fill must not raise a login pause", session.passwordBoxes.value.values.firstOrNull { it.agentWaiting })
        assertEquals(
            listOf("input#user" to "alice@example.com", "input#pw" to "s3cr3t!"),
            fakeDriver.fills,
        )
        val clicked = session.click(1)
        assertTrue(clicked.ok)
    }

    @Test
    fun `no vault login on an approved host still pauses for the user`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.startTask("sign in")
        session.navigate("https://example.com/login")
        assertNotNull(session.passwordBoxes.value.values.firstOrNull { it.agentWaiting })
        assertFalse(session.passwordBoxes.value.values.firstOrNull { it.agentWaiting }!!.hasVaultLogin)
    }

    @Test
    fun `multiple accounts pause for picker and box survives stop`() = runBlocking {
        val session = newSession()
        approveExample(session)
        vault.saveLogin("example.com", "alice", "pw1")
        vault.saveLogin("example.com", "bob", "pw2")
        fakeDriver.pageElements = listOf(
            usernameEl(), passwordEl(),
            DistilledElement(
                selector = "button:nth-of-type(1)", role = "button",
                label = "Sign in", type = "button",
            ),
        )
        session.startTask("sign in")
        session.navigate("https://example.com/login")
        val waiting = session.passwordBoxes.value.values
            .firstOrNull { it.agentWaiting }
        assertNotNull(waiting)
        assertEquals(listOf("alice", "bob"), waiting?.usernames)
        assertTrue(fakeDriver.fills.isEmpty())

        session.stop()
        val stopped = session.passwordBoxes.value.values.firstOrNull()
        assertNotNull(stopped)
        assertFalse(stopped!!.agentWaiting)

        session.beginAgentRun("run-2", "chat-a")
        session.startTask("sign in again")
        session.navigate("https://example.com/login")
        assertNotNull(
            session.passwordBoxes.value.values
                .firstOrNull { it.agentWaiting },
        )
        val job = launch { session.click(3) }
        delay(200)
        assertFalse(job.isCompleted)
        session.resolveLogin(LoginResolution.Skipped)
        withTimeoutOrNull(2000) { job.join() }
        assertTrue(job.isCompleted)
    }

    @Test
    fun `manual page message suggests fill and offers save after submit`() =
        runBlocking {
            val session = newSession()
            vault.saveLogin("example.com", "alice", "pw1")
            fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
            session.navigate(
                "https://example.com/login", agentDriven = false,
            )
            val tabId = session.tabs.value.first { it.isActive }.id
            val formJson = """
                {"k":"form","token":"tok","doc":"d1",
                 "url":"https://example.com/login","hasPassword":true,
                 "error":false,"focused":"input#user",
                 "fields":[
                   {"selector":"input#user","type":"email",
                    "autocomplete":"username","label":"Email",
                    "hidden":false,"formKey":"#form","order":0},
                   {"selector":"input#pw","type":"password",
                    "autocomplete":"current-password","label":"Password",
                    "hidden":false,"formKey":"#form","order":1}]}
            """.trimIndent()
            session.onPasswordPageMessage(
                tabId,
                formJson.replace("\"focused\":\"input#user\",", ""),
                "tok", "https", "example.com", -1,
            )
            assertNull(session.passwordBoxes.value[tabId])
            session.onPasswordPageMessage(
                tabId, formJson, "tok", "https", "example.com", -1,
            )
            val fillBox = session.passwordBoxes.value[tabId]
            assertEquals(PasswordBoxKind.FILL, fillBox?.kind)
            assertNull(session.fillPasswordBox(tabId, "alice"))
            assertEquals(
                listOf("input#user" to "alice", "input#pw" to "pw1"),
                fakeDriver.fills,
            )

            val submitJson = """
                {"k":"submit","token":"tok","doc":"d1",
                 "url":"https://example.com/login","username":"bob",
                 "password":"bob-pw","formKind":"login"}
            """.trimIndent()
            session.onPasswordPageMessage(
                tabId, submitJson, "tok", "https", "example.com", -1,
            )
            val goneJson = """
                {"k":"form","token":"tok","doc":"d1",
                 "url":"https://example.com/home","hasPassword":false,
                 "error":false,"fields":[]}
            """.trimIndent()
            session.onPasswordPageMessage(
                tabId, goneJson, "tok", "https", "example.com", -1,
            )
            val saveBox = session.passwordBoxes.value[tabId]
            assertEquals(PasswordBoxKind.SAVE, saveBox?.kind)
            assertEquals("bob", saveBox?.saveUsername)
            session.savePasswordBox(tabId, null)
            assertEquals(
                "bob-pw",
                vault.getLogin("example.com", "bob")?.password,
            )
        }

    @Test
    fun `onboarding then site mode lets this task through and is remembered`() = runBlocking {
        val session = newSession()
        session.startTask("browse a new site")
        val job = launch { session.navigate("https://newsite.example") }
        delay(200)
        assertNotNull(session.pendingOnboarding.value)
        session.resolveOnboarding(null)
        delay(200)
        val pending = session.pendingSiteApproval.value
        assertNotNull(pending)
        assertEquals("newsite.example", pending?.host)
        session.resolveSiteApproval(
            SiteModeChoice(
                mode = SiteMode.BALANCED,
                includeSubdomains = true,
            ),
        )
        withTimeoutOrNull(2000) { job.join() }
        assertTrue(job.isCompleted)
        assertTrue(fakeDriver.loads.contains("https://newsite.example"))
        val again = session.navigate("https://newsite.example/page")
        assertTrue(again.ok)
        assertNull(session.pendingSiteApproval.value)
    }

    @Test
    fun `site profile keeps its own duration`() {
        val session = newSession()
        session.markAgentWebOnboardingDone()
        val day = 24L * 60 * 60 * 1000
        val chosen = session.updateSitePermissionProfile(
            "example.com",
            SiteModeChoice(
                mode = SiteMode.BALANCED,
                includeSubdomains = true,
                durationDays = 90,
            ),
        )
        assertEquals(90, chosen.durationDays)
        assertEquals(90 * day, chosen.expiresAt - chosen.updatedAt)
        val kept = session.updateSitePermissionProfile(
            "example.com",
            SiteModeChoice(
                mode = SiteMode.STRICT,
                includeSubdomains = false,
            ),
        )
        assertEquals(90, kept.durationDays)
        assertEquals(90 * day, kept.expiresAt - kept.updatedAt)
        val fresh = session.updateSitePermissionProfile(
            "other.example",
            SiteModeChoice(
                mode = SiteMode.BALANCED,
                includeSubdomains = true,
            ),
        )
        assertEquals(30, fresh.durationDays)
        assertEquals(30 * day, fresh.expiresAt - fresh.updatedAt)
    }

    @Test
    fun `site approval denied navigates nowhere`() = runBlocking {
        val session = newSession()
        session.startTask("browse")
        session.markAgentWebOnboardingDone()
        val job = launch { session.navigate("https://newsite.example") }
        delay(200)
        assertNotNull(session.pendingSiteApproval.value)
        session.resolveSiteApproval(null)
        withTimeoutOrNull(2000) { job.join() }
        assertTrue(job.isCompleted)
        assertFalse(fakeDriver.loads.contains("https://newsite.example"))
    }

    @Test
    fun `strict once asks every time and block never asks`() =
        runBlocking {
            val session = newSession()
            session.markAgentWebOnboardingDone()
            session.startTask("gate test")
            session.updateSitePermissionProfile(
                "example.com",
                SiteModeChoice(
                    mode = SiteMode.CUSTOM,
                    customLevels = SiteModeTable.levels(
                        SiteMode.STRICT,
                    ) + (SiteAction.DOWNLOAD to
                        PermissionLevel.BLOCK),
                    includeSubdomains = true,
                ),
            )
            repeat(2) {
                val job = async {
                    session.gateSiteAction(
                        "example.com", SiteAction.UPLOAD,
                        "Upload a file", "File: a.txt",
                        "The file is sent to the site.",
                    )
                }
                delay(150)
                assertNotNull(session.pendingSensitiveApproval.value)
                session.resolveSensitiveApproval(true)
                assertTrue(job.await().outcome.isApproved)
            }
            val blocked = session.gateSiteAction(
                "example.com", SiteAction.DOWNLOAD,
                "Download a file", "File: a.txt",
                "The file is saved on this phone.",
            )
            assertFalse(blocked.outcome.isApproved)
            assertNull(session.pendingSensitiveApproval.value)
        }

    @Test
    fun `field rules beat fill mode both ways`() = runBlocking {
        val session = newSession()
        session.markAgentWebOnboardingDone()
        session.startTask("field rule test")
        session.updateSitePermissionProfile(
            "example.com",
            SiteModeChoice(
                mode = SiteMode.CUSTOM,
                customLevels = SiteModeTable.levels(
                    SiteMode.BALANCED,
                ) + (SiteAction.FILL to PermissionLevel.BLOCK),
                includeSubdomains = true,
            ),
        )
        session.saveFieldFillingRule(
            FieldFillingRule(
                "r-allow", "Email",
                FieldRuleAction.ALLOW_ON_APPROVED_SITES,
            ),
        )
        val email = listOf(
            FillApprovalItem(FieldIdentity(label = "Email"), "fill"),
        )
        assertTrue(
            session.requestFillApproval(
                "example.com", "Fill Email", "",
                items = email, formPreApproved = false,
            ).isApproved,
        )
        assertNull(session.pendingSensitiveApproval.value)

        session.saveFieldFillingRule(
            FieldFillingRule(
                "r-ask", "Name",
                FieldRuleAction.ASK_EVERY_TIME,
            ),
        )
        session.updateSitePermissionProfile(
            "example.com",
            SiteModeChoice(
                mode = SiteMode.RELAXED,
                includeSubdomains = true,
            ),
        )
        val job = async {
            session.requestFillApproval(
                "example.com", "Fill Name", "",
                items = listOf(
                    FillApprovalItem(
                        FieldIdentity(label = "Name"), "fill",
                    ),
                ),
                formPreApproved = false,
            )
        }
        delay(150)
        assertNotNull(session.pendingSensitiveApproval.value)
        session.resolveSensitiveApproval(true)
        assertTrue(job.await().isApproved)
    }

    @Test
    fun `script approval times out as not approved`() = runBlocking {
        val session = newSession(approvalTimeoutMs = 200L)
        val outcome = session.requestScriptApproval(
            explanation = "It will read the quote table.",
            verdictClean = true,
            reason = null,
            code = "document.title",
        )
        assertEquals(
            com.example.byokchat.tools.ApprovalOutcome.TimedOut(200L), outcome,
        )
        assertTrue(outcome.resultText()!!.startsWith("Approval timed out:"))
        assertNull(session.pendingScriptApproval.value)
    }

    @Test
    fun `script approval resolves through the ui answer`() = runBlocking {
        val session = newSession()
        session.markAgentWebOnboardingDone()
        var result: com.example.byokchat.tools.ApprovalOutcome? = null
        val job = launch {
            result = session.requestScriptApproval("It will read the quote table.", true, null, "document.title")
        }
        delay(200)
        assertNotNull(session.pendingScriptApproval.value)
        session.resolveScriptApproval(true)
        withTimeoutOrNull(2000) { job.join() }
        assertTrue(job.isCompleted)
        assertEquals(com.example.byokchat.tools.ApprovalOutcome.Approved, result)
    }

    @Test
    fun `script with a password read is blocked before any approval`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val evaluatedBefore = fakeDriver.evaluated.size
        val result = session.runScriptApproved("document.querySelector('input[type=password]').value")
        assertTrue(result.contains("touches a locked password field"))
        assertTrue(result.contains("blocked attempt 1 of 3"))
        assertNull(session.pendingScriptApproval.value)
        assertEquals(evaluatedBefore, fakeDriver.evaluated.size)
    }

    @Test
    fun `new tab switch and close keep one tab alive`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val created = session.newTab("https://example.com")
        assertTrue(created.ok)
        assertEquals(2, session.tabs.value.size)
        val secondId = session.tabs.value.first { it.isAgentActive }.id
        val refused = session.switchTab(session.tabs.value.first { it.mode != TabMode.AI_COLLAB }.id)
        assertFalse(refused.ok)
        val closed = session.closeTab(secondId)
        assertTrue(closed.ok)
        assertEquals(1, session.tabs.value.size)
        val unknown = session.switchTab("nope")
        assertFalse(unknown.ok)
    }

    @Test
    fun `user screenshot captures the visible tab without starting an agent task`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com", agentDriven = false)
        val tabsBefore = session.tabs.value.map { it.id to it.mode }
        val bytes = session.screenshotForUser()
        assertEquals(3, bytes.size)
        assertEquals(tabsBefore, session.tabs.value.map { it.id to it.mode })
        assertNull(session.taskBrief.value)
        assertTrue(session.tabs.value.none { it.mode == TabMode.AI_COLLAB })
        assertEquals("Welcome to the example page.", session.pageTextForUser())
        assertEquals(tabsBefore, session.tabs.value.map { it.id to it.mode })
    }

    @Test
    fun `agent screenshot on a blank tab fails with the real cause`() = runBlocking {
        val session = newSession()
        val boundary = runCatching { session.screenshotForAgent() }.exceptionOrNull()
        assertNotNull(boundary)
        assertTrue(boundary!!.message!!.contains("No AI tab is open"))
        session.newTab(null)
        val error = runCatching { session.screenshotForAgent() }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("blank"))
    }

    @Test
    fun `agent screenshot hidden tab returns virtual visible tab returns pixelcopy`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val hidden = session.screenshotForAgent()
        assertEquals("virtual", hidden.captureMethod)
        assertEquals(1, fakeDriver.screenshotVirtualCalls)
        assertEquals(0, fakeDriver.screenshotCheckedCalls)
        fakeDriver.presentationValue = BrowserPresentation.FULL
        val visible = session.screenshotForAgent()
        assertEquals("pixelcopy", visible.captureMethod)
        assertEquals(1, fakeDriver.screenshotCheckedCalls)
    }

    @Test
    fun `screenshot state line names loading images and sideways scroll only when present`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val clean = session.screenshotForAgent()
        assertFalse(clean.stateLine.contains("still loading"))
        assertFalse(clean.stateLine.contains("sideways"))
        fakeDriver.screenshotLoadingImages = 4
        fakeDriver.screenshotImageRetakes = 2
        fakeDriver.screenshotHorizontalScroll = 37
        val incomplete = session.screenshotForAgent()
        assertTrue(
            incomplete.stateLine.contains(
                "4 image(s) in the viewport were still loading after 2 retakes",
            ),
        )
        assertTrue(
            incomplete.stateLine.contains("scrolled sideways by 37 CSS px"),
        )
    }

    @Test
    fun `repeated screenshot while virtual hosted never takes pixelcopy path`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        assertEquals("virtual", session.screenshotForAgent().captureMethod)
        fakeDriver.presentationValue = BrowserPresentation.VIRTUAL_SCREEN
        val second = session.screenshotForAgent()
        assertEquals("virtual", second.captureMethod)
        assertEquals(392, second.viewportCssWidth)
        assertEquals(708, second.viewportCssHeight)
        val third = session.screenshotForAgent()
        assertEquals("virtual", third.captureMethod)
        assertEquals(second.viewportCssWidth, third.viewportCssWidth)
        assertEquals(second.viewportCssHeight, third.viewportCssHeight)
        assertEquals(3, fakeDriver.screenshotVirtualCalls)
        assertEquals(0, fakeDriver.screenshotCheckedCalls)
    }

    @Test
    fun `page overlays hidden during pixelcopy and restored after`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val seen = mutableListOf<Boolean>()
        fakeDriver.overlayHiddenAtCapture = seen
        fakeDriver.overlayHiddenProbe = { session.pageOverlaysHiddenForScreenshot.value }
        session.screenshotForAgent()
        assertEquals(listOf(false), seen)
        assertFalse(session.pageOverlaysHiddenForScreenshot.value)
        fakeDriver.presentationValue = BrowserPresentation.FULL
        session.screenshotForAgent()
        assertEquals(listOf(false, true), seen)
        assertFalse(session.pageOverlaysHiddenForScreenshot.value)
        fakeDriver.screenshotError = IllegalStateException("PixelCopy failed.")
        runCatching { session.screenshotForAgent() }
        assertEquals(listOf(false, true, true), seen)
        assertFalse(session.pageOverlaysHiddenForScreenshot.value)
        fakeDriver.screenshotError = null
        session.screenshotForUser()
        assertEquals(listOf(false, true, true, true), seen)
        assertFalse(session.pageOverlaysHiddenForScreenshot.value)
    }

    @Test
    fun `pixelcopy failure is honest error without fallback`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        fakeDriver.presentationValue = BrowserPresentation.FULL
        fakeDriver.screenshotError = IllegalStateException(
            "PixelCopy could not capture the visible AI tab after 3 attempts.",
        )
        val error = runCatching { session.screenshotForAgent() }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error!!.message!!.contains("PixelCopy could not capture"))
        assertEquals(0, fakeDriver.screenshotVirtualCalls)
    }

    @Test
    fun `browser reclaim releases virtual screen before attach`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        session.switchTabByUser(session.agentTabId.value!!)
        fakeDriver.virtualHostedValue = true
        assertTrue(session.isViewedWebViewVirtualHosted())
        session.reclaimViewedWebView()
        assertTrue(fakeDriver.virtualReleased)
        assertFalse(session.isViewedWebViewVirtualHosted())
        fakeDriver.virtualReleased = false
        fakeDriver.virtualHostedValue = true
        session.activeWebView()
        assertTrue(fakeDriver.virtualReleased)
    }

    @Test
    fun `virtual screen released when task ends`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        session.screenshotForAgent()
        session.endAgentRun(null, com.example.byokchat.browser.AgentRunEnd.NORMAL)
        assertTrue(fakeDriver.virtualReleased)
    }

    @Test
    fun `agent tab loads with media autoplay allowed so its Play click can play`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(
            DistilledElement(selector = "button:nth-of-type(1)", role = "button", label = "Play", type = "button"),
        )
        val snap = session.navigate("https://example.com/watch")
        assertTrue(snap.ok)
        assertEquals(listOf(true), fakeDriver.mediaAutoplayAtLoad)
        val clicked = session.click(1)
        assertTrue(clicked.ok)
        assertTrue(fakeDriver.autoplayAllowed)
        assertEquals(listOf("button:nth-of-type(1)"), fakeDriver.clicks)
    }

    @Test
    fun `user tab keeps the normal media rule and mode switch applies at once`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val snap = session.navigate("https://example.com", agentDriven = false)
        assertTrue(snap.ok)
        assertEquals(listOf(false), fakeDriver.mediaAutoplayAtLoad)
        assertFalse(fakeDriver.autoplayAllowed)

        val tabId = session.tabs.value.first { it.isActive }.id
        session.setTabMode(tabId, TabMode.AI_COLLAB)
        assertTrue(fakeDriver.autoplayAllowed)
        session.setTabMode(tabId, TabMode.USER)
        assertFalse(fakeDriver.autoplayAllowed)
    }

    @Test
    fun `point tap lands and never changes who drives`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com/watch")
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        val snap = session.clickPoint(500, 250)
        assertTrue(snap.ok)
        assertEquals(listOf(500 to 250), fakeDriver.taps)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        assertEquals("Play", session.tapTargetAt(500, 250).label)
    }

    @Test
    fun `point tap errors name the real cause`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val outside = session.clickPoint(1001, 0)
        assertFalse(outside.ok)
        assertTrue(outside.error!!.contains("0-1000"))
        fakeDriver.tapError = IllegalStateException(
            "No element at that point on the page, so the coordinate tap was not sent.",
        )
        val notShown = session.clickPoint(500, 500)
        assertFalse(notShown.ok)
        assertTrue(notShown.error!!.contains("No element at that point"))
        assertTrue(fakeDriver.taps.isEmpty())
    }

    @Test
    fun `maskUsername shows first letter and domain only`() {
        assertEquals("a***@gmail.com", maskUsername("alice@gmail.com"))
        assertEquals("b***", maskUsername("bob"))
        assertEquals("***", maskUsername(""))
    }

    @Test
    fun `jsString escapes quotes and newlines`() {
        assertEquals("\"a\\\"b\\nc\"", jsString("a\"b\nc"))
        assertEquals("\"plain\"", jsString("plain"))
    }

    @Test
    fun `unquoteJsResult decodes a quoted string and passes other results through`() {
        assertEquals("hello", unquoteJsResult("\"hello\""))
        assertEquals("42", unquoteJsResult("42"))
        assertEquals("null", unquoteJsResult(null))
        assertEquals("null", unquoteJsResult(""))
    }

    @Test
    fun `click waits for settle and reports loaded state and no navigation`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.evaluateResult =
            "\"{\\\"ready\\\":\\\"complete\\\",\\\"quietMs\\\":5000,\\\"w\\\":412,\\\"h\\\":915}\""
        session.startTask("search")
        session.navigate("https://example.com")
        val snap = session.click(1)
        assertTrue(snap.ok)
        assertTrue(
            (snap.note ?: "").contains(
                "effect: click delivered; snapshot changed; " +
                    "no destination-state change observed.",
            ),
        )
        assertTrue(snap.stateLine.startsWith("state: loaded · presentation: offscreen layout · 3 elements in view"))
    }

    @Test
    fun `settle timeout returns still-loading state instead of blocking`() = runBlocking {
        val session = newSession(settleTimeoutMs = 300L)
        approveExample(session)
        fakeDriver.evaluateResult =
            "\"{\\\"ready\\\":\\\"loading\\\",\\\"quietMs\\\":0,\\\"w\\\":0,\\\"h\\\":0}\""
        session.startTask("search")
        val started = System.currentTimeMillis()
        val snap = session.navigate("https://example.com")
        val elapsed = System.currentTimeMillis() - started
        assertTrue("settle must respect its cap, took ${elapsed}ms", elapsed < 5_000)
        assertTrue(snap.ok)
        assertTrue(snap.stateLine.contains("still loading"))
        assertTrue(snap.stateLine.contains("presentation:"))
    }

    private fun probeJson(ready: String, quietMs: Long): String =
        "\"{\\\"ready\\\":\\\"$ready\\\",\\\"quietMs\\\":$quietMs," +
            "\\\"w\\\":412,\\\"h\\\":915}\""

    @Test
    fun `unreadable probe is unknown not settled`() = runBlocking {
        val session = newSession(settleTimeoutMs = 2_000L, settleUnknownMs = 300L)
        approveExample(session)
        fakeDriver.evaluateResult = "null"
        fakeDriver.scanReadyState = "loading"
        session.startTask("search")
        session.navigate("https://example.com")
        val started = System.currentTimeMillis()
        val snap = session.click(1)
        val elapsed = System.currentTimeMillis() - started
        assertTrue("unknown probe must wait its budget, took ${elapsed}ms", elapsed >= 250)
        assertTrue(snap.stateLine.contains("still loading"))
        assertFalse(snap.stateLine.startsWith("state: loaded"))
    }

    @Test
    fun `quiet is measured from the action not before it`() = runBlocking {
        val session = newSession(settleQuietMs = 400L)
        approveExample(session)
        fakeDriver.evaluateResult = probeJson("complete", 5000)
        session.startTask("search")
        session.navigate("https://example.com")
        val started = System.currentTimeMillis()
        val snap = session.click(1)
        val elapsed = System.currentTimeMillis() - started
        assertTrue(snap.ok)
        assertTrue("click must wait the quiet window, took ${elapsed}ms", elapsed >= 350)
    }

    @Test
    fun `fill and scroll wait for late content without url change`() = runBlocking {
        val session = newSession(settleTimeoutMs = 3_000L)
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl())
        var probes = 0
        fakeDriver.probeHook = {
            probes++
            if (probes < 4) {
                probeJson("loading", 0)
            } else {
                if (fakeDriver.pageElements.none { it.label == "Result" }) {
                    fakeDriver.pageElements = fakeDriver.pageElements + DistilledElement(
                        selector = "p:nth-of-type(1)", role = "text",
                        label = "Result", type = "text",
                    )
                }
                probeJson("complete", 5000)
            }
        }
        session.startTask("search")
        fakeDriver.probeHook = { probeJson("complete", 5000) }
        session.navigate("https://example.com")
        probes = 0
        fakeDriver.probeCalls = 0
        fakeDriver.probeHook = {
            probes++
            if (probes < 4) {
                probeJson("loading", 0)
            } else {
                if (fakeDriver.pageElements.none { it.label == "Result" }) {
                    fakeDriver.pageElements = fakeDriver.pageElements + DistilledElement(
                        selector = "p:nth-of-type(1)", role = "text",
                        label = "Result", type = "text",
                    )
                }
                probeJson("complete", 5000)
            }
        }
        val filled = session.fill(1, "hello")
        assertTrue(filled.ok)
        assertTrue(filled.snapshotText.contains("Result"))
        assertTrue(fakeDriver.probeCalls > 1)
        probes = 0
        fakeDriver.probeCalls = 0
        val scrolled = session.scroll("down")
        assertTrue(scrolled.ok)
        assertTrue(fakeDriver.probeCalls > 1)
        assertEquals(listOf("down" to 0), fakeDriver.scrolls)
    }

    @Test
    fun `hung probe and hung scan return with the cause`() = runBlocking {
        val session = newSession(settleTimeoutMs = 600L, settleUnknownMs = 200L)
        approveExample(session)
        fakeDriver.hangProbe = true
        fakeDriver.scanReadyState = "loading"
        session.startTask("search")
        val started = System.currentTimeMillis()
        val snap = session.navigate("https://example.com")
        val elapsed = System.currentTimeMillis() - started
        assertTrue("hung probe must not hang the tool, took ${elapsed}ms", elapsed < 5_000)
        assertTrue(snap.stateLine.contains("still loading"))
        fakeDriver.hangProbe = false
        fakeDriver.hangScan = true
        val scanStarted = System.currentTimeMillis()
        val read = session.readPage()
        val scanElapsed = System.currentTimeMillis() - scanStarted
        assertTrue("hung scan must time out, took ${scanElapsed}ms", scanElapsed < 9_000)
        assertFalse(read.ok)
        assertTrue(read.error!!.contains("did not answer"))
        assertFalse(read.error!!.contains("No AI tab"))
    }

    @Test
    fun `empty snapshot carries its reason`() = runBlocking {
        val session = newSession(settleTimeoutMs = 300L)
        approveExample(session)
        fakeDriver.pageElements = emptyList()
        fakeDriver.scanViewportWidth = 0
        fakeDriver.scanViewportHeight = 0
        fakeDriver.evaluateResult =
            "\"{\\\"ready\\\":\\\"complete\\\",\\\"quietMs\\\":5000,\\\"w\\\":0,\\\"h\\\":0}\""
        session.startTask("look")
        val snap = session.navigate("https://example.com")
        assertFalse(snap.ok)
        assertTrue(snap.error!!.contains("not an empty page"))
        assertTrue(snap.stateLine.contains("state: not ready"))
        assertTrue(snap.stateLine.contains("0 elements in view"))
        assertFalse(snap.stateLine.contains("state: loaded"))
    }

    @Test
    fun `new run restarts a stopped session, same run stays blocked`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("run-1")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.stop()
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertNull(session.taskBrief.value)

        session.beginAgentRun("run-1")
        val refused = session.navigate("https://example.com")
        assertFalse(refused.ok)
        assertTrue(refused.error!!.contains("Do not retry"))
        assertTrue(refused.error!!.contains("new task"))
        assertTrue(refused.stateLine.contains("browsing task stopped"))

        session.beginAgentRun("run-2")
        assertTrue(session.navigate("https://example.com").ok)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
    }

    @Test
    fun `reopen after stop returns to idle`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        session.stop()
        session.reopenAfterStop()
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertNull(session.taskBrief.value)
    }

    @Test
    fun `error snapshot does not borrow the user tab`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.stop()
        val refused = session.readPage()
        assertFalse(refused.ok)
        assertTrue(refused.stateLine.contains("no AI tab open"))
        assertFalse(refused.stateLine.contains("loaded"))
        assertEquals("", refused.url)
    }

    @Test
    fun `switch and close errors name the AI tab scope`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        val badSwitch = session.switchTab("nope")
        assertFalse(badSwitch.ok)
        assertTrue(badSwitch.error!!.contains("No AI tab with id nope"))
        assertTrue(badSwitch.error!!.contains("web_tab action 'list'"))
        val badClose = session.closeTab("nope")
        assertFalse(badClose.ok)
        assertTrue(badClose.error!!.contains("No AI tab with id nope"))
        assertTrue(badClose.error!!.contains("web_tab action 'list'"))
    }

    @Test
    fun `every run end closes the browser task and hands tabs to the user`() = runBlocking {
        for (kind in AgentRunEnd.entries) {
            val session = newSession()
            approveExample(session)
            session.beginAgentRun("run-x")
            session.startTask("browse")
            session.navigate("https://example.com")
            assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
            assertTrue(session.tabs.value.any { it.mode == TabMode.AI_COLLAB })

            session.endAgentRun("run-x", kind)
            assertEquals("kind=$kind", BrowserOwnership.Paused, session.ownership.value)
            assertNull("kind=$kind", session.taskBrief.value)
            assertTrue(
                "kind=$kind chat keeps its AI tab for the next turn",
                session.tabs.value.any { it.mode == TabMode.AI_COLLAB },
            )
        }
    }

    @Test
    fun `run end from another run does not close this task`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("run-a")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.endAgentRun("run-b", AgentRunEnd.NORMAL)
        assertEquals(BrowserOwnership.AgentDriving, session.ownership.value)
        assertTrue(session.taskBrief.value != null)
    }

    @Test
    fun `run end closes task when no exact owner run was recorded`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun(null, "chat-a")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.endAgentRun("main:1", AgentRunEnd.NORMAL)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
        assertNull(session.taskBrief.value)
    }

    @Test
    fun `browser stop notifies the runner with the driving run`() = runBlocking {
        val session = newSession()
        approveExample(session)
        var notified: String? = "unset"
        session.onUserStopBrowser = { notified = it; true }
        session.beginAgentRun("sub:web:123")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.stop()
        delay(100)
        assertEquals("sub:web:123", notified)
        assertEquals(BrowserOwnership.Paused, session.ownership.value)
    }

    @Test
    fun `closing the last AI tab never reads the user tab next to it`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com/private", agentDriven = false)
        session.beginAgentRun("run-1", "chat-a")
        val created = session.newTab("https://example.com")
        assertTrue(created.ok)
        val aiTabId = session.tabs.value.first { it.mode == TabMode.AI_COLLAB }.id
        val closed = session.closeTab(aiTabId)
        assertTrue(closed.ok)
        assertTrue(closed.note!!.contains("last AI tab"))
        assertFalse(closed.url.contains("private"))
        assertFalse(closed.snapshotText.contains("Welcome"))
        assertTrue(session.agentTabs().isEmpty())
        assertEquals("", session.currentUrlNow())
        assertTrue(session.currentRefs().isEmpty())
        val stopped = session.stopLoading()
        assertFalse(stopped.ok)
        assertFalse(stopped.url.contains("private"))
    }

    @Test
    fun `chat keeps its AI tab across turns and other chats get their own`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("run-1", "chat-a")
        session.navigate("https://example.com/page1")
        val tabA = session.tabs.value.first { it.mode == TabMode.AI_COLLAB }.id
        val countAfterTurn1 = session.tabs.value.size
        session.endAgentRun("run-1", AgentRunEnd.NORMAL)

        session.beginAgentRun("run-2", "chat-a")
        val reread = session.readPage()
        assertTrue(reread.ok)
        assertEquals(countAfterTurn1, session.tabs.value.size)
        assertEquals(tabA, session.tabs.value.first { it.isAgentActive }.id)
        assertEquals("https://example.com/page1", reread.url)
        session.endAgentRun("run-2", AgentRunEnd.NORMAL)

        session.beginAgentRun("run-3", "chat-b")
        session.navigate("https://example.com/other")
        assertEquals(1, session.agentTabs().size)
        assertEquals("https://example.com/other", session.agentTabs().first().url)
        assertTrue(session.tabs.value.any { it.id == tabA })
    }

    @Test
    fun `takeover ends with run and next explicit task resumes same agent tab`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("main:1", "chat-a")
        session.navigate("https://example.com/page1")
        val tabA = session.tabs.value.first { it.mode == TabMode.AI_COLLAB }.id
        session.takeOver()
        session.endAgentRun("main:1", AgentRunEnd.NORMAL)
        assertFalse(session.takeoverActiveFlow.value)
        session.beginAgentRun("main:2", "chat-a")
        val resumed = session.navigate("https://example.com/page2")
        assertTrue(resumed.ok)
        assertEquals(tabA, session.tabs.value.first { it.isAgentActive }.id)
    }
    @Test
    fun `user screenshot still works after takeover`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("run-1", "chat-a")
        session.navigate("https://example.com")
        session.switchTabByUser(session.agentTabId.value!!)
        session.takeOver()
        val activeBefore = session.tabs.value.first { it.isActive }.id
        val bytes = session.screenshotForUser()
        assertEquals(3, bytes.size)
        assertEquals(BrowserOwnership.UserDriving, session.ownership.value)
        assertEquals(activeBefore, session.tabs.value.first { it.isActive }.id)
    }

    @Test
    fun `concurrent script approvals queue with their own content`() = runBlocking {
        val session = newSession()
        session.markAgentWebOnboardingDone()
        var first: com.example.byokchat.tools.ApprovalOutcome? = null
        var second: com.example.byokchat.tools.ApprovalOutcome? = null
        val job1 = launch {
            first = session.requestScriptApproval("first", true, null, "document.title")
        }
        delay(150)
        val job2 = launch {
            second = session.requestScriptApproval("second", true, null, "document.body.innerText")
        }
        delay(150)
        assertEquals("document.title", session.pendingScriptApproval.value?.code)
        session.resolveScriptApproval(true)
        delay(200)
        assertEquals(com.example.byokchat.tools.ApprovalOutcome.Approved, first)
        assertNull("second must not inherit the first answer", second)
        assertEquals("document.body.innerText", session.pendingScriptApproval.value?.code)
        session.resolveScriptApproval(false, "Not this one")
        withTimeoutOrNull(2000) { job1.join(); job2.join() }
        assertEquals(
            com.example.byokchat.tools.ApprovalOutcome.Denied("Not this one"), second,
        )
    }

    @Test
    fun `concurrent sensitive approvals queue with their own label`() = runBlocking {
        val session = newSession()
        var first: com.example.byokchat.tools.ApprovalOutcome? = null
        var second: com.example.byokchat.tools.ApprovalOutcome? = null
        val job1 = launch { first = session.requestSensitiveApproval("Pay now") }
        delay(150)
        val job2 = launch { second = session.requestSensitiveApproval("Delete account") }
        delay(150)
        assertEquals("Pay now", session.pendingSensitiveApproval.value?.actionLabel)
        session.resolveSensitiveApproval(true)
        delay(200)
        assertEquals(com.example.byokchat.tools.ApprovalOutcome.Approved, first)
        assertNull(second)
        assertEquals("Delete account", session.pendingSensitiveApproval.value?.actionLabel)
        session.resolveSensitiveApproval(false, denialReason = "Too risky")
        withTimeoutOrNull(2000) { job1.join(); job2.join() }
        assertEquals(
            com.example.byokchat.tools.ApprovalOutcome.Denied("Too risky"), second,
        )
    }

    @Test
    fun `login gate times out instead of hanging and action does not run`() = runBlocking {
        val session = newSession(approvalTimeoutMs = 300L)
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.startTask("sign in")
        session.navigate("https://example.com/login")
        assertNotNull(session.passwordBoxes.value.values.firstOrNull { it.agentWaiting })
        delay(150)
        assertTrue(session.waitingForUser.value?.message?.contains("sign in") == true)
        val started = System.currentTimeMillis()
        val result = session.click(1)
        assertTrue(System.currentTimeMillis() - started < 5_000)
        assertFalse(result.ok)
        assertTrue(result.error!!.contains("waited"))
        assertTrue(fakeDriver.clicks.isEmpty())
        assertNull(session.passwordBoxes.value.values.firstOrNull { it.agentWaiting })
        assertNotNull(session.passwordBoxes.value.values.firstOrNull())
    }

    @Test
    fun `stop during login wait does not unlock the action`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(
            usernameEl(), passwordEl(),
            DistilledElement(selector = "button:nth-of-type(1)", role = "button", label = "Sign in", type = "button"),
        )
        session.beginAgentRun("run-1", "chat-a")
        session.startTask("sign in")
        session.navigate("https://example.com/login")
        var result: BrowserSnapshot? = null
        val job = launch { result = session.click(3) }
        delay(200)
        assertFalse(job.isCompleted)
        session.stop()
        withTimeoutOrNull(2000) { job.join() }
        assertTrue(job.isCompleted)
        assertFalse(result!!.ok)
        assertTrue(fakeDriver.clicks.isEmpty())
    }

    @Test
    fun `js dialogs queue instead of overwriting and time out dismissed`() = runBlocking {
        val session = newSession(approvalTimeoutMs = 250L)
        val answered = mutableListOf<String>()
        session.enqueueJsDialogAsk(
            JsDialogAsk("alert", "first", null, { answered += "first-ok" }, { answered += "first-cancel" }),
        )
        session.enqueueJsDialogAsk(
            JsDialogAsk("confirm", "second", null, { answered += "second-ok" }, { answered += "second-cancel" }),
        )
        assertEquals("first", session.jsDialogAsk.value?.message)
        session.resolveJsDialog(true)
        assertEquals(listOf("first-ok"), answered)
        assertEquals("second", session.jsDialogAsk.value?.message)
        delay(500)
        assertNull(session.jsDialogAsk.value)
        assertEquals(listOf("first-ok", "second-cancel"), answered)
    }

    @Test
    fun `AI tab opened in one chat is readable from another chat`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun("run-1", "chat-a")
        session.startTask("browse")
        session.navigate("https://example.com")
        session.endAgentRun("run-1", AgentRunEnd.NORMAL)
        session.beginAgentRun("run-2", "chat-b")
        val read = session.readPage()
        assertTrue(read.ok)
        assertEquals("https://example.com", read.url)
        assertEquals(1, session.agentTabs().size)
    }

    @Test
    fun `reading with only a private tab returns the boundary and creates nothing`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val tabsBefore = session.tabs.value.size
        val read = session.readPage()
        assertFalse(read.ok)
        assertTrue(read.error!!.contains("private tab"))
        assertTrue(read.error!!.contains("was not read"))
        assertTrue(read.error!!.contains("web_url (action 'current_tab' or 'new_tab')"))
        assertEquals(tabsBefore, session.tabs.value.size)
        assertTrue(session.agentTabs().isEmpty())
        val list = session.listTabs()
        assertTrue(list.includeTabs)
        assertTrue(list.tabs.none { it.mode == TabMode.AI_COLLAB })
        assertFalse(list.snapshotText.contains("example.com"))
    }

    @Test
    fun `navigate creates an AI tab and says so, glance shows title and domain`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val snap = session.navigate("https://example.com")
        assertTrue(snap.ok)
        assertTrue((snap.note ?: "").contains("new AI tab was created"))
        val list = session.listTabs()
        assertTrue(list.includeTabs)
        assertEquals("", list.snapshotText)
        assertTrue(list.tabs.any { it.isAgentActive && it.url.contains("example.com") })
    }

    @Test
    fun `blank AI tab result says blank with next step`() = runBlocking {
        val session = newSession()
        approveExample(session)
        val snap = session.newTab(null)
        assertTrue(snap.ok)
        assertTrue(snap.stateLine.contains("blank"))
        assertTrue((snap.note ?: "").contains("web_url action 'current_tab'"))
    }

    @Test
    fun `read waits for a loading page instead of returning empty ok`() = runBlocking {
        val session = newSession(settleTimeoutMs = 2_000L)
        approveExample(session)
        var probes = 0
        fakeDriver.probeHook = {
            probes++
            probeJson(if (probes < 4) "loading" else "complete", 5000)
        }
        session.startTask("browse")
        session.navigate("https://example.com")
        probes = 0
        val read = session.readPage()
        assertTrue(read.ok)
        assertTrue("read must probe until settled, probes=$probes", probes >= 4)
        assertTrue(read.stateLine.contains("loaded"))
    }

    @Test
    fun `stop result states the page may be incomplete`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.startTask("browse")
        session.navigate("https://example.com")
        val stopped = session.stopLoading()
        assertTrue((stopped.note ?: "").contains("may be incomplete"))
    }

    @Test
    fun `new agent tab becomes viewed but continuing does not yank it back`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com/private", agentDriven = false)
        val userTabId = session.viewedTabId.value
        session.beginAgentRun("main:1", "chat-a")
        session.navigate("https://example.com/agent")
        val agentId = session.agentTabId.value
        assertTrue(agentId != userTabId)
        assertEquals(agentId, session.viewedTabId.value)
        session.switchTabByUser(userTabId!!)
        assertEquals(agentId, session.agentTabId.value)
        session.navigate("https://example.com/agent-2")
        assertEquals(userTabId, session.viewedTabId.value)
        session.switchTab(agentId!!)
        assertEquals(userTabId, session.viewedTabId.value)
        val created = session.newTab("https://example.com/agent-3")
        assertTrue(created.ok)
        assertEquals(session.agentTabId.value, session.viewedTabId.value)
        assertTrue(session.viewedTabId.value != userTabId)
        assertTrue(session.viewedTabId.value != agentId)
    }

    @Test
    fun `find Xem ngay through context and get text blank explains itself`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(
            DistilledElement(
                selector = "a.watch", role = "link", label = "Dragon Ball",
                type = "a", context = "Xem ngay", href = "/watch",
            ),
        )
        session.navigate("https://example.com")
        val found = session.find("Xem ngay")
        assertTrue(found.ok)
        assertTrue(found.snapshotText.contains("Dragon Ball"))
        assertTrue((found.note ?: "").contains("1 actionable"))
        fakeDriver.pageText = ""
        val text = session.getText(null)
        assertTrue(text.snapshotText.contains("no readable text"))
        assertTrue((text.note ?: "").contains("no readable text"))
        assertTrue(text.stateLine.contains("presentation:"))
    }

    @Test
    fun `click delivered without page change is not failure`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        assertTrue(session.click(1).changed)
        val second = session.click(1)
        assertTrue(second.ok)
        assertEquals(BrowserEffect.DELIVERED, second.effect)
        assertFalse(second.changed)
        assertTrue((second.note ?: "").contains("click delivered"))
        assertTrue((second.note ?: "").contains("the page did not change"))
        assertTrue((second.note ?: "").contains("tapped ref 1"))
        val third = session.click(1)
        assertTrue(third.ok)
        assertNull(third.error)
    }

    @Test
    fun `back and forward with no history are unchanged, not errors`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val back = session.back()
        assertTrue(back.ok)
        assertNull(back.error)
        assertFalse(back.changed)
        assertTrue((back.note ?: "").contains("No earlier page in history"))
        val forward = session.forward()
        assertTrue(forward.ok)
        assertNull(forward.error)
        assertTrue((forward.note ?: "").contains("No later page in history"))
    }

    @Test
    fun `click causing media event reports event as success`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        session.click(1)
        fakeDriver.probeValue = ActionProbe(mediaPlaying = false)
        fakeDriver.probeAfterClick = ActionProbe(mediaPlaying = true)
        val clicked = session.click(1)
        assertTrue(clicked.ok)
        assertEquals(BrowserEffect.EVENT, clicked.effect)
        assertTrue((clicked.note ?: "").contains("media playing"))
        assertTrue((clicked.note ?: "").contains("snapshot unchanged"))
    }

    @Test
    fun `scroll reports position and bottom, fill confirms final value`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(
            DistilledElement(
                selector = "input#q", role = "textbox", label = "Search box", type = "text",
            ),
        )
        session.navigate("https://example.com")
        fakeDriver.scrollPositionValue = ScrollPosition(0, 1400, 360, 640, 360, 2040)
        val scrolled = session.scroll("down", 600)
        assertTrue((scrolled.note ?: "").contains("scroll: now at x=0, y=1400"))
        assertTrue((scrolled.note ?: "").contains("bottom reached"))
        fakeDriver.fillTransform = { it.uppercase() }
        val filled = session.fill(1, "lofi")
        assertTrue((filled.note ?: "").contains("typed into ref 1"))
        assertTrue((filled.note ?: "").contains("field now shows \"LOFI\""))
        assertTrue((filled.note ?: "").contains("page changed what was typed"))
    }

    @Test
    fun `zoom uses kept screenshot across scroll and turns`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val noShot = runCatching { session.zoomForAgent(0, 3) }.exceptionOrNull()
        assertTrue((noShot?.message ?: "").contains("web_screenshot first"))
        session.screenshotForAgent()
        assertEquals("zoom", session.zoomForAgent(0, 3).captureMethod)
        session.scroll("down", 600)
        assertEquals("zoom", session.zoomForAgent(0, 3).captureMethod)
        session.endAgentRun("main:1", AgentRunEnd.NORMAL)
        assertEquals("zoom", session.zoomForAgent(0, 3).captureMethod)
    }

    @Test
    fun `screenshot failures never lock later screenshots`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        fakeDriver.presentationValue = BrowserPresentation.FULL
        fakeDriver.screenshotError = IllegalStateException(
            "PixelCopy could not capture the visible AI tab after 3 attempts.",
        )
        repeat(4) {
            assertNotNull(runCatching { session.screenshotForAgent() }.exceptionOrNull())
        }
        session.scroll("down", 600)
        session.navigate("https://example.com/other")
        fakeDriver.screenshotError = null
        fakeDriver.presentationValue = BrowserPresentation.OFFSCREEN_LAYOUT
        assertEquals("virtual", session.screenshotForAgent().captureMethod)
        fakeDriver.presentationValue = BrowserPresentation.FULL
        assertEquals("pixelcopy", session.screenshotForAgent().captureMethod)
    }

    @Test
    fun `another conversation cannot drive while browser task is owned`() = runBlocking {
        val session = newSession()
        approveExample(session)
        assertNull(session.beginAgentRun("main:1", "chat-a"))
        session.navigate("https://example.com")
        val blocked = session.beginAgentRun("sub:web:2", "chat-b")
        assertTrue(blocked!!.contains("The browser is held by Main"))
        session.endAgentRun("main:1", AgentRunEnd.NORMAL)
        assertNull(session.beginAgentRun("sub:web:2", "chat-b"))
    }

    @Test
    fun `unchanged read returns short no change result`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val reread = session.readPage()
        assertTrue(reread.ok)
        assertFalse(reread.changed)
        assertTrue(reread.snapshotText.startsWith("No change since the previous snapshot"))
        assertFalse(reread.includeTabs)
    }

    private fun autoRunStore(timing: AutoRunTiming): InMemoryUserScriptStore =
        InMemoryUserScriptStore(
            listOf(
                ScriptApproval.approvedCopy(
                    UserScript(
                        id = "bag-1",
                        name = "Remove floating bag",
                        description = "Removes the floating bag ad.",
                        code = "document.querySelectorAll(" +
                            "'[id^=\"floating-ad-wrapper-\"]')" +
                            ".forEach(function (el) { el.remove(); });" +
                            " return 'clean';",
                        sites = listOf("example.com"),
                        autoRun = true,
                        autoRunTiming = timing,
                    ),
                    System.currentTimeMillis(),
                ),
            ),
        )

    @Test
    fun `after-load auto-run fires on page finish without any approval`() = runBlocking {
        val session = newSession(
            userScriptStore = autoRunStore(AutoRunTiming.AFTER_LOAD),
        )
        approveExample(session)
        session.navigate("https://example.com")
        val tabId = session.tabs.value.first { it.isAgentActive }.id
        fakeDriver.evaluateResult = "\"run:finished\""
        fakeDriver.evaluated.clear()
        session.onDriverEvent(
            tabId,
            DriverEvent.Finished("https://example.com/", "Example"),
        )
        val deadline = System.currentTimeMillis() + 5_000
        while (fakeDriver.evaluated.none {
                it.contains("floating-ad-wrapper-")
            } && System.currentTimeMillis() < deadline
        ) {
            delay(20)
        }
        assertTrue(
            fakeDriver.evaluated.any { it.contains("floating-ad-wrapper-") },
        )
        assertNull(session.pendingUserScriptApproval.value)
        assertNull(session.pendingScriptApproval.value)
        val fired = fakeDriver.evaluated.count {
            it.contains("floating-ad-wrapper-")
        }
        session.onDriverEvent(
            tabId,
            DriverEvent.Finished("https://example.com/", "Example"),
        )
        delay(200)
        assertEquals(
            fired,
            fakeDriver.evaluated.count { it.contains("floating-ad-wrapper-") },
        )
    }

    @Test
    fun `early auto-run registers document-start variants, never for incognito`() {
        val session = newSession(
            userScriptStore = autoRunStore(AutoRunTiming.EARLY),
        )
        val registrations = session.earlyAutoRunRegistrations(TabMode.USER)
        assertTrue(registrations.isNotEmpty())
        assertTrue(
            registrations.any { it.originRules == setOf("https://example.com") },
        )
        assertTrue(
            registrations.all { it.js.contains("floating-ad-wrapper-") },
        )
        assertTrue(
            session.earlyAutoRunRegistrations(TabMode.INCOGNITO).isEmpty(),
        )
        val afterLoad = newSession(
            userScriptStore = autoRunStore(AutoRunTiming.AFTER_LOAD),
        )
        assertTrue(afterLoad.earlyAutoRunRegistrations(TabMode.USER).isEmpty())
    }

    @Test
    fun `auto-run off by default fires nothing on page finish`() = runBlocking {
        val store = InMemoryUserScriptStore(
            listOf(
                UserScript(
                    id = "bag-1",
                    name = "Remove floating bag",
                    description = "Removes the floating bag ad.",
                    code = "return 'clean';",
                    sites = listOf("example.com"),
                    autoRunTiming = AutoRunTiming.AFTER_LOAD,
                ),
            ),
        )
        val session = newSession(userScriptStore = store)
        approveExample(session)
        session.navigate("https://example.com")
        val tabId = session.tabs.value.first { it.isAgentActive }.id
        fakeDriver.evaluated.clear()
        session.onDriverEvent(
            tabId,
            DriverEvent.Finished("https://example.com/", "Example"),
        )
        delay(200)
        assertTrue(fakeDriver.evaluated.none { it.contains("__tovAutoRunDone") })
        assertTrue(session.earlyAutoRunRegistrations(TabMode.USER).isEmpty())
    }

    @Test
    fun `direct order goes only to the live run on its current tab`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun(
            "sub:web:run-1", "chat-a",
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 3,
        )
        session.navigate("https://example.com")
        val liveTab = session.liveBrowserTask.value!!.tabId
        assertNotNull(liveTab)
        assertEquals("Webby", session.liveBrowserTask.value!!.agentName)
        assertEquals(3, session.liveBrowserTask.value!!.turnNo)

        val otherTab = session.tabs.value.first { it.id != liveTab }.id
        assertNull(
            session.enqueueDirectOrder(
                otherTab, DirectOrderKind.BRIEF, "wrong tab",
            ),
        )
        assertNull(
            session.enqueueDirectOrder(
                liveTab, DirectOrderKind.HAND_BACK, "wrong run",
                expectedRunKey = "sub:web:run-2",
            ),
        )
        val order = session.enqueueDirectOrder(
            liveTab, DirectOrderKind.HAND_BACK, "skip the green button",
            expectedRunKey = "sub:web:run-1",
        )
        assertNotNull(order)
        assertTrue(session.hasDirectOrders("sub:web:run-1"))
        assertFalse(session.hasDirectOrders("sub:web:run-2"))
        assertTrue(session.drainDirectOrders("sub:web:run-2").isEmpty())
        val drained = session.drainDirectOrders("sub:web:run-1")
        assertEquals(1, drained.size)
        assertEquals("skip the green button", drained[0].userText)
        assertTrue(drained[0].delivered)
        assertTrue(session.drainDirectOrders("sub:web:run-1").isEmpty())
        val history = session.finishDirectOrders("sub:web:run-1")
        assertEquals(1, history.size)
        assertTrue(session.finishDirectOrders("sub:web:run-1").isEmpty())
    }

    @Test
    fun `browser preview follows web task until user closes it`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun(
            "sub:web:run-1", "chat-a",
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 3,
        )
        session.navigate("https://example.com")
        val liveTab = session.liveBrowserTask.value!!.tabId
        val working = session.browserPreviewTask.value!!
        assertEquals("chat-a", working.conversationId)
        assertEquals("sub:web:run-1", working.runKey)
        assertEquals("Webby", working.agentName)
        assertEquals(liveTab, working.tabId)
        assertEquals(BrowserPreviewStatus.WORKING, working.status)

        session.setBrowserPreviewAnchor("sub:web:run-1", "message-1")
        session.beginAgentRun(
            "sub:web:run-1", "chat-a",
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 3,
        )
        assertEquals(
            "message-1",
            session.browserPreviewTask.value!!.anchorMessageId,
        )

        session.endAgentRun("main:turn-2", AgentRunEnd.NORMAL)
        assertEquals(
            BrowserPreviewStatus.WORKING,
            session.browserPreviewTask.value!!.status,
        )
        assertNotNull(session.liveBrowserTask.value)

        session.endAgentRun("sub:web:run-1", AgentRunEnd.NORMAL)
        assertNull(session.liveBrowserTask.value)
        val done = session.browserPreviewTask.value!!
        assertEquals(BrowserPreviewStatus.DONE, done.status)
        assertEquals(liveTab, done.tabId)
        assertEquals("message-1", done.anchorMessageId)

        session.closeBrowserPreview("sub:web:run-1")
        assertNull(session.browserPreviewTask.value)
    }

    @Test
    fun `stopping web task leaves stopped browser preview`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun(
            "main:turn-1", "chat-a",
            agentName = "Main", turnId = "turn-1", turnNo = 1,
        )
        session.navigate("https://example.com")
        val liveTab = session.liveBrowserTask.value!!.tabId
        session.stop()
        assertNull(session.liveBrowserTask.value)
        val stopped = session.browserPreviewTask.value!!
        assertEquals(BrowserPreviewStatus.STOPPED, stopped.status)
        assertEquals(liveTab, stopped.tabId)
    }

    @Test
    fun `direct order needs a live task and empty note queues nothing`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.navigate("https://example.com")
        val tabId = session.tabs.value.first { it.isAgentActive }.id
        assertNull(
            session.enqueueDirectOrder(
                tabId, DirectOrderKind.BRIEF, "no live run",
            ),
        )
        session.beginAgentRun(
            "main:turn-9", "chat-a",
            agentName = "Main", turnId = "turn-9", turnNo = 1,
        )
        session.navigate("https://example.com")
        val liveTab = session.liveBrowserTask.value!!.tabId
        assertNull(
            session.enqueueDirectOrder(
                liveTab, DirectOrderKind.HAND_BACK, "   ",
            ),
        )
        assertFalse(session.hasDirectOrders("main:turn-9"))
    }

    @Test
    fun `takeover pause records tab and agent name at takeover`() = runBlocking {
        val session = newSession()
        approveExample(session)
        session.beginAgentRun(
            "sub:web:run-1", "chat-a",
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 2,
        )
        session.navigate("https://example.com")
        val liveTab = session.liveBrowserTask.value!!.tabId
        session.takeOver()
        val pause = session.takeoverPauseFlow.value!!
        assertEquals("sub:web:run-1", pause.runKey)
        assertEquals(liveTab, pause.tabId)
        assertEquals("Webby", pause.agentName)
        val order = session.enqueueDirectOrder(
            pause.tabId, DirectOrderKind.HAND_BACK, "use the other site",
            expectedRunKey = pause.runKey,
        )
        assertNotNull(order)
        session.handBack()
        assertEquals(
            listOf("use the other site"),
            session.drainDirectOrders("sub:web:run-1").map { it.userText },
        )
    }

    private suspend fun liveSession(
        runKey: String = "sub:web:run-1",
        conversationId: String = "chat-a",
    ): Pair<BrowserSession, String> {
        val session = newSession()
        approveExample(session)
        session.conversationTitle = { "A very long session title here" }
        session.beginAgentRun(
            runKey, conversationId,
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 4,
        )
        session.navigate("https://example.com")
        return session to session.liveBrowserTask.value!!.tabId!!
    }

    @Test
    fun `closing live tab asks and No keeps tab and task`() = runBlocking {
        val (session, liveTab) = liveSession()
        session.takeOver()
        val closing = async { session.closeTabByUser(liveTab) }
        delay(100)
        val ask = session.liveTabTakeawayAsk.value
        assertNotNull(ask)
        assertEquals(LiveTabTakeawayKind.CLOSE_TAB, ask!!.kind)
        assertEquals("Webby", ask.agentName)
        assertEquals(4, ask.turnNo)
        assertFalse(closing.isCompleted)
        session.answerLiveTabTakeaway(false)
        closing.await()
        assertTrue(session.tabs.value.any { it.id == liveTab })
        assertNotNull(session.taskBrief.value)
        assertNotNull(session.liveBrowserTask.value)
        assertTrue(session.takeoverActiveFlow.value)
        assertEquals(liveTab, session.activeTabId.value)
    }

    @Test
    fun `closing live tab Yes stops task then closes and new chat can browse`() = runBlocking {
        val (session, liveTab) = liveSession()
        var stoppedRun: String? = null
        session.onUserStopBrowser = { stoppedRun = it; true }
        session.takeOver()
        val closing = async { session.closeTabByUser(liveTab) }
        delay(100)
        assertNotNull(session.liveTabTakeawayAsk.value)
        session.answerLiveTabTakeaway(true)
        closing.await()
        assertEquals("sub:web:run-1", stoppedRun)
        assertTrue(session.tabs.value.none { it.id == liveTab })
        assertNull(session.taskBrief.value)
        assertNull(session.liveBrowserTask.value)
        assertFalse(session.takeoverActiveFlow.value)
        assertNull(
            session.beginAgentRun(
                "main:new", "chat-b",
                agentName = "Main", turnId = "turn-9", turnNo = 1,
            ),
        )
        assertTrue(session.navigate("https://example.com").ok)
    }

    @Test
    fun `changing live tab mode asks and No keeps mode and task`() = runBlocking {
        val (session, liveTab) = liveSession()
        val changing = async { session.setTabMode(liveTab, TabMode.USER) }
        delay(100)
        val ask = session.liveTabTakeawayAsk.value
        assertNotNull(ask)
        assertEquals(LiveTabTakeawayKind.CHANGE_MODE, ask!!.kind)
        session.answerLiveTabTakeaway(false)
        changing.await()
        assertEquals(
            TabMode.AI_COLLAB,
            session.tabs.value.first { it.id == liveTab }.mode,
        )
        assertNotNull(session.liveBrowserTask.value)
    }

    @Test
    fun `changing live tab mode Yes stops task then changes mode`() = runBlocking {
        val (session, liveTab) = liveSession()
        var stoppedRun: String? = null
        session.onUserStopBrowser = { stoppedRun = it; true }
        val changing = async { session.setTabMode(liveTab, TabMode.USER) }
        delay(100)
        session.answerLiveTabTakeaway(true)
        changing.await()
        assertEquals("sub:web:run-1", stoppedRun)
        assertEquals(
            TabMode.USER,
            session.tabs.value.first { it.id == liveTab }.mode,
        )
        assertNull(session.liveBrowserTask.value)
        assertNull(session.taskBrief.value)
    }

    @Test
    fun `closing another tab never asks and never stops task`() = runBlocking {
        val (session, liveTab) = liveSession()
        val other = session.tabs.value.first { it.id != liveTab }
        session.closeTabByUser(other.id)
        assertNull(session.liveTabTakeawayAsk.value)
        assertNotNull(session.liveBrowserTask.value)
        assertEquals(liveTab, session.liveBrowserTask.value!!.tabId)
    }

    @Test
    fun `agent closing its own tab is not a user stop`() = runBlocking {
        val (session, liveTab) = liveSession()
        var stoppedRun: String? = null
        session.onUserStopBrowser = { stoppedRun = it; true }
        session.closeTab(liveTab)
        assertNull(session.liveTabTakeawayAsk.value)
        assertNull(stoppedRun)
        assertNotNull(session.taskBrief.value)
    }

    @Test
    fun `undo reopening closed live tab does not revive stopped task`() = runBlocking {
        val (session, liveTab) = liveSession()
        session.onUserStopBrowser = { true }
        val closing = async { session.closeTabByUser(liveTab) }
        delay(100)
        session.answerLiveTabTakeaway(true)
        closing.await()
        assertNull(session.liveBrowserTask.value)
        session.reopenClosedTab(activate = false)
        assertNull(session.liveBrowserTask.value)
        assertNull(session.taskBrief.value)
        assertNull(session.liveTabTakeawayAsk.value)
    }

    @Test
    fun `new chat meeting held browser gets notice and stop path`() = runBlocking {
        val (session, _) = liveSession()
        session.takeOver()
        val waiting = async {
            session.beginAgentRun(
                "main:new", "chat-b", explicitUserTask = true,
                taskStartedAtMs = System.currentTimeMillis() + 1000,
                agentName = "Main", turnId = "turn-9", turnNo = 1,
            )
        }
        delay(150)
        assertFalse(waiting.isCompleted)
        val notice = session.heldBrowserTaskNotices.value["chat-b"]
        assertNotNull(notice)
        assertTrue(notice!!.canStopBrowserTask)
        assertTrue(notice.message.contains("Webby"))
        assertTrue(notice.message.contains("turn 4"))
        assertTrue(notice.message.contains("A very long session …"))
        session.stop()
        assertNull(withTimeoutOrNull(2000) { waiting.await() })
        assertTrue(session.navigate("https://example.com").ok)
    }

    @Test
    fun `closing live tab during manual login stops the right run`() = runBlocking {
        val session = newSession()
        approveExample(session)
        fakeDriver.pageElements = listOf(usernameEl(), passwordEl())
        session.beginAgentRun(
            "sub:web:run-1", "chat-a",
            agentId = "web", agentName = "Webby",
            turnId = "turn-1", turnNo = 4,
        )
        session.navigate("https://example.com/login")
        val liveTab = session.liveBrowserTask.value!!.tabId!!
        session.beginManualLogin()
        val pause = session.takeoverPauseFlow.value!!
        assertTrue(pause.manualLogin)
        assertEquals(liveTab, pause.tabId)
        assertEquals("Webby", pause.agentName)
        var stoppedRun: String? = null
        session.onUserStopBrowser = { stoppedRun = it; true }
        val closing = async { session.closeTabByUser(liveTab) }
        delay(100)
        assertNotNull(session.liveTabTakeawayAsk.value)
        session.answerLiveTabTakeaway(true)
        closing.await()
        assertEquals("sub:web:run-1", stoppedRun)
        assertTrue(session.tabs.value.none { it.id == liveTab })
        assertNull(session.liveBrowserTask.value)
        assertNull(session.takeoverPauseFlow.value)
    }
}
