package com.example.byokchat.chat

import com.example.byokchat.browser.LockedFields
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val DEFAULT_TIMEOUT_MS = 30_000L

const val SCRIPT_CODE_MAX_CHARS = 8_000

const val SCRIPT_TASK_MAX_CHARS = 500

const val UNVERIFIED_REASON = "Could not verify this script."

data class ResolvedRef(
    val ref: Int,
    val role: String,
    val label: String,
    val description: String,
)

data class ScriptCheckInput(
    val code: String,
    val touchedRefs: List<ResolvedRef>,
    val lockedFieldKinds: List<String>,
    val touchesLockedField: Boolean = false,
    val task: String,
    val pageUrl: String,
    val pageTitle: String,
)

data class InterpreterVerdict(
    val explanation: String,
    val clean: Boolean,
    val reason: String?,
)

const val INTERPRETER_SYSTEM_PROMPT =
    "You are a script checker for a web browser agent. You translate a short script into plain language and judge whether it is safe to run on the page it was written for.\n" +
        "\n" +
        "You are given:\n" +
        "- the task the user asked the browser agent to do,\n" +
        "- the page (URL and title only),\n" +
        "- the script the agent wants to run,\n" +
        "- the page elements the script touches, each with a reference number, a role, a label and a short description,\n" +
        "- how many locked fields are on the page and what kinds they are (for example password, one-time-code and payment fields), which the script must never touch. No reference number or value for a locked field is ever given.\n" +
        "\n" +
        "Rules:\n" +
        "- Explain in plain, non-technical language what the script WILL do to the listed elements. Write for someone who does not know programming: no reference numbers, no tool names, no code words, no jargon. For example: \"It will read the quote and the stats table on this page, nothing else. It will not touch the password field.\"\n" +
        "- The reference numbers in the element lists are only there so you can tell the elements apart. Never repeat them in your explanation.\n" +
        "- Judge whether the script: touches any locked field; reads any secret (a password, a code, a token, a card number); sends anything to a network address; or does anything beyond the stated task.\n" +
        "- Never ask for, repeat, or invent a password, secret or value. The element descriptions never contain values, and neither must your answer.\n" +
        "- Answer with ONLY a JSON object in exactly this shape, no code fence, no extra text:\n" +
        "{\"explanation\": \"...\", \"clean\": true, \"reason\": null}\n" +
        "- \"explanation\" is one or two short plain-language sentences saying what the script will do.\n" +
        "- \"clean\" is true only when the script does nothing beyond the stated task and touches no locked field, reads no secret and calls no network address. Otherwise false.\n" +
        "- \"reason\" is null when clean is true. When clean is false, \"reason\" is one short plain-language sentence saying what is wrong."

@Serializable
private data class InterpreterVerdictJson(
    val explanation: String? = null,
    val clean: Boolean? = null,
    val reason: String? = null,
)

private val interpreterJson = Json { ignoreUnknownKeys = true }

private const val FLAGGED_NO_REASON = "The script does something outside the task described."

private val refNumberPattern = Regex("(?i)(?:\\[ref\\s*=\\s*\\d+\\]|ref\\s*#?\\s*\\d+)")

private fun sanitizePlainText(text: String): String =
    refNumberPattern.replace(text, "").replace(Regex("\\s+"), " ").trim()

private fun truncatedCode(code: String): String {
    val trimmed = code.trim()
    if (trimmed.length <= SCRIPT_CODE_MAX_CHARS) return trimmed
    return trimmed.take(SCRIPT_CODE_MAX_CHARS).trimEnd() +
        "\n... (script truncated to $SCRIPT_CODE_MAX_CHARS characters)"
}

private fun refLine(ref: ResolvedRef): String =
    "- [ref=${ref.ref}] ${ref.role} \"${ref.label}\" — ${ref.description}"

fun interpreterUserPrompt(input: ScriptCheckInput): String {
    val touched = if (input.touchedRefs.isEmpty()) {
        "None — the script touches no listed element."
    } else {
        input.touchedRefs.joinToString("\n") { refLine(it) }
    }
    val locked = LockedFields.summary(input.lockedFieldKinds) +
        if (input.touchesLockedField) {
            "\nThe code touches a locked field."
        } else {
            ""
        }
    return "Task the user asked the browser agent to do:\n" +
        "<task>" + input.task.trim().take(SCRIPT_TASK_MAX_CHARS) + "</task>\n" +
        "\n" +
        "Page:\n" +
        "URL: " + input.pageUrl.trim() + "\n" +
        "Title: " + input.pageTitle.trim() + "\n" +
        "\n" +
        "Script the agent wants to run on this page:\n" +
        "<code>\n" + truncatedCode(input.code) + "\n</code>\n" +
        "\n" +
        "Elements the script touches (from the current page):\n" +
        touched + "\n" +
        "\n" +
        "Locked fields on this page (the script must not touch these):\n" +
        locked + "\n" +
        "\n" +
        "Respond with ONLY a JSON object in exactly this shape, no code fence, no extra text: " +
        "{\"explanation\": \"...\", \"clean\": true, \"reason\": null}"
}

fun buildPrompt(input: ScriptCheckInput): String =
    INTERPRETER_SYSTEM_PROMPT + "\n\n" + interpreterUserPrompt(input)

fun parseInterpreterVerdict(text: String): InterpreterVerdict {
    val unverified = InterpreterVerdict(explanation = "", clean = false, reason = UNVERIFIED_REASON)
    var raw = text.trim()
    if (raw.isEmpty()) return unverified
    if (raw.startsWith("```")) {
        raw = raw.removePrefix("```")
            .removePrefix("json").removePrefix("JSON")
            .trim()
            .removeSuffix("```").trim()
    }
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start < 0 || end <= start) return unverified
    val parsed = runCatching {
        interpreterJson.decodeFromString<InterpreterVerdictJson>(raw.substring(start, end + 1))
    }.getOrNull() ?: return unverified
    val clean = parsed.clean ?: return unverified
    val explanation = sanitizePlainText(parsed.explanation.orEmpty())
    if (explanation.isBlank()) return unverified
    return if (clean) {
        InterpreterVerdict(explanation = explanation, clean = true, reason = null)
    } else {
        val reason = sanitizePlainText(parsed.reason.orEmpty()).takeIf { it.isNotBlank() }
            ?: FLAGGED_NO_REASON
        InterpreterVerdict(explanation = explanation, clean = false, reason = reason)
    }
}

suspend fun interpret(
    input: ScriptCheckInput,
    callModel: suspend (systemPrompt: String, userContent: String) -> String,
): InterpreterVerdict {
    val raw = try {
        callModel(INTERPRETER_SYSTEM_PROMPT, interpreterUserPrompt(input))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return InterpreterVerdict(explanation = "", clean = false, reason = UNVERIFIED_REASON)
    }
    return parseInterpreterVerdict(raw)
}
