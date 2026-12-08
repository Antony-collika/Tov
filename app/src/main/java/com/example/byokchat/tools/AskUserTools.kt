package com.example.byokchat.tools

/**
 * The ask_user tool (human-in-the-loop, 08/12/2026, Duy): Main asks
 * the user 1-3 multiple-choice questions when a decision materially
 * affects the outcome and only the user can decide — modelled on
 * Claude Code's AskUserQuestion. The handler suspends on the broker
 * until the user answers or skips; the run then resumes with the
 * answers as this tool's result. Main only: subs are never offered
 * the tool (see [ToolRegistry.definitionsForAgent]) and the handler
 * refuses them outright as defence in depth.
 */
object AskUserTools {
    const val ASK_USER_TOOL_UID = "ask.user"

    fun build(broker: AskUserBroker): List<Tool> = listOf(
        Tool(
            uid = ASK_USER_TOOL_UID,
            group = ToolGroup.AGENTS,
            risk = Risk.READ,
            defaultName = "ask_user",
            defaultDescription = "Ask the user a question with ready-made options when a decision materially affects the outcome and only the user can decide. Ask 1-3 questions; each has 2-4 options (label + short description). The user answers by tapping options and may add a note, answer only some questions, or skip everything — a skipped question means the user did not choose, so decide that part yourself from the context. Use this instead of guessing when the user's choice changes what you should do; do not use it for things you can decide yourself or look up.",
            schema = askUserSchema(),
        ) { _, args ->
            if (currentCallerAgentId() != null) {
                throw ToolException("ask_user is for Main only — sub-agents cannot ask the user questions.")
            }
            val conversationId = currentConversationId()
                ?: throw ToolException("No conversation is open.")
            val turnId = currentTurnId() ?: throw ToolException("No turn is running.")
            val questions = parseAskUserArgs(args)
            val answers = broker.ask(AskUserRequest(conversationId, turnId, questions))
            formatAskUserResult(questions, answers)
        },
    )
}
