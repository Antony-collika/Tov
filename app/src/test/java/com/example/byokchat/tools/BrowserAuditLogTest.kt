package com.example.byokchat.tools

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Test audit log (11/12/2026, web-session MVP, brief §5 layer 8):
 * một dòng JSON cho một event, redact che mật khẩu/token.
 * Dùng thư mục tạm thật trên JVM — không cần Android.
 */
class BrowserAuditLogTest {

    private lateinit var dir: File
    private lateinit var audit: BrowserAuditLog

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("browser_audit_test").toFile()
        audit = BrowserAuditLog(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `startSession returns a non-blank id and creates the file`() {
        val sessionId = audit.startSession()
        assertTrue(sessionId.isNotBlank())
        assertTrue(audit.sessionFile(sessionId).exists())
    }

    @Test
    fun `each log call appends one JSON line`() {
        val sessionId = audit.startSession()
        audit.log(sessionId, "navigate", mapOf("url" to "https://example.com"))
        audit.log(sessionId, "click", mapOf("ref" to "3"))
        val lines = audit.sessionFile(sessionId).readLines()
        assertEquals(2, lines.size)
        val first = Json.parseToJsonElement(lines[0]).jsonObject
        assertEquals("navigate", first["event"]?.jsonPrimitive?.content)
        assertEquals(sessionId, first["session"]?.jsonPrimitive?.content)
        assertTrue((first["ts"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L) > 0)
        val second = Json.parseToJsonElement(lines[1]).jsonObject
        assertEquals("click", second["event"]?.jsonPrimitive?.content)
    }

    @Test
    fun `log without detail writes an empty detail object`() {
        val sessionId = audit.startSession()
        audit.log(sessionId, "done")
        val line = audit.sessionFile(sessionId).readLines().single()
        val obj = Json.parseToJsonElement(line).jsonObject
        assertEquals("done", obj["event"]?.jsonPrimitive?.content)
        assertEquals(0, obj["detail"]?.jsonObject?.size)
    }

    @Test
    fun `redact masks secret keys and keeps the rest`() {
        val redacted = redactDetail(
            mapOf(
                "password" to "hunter2",
                "Token" to "abc123",
                "secret" to "shh",
                "otp" to "123456",
                "authorization" to "Bearer xyz",
                "passwd" to "pw",
                "url" to "https://example.com",
                "ref" to "3",
            ),
        )
        assertEquals("***", redacted["password"])
        assertEquals("***", redacted["Token"])
        assertEquals("***", redacted["secret"])
        assertEquals("***", redacted["otp"])
        assertEquals("***", redacted["authorization"])
        assertEquals("***", redacted["passwd"])
        assertEquals("https://example.com", redacted["url"])
        assertEquals("3", redacted["ref"])
    }

    @Test
    fun `secrets never reach the log file`() {
        val sessionId = audit.startSession()
        audit.log(
            sessionId,
            "fill",
            mapOf("ref" to "5", "password" to "hunter2", "token" to "abc123"),
        )
        val content = audit.sessionFile(sessionId).readText()
        assertFalse(content.contains("hunter2"))
        assertFalse(content.contains("abc123"))
        assertTrue(content.contains("***"))
        assertTrue(content.contains("\"ref\":\"5\""))
    }

    @Test
    fun `entries older than 30 days are pruned`() {
        var now = 1_700_000_000_000L
        val timed = BrowserAuditLog(dir, nowMs = { now })
        val sessionId = timed.startSession()
        timed.log(sessionId, "old_event")
        now += 31L * 24 * 60 * 60 * 1000
        timed.log(sessionId, "new_event")
        val entries = timed.readRecent()
        assertEquals(listOf("new_event"), entries.map { it.event })
        assertFalse(
            dir.listFiles().orEmpty().any {
                it.readText().contains("old_event")
            },
        )
    }

    @Test
    fun `size cap removes oldest entries first`() {
        var now = 1_700_000_000_000L
        val capped = BrowserAuditLog(
            dir, nowMs = { now }, maxTotalBytes = 2_000,
        )
        val sessionId = capped.startSession()
        repeat(60) { i ->
            now += 1_000
            capped.log(
                sessionId, "event_$i",
                mapOf("host" to "example.com", "note" to "x".repeat(40)),
            )
        }
        assertTrue(capped.totalBytes() <= 2_000)
        val events = capped.readRecent(100).map { it.event }
        assertTrue("event_59" in events)
        assertFalse("event_0" in events)
    }

    @Test
    fun `readRecent is newest first and clearAll empties the log`() {
        val sessionId = audit.startSession()
        audit.log(sessionId, "first")
        audit.log(sessionId, "second")
        assertEquals(
            listOf("second", "first"),
            audit.readRecent().map { it.event },
        )
        assertTrue(audit.totalBytes() > 0)
        audit.clearAll()
        assertEquals(0, audit.readRecent().size)
        assertEquals(0L, audit.totalBytes())
    }

    @Test
    fun `redact masks cookies keys cards and secret query values`() {
        val redacted = redactDetail(
            mapOf(
                "cookie" to "session=abc",
                "api_key" to "k-123",
                "cvv" to "123",
                "note" to "card 4111 1111 1111 1111",
                "url" to "https://example.com/?token=abc123&x=1",
                "auth" to "Bearer abc.def",
            ),
        )
        assertEquals("***", redacted["cookie"])
        assertEquals("***", redacted["api_key"])
        assertEquals("***", redacted["cvv"])
        assertFalse(redacted["note"]!!.contains("4111 1111"))
        assertFalse(redacted["url"]!!.contains("abc123"))
        assertFalse(redacted["auth"]!!.contains("abc.def"))
    }

    @Test
    fun `different sessions write different files`() {
        val first = audit.startSession()
        val second = audit.startSession()
        audit.log(first, "navigate")
        audit.log(second, "navigate")
        assertTrue(audit.sessionFile(first).exists())
        assertTrue(audit.sessionFile(second).exists())
        assertEquals(1, audit.sessionFile(first).readLines().size)
        assertEquals(1, audit.sessionFile(second).readLines().size)
    }
}
