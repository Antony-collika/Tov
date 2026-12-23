package com.example.byokchat.tools

/**
 * How one tool result is classified for the error lock and the work
 * card (audit item 2, 23/12/2026). A denial is its own outcome, not
 * an error and not a success: it never counts toward the repeated-
 * error lock, never resets a counter, and never shows as FAILED.
 * NEUTRAL is the same idea for an approval that timed out or was
 * cancelled before anyone answered.
 */
enum class ToolResultClassification { SUCCESS, ERROR, DENIED, NEUTRAL }

/**
 * The answer to one approval ask (ASK tool approval, browser
 * fill/send/sensitive approval, script approval). Denial follows
 * the Hand-back pattern: tapping Deny opens an optional reason box,
 * Send confirms the denial (empty reason allowed), Cancel returns
 * to the original approval. A timeout or a cancelled task is never
 * reported as the user denying.
 */
sealed interface ApprovalOutcome {
    data object Approved : ApprovalOutcome

    /** The user denied, with the optional reason they typed. */
    data class Denied(val reason: String? = null) : ApprovalOutcome

    /** The script-checking agent blocked it; [reason] is its reason. */
    data class SystemDenied(val reason: String? = null) : ApprovalOutcome

    /** Nobody answered within [waitMs]; the user did not deny. */
    data class TimedOut(val waitMs: Long) : ApprovalOutcome

    /** The task ended or was superseded before an answer. */
    data object Cancelled : ApprovalOutcome

    val isApproved: Boolean get() = this is Approved

    val classification: ToolResultClassification
        get() = when (this) {
            is Approved -> ToolResultClassification.SUCCESS
            is Denied, is SystemDenied -> ToolResultClassification.DENIED
            is TimedOut, is Cancelled -> ToolResultClassification.NEUTRAL
        }

    /** Model-facing result text, or null when approved (the tool runs). */
    fun resultText(): String? = when (this) {
        is Approved -> null
        is Denied -> ApprovalText.userDenied(reason)
        is SystemDenied -> ApprovalText.systemDenied(reason)
        is TimedOut -> ApprovalText.timedOut(waitMs)
        is Cancelled -> ApprovalText.cancelled()
    }
}

/**
 * Exact model-facing wording for a denial / timeout / cancellation,
 * plus the classifier the registry and the work card use to tell
 * these results apart from a success or an error. Denied wording is
 * exactly "User denied." / "System denied.", with a Reason line
 * only when a reason was actually given.
 */
object ApprovalText {
    const val USER_DENIED = "User denied."
    const val SYSTEM_DENIED = "System denied."
    const val TIMED_OUT_PREFIX = "Approval timed out:"
    const val CANCELLED_PREFIX = "Approval cancelled:"

    fun userDenied(reason: String?): String = withReason(USER_DENIED, reason)

    fun systemDenied(reason: String?): String = withReason(SYSTEM_DENIED, reason)

    fun timedOut(waitMs: Long): String =
        "$TIMED_OUT_PREFIX no answer within ${formatWait(waitMs)}, so this was not done. " +
            "The user did not deny it."

    fun cancelled(): String =
        "$CANCELLED_PREFIX the task ended or was superseded before an answer, " +
            "so this was not done. The user did not deny it."

    private fun withReason(head: String, reason: String?): String {
        val clean = reason?.trim().orEmpty()
        if (clean.isEmpty()) return head
        val escaped = clean.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", " ").replace("\r", " ")
        return "$head Reason: \"$escaped\""
    }

    private fun formatWait(waitMs: Long): String = when {
        waitMs >= 60_000 -> {
            val minutes = waitMs / 60_000
            if (minutes == 1L) "1 minute" else "$minutes minutes"
        }
        waitMs >= 1_000 -> {
            val seconds = waitMs / 1_000
            if (seconds == 1L) "1 second" else "$seconds seconds"
        }
        else -> "$waitMs milliseconds"
    }

    /**
     * Classification of a result text that carries an approval
     * outcome (browser tools return plain text), or null when the
     * text is an ordinary success/error the caller classifies itself.
     */
    fun classificationOf(resultText: String): ToolResultClassification? = when {
        resultText.startsWith(USER_DENIED) || resultText.startsWith(SYSTEM_DENIED) ->
            ToolResultClassification.DENIED
        resultText.startsWith(TIMED_OUT_PREFIX) || resultText.startsWith(CANCELLED_PREFIX) ->
            ToolResultClassification.NEUTRAL
        else -> null
    }

    fun isDenial(resultText: String): Boolean =
        classificationOf(resultText) == ToolResultClassification.DENIED
}
