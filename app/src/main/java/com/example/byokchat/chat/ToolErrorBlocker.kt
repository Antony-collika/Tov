package com.example.byokchat.chat

/**
 * Blocks a tool that keeps failing in one run (24/11/2026): the lesson
 * from Bob calling get_completed_subagent_run 8 times in a row, about 3 seconds
 * apart, with no backoff — every call erroring, and the model just
 * calling again.
 *
 * Rule: in one run, when the same tool fails [maxConsecutiveErrors]
 * times in a row, it is switched off for the rest of that run. The
 * next call of that tool does not run at all — the caller gets a
 * normal result telling it the tool is off for this run, so it can
 * use another tool or finish its turn instead of erroring again.
 *
 * Scope is one run, not one turn: a new run (Main delegating the same
 * sub again, or a new Main turn) creates a fresh blocker and starts
 * counting again. The count is per tool: a success of that tool resets
 * its count to zero, and other tools do not touch it — only repeated
 * failures of the same tool trigger the block. Pure, so it can be
 * unit-tested without Android; ChatEngine (Main's turn) and
 * SubAgentRunner (a sub's run) each own one per run.
 */
class ToolErrorBlocker(private val maxConsecutiveErrors: Int) {
    companion object {
        /** Distinctive phrase in every blocker refusal, so the chat can tell a refusal apart from a real tool result (07/12/2026): a refused call never ran, so it proves no file was written — but it carries isError=false, like a success. */
        const val REFUSAL_MARKER = "switched off for the rest of this run"
    }

    private val limit = maxConsecutiveErrors.coerceAtLeast(1)
    private val consecutiveErrors = mutableMapOf<String, Int>()
    private val disabled = mutableSetOf<String>()

    // Identical-error lock (12/12/2026): the same error text coming
    // back from DIFFERENT tools (the model alternating web_navigate /
    // web_new_tab / web_list_tabs against one blocked session) never
    // reached any single tool's limit. Count identical consecutive
    // errors across tools; at the limit, web tools refuse for the
    // rest of the run so the loop breaks and the model reports.
    private var lastErrorSignature: String? = null
    private var identicalErrorCount = 0
    private var identicalErrorLocked = false

    fun isDisabled(uid: String): Boolean = uid in disabled

    /**
     * The refusal for a tool that is already switched off in this run,
     * or null when the tool may still run. A normal result, not an
     * error — the caller reads it as an instruction, not a failure.
     */
    fun refusalFor(uid: String, displayName: String): String? {
        if (identicalErrorLocked && uid.startsWith("web.")) {
            return "The same browsing error came back $limit times in a row, so web tools are " +
                "$REFUSAL_MARKER. Do not call them again in this run. " +
                "Report the error to the user and finish your turn."
        }
        if (uid !in disabled) return null
        return "Tool '$displayName' failed $limit times in a row, so it is $REFUSAL_MARKER. " +
            "Do not call it again in this run. Use another tool, or finish your turn with what you have."
    }

    /**
     * Record one outcome with its result text, so identical errors
     * across tools count toward the identical-error lock. A success
     * or a different error resets the identical count.
     */
    fun recordOutcome(uid: String, isError: Boolean, resultText: String) {
        record(uid, isError)
        if (!isError) {
            lastErrorSignature = null
            identicalErrorCount = 0
            return
        }
        val signature = errorSignature(resultText)
        identicalErrorCount = if (signature == lastErrorSignature) identicalErrorCount + 1 else 1
        lastErrorSignature = signature
        if (identicalErrorCount >= limit) identicalErrorLocked = true
    }

    /** The error part of a result, normalized: web snapshots carry error="...". */
    internal fun errorSignature(resultText: String): String {
        val match = Regex("error=\"([^\"]*)\"").find(resultText)
        return (match?.groupValues?.get(1) ?: resultText).trim().take(300)
    }

    /** Record one outcome of a tool call in this run. */
    fun record(uid: String, isError: Boolean) {
        if (uid in disabled) return
        if (isError) {
            val count = (consecutiveErrors[uid] ?: 0) + 1
            consecutiveErrors[uid] = count
            if (count >= limit) disabled += uid
        } else {
            consecutiveErrors[uid] = 0
        }
    }
}
