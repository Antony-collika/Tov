package com.example.byokchat.chat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptInterpreterTest {

    private fun sampleInput() = ScriptCheckInput(
        code = "return document.querySelector('[data-ref=\"3\"]').innerText;",
        touchedRefs = listOf(
            ResolvedRef(ref = 3, role = "button", label = "Get quote", description = "Shows the daily quote"),
            ResolvedRef(ref = 5, role = "table", label = "Stats", description = "Monthly statistics table"),
        ),
        lockedRefs = listOf(
            ResolvedRef(ref = 7, role = "textbox", label = "Password", description = "Password field", locked = true),
        ),
        task = "Read the daily quote and the stats table",
        pageUrl = "https://example.com/quotes",
        pageTitle = "Daily quotes",
    )

    @Test
    fun buildPromptContainsCodeRefsAndTask() {
        val prompt = buildPrompt(sampleInput())
        // Code + các ref đã resolve (chạm tới + locked) + task + trang.
        assertTrue(prompt.contains("document.querySelector"))
        assertTrue(prompt.contains("Get quote"))
        assertTrue(prompt.contains("Stats"))
        assertTrue(prompt.contains("Password"))
        assertTrue(prompt.contains("Read the daily quote and the stats table"))
        assertTrue(prompt.contains("https://example.com/quotes"))
        assertTrue(prompt.contains("Daily quotes"))
    }

    @Test
    fun buildPromptContainsNoUnlistedContent() {
        val prompt = buildPrompt(sampleInput())
        // Không full ref map, không secret: những chuỗi không có trong
        // input thì không được lọt vào prompt.
        assertFalse(prompt.contains("ref=99"))
        assertFalse(prompt.contains("Hidden admin field"))
        assertFalse(prompt.contains("hunter2"))
        assertFalse(prompt.contains("one-time-code value"))
    }

    @Test
    fun systemPromptInstructsPlainLanguageAndNoSecrets() {
        // Dặn model dùng ngôn ngữ thường, không số ref, không tên tool;
        // và không bao giờ hỏi/đưa giá trị mật khẩu hay secret.
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("plain", ignoreCase = true))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("no reference numbers", ignoreCase = true))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("no tool names", ignoreCase = true))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("Never ask for, repeat, or invent a password, secret or value."))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("\"explanation\""))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("\"clean\""))
        assertTrue(INTERPRETER_SYSTEM_PROMPT.contains("\"reason\""))
    }

    @Test
    fun interpretCleanJsonReturnsCleanVerdict() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"It will read the quote and the stats table on this page, nothing else. It will not touch the password field.\", \"clean\": true, \"reason\": null}"
        }
        assertTrue(verdict.clean)
        assertEquals(
            "It will read the quote and the stats table on this page, nothing else. It will not touch the password field.",
            verdict.explanation,
        )
        assertEquals(null, verdict.reason)
    }

    @Test
    fun interpretFlaggedJsonReturnsReason() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"It will read the quote, but it also tries to read the password field.\", \"clean\": false, \"reason\": \"It tries to touch the password field.\"}"
        }
        assertFalse(verdict.clean)
        assertEquals("It tries to touch the password field.", verdict.reason)
    }

    @Test
    fun interpretMalformedJsonIsNotClean() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ -> "not json at all" }
        assertFalse(verdict.clean)
        assertEquals(UNVERIFIED_REASON, verdict.reason)
    }

    @Test
    fun interpretEmptyExplanationIsNotClean() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"   \", \"clean\": true, \"reason\": null}"
        }
        assertFalse(verdict.clean)
        assertEquals(UNVERIFIED_REASON, verdict.reason)
    }

    @Test
    fun interpretMissingCleanFlagIsNotClean() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"It will read the quote.\", \"reason\": null}"
        }
        assertFalse(verdict.clean)
        assertEquals(UNVERIFIED_REASON, verdict.reason)
    }

    @Test
    fun interpretFencedJsonParses() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "```json\n{\"explanation\": \"It will read the quote.\", \"clean\": true, \"reason\": null}\n```"
        }
        assertTrue(verdict.clean)
        assertEquals("It will read the quote.", verdict.explanation)
    }

    @Test
    fun interpretModelFailureIsNotClean() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            throw RuntimeException("network down")
        }
        assertFalse(verdict.clean)
        assertEquals(UNVERIFIED_REASON, verdict.reason)
    }

    @Test
    fun interpretStripsRefNumbersFromExplanation() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"It will read ref 3 and [ref=5], nothing else.\", \"clean\": true, \"reason\": null}"
        }
        assertTrue(verdict.clean)
        assertFalse(verdict.explanation.contains("ref 3"))
        assertFalse(verdict.explanation.contains("ref=5"))
        assertFalse(verdict.explanation.contains("[ref"))
    }

    @Test
    fun interpretPassesSystemAndUserContentSeparately() = runBlocking {
        var seenSystem = ""
        var seenUser = ""
        interpret(sampleInput()) { systemPrompt, userContent ->
            seenSystem = systemPrompt
            seenUser = userContent
            "{\"explanation\": \"It will read the quote.\", \"clean\": true, \"reason\": null}"
        }
        assertEquals(INTERPRETER_SYSTEM_PROMPT, seenSystem)
        assertTrue(seenUser.contains("document.querySelector"))
        assertTrue(seenUser.contains("Get quote"))
    }

    @Test
    fun interpretFlaggedWithoutReasonGetsFallbackReason() = runBlocking {
        val verdict = interpret(sampleInput()) { _, _ ->
            "{\"explanation\": \"It does something else.\", \"clean\": false}"
        }
        assertFalse(verdict.clean)
        assertTrue(verdict.reason?.isNotBlank() == true)
    }
}
