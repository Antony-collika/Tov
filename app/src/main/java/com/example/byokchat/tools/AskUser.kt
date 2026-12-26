package com.example.byokchat.tools

import com.example.byokchat.util.awaitingUser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

data class AskUserOption(val label: String, val description: String)

data class AskUserQuestion(val question: String, val options: List<AskUserOption>)

const val ASK_USER_MIN_QUESTIONS = 1
const val ASK_USER_MAX_QUESTIONS = 3
const val ASK_USER_MIN_OPTIONS = 2
const val ASK_USER_MAX_OPTIONS = 4

data class AskUserAnswer(val selectedIndex: Int?, val note: String)

class AskUserRequest(
    val conversationId: String,
    val turnId: String,
    val questions: List<AskUserQuestion>,
) {
    val result = CompletableDeferred<List<AskUserAnswer>>()
    val id: Int = nextId.incrementAndGet()

    private companion object {
        val nextId = AtomicInteger(0)
    }
}

class AskUserBroker {
    private val _pending = MutableStateFlow<List<AskUserRequest>>(emptyList())
    val pending: StateFlow<List<AskUserRequest>> = _pending.asStateFlow()

    suspend fun ask(req: AskUserRequest): List<AskUserAnswer> {
        _pending.update { it + req }
        try {
            return awaitingUser { req.result.await() }
        } finally {
            _pending.update { it - req }
        }
    }

    fun resolve(req: AskUserRequest, answers: List<AskUserAnswer>) {
        req.result.complete(answers)
    }

    fun skipAll(req: AskUserRequest) =
        resolve(req, req.questions.map { AskUserAnswer(null, "") })

    fun resolveById(id: Int, answers: List<AskUserAnswer>) {
        _pending.value.firstOrNull { it.id == id }?.let { resolve(it, answers) }
    }
}

private fun JsonObject.optStr(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

fun parseAskUserArgs(args: JsonObject): List<AskUserQuestion> {
    val questionsEl = args["questions"]
        ?: throw ToolException("ask_user: missing parameter 'questions'.")
    val questionsArr = runCatching { questionsEl.jsonArray }.getOrNull()
        ?: throw ToolException("ask_user: 'questions' must be an array of 1-3 questions.")
    if (questionsArr.size < ASK_USER_MIN_QUESTIONS || questionsArr.size > ASK_USER_MAX_QUESTIONS) {
        throw ToolException("ask_user: ask $ASK_USER_MIN_QUESTIONS-$ASK_USER_MAX_QUESTIONS questions (got ${questionsArr.size}).")
    }
    return questionsArr.mapIndexed { qi, qEl ->
        val qObj = runCatching { qEl.jsonObject }.getOrNull()
            ?: throw ToolException("ask_user: question ${qi + 1} must be an object with 'question' and 'options'.")
        val question = qObj.optStr("question")?.trim()
            ?: throw ToolException("ask_user: question ${qi + 1} has no 'question' text.")
        if (question.isEmpty()) throw ToolException("ask_user: question ${qi + 1} is empty.")
        val optsEl = qObj["options"]
            ?: throw ToolException("ask_user: question ${qi + 1} has no 'options'.")
        val optsArr = runCatching { optsEl.jsonArray }.getOrNull()
            ?: throw ToolException("ask_user: question ${qi + 1} 'options' must be an array of 2-4 options.")
        if (optsArr.size < ASK_USER_MIN_OPTIONS || optsArr.size > ASK_USER_MAX_OPTIONS) {
            throw ToolException("ask_user: question ${qi + 1} needs $ASK_USER_MIN_OPTIONS-$ASK_USER_MAX_OPTIONS options (got ${optsArr.size}).")
        }
        val options = optsArr.mapIndexed { oi, oEl ->
            val oObj = runCatching { oEl.jsonObject }.getOrNull()
                ?: throw ToolException("ask_user: question ${qi + 1} option ${oi + 1} must be an object with 'label' and 'description'.")
            val label = oObj.optStr("label")?.trim()
                ?: throw ToolException("ask_user: question ${qi + 1} option ${oi + 1} has no 'label'.")
            if (label.isEmpty()) throw ToolException("ask_user: question ${qi + 1} option ${oi + 1} has an empty 'label'.")
            AskUserOption(label, oObj.optStr("description")?.trim().orEmpty())
        }
        AskUserQuestion(question, options)
    }
}

fun formatAskUserResult(questions: List<AskUserQuestion>, answers: List<AskUserAnswer>): String {
    require(questions.size == answers.size) { "ask_user: ${questions.size} questions but ${answers.size} answers." }
    if (answers.all { it.selectedIndex == null && it.note.isBlank() }) {
        return "The user chose not to answer any of the questions. Use your own best judgment and continue."
    }
    return buildString {
        appendLine("The user's answers:")
        questions.forEachIndexed { i, q ->
            val a = answers[i]
            appendLine("Q${i + 1}: ${q.question}")
            val chosen = a.selectedIndex?.let { q.options.getOrNull(it) }
            if (chosen != null) {
                append("Answer: ${chosen.label}")
                if (chosen.description.isNotBlank()) append(" — ${chosen.description}")
                appendLine()
            } else {
                appendLine("Answer: The user did not choose an option for this question. Decide yourself.")
            }
            if (a.note.isNotBlank()) appendLine("Note: ${a.note}")
        }
    }.trim()
}

fun askUserSchema(): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
        put("questions", buildJsonObject {
            put("type", "array")
            put("description", "1-3 questions for the user. Each question has a 'question' and 2-4 'options'.")
            put("minItems", ASK_USER_MIN_QUESTIONS)
            put("maxItems", ASK_USER_MAX_QUESTIONS)
            put("items", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("question", buildJsonObject {
                        put("type", "string")
                        put("description", "The question to ask the user.")
                    })
                    put("options", buildJsonObject {
                        put("type", "array")
                        put("description", "2-4 options the user can tap. Each has a short 'label' and a one-line 'description'.")
                        put("minItems", ASK_USER_MIN_OPTIONS)
                        put("maxItems", ASK_USER_MAX_OPTIONS)
                        put("items", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("label", buildJsonObject {
                                    put("type", "string")
                                    put("description", "Short label for the option.")
                                })
                                put("description", buildJsonObject {
                                    put("type", "string")
                                    put("description", "One-line description of what choosing this option means.")
                                })
                            })
                            put("required", JsonArray(listOf(JsonPrimitive("label"), JsonPrimitive("description"))))
                        })
                    })
                })
                put("required", JsonArray(listOf(JsonPrimitive("question"), JsonPrimitive("options"))))
            })
        })
    })
    put("required", JsonArray(listOf(JsonPrimitive("questions"))))
}
