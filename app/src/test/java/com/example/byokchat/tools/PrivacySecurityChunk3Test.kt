package com.example.byokchat.tools

import com.example.byokchat.browser.ActionClass
import com.example.byokchat.browser.ActionContext
import com.example.byokchat.browser.CheckerDecision
import com.example.byokchat.browser.GrayActionChecker
import com.example.byokchat.browser.GrayActionClassifier
import com.example.byokchat.browser.InMemoryUserScriptStore
import com.example.byokchat.browser.RedirectGate
import com.example.byokchat.browser.UserScriptApprovalDecision
import com.example.byokchat.browser.UserScriptApprovalOutcome
import com.example.byokchat.browser.UserScriptDraft
import com.example.byokchat.browser.UserScripts
import com.example.byokchat.browser.WebConventionTable
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PrivacySecurityChunk3Test {

    private fun assertBlocked(code: String, origin: String = "https://example.com") {
        val result = ScriptCheckpoint.check(code, origin)
        assertTrue("expected Blocked for: $code", result is CheckpointResult.Blocked)
    }

    private fun assertAllowed(code: String, origin: String = "https://example.com") {
        assertEquals(
            "expected Allowed for: $code",
            CheckpointResult.Allowed,
            ScriptCheckpoint.check(code, origin),
        )
    }

    @Test
    fun checkpointBlocksClipboard() {
        assertBlocked("await navigator.clipboard.readText()")
        assertBlocked("navigator.clipboard.writeText(document.title)")
        assertBlocked("navigator.clipboard.read()")
        assertBlocked("document.execCommand('copy')")
        assertBlocked("document.execCommand('paste')")
        assertBlocked("var c = 'copy'; document.execCommand(c)")
        assertBlocked("new ClipboardItem({'text/plain': blob})")
        assertAllowed("document.execCommand('bold')")
    }

    @Test
    fun checkpointBlocksSensitiveClick() {
        assertBlocked(
            "document.querySelector('button[type=submit]').click()",
        )
        assertBlocked(
            "var b = [...document.querySelectorAll('button')]" +
                ".find(x => x.textContent.includes('Pay now')); b.click()",
        )
        assertBlocked(
            "document.getElementById('send-message').click()",
        )
        assertBlocked(
            "document.querySelector('.checkout-btn').click()",
        )
        assertAllowed("document.querySelector('video').click()")
        assertAllowed(
            "document.querySelector('.play-button').click()",
        )
    }

    @Test
    fun checkpointBlocksIndirectAccess() {
        assertBlocked("Function('return 1')()")
        assertBlocked("window.eval('1')")
        assertBlocked("(0, eval)('1')")
        assertBlocked("setTimeout('run()', 100)")
        assertBlocked("x.constructor.constructor('return 1')()")
        assertBlocked("String.fromCharCode(102, 101, 116, 99, 104)")
        assertBlocked("Reflect.get(window, 'fetch')('/x')")
        assertBlocked("window[name]('/api')")
        assertBlocked("window['fet' + 'ch']('/api')")
        assertBlocked("navigator[method]()")
        assertBlocked("globalThis[apiName]()")
        assertBlocked("window['fetch']('/api')")
        assertBlocked("navigator['clipboard'].readText()")
        assertBlocked("window['XMLHttpRequest']")
        assertBlocked("var n = 'fet' + 'ch'; window[n]('/api')")
        assertBlocked("var n = 'clip' + 'board';")
        assertBlocked("var n = 'send' + 'Beacon';")
        assertBlocked("var f = fetch; f('/api')")
        assertBlocked("var f = window.fetch;")
        assertBlocked("const { fetch } = window;")
        assertBlocked("var b = navigator.sendBeacon;")
        assertAllowed("fetch('/api/quote')")
        assertAllowed("window['__tovMotionQueue']")
        assertAllowed("setTimeout(function () { return 1; }, 100)")
        assertAllowed("var label = 'Show ' + 'more';")
    }

    @Test
    fun subdomainScopeNeedsTheTick() {
        val exact = com.example.byokchat.browser.UserScript(
            id = "1", name = "S", description = "d", code = "return 1;",
            sites = listOf("youtube.com"),
        )
        assertTrue(UserScripts.matchesScope(exact, "https://youtube.com/"))
        assertTrue(UserScripts.matchesScope(exact, "https://www.youtube.com/"))
        assertFalse(UserScripts.matchesScope(exact, "https://m.youtube.com/"))
        assertFalse(
            UserScripts.matchesScope(exact, "https://music.youtube.com/"),
        )
        val ticked = exact.copy(includeSubdomains = true)
        assertTrue(UserScripts.matchesScope(ticked, "https://m.youtube.com/"))
        assertFalse(
            UserScripts.matchesScope(ticked, "https://notyoutube.com/"),
        )
        assertFalse(
            UserScripts.matchesScope(
                ticked, "https://youtube.com.evil.example/",
            ),
        )
        val named = exact.copy(sites = listOf("music.youtube.com"))
        assertTrue(
            UserScripts.matchesScope(named, "https://music.youtube.com/"),
        )
        assertFalse(UserScripts.matchesScope(named, "https://youtube.com/"))
        assertTrue(
            UserScripts.matchesScope(
                named, "https://www.music.youtube.com/",
            ),
        )
    }

    @Test
    fun subdomainTickSurvivesCodecAndLegacyKeepsApproval() {
        val exact = com.example.byokchat.browser.UserScript(
            id = "1", name = "S", description = "d", code = "return 1;",
            sites = listOf("youtube.com"), includeSubdomains = false,
        )
        val roundTrip = UserScripts.decode(UserScripts.encode(listOf(exact)))
        assertEquals(false, roundTrip.single().includeSubdomains)
        val ticked = exact.copy(includeSubdomains = true)
        assertEquals(
            true,
            UserScripts.decode(UserScripts.encode(listOf(ticked)))
                .single().includeSubdomains,
        )
        val legacy = """
            [{"id":"1","name":"S","description":"d","code":"return 1;",
              "sites":["youtube.com"],"allSites":false}]
        """.trimIndent()
        assertEquals(
            true,
            UserScripts.decode(legacy).single().includeSubdomains,
        )
    }

    private fun classify(ctx: ActionContext): ActionClass =
        GrayActionClassifier.classify(ctx).kind

    @Test
    fun conventionTableFieldKinds() {
        assertEquals(
            "password",
            WebConventionTable.fieldKind("password", ""),
        )
        assertEquals(
            "otp",
            WebConventionTable.fieldKind("text", "one-time-code"),
        )
        assertEquals(
            "payment",
            WebConventionTable.fieldKind("text", "cc-number"),
        )
        assertEquals(
            "personal",
            WebConventionTable.fieldKind("email", ""),
        )
        assertEquals(
            "personal",
            WebConventionTable.fieldKind("tel", ""),
        )
        assertEquals(
            "ordinary",
            WebConventionTable.fieldKind("search", ""),
        )
        assertEquals(
            "ordinary",
            WebConventionTable.fieldKind("text", ""),
        )
    }

    @Test
    fun threeGroupsOrdinarySendSensitive() {
        for (label in listOf(
            "Search", "Next", "Continue", "Save", "Cancel", "Back",
            "Play", "Show more",
        )) {
            assertEquals(
                label, ActionClass.ORDINARY,
                classify(
                    ActionContext(
                        host = "example.com", label = label,
                        role = "button", type = "button",
                    ),
                ),
            )
        }
        for (label in listOf("Send", "Submit", "Publish", "Post")) {
            assertEquals(
                label, ActionClass.SEND_SUBMIT,
                classify(
                    ActionContext(
                        host = "example.com", label = label,
                        role = "button", type = "submit", inForm = true,
                    ),
                ),
            )
        }
        for (label in listOf(
            "Pay", "Checkout", "Place order", "Buy now", "Transfer",
            "Delete", "Remove account", "Confirm payment",
        )) {
            assertEquals(
                label, ActionClass.SENSITIVE,
                classify(
                    ActionContext(
                        host = "example.com", label = label,
                        role = "button", type = "button",
                    ),
                ),
            )
        }
        assertEquals(
            ActionClass.SENSITIVE,
            classify(
                ActionContext(
                    host = "shop.example", label = "Continue",
                    role = "button", type = "submit", inForm = true,
                    formAction = "shop.example/checkout/confirm",
                ),
            ),
        )
        assertEquals(
            ActionClass.SENSITIVE,
            classify(
                ActionContext(
                    host = "shop.example", label = "Continue",
                    role = "button", type = "submit", inForm = true,
                    sameFormFieldKinds = setOf("payment", "ordinary"),
                ),
            ),
        )
        assertEquals(
            ActionClass.SENSITIVE,
            classify(
                ActionContext(
                    host = "shop.example", label = "Confirm",
                    role = "button", type = "submit", inForm = true,
                    nearbyAmount = "$49.00",
                ),
            ),
        )
    }

    @Test
    fun threeGroupsGray() {
        assertEquals(
            ActionClass.GRAY,
            classify(
                ActionContext(
                    host = "example.com", label = "Frobnicate",
                    role = "button", type = "button",
                ),
            ),
        )
        assertEquals(
            ActionClass.GRAY,
            classify(
                ActionContext(
                    host = "example.com", label = "",
                    role = "button", type = "submit", inForm = true,
                ),
            ),
        )
        assertEquals(
            ActionClass.GRAY,
            classify(
                ActionContext(
                    host = "example.com", label = "Absenden",
                    role = "button", type = "submit", inForm = true,
                ),
            ),
        )
        assertEquals(
            ActionClass.GRAY,
            classify(
                ActionContext(
                    host = "shop.example", label = "Save",
                    role = "button", type = "button",
                    formAction = "shop.example/checkout",
                ),
            ),
        )
        assertEquals(
            ActionClass.ORDINARY,
            classify(
                ActionContext(
                    host = "example.com", label = "Frobnicate",
                    role = "link", type = "a",
                ),
            ),
        )
        assertEquals(
            ActionClass.SEND_SUBMIT,
            classify(
                ActionContext(host = "example.com", action = "enter"),
            ),
        )
        assertEquals(
            ActionClass.GRAY,
            classify(
                ActionContext(
                    host = "shop.example", action = "enter",
                    sameFormFieldKinds = setOf("payment"),
                ),
            ),
        )
        assertEquals(
            ActionClass.SENSITIVE,
            classify(
                ActionContext(
                    host = "shop.example", action = "enter",
                    sameFormFieldKinds = setOf("payment"),
                    nearbyAmount = "$49.00",
                ),
            ),
        )
    }

    private fun grayCtx() = ActionContext(
        host = "example.com", label = "Frobnicate",
        role = "button", type = "submit", inForm = true,
        formAction = "example.com/do-thing",
        sameFormFieldKinds = setOf("ordinary"),
    )

    @Test
    fun checkerParsesVerdictsAndFailsClosed() = runBlocking {
        val ctx = grayCtx()
        val classification = GrayActionClassifier.classify(ctx)
        assertEquals(ActionClass.GRAY, classification.kind)

        val ordinary = GrayActionChecker.check(ctx, classification, callModel = { _, _ ->
            """{"decision": "ordinary", "reason": "Shows more."}"""
        })
        assertEquals(CheckerDecision.ORDINARY, ordinary.decision)
        val ask = GrayActionChecker.check(ctx, classification, callModel = { _, _ ->
            """{"decision": "ask", "reason": "Sends data."}"""
        })
        assertEquals(CheckerDecision.ASK, ask.decision)
        val block = GrayActionChecker.check(ctx, classification, callModel = { _, _ ->
            """{"decision": "block", "reason": "Deletes data."}"""
        })
        assertEquals(CheckerDecision.BLOCK, block.decision)

        val error = GrayActionChecker.check(ctx, classification, callModel = { _, _ ->
            throw IllegalStateException("provider down")
        })
        assertEquals(CheckerDecision.ASK, error.decision)
        val unclear = GrayActionChecker.check(ctx, classification, callModel = { _, _ ->
            "I think it is fine"
        })
        assertEquals(CheckerDecision.ASK, unclear.decision)
        val timeout = GrayActionChecker.check(
            ctx, classification,
            callModel = { _, _ ->
                kotlinx.coroutines.delay(5_000)
                """{"decision": "ordinary", "reason": "late"}"""
            },
            timeoutMs = 50,
        )
        assertEquals(CheckerDecision.ASK, timeout.decision)

        val summary = GrayActionChecker.summary(ctx, classification)
        assertTrue(summary.contains("example.com"))
        assertTrue(summary.contains("Frobnicate"))
        assertFalse(summary.contains("password"))
        assertFalse(summary.contains("cookie"))
    }

    @Test
    fun redirectGateDecisions() {
        fun decide(
            aiTab: Boolean = true,
            agentDriving: Boolean = true,
            current: String = "example.com",
            target: String,
            approved: Set<String> = setOf("example.com", "www.example.com"),
            subdomains: Set<String> = emptySet(),
            once: Set<String> = emptySet(),
        ) = RedirectGate.decide(
            aiTab, agentDriving, current, target,
            approved, subdomains, once,
        )

        assertEquals(
            RedirectGate.Decision.ASK,
            decide(target = "https://other.example/page"),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(aiTab = false, target = "https://other.example/"),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                agentDriving = false,
                target = "https://other.example/",
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(target = "https://www.example.com/next"),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                target = "https://other.example/",
                approved = setOf("other.example"),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                target = "https://other.example/",
                once = setOf("other.example"),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                target = "https://m.other.example/",
                approved = setOf("other.example"),
                subdomains = setOf("other.example"),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(target = "https://accounts.example.com/login"),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(target = "about:blank"),
        )
    }

    private class FakeGateway(
        var refs: List<RefEntry> = emptyList(),
        var url: String = "https://example.com",
    ) : BrowserSessionGateway {
        val clickCalls = mutableListOf<Int>()
        val sensitiveCalls = mutableListOf<String>()
        val sendApprovalCalls = mutableListOf<Pair<String, String>>()
        var sensitiveAnswer: ApprovalOutcome = ApprovalOutcome.Approved
        var sendAnswer: ApprovalOutcome = ApprovalOutcome.Approved
        var sendGrant: Boolean = false
        var checkerSwitch: Boolean = true
        val userScriptCalls = mutableListOf<UserScriptDraft>()
        var userScriptDecision: UserScriptApprovalOutcome =
            UserScriptApprovalOutcome.Approved(
                UserScriptApprovalDecision(
                    sites = listOf("youtube.com"), allSites = false,
                ),
            )

        private fun snap() = Snapshot(
            ok = true, url = url, title = "Example",
            text = "- button \"Done\" [ref=1]",
        )

        override suspend fun navigate(url: String) = snap()
        override suspend fun readPage() = snap()
        override suspend fun find(query: String) = snap()
        override suspend fun getText(ref: Int?) = ""
        override suspend fun click(ref: Int): Snapshot {
            clickCalls += ref
            return snap()
        }
        override suspend fun fill(ref: Int, text: String) = snap()
        override suspend fun select(ref: Int, values: List<String>) = snap()
        override suspend fun scroll(direction: String, amount: Int?) = snap()
        override suspend fun key(keys: String) = snap()
        override suspend fun wait(seconds: Int) = snap()
        override suspend fun screenshot() =
            ScreenshotCapture(byteArrayOf(1), 360, 640, 0)
        override suspend fun newTab(url: String?) = snap()
        override suspend fun listTabs() = snap()
        override suspend fun switchTab(id: String) = snap()
        override suspend fun closeTab(id: String) = snap()
        override suspend fun runScriptApproved(
            code: String,
            continuationSites: List<String>,
            continuationAllSites: Boolean,
            continuationIncludeSubdomains: Boolean,
        savedScriptId: String?,
        ) = "42"
        override fun currentUrl() = url
        override fun currentTitle() = "Example"
        override fun currentRefs() = refs
        override fun auditSessionId() = "test-session"
        override suspend fun requestScriptApproval(
            explanation: String,
            verdictClean: Boolean,
            reason: String?,
            code: String,
        ) = ApprovalOutcome.Approved
        override suspend fun requestSensitiveApproval(
            actionLabel: String,
            detail: String,
        ): ApprovalOutcome {
            sensitiveCalls += actionLabel
            return sensitiveAnswer
        }
        override suspend fun requestSendApproval(
            host: String,
            actionLabel: String,
            detail: String,
        ): ApprovalOutcome {
            sendApprovalCalls += host to actionLabel
            return sendAnswer
        }
        override fun hasSendGrant(host: String) = sendGrant
        override fun actionCheckerEnabled() = checkerSwitch
        override suspend fun requestUserScriptApproval(
            draft: UserScriptDraft,
            explanation: String,
            verdictClean: Boolean,
        ): UserScriptApprovalOutcome {
            userScriptCalls += draft
            return userScriptDecision
        }
    }

    private fun tempAudit(): BrowserAuditLog {
        val dir = Files.createTempDirectory("chunk3-test").toFile()
        dir.deleteOnExit()
        return BrowserAuditLog(dir)
    }

    private fun args(text: String): JsonObject =
        Json.parseToJsonElement(text) as JsonObject

    private fun seekArgs(code: String): JsonObject = args(
        """
        {"name": "YouTube seek",
         "description": "Seek the YouTube video.",
         "code": ${Json.encodeToString(
            kotlinx.serialization.json.JsonPrimitive.serializer(),
            kotlinx.serialization.json.JsonPrimitive(code),
        )},
         "sites": ["youtube.com"]}
        """.trimIndent(),
    )

    @Test
    fun createScriptStaticBlockedNeverAsksOrSaves() = runBlocking {
        val gateway = FakeGateway()
        val store = InMemoryUserScriptStore()
        val audit = tempAudit()
        var modelCalled = false
        val result = WebTools.executeCreateScript(
            gateway, store, audit, { audit.startSession() },
            seekArgs("await navigator.clipboard.readText(); return 1;"),
            ScriptInterpreterDeps { _, _ ->
                modelCalled = true
                """{"explanation": "x", "clean": true, "reason": null}"""
            },
        )
        assertTrue(result.startsWith("System denied."))
        assertTrue(result.contains("clipboard"))
        assertFalse(modelCalled)
        assertTrue(gateway.userScriptCalls.isEmpty())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun createScriptAiVerdictNotCleanNeverAsksOrSaves() = runBlocking {
        val gateway = FakeGateway()
        val store = InMemoryUserScriptStore()
        val audit = tempAudit()
        val result = WebTools.executeCreateScript(
            gateway, store, audit, { audit.startSession() },
            seekArgs("return document.title;"),
            ScriptInterpreterDeps { _, _ ->
                """{"explanation": "It reads the title.", "clean": false, "reason": "Beyond the task."}"""
            },
        )
        assertTrue(result.startsWith("System denied."))
        assertTrue(result.contains("Beyond the task."))
        assertTrue(gateway.userScriptCalls.isEmpty())
        assertTrue(store.list().isEmpty())

        val unverified = WebTools.executeCreateScript(
            gateway, store, audit, { audit.startSession() },
            seekArgs("return document.title;"),
            interpreter = null,
        )
        assertTrue(unverified.startsWith("System denied."))
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun createScriptCleanVerdictAsksThenSavesWithTick() = runBlocking {
        val gateway = FakeGateway()
        gateway.userScriptDecision = UserScriptApprovalOutcome.Approved(
            UserScriptApprovalDecision(
                sites = listOf("youtube.com"), allSites = false,
                includeSubdomains = true,
            ),
        )
        val store = InMemoryUserScriptStore()
        val audit = tempAudit()
        val result = WebTools.executeCreateScript(
            gateway, store, audit, { audit.startSession() },
            seekArgs("return document.title;"),
            ScriptInterpreterDeps { _, _ ->
                """{"explanation": "It reads the title.", "clean": true, "reason": null}"""
            },
        )
        assertTrue(result.startsWith("Saved script"))
        assertEquals(1, gateway.userScriptCalls.size)
        assertTrue(store.list().single().includeSubdomains)
    }

    private fun grayGateway(): FakeGateway = FakeGateway(
        refs = listOf(
            RefEntry(
                1,
                DistilledElement(
                    selector = "button", role = "button",
                    label = "Frobnicate", type = "submit",
                    formAction = "example.com/do-thing",
                    formKey = "form",
                ),
            ),
        ),
    )

    private fun checkerDeps(
        audit: BrowserAuditLog,
        answer: String,
    ) = ActionCheckerDeps(
        ScriptInterpreterDeps { _, _ -> answer },
        audit,
        { audit.startSession() },
    )

    @Test
    fun grayClickCheckerOrdinaryStillNeedsSendGrant() = runBlocking {
        val audit = tempAudit()
        val gateway = grayGateway()
        val result = WebTools.executeClick(
            gateway, 1,
            checker = checkerDeps(
                audit,
                """{"decision": "ordinary", "reason": "Harmless."}""",
            ),
        )
        assertTrue(result.startsWith("ok=true"))
        assertEquals(1, gateway.sendApprovalCalls.size)
        assertTrue(gateway.sensitiveCalls.isEmpty())
        assertEquals(listOf(1), gateway.clickCalls)

        val granted = grayGateway().apply { sendGrant = true }
        WebTools.executeClick(
            granted, 1,
            checker = checkerDeps(
                audit,
                """{"decision": "ordinary", "reason": "Harmless."}""",
            ),
        )
        assertTrue(granted.sendApprovalCalls.isEmpty())
        assertTrue(granted.sensitiveCalls.isEmpty())
        assertEquals(listOf(1), granted.clickCalls)
    }

    @Test
    fun grayClickCheckerAskBlockAndSwitchOff() = runBlocking {
        val audit = tempAudit()
        val askGateway = grayGateway().apply {
            sensitiveAnswer = ApprovalOutcome.Denied()
        }
        val asked = WebTools.executeClick(
            askGateway, 1,
            checker = checkerDeps(
                audit,
                """{"decision": "ask", "reason": "Sends data."}""",
            ),
        )
        assertEquals("User denied.", asked)
        assertEquals(1, askGateway.sensitiveCalls.size)
        assertTrue(askGateway.clickCalls.isEmpty())

        val blockGateway = grayGateway()
        val blocked = WebTools.executeClick(
            blockGateway, 1,
            checker = checkerDeps(
                audit,
                """{"decision": "block", "reason": "Deletes data."}""",
            ),
        )
        assertTrue(blocked.startsWith("System denied."))
        assertTrue(blockGateway.sensitiveCalls.isEmpty())
        assertTrue(blockGateway.clickCalls.isEmpty())

        val errorGateway = grayGateway().apply {
            sensitiveAnswer = ApprovalOutcome.Denied()
        }
        val errored = WebTools.executeClick(
            errorGateway, 1,
            checker = ActionCheckerDeps(
                ScriptInterpreterDeps { _, _ ->
                    throw IllegalStateException("provider down")
                },
                audit,
                { audit.startSession() },
            ),
        )
        assertEquals("User denied.", errored)
        assertEquals(1, errorGateway.sensitiveCalls.size)

        val offGateway = grayGateway().apply {
            checkerSwitch = false
            sensitiveAnswer = ApprovalOutcome.Denied()
        }
        var modelCalled = false
        val off = WebTools.executeClick(
            offGateway, 1,
            checker = ActionCheckerDeps(
                ScriptInterpreterDeps { _, _ ->
                    modelCalled = true
                    """{"decision": "ordinary", "reason": "x"}"""
                },
                audit,
                { audit.startSession() },
            ),
        )
        assertEquals("User denied.", off)
        assertFalse(modelCalled)
        assertEquals(1, offGateway.sensitiveCalls.size)
    }
}
