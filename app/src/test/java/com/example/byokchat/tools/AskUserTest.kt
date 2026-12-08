package com.example.byokchat.tools

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ask-the-user tool (human-in-the-loop, 08/12/2026): arg validation, result text, broker. */
class AskUserTest {

    private fun args(vararg questions: Pair<String, List<Pair<String, String>>>): JsonObject =
        buildJsonObject {
            put("questions", JsonArray(questions.map { (q, opts) ->
                buildJsonObject {
                    put("question", q)
                    put("options", JsonArray(opts.map { (label, desc) ->
                        buildJsonObject { put("label", label); put("description", desc) }
                    }))
                }
            }))
        }

    private val oneQ = args("Pick a colour" to listOf("Red" to "Warm", "Blue" to "Calm"))

    @Test
    fun parsesValidArgs() {
        val qs = parseAskUserArgs(oneQ)
        assertEquals(1, qs.size)
        assertEquals("Pick a colour", qs[0].question)
        assertEquals(listOf(AskUserOption("Red", "Warm"), AskUserOption("Blue", "Calm")), qs[0].options)
    }

    @Test
    fun rejectsZeroQuestions() {
        assertThrows(ToolException::class.java) {
            parseAskUserArgs(buildJsonObject { put("questions", JsonArray(emptyList())) })
        }
    }

    @Test
    fun rejectsFourQuestions() {
        val four = args(
            "Q1" to listOf("A" to "", "B" to ""),
            "Q2" to listOf("A" to "", "B" to ""),
            "Q3" to listOf("A" to "", "B" to ""),
            "Q4" to listOf("A" to "", "B" to ""),
        )
        assertThrows(ToolException::class.java) { parseAskUserArgs(four) }
    }

    @Test
    fun rejectsOneOption() {
        assertThrows(ToolException::class.java) { parseAskUserArgs(args("Q" to listOf("Only" to ""))) }
    }

    @Test
    fun rejectsFiveOptions() {
        assertThrows(ToolException::class.java) {
            parseAskUserArgs(args("Q" to listOf("A" to "", "B" to "", "C" to "", "D" to "", "E" to "")))
        }
    }

    @Test
    fun rejectsMissingQuestionText() {
        val bad = buildJsonObject {
            put("questions", JsonArray(listOf(buildJsonObject {
                put("options", JsonArray(listOf(
                    buildJsonObject { put("label", "A"); put("description", "") },
                    buildJsonObject { put("label", "B"); put("description", "") },
                )))
            })))
        }
        assertThrows(ToolException::class.java) { parseAskUserArgs(bad) }
    }

    @Test
    fun formatsChosenOptionAndNote() {
        val qs = parseAskUserArgs(oneQ)
        val out = formatAskUserResult(qs, listOf(AskUserAnswer(1, "darker shade")))
        assertTrue(out.contains("Q1: Pick a colour"))
        assertTrue(out.contains("Answer: Blue — Calm"))
        assertTrue(out.contains("Note: darker shade"))
    }

    @Test
    fun formatsSkippedQuestionAsDecideYourself() {
        val qs = parseAskUserArgs(
            args(
                "First?" to listOf("A" to "", "B" to ""),
                "Second?" to listOf("C" to "", "D" to ""),
            ),
        )
        val out = formatAskUserResult(qs, listOf(AskUserAnswer(0, ""), AskUserAnswer(null, "only this note")))
        assertTrue(out.contains("Answer: A"))
        assertTrue(out.contains("Q2: Second?"))
        assertTrue(out.contains("The user did not choose an option for this question. Decide yourself."))
        assertTrue(out.contains("Note: only this note"))
    }

    @Test
    fun formatsAllSkippedInOneLine() {
        val qs = parseAskUserArgs(oneQ)
        val out = formatAskUserResult(qs, listOf(AskUserAnswer(null, "")))
        assertEquals(
            "The user chose not to answer any of the questions. Use your own best judgment and continue.",
            out,
        )
    }

    @Test
    fun brokerAskResolvesWithAnswers() = runBlocking {
        val b = AskUserBroker()
        val req = AskUserRequest("c1", "t1", parseAskUserArgs(oneQ))
        val job = async { b.ask(req) }
        yield()
        assertEquals(1, b.pending.value.size)
        b.resolve(req, listOf(AskUserAnswer(0, "")))
        assertEquals(listOf(AskUserAnswer(0, "")), job.await())
        assertTrue(b.pending.value.isEmpty())
    }

    @Test
    fun brokerSkipAllAnswersNothingChosen() = runBlocking {
        val b = AskUserBroker()
        val req = AskUserRequest("c1", "t1", parseAskUserArgs(oneQ))
        val job = async { b.ask(req) }
        yield()
        b.skipAll(req)
        assertEquals(listOf(AskUserAnswer(null, "")), job.await())
        assertTrue(b.pending.value.isEmpty())
    }

    @Test
    fun brokerPendingClearsWhenAskIsCancelled() = runBlocking {
        val b = AskUserBroker()
        val req = AskUserRequest("c1", "t1", parseAskUserArgs(oneQ))
        val job = async { b.ask(req) }
        yield()
        assertEquals(1, b.pending.value.size)
        job.cancel()
        job.join()
        assertTrue(b.pending.value.isEmpty())
    }
}
