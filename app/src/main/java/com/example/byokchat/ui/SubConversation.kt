package com.example.byokchat.ui

import com.example.byokchat.chat.decodeDirectOrderRecords
import com.example.byokchat.chat.decodeSubRunStrings
import com.example.byokchat.data.SubRunEntity

const val MAIN_SENDER_ID = "main"

data class SubConversationItem(
    val key: String,
    val senderId: String,
    val senderName: String,
    val toName: String? = null,
    val text: String,
)

internal fun stripReportHeader(fullReport: String, agentName: String): String {
    val lines = fullReport.lines()
    var i = 0
    val roundsAt = lines.indexOfFirst { it.startsWith("Rounds: ") }
    if (roundsAt >= 0) {
        i = roundsAt + 1
        while (i < lines.size && lines[i].startsWith("Note: ")) i++
    } else {
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("Sub-agent ") && line.contains(" finished: ")) { i++; continue }
            if (line.startsWith("Task: ") || line.startsWith("Tools called: ") ||
                line.startsWith("Rounds: ") || line.startsWith("Note: ")
            ) { i++; continue }
            break
        }
    }
    while (i < lines.size && lines[i].isBlank()) i++
    if (i < lines.size && lines[i].trim() == "Messages from $agentName to Main:") {
        i++
        while (i < lines.size && lines[i].startsWith("- ")) i++
        while (i < lines.size && lines[i].isBlank()) i++
    }
    return lines.drop(i).joinToString("\n").trim()
}

fun buildSubConversation(
    runs: List<SubRunEntity>,
): List<SubConversationItem> = buildConversation(runs, mainInbox = false)

fun buildMainConversation(
    runs: List<SubRunEntity>,
): List<SubConversationItem> = buildConversation(runs, mainInbox = true)

private fun buildConversation(
    runs: List<SubRunEntity>,
    mainInbox: Boolean,
): List<SubConversationItem> {
    data class Timed(val at: Long, val order: Int, val item: SubConversationItem)
    val timed = mutableListOf<Timed>()
    var order = 0
    for (run in runs) {
        val brief = run.brief.ifBlank { run.title }
        if (brief.isNotBlank() && (!mainInbox || run.startedBy == MAIN_SENDER_ID)) {
            timed += Timed(
                run.startedAt, order++,
                SubConversationItem(
                    "run-${run.id}-brief",
                    senderId = run.startedBy,
                    senderName = run.startedByName,
                    toName = if (mainInbox) run.agentName else null,
                    text = brief,
                ),
            )
        }
        if (!mainInbox) {
            decodeDirectOrderRecords(run.directOrdersJson)
                .forEachIndexed { idx, direct ->
                    val text = direct.text.ifBlank {
                        when (direct.kind) {
                            "SCREENSHOT" -> "[Screenshot of the current page]"
                            else -> direct.pageContent.orEmpty()
                        }
                    }
                    if (text.isNotBlank()) {
                        timed += Timed(
                            direct.at, order++,
                            SubConversationItem(
                                "run-${run.id}-direct-$idx",
                                senderId = "user",
                                senderName = "You",
                                toName = run.agentName,
                                text = if (direct.delivered) text
                                else "$text\n(not delivered — the run " +
                                    "ended before ${run.agentName} " +
                                    "could read it)",
                            ),
                        )
                    }
                }
        }
        decodeSubRunStrings(run.messagesToMainJson).forEachIndexed { idx, text ->
            if (text.isNotBlank()) {
                timed += Timed(
                    run.finishedAt, order++,
                    SubConversationItem("run-${run.id}-main-$idx", senderId = run.agent, senderName = run.agentName, text = text),
                )
            }
        }
        val body = stripReportHeader(run.fullReport, run.agentName)
        if (body.isNotBlank() && body != "(no report text)") {
            timed += Timed(
                run.finishedAt, order++,
                SubConversationItem("run-${run.id}-report", senderId = run.agent, senderName = run.agentName, text = body),
            )
        }
    }
    return timed.sortedWith(compareBy({ it.at }, { it.order })).map { it.item }
}
