package com.example.byokchat.chat

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.browser.DirectBrowserOrder
import com.example.byokchat.tools.ParsedTool
import com.example.byokchat.tools.ToolResultClassification

data class ToolOutcome(
    val uid: String,
    val resultText: String,
    val isError: Boolean = false,
    val classification: ToolResultClassification =
        if (isError) ToolResultClassification.ERROR else ToolResultClassification.SUCCESS,
    val imagePaths: List<String> = emptyList(),
    val approvalWaitMs: Long = 0,
)

interface ToolRuntime {
    suspend fun execute(call: AiToolCall, turnId: String, exposed: List<ParsedTool>? = null, conversationId: String? = null): ToolOutcome
    fun endTurn(turnId: String)
    fun endRun(runKey: String) {}
    suspend fun awaitTakeoverResumed(runKey: String): Long = 0L
    fun hasDirectOrders(runKey: String): Boolean = false
    fun drainDirectOrders(runKey: String): List<DirectBrowserOrder> =
        emptyList()
    fun finishDirectOrders(runKey: String): List<DirectBrowserOrder> =
        emptyList()
    fun uidForName(name: String, exposed: List<ParsedTool>? = null): String?
    fun nameForUid(uid: String, exposed: List<ParsedTool>? = null): String?
    suspend fun definitionsForMain(selectedUids: List<String>): List<Pair<String, ToolDef>>
    suspend fun definitionsForSub(agent: SubAgentConfig): List<Pair<String, ToolDef>>
    fun isToolOff(uid: String): Boolean = false
    fun allUids(): List<String>
}
