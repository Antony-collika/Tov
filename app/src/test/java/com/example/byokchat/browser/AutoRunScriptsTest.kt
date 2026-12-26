package com.example.byokchat.browser

import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Auto-run saved scripts (18/12/2026): default off, per-script
 * opt-in, scope + timing decisions, safety fences, and the
 * in-page wrapper. The real WebView document-start injection is
 * not unit-tested; the decision core and wrapper text are.
 */
class AutoRunScriptsTest {

    private companion object {
        const val NOW = 1_800_000_000_000L
    }

    private val checkpoint: (String, String) -> String? = { code, origin ->
        (ScriptCheckpoint.check(code, origin) as? CheckpointResult.Blocked)?.reason
    }

    private fun UserScript.approved() =
        ScriptApproval.approvedCopy(this, NOW)

    private fun bagScript() = UserScript(
        id = "bag-1",
        name = "Remove floating bag",
        description = "Removes the floating bag ad.",
        code = "var remove = function () {\n" +
            "  document.querySelectorAll('[id^=\"floating-ad-wrapper-\"]')" +
            ".forEach(function (el) { el.remove(); });\n" +
            "};\n" +
            "remove();\n" +
            "new MutationObserver(remove).observe(document.documentElement, " +
            "{ childList: true, subtree: true });\n" +
            "return 'watching';",
        sites = listOf("voz.vn"),
        createdAt = NOW,
    ).approved()

    private fun decisions(
        scripts: List<UserScript>,
        url: String,
        timing: AutoRunTiming? = null,
        allowlist: Set<String> = emptySet(),
    ) = AutoRunScripts.decisions(
        scripts, url, timing, allowlist, checkpoint, NOW,
    )

    // ----------------------------------------------------- default off

    @Test
    fun `auto-run is off by default and timing defaults to early`() {
        val script = bagScript()
        assertFalse(script.autoRun)
        assertEquals(AutoRunTiming.EARLY, script.autoRunTiming)
        assertEquals(AutoRunTiming.EARLY, AutoRunTiming.fromName(null))
        assertEquals(AutoRunTiming.EARLY, AutoRunTiming.fromName("nonsense"))
        assertEquals(
            AutoRunTiming.AFTER_LOAD,
            AutoRunTiming.fromName("AFTER_LOAD"),
        )
        // A script that was never switched on is not a candidate,
        // however well the page matches.
        assertTrue(decisions(listOf(script), "https://voz.vn/thread/1").isEmpty())
    }

    @Test
    fun `scripts saved before auto-run existed decode with it off`() {
        val oldJson = """[{"id":"old-1","name":"Old","description":"Saved earlier.",""" +
            """"code":"return 1;","params":[],"sites":["voz.vn"],"allSites":false,""" +
            """"enabled":true,"createdAt":7,"kind":"intent"}]"""
        val decoded = UserScripts.decode(oldJson).single()
        assertFalse(decoded.autoRun)
        assertEquals(AutoRunTiming.EARLY, decoded.autoRunTiming)
    }

    @Test
    fun `codec round-trips the auto-run choice exactly`() {
        val script = bagScript().copy(
            autoRun = true,
            autoRunTiming = AutoRunTiming.AFTER_LOAD,
        )
        assertEquals(
            listOf(script),
            UserScripts.decode(UserScripts.encode(listOf(script))),
        )
    }

    @Test
    fun `manual create defaults auto-run off and stores the user choice`() {
        val draft = UserScriptDraft(
            name = "Remove floating bag",
            description = "Removes the floating bag ad.",
            code = "return 1;",
            sites = listOf("voz.vn"),
        )
        val (plain, _) = UserScripts.buildManualScript(
            draft, emptyList(), enabled = true, id = "m1", createdAt = 1L,
        )
        assertFalse(plain!!.autoRun)
        val (chosen, _) = UserScripts.buildManualScript(
            draft, emptyList(), enabled = true, id = "m2", createdAt = 1L,
            autoRun = true, autoRunTiming = AutoRunTiming.AFTER_LOAD,
        )
        assertTrue(chosen!!.autoRun)
        assertEquals(AutoRunTiming.AFTER_LOAD, chosen.autoRunTiming)
    }

    @Test
    fun `store switches auto-run per script`() {
        val store = InMemoryUserScriptStore(listOf(bagScript()))
        store.setAutoRun("bag-1", true, AutoRunTiming.AFTER_LOAD)
        val script = store.list().single()
        assertTrue(script.autoRun)
        assertEquals(AutoRunTiming.AFTER_LOAD, script.autoRunTiming)
        store.setAutoRun("bag-1", false, AutoRunTiming.EARLY)
        assertFalse(store.list().single().autoRun)
    }

    // ------------------------------------------------ scope and timing

    @Test
    fun `site scope decides, subdomains only with the tick, lookalikes excluded`() {
        val script = bagScript().copy(
            autoRun = true, includeSubdomains = true,
        ).approved()
        fun runs(url: String) =
            decisions(listOf(script), url).singleOrNull()?.run == true
        assertTrue(runs("https://voz.vn/thread/1"))
        assertTrue(runs("https://www.voz.vn/thread/1"))
        assertTrue(runs("https://m.voz.vn/thread/1"))
        assertFalse(runs("https://example.com/"))
        assertFalse(runs("https://notvoz.vn/"))
        assertFalse(runs("https://voz.vn.evil.example/"))
        assertFalse(runs("about:blank"))
    }

    @Test
    fun `all sites scope runs anywhere real`() {
        val script = bagScript().copy(
            autoRun = true, sites = emptyList(), allSites = true,
        ).approved()
        val decision = decisions(
            listOf(script), "https://anything.example/page",
        ).single()
        assertTrue(decision.run)
        assertNull(decision.skipReason)
        assertTrue(decisions(listOf(script), "about:blank").isEmpty())
    }

    @Test
    fun `timing filter separates early from after load`() {
        val early = bagScript().copy(autoRun = true)
        val afterLoad = bagScript().copy(
            id = "bag-2", autoRun = true,
            autoRunTiming = AutoRunTiming.AFTER_LOAD,
        )
        val url = "https://voz.vn/"
        assertEquals(
            listOf("bag-1"),
            decisions(listOf(early, afterLoad), url, AutoRunTiming.EARLY)
                .map { it.script.id },
        )
        assertEquals(
            listOf("bag-2"),
            decisions(listOf(early, afterLoad), url, AutoRunTiming.AFTER_LOAD)
                .map { it.script.id },
        )
        // No timing filter (in-page navigation): both fire.
        assertEquals(
            listOf("bag-1", "bag-2"),
            decisions(listOf(early, afterLoad), url, null)
                .map { it.script.id },
        )
    }

    @Test
    fun `disabled script never auto-runs`() {
        val script = bagScript().copy(autoRun = true, enabled = false)
        assertTrue(decisions(listOf(script), "https://voz.vn/").isEmpty())
    }

    // -------------------------------------------------------- fences

    @Test
    fun `cloudflare check page is never touched`() {
        val scoped = bagScript().copy(autoRun = true)
        val decision = decisions(
            listOf(scoped),
            "https://voz.vn/cdn-cgi/challenge-platform/h/b/turnstile",
        ).single()
        assertFalse(decision.run)
        assertTrue(decision.skipReason!!.contains("Cloudflare"))
        val allSites = bagScript().copy(
            autoRun = true, sites = emptyList(), allSites = true,
        ).approved()
        val hostDecision = decisions(
            listOf(allSites), "https://challenges.cloudflare.com/cdn-cgi/",
        ).single()
        assertFalse(hostDecision.run)
    }

    @Test
    fun `all-sites script respects the ad-blocking allowlist, named site overrides`() {
        val allSites = bagScript().copy(
            autoRun = true, sites = emptyList(), allSites = true,
        ).approved()
        val skipped = decisions(
            listOf(allSites), "https://voz.vn/",
            allowlist = setOf("voz.vn"),
        ).single()
        assertFalse(skipped.run)
        assertTrue(skipped.skipReason!!.contains("ad blocking is off"))
        // Naming the site and enabling auto-run is the explicit
        // per-script decision; the allowlist does not veto it.
        val named = bagScript().copy(autoRun = true)
        val runs = decisions(
            listOf(named), "https://voz.vn/",
            allowlist = setOf("voz.vn"),
        ).single()
        assertTrue(runs.run)
    }

    @Test
    fun `all-sites script stays off sign-in and payment sites`() {
        val allSites = bagScript().copy(
            autoRun = true, sites = emptyList(), allSites = true,
        ).approved()
        val decision = decisions(
            listOf(allSites), "https://accounts.google.com/signin",
        ).single()
        assertFalse(decision.run)
        assertTrue(decision.skipReason!!.contains("sign-in"))
    }

    @Test
    fun `password field fence blocks auto-run with the specific cause`() {
        val script = bagScript().copy(
            autoRun = true,
            code = "return document.querySelector('input[type=\"password\"]').value;",
        ).approved()
        val decision = decisions(listOf(script), "https://voz.vn/login").single()
        assertFalse(decision.run)
        assertTrue(decision.skipReason!!.contains("password"))
        assertNotNull(AutoRunScripts.eligibilityBlocker(script, checkpoint))
    }

    @Test
    fun `motion required params and motion steps cannot auto-run`() {
        val motion = bagScript().copy(
            autoRun = true, kind = MotionScripts.KIND_MOTION,
        )
        assertTrue(
            AutoRunScripts.blocker(motion)!!.contains("Motion"),
        )
        val needsParams = bagScript().copy(
            autoRun = true,
            params = listOf(UserScriptParam("seconds", "number", required = true)),
        )
        assertTrue(
            AutoRunScripts.blocker(needsParams)!!.contains("seconds"),
        )
        val optionalParams = bagScript().copy(
            autoRun = true,
            params = listOf(UserScriptParam("seconds", "number")),
        )
        assertNull(AutoRunScripts.blocker(optionalParams))
        val motionStep = bagScript().copy(
            autoRun = true,
            code = "await motion(\"Swipe up\", {}); return 1;",
        )
        assertTrue(
            AutoRunScripts.blocker(motionStep)!!.contains("motion(...)"),
        )
        // The bag script itself is eligible.
        assertNull(
            AutoRunScripts.eligibilityBlocker(
                bagScript().copy(autoRun = true), checkpoint,
            ),
        )
    }

    @Test
    fun `approved enabled script simply runs`() {
        val script = bagScript().copy(autoRun = true)
        val decision = decisions(listOf(script), "https://voz.vn/").single()
        assertTrue(decision.run)
        assertNull(decision.skipReason)
    }

    @Test
    fun `unapproved expired and revoked scripts never auto-run`() {
        val url = "https://voz.vn/"
        val unapproved = bagScript().copy(
            autoRun = true, approvedHash = "", approvedAt = 0L,
        )
        assertTrue(decisions(listOf(unapproved), url).isEmpty())
        val expired = ScriptApproval.approvedCopy(
            bagScript().copy(autoRun = true),
            NOW - ScriptApproval.TTL_MS,
        )
        assertTrue(decisions(listOf(expired), url).isEmpty())
        val revoked = ScriptApproval.revokedCopy(
            bagScript().copy(autoRun = true),
        ).copy(enabled = true, autoRun = true)
        assertTrue(decisions(listOf(revoked), url).isEmpty())
        val changed = bagScript().copy(
            autoRun = true, code = "return 2;",
        )
        assertTrue(decisions(listOf(changed), url).isEmpty())
    }

    // ------------------------------------------------- early variants

    @Test
    fun `origin variants cover exact www and subdomains per site`() {
        // No tick: exact + www only, no wildcard variant.
        val exactRules = AutoRunScripts.originVariants(bagScript())
            .map { it.first }
        assertTrue(setOf("https://voz.vn") in exactRules)
        assertTrue(exactRules.none { rules ->
            rules.any { it.contains("*") }
        })
        val variants = AutoRunScripts.originVariants(
            bagScript().copy(includeSubdomains = true),
        )
        val rules = variants.map { it.first }
        assertTrue(setOf("https://voz.vn") in rules)
        assertTrue(setOf("https://www.voz.vn") in rules)
        assertTrue(setOf("http://voz.vn") in rules)
        assertTrue(setOf("https://*.voz.vn", "http://*.voz.vn") in rules)
        // Exact variants checkpoint against their own origin; the
        // wildcard variant is checked strictly.
        assertEquals(
            "https://voz.vn",
            variants.first { it.first == setOf("https://voz.vn") }.second,
        )
        assertEquals(
            "",
            variants.first { "https://*.voz.vn" in it.first }.second,
        )
        val allSites = bagScript().copy(sites = emptyList(), allSites = true)
        assertEquals(
            listOf(setOf("*") to ""),
            AutoRunScripts.originVariants(allSites),
        )
    }

    @Test
    fun `checkpoint blocker is strict for all sites, per site otherwise`() {
        val fetching = bagScript().copy(
            code = "await fetch('https://voz.vn/api'); return 1;",
        )
        // Named site: its own address is a same-site fetch.
        assertNull(AutoRunScripts.checkpointBlocker(fetching, checkpoint))
        // All sites: the origin is unknown ahead of time, so an
        // absolute address cannot be verified.
        val allSites = fetching.copy(sites = emptyList(), allSites = true)
        assertNotNull(AutoRunScripts.checkpointBlocker(allSites, checkpoint))
        // Relative fetch is fine either way.
        val relative = allSites.copy(
            code = "await fetch('/api'); return 1;",
        )
        assertNull(AutoRunScripts.checkpointBlocker(relative, checkpoint))
    }

    // -------------------------------------------------------- wrapper

    @Test
    fun `wrapper re-checks fences in the page and reports with a token`() {
        val script = bagScript().copy(autoRun = true)
        val js = AutoRunScripts.runJs(
            script = script,
            adBlockAllowlist = setOf("example.com"),
            scopeLevel = ScriptScopeLevel.CURRENT_PAGE,
            token = "token-123",
            trigger = "load",
            reportStarted = true,
        )
        assertTrue(js.contains("window.top !== window.self"))
        assertTrue(js.contains("\"voz.vn\""))
        assertTrue(js.contains("__tovAutoRunDone"))
        assertTrue(js.contains("challenges.cloudflare.com"))
        assertTrue(js.contains("tovAutoRun"))
        assertTrue(js.contains("token-123"))
        assertTrue(js.contains("floating-ad-wrapper-"))
        // Script-scope guard installed before the code runs, and
        // observers tracked so Current page can disconnect them.
        assertTrue(js.contains("__tovPendingGuardRunId"))
        assertTrue(js.contains("__tovAutoRunObservers"))
        // Sealed after the synchronous part, so the page's own
        // timers and observers are never claimed as the script's.
        assertTrue(js.contains("guard.sealed = true"))
        assertTrue(js.contains("CURRENT_PAGE"))
        assertTrue(
            js.indexOf("__tovPendingGuardRunId") <
                js.indexOf("floating-ad-wrapper-"),
        )
        // Started is reported for document-start runs only; the
        // session audits direct evaluations from the return word.
        assertTrue(js.contains("report(\"started\""))
        val direct = AutoRunScripts.runJs(
            script, emptySet(), ScriptScopeLevel.CURRENT_TAB,
            "token-123", "page-change", reportStarted = false,
        )
        assertFalse(direct.contains("if (true) report(\"started\""))
        assertTrue(direct.contains("if (false) report(\"started\""))
    }

    @Test
    fun `report parsing accepts only well-formed outcomes`() {
        val report = AutoRunScripts.parseReport(
            """{"token":"t","id":"bag-1","outcome":"done","error":"","trigger":"load"}""",
        )
        assertEquals("bag-1", report!!.scriptId)
        assertEquals("done", report.outcome)
        assertNull(AutoRunScripts.parseReport("not json"))
        assertNull(AutoRunScripts.parseReport("""{"token":"t"}"""))
        assertNull(
            AutoRunScripts.parseReport(
                """{"token":"t","id":"x","outcome":"exploded"}""",
            ),
        )
        assertNull(AutoRunScripts.parseReport(""))
    }

    @Test
    fun `origin of a url keeps scheme host and port`() {
        assertEquals(
            "https://voz.vn",
            AutoRunScripts.originOf("https://voz.vn/thread/1?x=2"),
        )
        assertEquals(
            "http://localhost:8080",
            AutoRunScripts.originOf("http://localhost:8080/page"),
        )
        assertEquals("", AutoRunScripts.originOf("about:blank"))
    }
}
