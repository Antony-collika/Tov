package com.example.byokchat.browser

import com.example.byokchat.tools.UntrustedContent
import com.example.byokchat.tools.UntrustedKind

enum class DirectOrderKind {
    HAND_BACK,
    BRIEF,
    SCREENSHOT,
    ELEMENT_PICKER,
}

data class DirectBrowserOrder(
    val id: String,
    val runKey: String,
    val conversationId: String,
    val turnId: String,
    val turnNo: Int,
    val agentId: String?,
    val agentName: String,
    val kind: DirectOrderKind,
    val userText: String,
    val pageContent: String? = null,
    val pageUrl: String = "",
    val imagePaths: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val delivered: Boolean = false,
)

data class LiveBrowserTask(
    val runKey: String,
    val conversationId: String,
    val turnId: String,
    val turnNo: Int,
    val agentId: String?,
    val agentName: String,
    val tabId: String?,
)

object LiveTaskText {

    fun sessionTurnLabel(title: String?, turnNo: Int): String {
        val name = title?.trim().orEmpty().ifBlank { "New chat" }
        val shown = if (name.length > 20) name.take(20) + "…" else name
        return if (turnNo > 0) "\"$shown\" · turn $turnNo"
        else "\"$shown\""
    }
}

object DirectOrderText {

    fun modelText(order: DirectBrowserOrder): String {
        val parts = mutableListOf<String>()
        if (order.userText.isNotBlank()) parts += order.userText
        val page = order.pageContent?.takeIf { it.isNotBlank() }
        if (page != null) {
            val label = when (order.kind) {
                DirectOrderKind.ELEMENT_PICKER ->
                    "The user selected this from the page"
                else -> "The user sent this from the page"
            }
            val where = if (order.pageUrl.isNotBlank()) " (${order.pageUrl})" else ""
            parts += "$label$where:\n" +
                UntrustedContent.wrap(UntrustedKind.WEB, page)
        }
        if (order.imagePaths.isNotEmpty()) {
            parts += "[The user sent a screenshot of the current page. " +
                UntrustedContent.IMAGE_RULE + "]"
        }
        if (parts.isEmpty()) {
            parts += when (order.kind) {
                DirectOrderKind.SCREENSHOT ->
                    "[The user sent a screenshot of the current page.]"
                DirectOrderKind.ELEMENT_PICKER ->
                    "[The user selected elements on the current page.]"
                else -> "[The user sent this from the current page.]"
            }
        }
        return parts.joinToString("\n\n")
    }

    fun displayText(order: DirectBrowserOrder): String {
        if (order.userText.isNotBlank()) return order.userText
        return when (order.kind) {
            DirectOrderKind.SCREENSHOT -> "[Screenshot of the current page]"
            DirectOrderKind.ELEMENT_PICKER ->
                order.pageContent?.takeIf { it.isNotBlank() }
                    ?: "[Elements selected on the current page]"
            DirectOrderKind.BRIEF ->
                order.pageContent?.takeIf { it.isNotBlank() }
                    ?: "[Brief from the current page]"
            DirectOrderKind.HAND_BACK -> "[Handed the browser back]"
        }
    }

    fun eventText(order: DirectBrowserOrder): String =
        "You told ${order.agentName} directly: ${displayText(order)}"

    fun undeliveredEventText(order: DirectBrowserOrder): String =
        "Your direct note to ${order.agentName} was not delivered " +
            "because that run ended first: ${displayText(order)}"

    fun notRunResult(toolName: String): String =
        "Not run: the user gave a direct instruction that takes " +
            "priority over the rest of this round, so '$toolName' was " +
            "not executed. Read the user's instruction that follows " +
            "and continue from there."

    fun wakeSection(
        agentName: String,
        brief: String,
        orders: List<DirectBrowserOrder>,
    ): String? {
        if (orders.isEmpty()) return null
        val delivered = orders.filter { it.delivered }
        val undelivered = orders.filter { !it.delivered }
        return buildString {
            appendLine("Initial order to $agentName was: $brief")
            if (delivered.isNotEmpty()) {
                appendLine(
                    "During the run, the user directly instructed " +
                        "$agentName:",
                )
                delivered.forEach { order ->
                    appendLine("- ${displayText(order)}")
                }
                appendLine(
                    "The final result reflects both the initial order " +
                        "and the user's direct orders.",
                )
            }
            if (undelivered.isNotEmpty()) {
                appendLine(
                    "The following direct instruction(s) from the user " +
                        "arrived but were not applied because the run " +
                        "ended before $agentName could read them:",
                )
                undelivered.forEach { order ->
                    appendLine("- ${displayText(order)}")
                }
            }
            append(
                "This section records what already happened and is " +
                    "not a new instruction to continue.",
            )
        }
    }
}
