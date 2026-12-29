package com.example.byokchat.tools

import com.example.byokchat.browser.ActionContext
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
    fun redirectGateDecisions() {
        val now = System.currentTimeMillis()
        fun profile(
            host: String,
            mode: com.example.byokchat.browser.SiteMode,
            subdomains: Boolean = true,
            expiresAt: Long = now + 86_400_000L,
        ) = com.example.byokchat.browser.SitePermissionProfile(
            host = host, mode = mode,
            includeSubdomains = subdomains,
            createdAt = now, updatedAt = now,
            expiresAt = expiresAt,
        )
        fun decide(
            aiTab: Boolean = true,
            agentDriving: Boolean = true,
            current: String = "example.com",
            target: String,
            profiles: List<
                com.example.byokchat.browser.SitePermissionProfile
                > = listOf(
                profile(
                    "example.com",
                    com.example.byokchat.browser.SiteMode.BALANCED,
                ),
            ),
            turnAccess: Boolean = false,
        ) = RedirectGate.decide(
            aiTab, agentDriving, current, target,
            profiles, turnAccess, now,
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
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.BALANCED,
                    ),
                ),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                target = "https://m.other.example/",
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.BALANCED,
                    ),
                ),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ASK,
            decide(
                target = "https://m.other.example/",
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.BALANCED,
                        subdomains = false,
                    ),
                ),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ASK,
            decide(
                target = "https://other.example/",
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.BALANCED,
                        expiresAt = now - 1,
                    ),
                ),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ASK,
            decide(
                target = "https://other.example/",
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.STRICT,
                    ),
                ),
            ),
        )
        assertEquals(
            RedirectGate.Decision.ALLOW,
            decide(
                target = "https://other.example/",
                profiles = listOf(
                    profile(
                        "other.example",
                        com.example.byokchat.browser.SiteMode.STRICT,
                    ),
                ),
                turnAccess = true,
            ),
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
        val gateCalls = mutableListOf<ActionContext>()
        var gateAnswer: ApprovalOutcome = ApprovalOutcome.Approved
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
            host: String,
            scriptName: String,
        ) = ApprovalOutcome.Approved
        override suspend fun requestClickOrSendApproval(
            ctx: ActionContext,
            actionLabel: String,
            detail: String,
        ): ApprovalOutcome {
            gateCalls += ctx
            return gateAnswer
        }
        override suspend fun requestFillApproval(
            host: String,
            actionLabel: String,
            detail: String,
            items: List<com.example.byokchat.browser.FillApprovalItem>,
            formApproval: Boolean,
            formPreApproved: Boolean,
        ): ApprovalOutcome = ApprovalOutcome.Approved
        override suspend fun requestUserScriptApproval(
            draft: UserScriptDraft,
            explanation: String,
            verdictClean: Boolean,
            reason: String?,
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
    fun createScriptAiVerdictNotCleanWarnsAndUserDecides() =
        runBlocking {
            val gateway = FakeGateway()
            val store = InMemoryUserScriptStore()
            val audit = tempAudit()
            val result = WebTools.executeCreateScript(
                gateway, store, audit, { audit.startSession() },
                seekArgs("return document.title;"),
                ScriptInterpreterDeps { _, _ ->
                    "{\"explanation\": \"It reads the title.\", " +
                        "\"clean\": false, " +
                        "\"reason\": \"Beyond the task.\"}"
                },
            )
            assertTrue(result.startsWith("Saved script"))
            assertEquals(1, gateway.userScriptCalls.size)
            assertEquals(1, store.list().size)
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

    private fun labelledGateway(label: String): FakeGateway =
        FakeGateway(
            refs = listOf(
                RefEntry(
                    1,
                    DistilledElement(
                        selector = "button", role = "button",
                        label = label, type = "button",
                    ),
                ),
            ),
        )

    @Test
    fun unknownButtonGoesThroughClickGateOnce() = runBlocking {
        val gateway = labelledGateway("Gases")
        val result = WebTools.executeClick(gateway, 1)
        assertTrue(result.startsWith("ok=true"))
        assertEquals(1, gateway.gateCalls.size)
        assertEquals("Gases", gateway.gateCalls.single().label)
        assertEquals(listOf(1), gateway.clickCalls)
    }

    @Test
    fun checkoutAndPayGoThroughGateAndDenialStopsClick() =
        runBlocking {
            for (label in listOf("Checkout", "Pay now")) {
                val gateway = labelledGateway(label)
                gateway.gateAnswer = ApprovalOutcome.Denied()
                val result = WebTools.executeClick(gateway, 1)
                assertEquals("User denied.", result)
                assertEquals(1, gateway.gateCalls.size)
                assertTrue(gateway.clickCalls.isEmpty())
            }
        }
}
