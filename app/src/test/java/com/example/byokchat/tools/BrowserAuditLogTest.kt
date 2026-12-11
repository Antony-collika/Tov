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
