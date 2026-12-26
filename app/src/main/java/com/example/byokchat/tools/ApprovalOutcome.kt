package com.example.byokchat.tools

enum class ToolResultClassification { SUCCESS, ERROR, DENIED, NEUTRAL }

sealed interface ApprovalOutcome {
    data object Approved : ApprovalOutcome

    data class Denied(val reason: String? = null) : ApprovalOutcome

    data class SystemDenied(val reason: String? = null) : ApprovalOutcome

    data class TimedOut(val waitMs: Long) : ApprovalOutcome

    data object Cancelled : ApprovalOutcome

    val isApproved: Boolean get() = this is Approved

    val classification: ToolResultClassification
        get() = when (this) {
            is Approved -> ToolResultClassification.SUCCESS
            is Denied, is SystemDenied -> ToolResultClassification.DENIED
            is TimedOut, is Cancelled -> ToolResultClassification.NEUTRAL
        }

    fun resultText(): String? = when (this) {
        is Approved -> null
        is Denied -> ApprovalText.userDenied(reason)
        is SystemDenied -> ApprovalText.systemDenied(reason)
        is TimedOut -> ApprovalText.timedOut(waitMs)
        is Cancelled -> ApprovalText.cancelled()
    }
}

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
