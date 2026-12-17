package com.example.byokchat.browser

import com.example.byokchat.tools.CheckpointResult
import com.example.byokchat.tools.ScriptCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Script recorder core (17/12/2026): event parsing, step reduction,
 * readable code generation, and the async run harness. The in-page
 * recorder and the WebView bridge are device-checked, not unit
 * tested — same split as the rest of the browser.
 */
class ScriptRecorderTest {

    private fun clickStep(
        label: String = "Search",
        pageUrl: String = "https://www.youtube.com/",
    ) = RecordedStep.Click(
        label = label,
        target = RecordedTarget(
            tag = "button",
            id = "search-btn",
            testId = "search",
            ariaLabel = "Search",
            text = "Search",
            selector = "body > div:nth-of-type(2) > button",
            xRatio = 0.5,
            yRatio = 0.12,
            scrollY = 0,
        ),
        pageUrl = pageUrl,
    )

    private fun recording(steps: List<RecordedStep>) = ScriptRecording(
        tabId = "tab-1",
        startUrl = "https://www.youtube.com/",
        steps = steps,
        startedAtMs = 1_700_000_000_000L,
    )

    // ------------------------------------------------------------ parse

    @Test
    fun `click event parses every fallback identifier`() {
        val step = ScriptRecorder.parseEvent(
            """{"kind":"click","label":"Like","tag":"BUTTON","id":"like-btn",""" +
                """"testId":"like","ariaLabel":"Like this video","text":"Like",""" +
                """"selector":"body > button:nth-of-type(1)","frameSelector":"",""" +
                """"x":0.25,"y":0.75,"scrollY":420,"pageUrl":"https://example.com/watch"}""",
        ) as RecordedStep.Click
        assertEquals("Like", step.label)
        assertEquals("button", step.target.tag)
        assertEquals("like-btn", step.target.id)
        assertEquals("like", step.target.testId)
        assertEquals("Like this video", step.target.ariaLabel)
        assertEquals("Like", step.target.text)
        assertEquals("body > button:nth-of-type(1)", step.target.selector)
        assertEquals(0.25, step.target.xRatio, 0.0)
        assertEquals(0.75, step.target.yRatio, 0.0)
        assertEquals(420, step.target.scrollY)
        assertEquals("https://example.com/watch", step.pageUrl)
    }

    @Test
    fun `unsupported event parses and malformed events are dropped`() {
        val step = ScriptRecorder.parseEvent(
            """{"kind":"unsupported","reason":"cross-origin-frame","detail":"pay.example"}""",
        )
        assertEquals(
            RecordedStep.Unsupported("cross-origin-frame", "pay.example"), step,
        )
        assertNull(ScriptRecorder.parseEvent("not json"))
        assertNull(ScriptRecorder.parseEvent("""{"kind":"hover"}"""))
        assertNull(ScriptRecorder.parseEvent("""{"kind":"click","tag":""}"""))
        assertNull(ScriptRecorder.parseEvent("""{"kind":"unsupported"}"""))
    }

    @Test
    fun `fallback queue array parses each event`() {
        val steps = ScriptRecorder.parseEventArray(
            """[{"kind":"unsupported","reason":"text-entry","detail":"Search"},""" +
                """{"kind":"click","label":"Go","tag":"a","pageUrl":"https://example.com/"}]""",
        )
        assertEquals(2, steps.size)
        assertTrue(steps[0] is RecordedStep.Unsupported)
        assertTrue(steps[1] is RecordedStep.Click)
        assertEquals(emptyList<RecordedStep>(), ScriptRecorder.parseEventArray("nope"))
    }

    // ----------------------------------------------------------- reduce

    @Test
    fun `consecutive identical unsupported steps collapse, clicks never do`() {
        val gap = RecordedStep.Unsupported("text-entry", "Search")
        var steps = ScriptRecorder.appendStep(emptyList(), gap)
        steps = ScriptRecorder.appendStep(steps, gap)
        assertEquals(1, steps.size)
        steps = ScriptRecorder.appendStep(steps, clickStep())
        steps = ScriptRecorder.appendStep(steps, clickStep())
        assertEquals(3, steps.size)
    }

    @Test
    fun `navigation after a click waits, user-opened navigation opens`() {
        val start = "https://www.youtube.com/"
        // The start page itself is not a step.
        val (none, _) = ScriptRecorder.appendNavigation(
            emptyList(), start, start, nowMs = 1_000, lastNavigationAtMs = 0,
        )
        assertTrue(none.isEmpty())
        // User opens a page themselves: standalone.
        val (opened, at1) = ScriptRecorder.appendNavigation(
            emptyList(), "https://www.youtube.com/results", start,
            nowMs = 2_000, lastNavigationAtMs = 0,
        )
        assertEquals(
            listOf(RecordedStep.Navigate("https://www.youtube.com/results", true)),
            opened,
        )
        // A click, then the page it opened: wait-only.
        val withClick = opened + clickStep()
        val (waited, _) = ScriptRecorder.appendNavigation(
            withClick, "https://www.youtube.com/watch?v=abc", start,
            nowMs = at1 + 10_000, lastNavigationAtMs = at1,
        )
        assertEquals(
            RecordedStep.Navigate("https://www.youtube.com/watch?v=abc", false),
            waited.last(),
        )
        // Repeating the same page is not another step.
        val (same, _) = ScriptRecorder.appendNavigation(
            waited, "https://www.youtube.com/watch?v=abc#t=3", start,
            nowMs = at1 + 20_000, lastNavigationAtMs = at1 + 10_000,
        )
        assertEquals(waited, same)
    }

    @Test
    fun `rapid redirect chain collapses to the final address`() {
        val start = "https://example.com/"
        val (first, at1) = ScriptRecorder.appendNavigation(
            listOf(clickStep(pageUrl = start)), "https://example.com/redirect",
            start, nowMs = 5_000, lastNavigationAtMs = 0,
        )
        val (collapsed, _) = ScriptRecorder.appendNavigation(
            first, "https://example.com/final", start,
            nowMs = at1 + 800, lastNavigationAtMs = at1,
        )
        assertEquals(2, collapsed.size)
        assertEquals(
            RecordedStep.Navigate("https://example.com/final", false),
            collapsed.last(),
        )
        // A later, deliberate navigation is its own step.
        val (later, _) = ScriptRecorder.appendNavigation(
            collapsed, "https://example.com/other", start,
            nowMs = at1 + 60_000, lastNavigationAtMs = at1 + 800,
        )
        assertEquals(3, later.size)
    }

    // -------------------------------------------------------- suggestions

    @Test
    fun `default scope is the recorded sites, name and description read plainly`() {
        val rec = recording(
            listOf(
                clickStep(),
                RecordedStep.Navigate("https://www.youtube.com/watch?v=abc", false),
                RecordedStep.Unsupported("text-entry", "Search"),
            ),
        )
        assertEquals(listOf("youtube.com"), ScriptRecorder.defaultSites(rec))
        assertEquals("youtube.com: Search", ScriptRecorder.suggestedName(rec))
        assertEquals(
            "Repeats 1 tap and 1 page change recorded on youtube.com.",
            ScriptRecorder.suggestedDescription(rec),
        )
        assertEquals(
            "youtube.com: Search 2",
            ScriptRecorder.uniqueName(
                "youtube.com: Search", listOf("YouTube.com: search"),
            ),
        )
        assertEquals(
            "Fresh name",
            ScriptRecorder.uniqueName("Fresh name", listOf("Other")),
        )
    }

    @Test
    fun `step labels name unsupported taps instead of hiding them`() {
        assertEquals("Click \"Search\"", ScriptRecorder.stepLabel(clickStep()))
        assertEquals(
            "Page opens youtube.com/watch",
            ScriptRecorder.stepLabel(
                RecordedStep.Navigate("https://www.youtube.com/watch?v=abc", false),
            ),
        )
        val label = ScriptRecorder.stepLabel(
            RecordedStep.Unsupported("cross-origin-frame", "pay.example"),
        )
        assertTrue(label.startsWith("Not recorded: "))
        assertTrue(label.contains("pay.example"))
    }

    // ---------------------------------------------------- code generation

    @Test
    fun `generated code is readable, ordered and checkpoint-clean`() {
        val rec = recording(
            listOf(
                clickStep(),
                RecordedStep.Navigate("https://www.youtube.com/watch?v=abc", false),
                RecordedStep.Unsupported("text-entry", "Search"),
                clickStep(label = "Like", pageUrl = "https://www.youtube.com/watch?v=abc"),
            ),
        )
        val code = ScriptRecorder.generateCode(rec, "2026-12-17")
        // Readable header and one commented line per step.
        assertTrue(code.contains("// Recorded on youtube.com (2026-12-17)"))
        assertTrue(code.contains("// Step 1: Click \"Search\""))
        assertTrue(code.contains("await clickStep(1, {"))
        assertTrue(code.contains("\"testId\":\"search\""))
        assertTrue(code.contains("\"id\":\"search-btn\""))
        assertTrue(code.contains("\"ariaLabel\":\"Search\""))
        assertTrue(code.contains("\"selector\":\"body > div:nth-of-type(2) > button\""))
        assertTrue(code.contains("\"x\":0.5"))
        assertTrue(
            code.contains(
                "await openStep(2, \"https://www.youtube.com/watch?v=abc\", false);",
            ),
        )
        assertTrue(code.contains("await unsupportedStep(3,"))
        assertTrue(code.contains("text entry is not recorded"))
        // Bounded wait per step, coordinate only as last fallback.
        assertTrue(code.contains("Date.now() + 8000"))
        assertTrue(code.contains("Last fallback: the recorded tap point"))
        // Identifier order inside the finder: test id, id, aria, text, selector.
        val finder = code.substringAfter("function attempt(t)")
        val order = listOf("t.testId", "t.id", "t.ariaLabel", "t.text", "t.selector")
            .map { finder.indexOf(it) }
        assertEquals(order.sorted(), order)
        assertTrue(order.all { it >= 0 })
        // The checkpoint must let a recorded script run: no blocked
        // patterns anywhere, comments included.
        assertEquals(
            CheckpointResult.Allowed,
            ScriptCheckpoint.check(
                UserScripts.wrapCode(
                    UserScript(
                        id = "r1", name = "Recorded", description = "Recorded.",
                        code = code, sites = listOf("youtube.com"),
                    ),
                    kotlinx.serialization.json.JsonObject(emptyMap()),
                ),
                "https://www.youtube.com",
            ),
        )
    }

    @Test
    fun `empty recording generates an honest no-steps script`() {
        val code = ScriptRecorder.generateCode(recording(emptyList()), "2026-12-17")
        assertTrue(code.contains("no steps"))
        assertFalse(code.contains("clickStep"))
    }

    @Test
    fun `standalone navigation replays as a link click, never an address assignment`() {
        val rec = recording(
            listOf(RecordedStep.Navigate("https://example.com/next", true)),
        )
        val code = ScriptRecorder.generateCode(rec, "")
        assertTrue(code.contains("await openStep(1, \"https://example.com/next\", true);"))
        assertTrue(code.contains("document.createElement(\"a\")"))
        assertFalse(code.contains("location"))
    }

    // ------------------------------------------------------- run harness

    @Test
    fun `harness embeds the code as an expression and polls parse`() {
        val harness = AsyncScriptRun.harnessJs("(async function (args) {})({})", "run-1")
        assertTrue(harness.contains("var result = ((async function (args) {})({}));"))
        assertTrue(harness.contains("\"run-1\""))
        assertTrue(AsyncScriptRun.startAtJs(2, "run-1").contains("__tovRecordedStartAt = 2"))

        val running = AsyncScriptRun.parsePoll(
            """{"state":"running","progress":{"step":2,"total":5,""" +
                """"label":"Click \"Like\"","resumeAt":2}}""",
        ) as AsyncScriptRun.Poll.Running
        assertEquals(2, running.progress?.step)
        assertEquals(5, running.progress?.total)
        assertEquals(2, running.progress?.resumeAt)

        val done = AsyncScriptRun.parsePoll(
            """{"state":"done","value":"finished","progress":null}""",
        ) as AsyncScriptRun.Poll.Done
        assertEquals("finished", done.value)

        val failed = AsyncScriptRun.parsePoll(
            """{"state":"error","error":"Step 3 of 5 failed: no element matched","progress":null}""",
        ) as AsyncScriptRun.Poll.Failed
        assertTrue(failed.error.contains("Step 3 of 5"))

        assertEquals(
            AsyncScriptRun.Poll.Missing,
            AsyncScriptRun.parsePoll("""{"state":"missing"}"""),
        )
        assertEquals(AsyncScriptRun.Poll.Missing, AsyncScriptRun.parsePoll("garbage"))
    }

    @Test
    fun `continuation stays inside the approved scope`() {
        // Approved scope known: only inside it.
        assertTrue(
            ScriptRecorder.canContinueAfterLoad(
                "https://www.youtube.com/watch?v=abc",
                "https://www.youtube.com/",
                listOf("youtube.com"), false,
            ),
        )
        assertFalse(
            ScriptRecorder.canContinueAfterLoad(
                "https://evil.example/",
                "https://www.youtube.com/",
                listOf("youtube.com"), false,
            ),
        )
        assertTrue(
            ScriptRecorder.canContinueAfterLoad(
                "https://anything.example/", "https://www.youtube.com/",
                emptyList(), true,
            ),
        )
        // No scope passed (ad-hoc code): same site family only.
        assertTrue(
            ScriptRecorder.canContinueAfterLoad(
                "https://m.youtube.com/watch",
                "https://www.youtube.com/",
                emptyList(), false,
            ),
        )
        assertFalse(
            ScriptRecorder.canContinueAfterLoad(
                "https://example.com/",
                "https://www.youtube.com/",
                emptyList(), false,
            ),
        )
    }

    @Test
    fun `recorder script fences cross-origin frames and never reads typed text`() {
        val js = ScriptRecorder.INSTALL_JS
        // Trusted taps only; cross-origin frames install nothing.
        assertTrue(js.contains("e.isTrusted"))
        assertTrue(js.contains("cross-origin-frame"))
        assertTrue(js.contains("closed-shadow"))
        assertTrue(js.contains("text-entry"))
        // No field-value reads anywhere in the recorder.
        assertFalse(js.contains(".value"))
    }
}
