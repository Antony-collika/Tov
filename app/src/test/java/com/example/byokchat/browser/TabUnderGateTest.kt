package com.example.byokchat.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tab-under gate: one tap, one outside action; plus its log. */
class TabUnderGateTest {

    private val t0 = 1_700_000_000_000L

    private fun popup(
        at: Long = t0,
        gesture: Boolean = true,
        gestureAt: Long? = t0,
        origin: GestureOrigin = GestureOrigin.USER,
        alwaysAllowed: Boolean = false,
        blockedBySettings: Boolean = false,
        targetUrl: String = "",
    ) = TabUnderAttempt(
        kind = TabUnderActionKind.POPUP,
        sourceHost = "news.example.com",
        targetUrl = targetUrl,
        targetHost = AddressInput.hostOf(targetUrl),
        hasGesture = gesture,
        origin = origin,
        gestureAtMs = gestureAt,
        popupAlwaysAllowed = alwaysAllowed,
        popupBlockedBySettings = blockedBySettings,
        nowMs = at,
    )

    private fun mainNav(
        url: String,
        at: Long = t0,
        gesture: Boolean = true,
        gestureAt: Long? = t0,
        redirect: Boolean = false,
        sourceHost: String = "news.example.com",
        method: String = "GET",
        origin: GestureOrigin = GestureOrigin.USER,
    ) = TabUnderAttempt(
        kind = TabUnderActionKind.MAIN_NAVIGATION,
        sourceHost = sourceHost,
        targetUrl = url,
        targetHost = AddressInput.hostOf(url),
        hasGesture = gesture,
        isRedirect = redirect,
        method = method,
        origin = origin,
        gestureAtMs = gestureAt,
        nowMs = at,
    )

    private fun external(
        url: String,
        at: Long = t0,
        gesture: Boolean = true,
        gestureAt: Long? = t0,
        origin: GestureOrigin = GestureOrigin.USER,
        mainFrame: Boolean = true,
    ) = TabUnderAttempt(
        kind = TabUnderActionKind.EXTERNAL,
        sourceHost = "news.example.com",
        targetUrl = url,
        targetHost = TabUnderPolicy.externalHostOf(url),
        hasGesture = gesture,
        isMainFrame = mainFrame,
        origin = origin,
        gestureAtMs = gestureAt,
        nowMs = at,
    )

    // ------------------------------------------------ popup first

    @Test
    fun `popup then source host change is held`() {
        val gate = TabUnderGate()
        val first = gate.evaluate(popup(), enabled = true)
        assertEquals(TabUnderDecision.ALLOW, first.decision)
        assertTrue(first.spentRight)
        // The classic tab-under: source tab diverted after the
        // intended pop-up, with or without a gesture flag.
        val diverted = gate.evaluate(
            mainNav("https://ads.example.net/landing", at = t0 + 300),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, diverted.decision)
        assertEquals("second-action-main-navigation", diverted.reason)
        val scripted = gate.evaluate(
            mainNav(
                "https://ads.example.net/other",
                at = t0 + 600, gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, scripted.decision)
    }

    @Test
    fun `popup destination known - same family return allowed, other held`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        gate.notePopupDestination("checkout.bank.example")
        val returnLeg = gate.evaluate(
            mainNav("https://bank.example/return", at = t0 + 500),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, returnLeg.decision)
        assertEquals("matches-first-destination", returnLeg.reason)

        val gate2 = TabUnderGate()
        gate2.evaluate(popup(), enabled = true)
        gate2.notePopupDestination("checkout.bank.example")
        val mismatch = gate2.evaluate(
            mainNav("https://ads.example.net/x", at = t0 + 500),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, mismatch.decision)
    }

    @Test
    fun `second popup from same tap is blocked even always allowed`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val second = gate.evaluate(
            popup(at = t0 + 200, alwaysAllowed = true),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, second.decision)
        assertEquals("second-action-popup", second.reason)
    }

    @Test
    fun `always allow popup spends the right but grants no tab-under`() {
        val gate = TabUnderGate()
        val first = gate.evaluate(
            popup(gesture = false, gestureAt = null, alwaysAllowed = true),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, first.decision)
        val diverted = gate.evaluate(
            mainNav(
                "https://ads.example.net/x",
                at = t0 + 400, gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, diverted.decision)
        // And an intent after it is a second action too.
        val intent = gate.evaluate(
            external("intent://open#Intent;scheme=app;end", at = t0 + 500),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, intent.decision)
    }

    @Test
    fun `popup blocked by settings spends nothing`() {
        val gate = TabUnderGate()
        val blocked = gate.evaluate(
            popup(
                gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE, blockedBySettings = true,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, blocked.decision)
        assertEquals("popup-blocked-no-gesture", blocked.reason)
        // The tap's real destination can still follow.
        val nav = gate.evaluate(
            mainNav("https://story.example.org/a", at = t0 + 300),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, nav.decision)
        assertTrue(nav.spentRight)
    }

    // ------------------------------------------------ host first

    @Test
    fun `host change then popup is blocked`() {
        val gate = TabUnderGate()
        val nav = gate.evaluate(
            mainNav("https://story.example.org/a"),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, nav.decision)
        assertTrue(nav.spentRight)
        val pop = gate.evaluate(popup(at = t0 + 250), enabled = true)
        assertEquals(TabUnderDecision.BLOCK, pop.decision)
        assertEquals("second-action-popup", pop.reason)
    }

    @Test
    fun `same family navigation never spends or blocks`() {
        val gate = TabUnderGate()
        val sub = gate.evaluate(
            mainNav("https://login.example.com/signin"),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, sub.decision)
        assertFalse(sub.spentRight)
        assertEquals("same-family", sub.reason)
        // Pop-up after a same-family move is still the first action.
        val pop = gate.evaluate(popup(at = t0 + 200), enabled = true)
        assertEquals(TabUnderDecision.ALLOW, pop.decision)
        // And a same-family source move after the pop-up is fine.
        val back = gate.evaluate(
            mainNav("https://www.example.com/home", at = t0 + 400),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, back.decision)
    }

    @Test
    fun `host family separates second level suffixes`() {
        assertTrue(
            TabUnderPolicy.sameFamily("login.bank.co.uk", "www.bank.co.uk"),
        )
        assertFalse(
            TabUnderPolicy.sameFamily("bank.co.uk", "evil.co.uk"),
        )
        assertTrue(
            TabUnderPolicy.sameFamily("a.example.com", "b.example.com"),
        )
        assertFalse(
            TabUnderPolicy.sameFamily("example.com", "example.org"),
        )
    }

    @Test
    fun `redirect chain does not spend the right again`() {
        val gate = TabUnderGate()
        gate.evaluate(
            mainNav("https://idp.example.net/auth"),
            enabled = true,
        )
        // SSO hop: the tab is on the IdP and redirects onward.
        val hop = gate.evaluate(
            mainNav(
                "https://news.example.com/callback",
                at = t0 + 900, gesture = false, gestureAt = null,
                redirect = true, sourceHost = "idp.example.net",
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, hop.decision)
        assertEquals("redirect-chain", hop.reason)
        assertFalse(hop.spentRight)
        // A pop-up in the same window is still the second action.
        val pop = gate.evaluate(popup(at = t0 + 1_100), enabled = true)
        assertEquals(TabUnderDecision.BLOCK, pop.decision)
    }

    @Test
    fun `auto navigation alone is ordinary browsing`() {
        val gate = TabUnderGate()
        val nav = gate.evaluate(
            mainNav(
                "https://short.example.net/abc",
                gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, nav.decision)
        assertFalse(nav.spentRight)
    }

    @Test
    fun `iframe navigation never spends`() {
        val gate = TabUnderGate()
        val frame = gate.evaluate(
            TabUnderAttempt(
                kind = TabUnderActionKind.IFRAME_NAVIGATION,
                sourceHost = "news.example.com",
                targetUrl = "https://ads.example.net/frame",
                targetHost = "ads.example.net",
                isMainFrame = false,
                nowMs = t0,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, frame.decision)
        val pop = gate.evaluate(popup(at = t0 + 100), enabled = true)
        assertEquals(TabUnderDecision.ALLOW, pop.decision)
    }

    // ------------------------------------------------ external

    @Test
    fun `direct external first asks, second intent blocked`() {
        val gate = TabUnderGate()
        val first = gate.evaluate(
            external("tel:+84123456789"),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ASK, first.decision)
        assertTrue(first.spentRight)
        val second = gate.evaluate(
            external(
                "intent://open#Intent;scheme=app;end",
                at = t0 + 300,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, second.decision)
        assertEquals("second-action-external", second.reason)
    }

    @Test
    fun `auto external is blocked silently and spends nothing`() {
        val gate = TabUnderGate()
        val auto = gate.evaluate(
            external(
                "intent://open#Intent;scheme=app;end",
                gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, auto.decision)
        assertEquals("auto-external", auto.reason)
        // Iframe auto intent too.
        val frame = gate.evaluate(
            external(
                "intent://open#Intent;scheme=app;end",
                at = t0 + 100, gesture = false, gestureAt = null,
                origin = GestureOrigin.NONE, mainFrame = false,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, frame.decision)
        // The tap's real destination still gets its right.
        val nav = gate.evaluate(
            mainNav("https://story.example.org/a", at = t0 + 200),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, nav.decision)
        assertTrue(nav.spentRight)
    }

    @Test
    fun `external after popup is second, popup after external is second`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val intent = gate.evaluate(
            external("mailto:a@example.com", at = t0 + 200),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, intent.decision)

        val gate2 = TabUnderGate()
        gate2.evaluate(external("tel:+84123456789"), enabled = true)
        val pop = gate2.evaluate(popup(at = t0 + 200), enabled = true)
        assertEquals(TabUnderDecision.BLOCK, pop.decision)
        val nav = gate2.evaluate(
            mainNav("https://ads.example.net/x", at = t0 + 300),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, nav.decision)
    }

    @Test
    fun `blocked schemes never leave`() {
        val gate = TabUnderGate()
        val result = gate.evaluate(
            external("javascript:alert(1)"),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, result.decision)
        assertEquals("blocked-scheme", result.reason)
    }

    @Test
    fun `external queue dedupes and never overwrites waiting box`() {
        val queue = ExternalLinkQueue()
        assertTrue(queue.enqueue("tel:+84111111111"))
        assertTrue(queue.enqueue("intent://a#Intent;scheme=app;end"))
        assertFalse(queue.enqueue("tel:+84111111111"))
        assertEquals("tel:+84111111111", queue.head)
        assertEquals(
            "intent://a#Intent;scheme=app;end",
            queue.popHead(),
        )
        assertEquals(null, queue.popHead())
    }

    // ------------------------------------------------ window / gesture

    @Test
    fun `window expiry frees the next action`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val late = gate.evaluate(
            mainNav(
                "https://story.example.org/a",
                at = t0 + TabUnderPolicy.WINDOW_MS + 1,
                gestureAt = t0 + TabUnderPolicy.WINDOW_MS + 1,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, late.decision)
        assertTrue(late.spentRight)
    }

    @Test
    fun `a new real tap inside the window gets its own right`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val secondTap = gate.evaluate(
            popup(at = t0 + 900, gestureAt = t0 + 850),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, secondTap.decision)
        assertTrue(secondTap.spentRight)
    }

    @Test
    fun `script reusing the tap time is not a new gesture`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val scripted = gate.evaluate(
            popup(at = t0 + 900, gestureAt = t0),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, scripted.decision)
    }

    // ------------------------------------------------ agent ledger

    @Test
    fun `agent touch has its own ledger and no user card`() {
        val gate = TabUnderGate()
        // Agent pop-up does not spend the user's right.
        val agentPopup = gate.evaluate(
            popup(origin = GestureOrigin.AGENT),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, agentPopup.decision)
        assertFalse(agentPopup.spentRight)
        val userPopup = gate.evaluate(
            popup(at = t0 + 200),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, userPopup.decision)
        // Agent navigation after the user's pop-up is not blocked
        // by the user's spent right, and does not clear it.
        val agentNav = gate.evaluate(
            mainNav(
                "https://story.example.org/a",
                at = t0 + 300, origin = GestureOrigin.AGENT,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, agentNav.decision)
        val diverted = gate.evaluate(
            mainNav("https://ads.example.net/x", at = t0 + 400),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, diverted.decision)
        // Agent external link: stopped, never an ask card.
        val agentExternal = gate.evaluate(
            external(
                "tel:+84123456789",
                at = t0 + 500, origin = GestureOrigin.AGENT,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.BLOCK, agentExternal.decision)
        assertEquals("agent-external", agentExternal.reason)
    }

    // ------------------------------------------------ form exceptions

    @Test
    fun `form signal classifier reads host and path tokens`() {
        assertEquals(
            FormSignal.LOGIN,
            TabUnderPolicy.formSignalFor(
                "https://accounts.example.net/signin?next=/",
            ),
        )
        assertEquals(
            FormSignal.PAYMENT,
            TabUnderPolicy.formSignalFor(
                "https://pay.bank.example/checkout",
            ),
        )
        assertEquals(
            FormSignal.NONE,
            TabUnderPolicy.formSignalFor(
                "https://ads.example.net/payday-loans",
            ),
        )
    }

    @Test
    fun `post form navigation is never blocked or charged`() {
        val gate = TabUnderGate()
        gate.evaluate(popup(), enabled = true)
        val post = gate.evaluate(
            mainNav(
                "https://pay.bank.example/checkout",
                at = t0 + 300, method = "POST",
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, post.decision)
        assertEquals("post-form", post.reason)
        assertFalse(post.spentRight)
    }

    @Test
    fun `payment popup plus payment waiting page is one flow`() {
        val gate = TabUnderGate()
        gate.evaluate(
            popup(targetUrl = "https://pay.bank.example/checkout"),
            enabled = true,
        )
        val waiting = gate.evaluate(
            mainNav(
                "https://payments.merchant.example/payment/waiting",
                at = t0 + 400,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, waiting.decision)
        assertEquals("form-exception", waiting.reason)
    }

    @Test
    fun `login redirect chain across families is allowed`() {
        val gate = TabUnderGate()
        gate.evaluate(
            mainNav("https://accounts.idp.example/login"),
            enabled = true,
        )
        val back = gate.evaluate(
            mainNav(
                "https://news.example.com/auth/callback",
                at = t0 + 2_000, gesture = false, gestureAt = null,
                redirect = true, sourceHost = "accounts.idp.example",
                origin = GestureOrigin.NONE,
            ),
            enabled = true,
        )
        assertEquals(TabUnderDecision.ALLOW, back.decision)
        assertEquals("redirect-chain", back.reason)
    }

    // ------------------------------------------------ switch off

    @Test
    fun `switch off keeps old behaviour and reports would-block`() {
        val gate = TabUnderGate()
        val first = gate.evaluate(popup(), enabled = false)
        assertEquals(TabUnderDecision.ALLOW, first.decision)
        val diverted = gate.evaluate(
            mainNav("https://ads.example.net/x", at = t0 + 300),
            enabled = false,
        )
        assertEquals(TabUnderDecision.ALLOW, diverted.decision)
        assertTrue(diverted.wouldBlock)
        assertEquals(
            "would-block:second-action-main-navigation",
            diverted.reason,
        )
        // External ask box is the old behaviour either way.
        val gate2 = TabUnderGate()
        val ask = gate2.evaluate(
            external("tel:+84123456789"),
            enabled = false,
        )
        assertEquals(TabUnderDecision.ASK, ask.decision)
        assertFalse(ask.wouldBlock)
    }

    // ------------------------------------------------ log

    @Test
    fun `log redaction masks query values tokens and intent extras`() {
        val redacted = PopupRedirectLog.redactUrl(
            "https://bank.example/callback?token=secret123&next=/home" +
                "#access_token=abc",
        )
        assertEquals(
            "https://bank.example/callback?token=***&next=***",
            redacted,
        )
        assertFalse(redacted.contains("secret123"))
        val tokenPath = PopupRedirectLog.redactUrl(
            "https://example.com/reset/Ab3dEf5Gh7Jk9Lm2Np4Qr6St8Uv",
        )
        assertTrue(tokenPath.endsWith("/***"))
        val intent = PopupRedirectLog.redactUrl(
            "intent://open#Intent;scheme=app;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.com" +
                "%2F%3Ftoken%3Dsecret;end",
        )
        assertFalse(intent.contains("secret"))
        assertFalse(intent.contains("browser_fallback_url"))
    }

    @Test
    fun `log line carries decision reason switches and intent host`() {
        val line = PopupRedirectLog.format(
            PopupRedirectLog.Entry(
                atMs = t0,
                kind = TabUnderActionKind.EXTERNAL,
                origin = GestureOrigin.NONE,
                hasGesture = false,
                isRedirect = false,
                isMainFrame = false,
                sourceHost = "news.example.com",
                targetUrl = "intent://open.example.com/x" +
                    "#Intent;scheme=https;end",
                decision = "block",
                reason = "auto-external",
                popupAlwaysAllowed = true,
                blockTabUnderOn = false,
                blockPopupsOn = true,
            ),
        )
        assertTrue(line.contains("kind=external"))
        assertTrue(line.contains("frame=iframe"))
        assertTrue(line.contains("dst=open.example.com"))
        assertTrue(line.contains("decision=block"))
        assertTrue(line.contains("reason=auto-external"))
        assertTrue(line.contains("alwaysAllow=true"))
        assertTrue(line.contains("blockTabUnder=off"))
        assertTrue(line.contains("scheme=intent"))
    }

    @Test
    fun `intent host reads authority and fallback`() {
        assertEquals(
            "open.example.com",
            TabUnderPolicy.externalHostOf(
                "intent://open.example.com/x#Intent;scheme=https;end",
            ),
        )
        assertEquals(
            "fallback.example.com",
            TabUnderPolicy.externalHostOf(
                "intent://#Intent;scheme=app;" +
                    "S.browser_fallback_url=https%3A%2F%2F" +
                    "fallback.example.com%2Flanding;end",
            ),
        )
        assertEquals("", TabUnderPolicy.externalHostOf("tel:+84123"))
    }

    @Test
    fun `log toggle stops new lines, old lines stay, clear works`() {
        val log = PopupRedirectLogFile(dir = null)
        val entry = PopupRedirectLog.Entry(
            atMs = t0,
            kind = TabUnderActionKind.POPUP,
            origin = GestureOrigin.USER,
            hasGesture = true,
            isRedirect = false,
            isMainFrame = true,
            sourceHost = "news.example.com",
            decision = "allow",
            reason = "first-action-popup",
        )
        assertFalse(log.record(enabled = false, entry))
        assertEquals(0, log.lineCount())
        assertTrue(log.record(enabled = true, entry))
        assertEquals(1, log.lineCount())
        // Off again: no new line, the old one is still readable.
        assertFalse(log.record(enabled = false, entry))
        assertEquals(1, log.lineCount())
        assertTrue(log.readText().contains("first-action-popup"))
        log.clear()
        assertEquals(0, log.lineCount())
        assertEquals("", log.readText())
    }

    @Test
    fun `log caps lines and bytes oldest first`() {
        val lines = (1..600).map { "line-$it" }
        val trimmed = PopupRedirectLog.trimLines(lines)
        assertEquals(PopupRedirectLog.MAX_LINES, trimmed.size)
        assertEquals("line-101", trimmed.first())
        val big = (1..50).map { "x".repeat(10_000) + it }
        val byteTrimmed = PopupRedirectLog.trimLines(big)
        assertTrue(
            byteTrimmed.sumOf { it.length + 1 } <=
                PopupRedirectLog.MAX_BYTES,
        )
        assertTrue(byteTrimmed.last().endsWith("50"))
    }

    @Test
    fun `settings defaults are tab-under on and log off`() {
        val defaults = BrowserSettings()
        assertTrue(defaults.blockTabUnderRedirects)
        assertFalse(defaults.popupRedirectLogEnabled)
    }
}
