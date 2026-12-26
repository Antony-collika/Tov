package com.example.byokchat.chat

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.ToolDef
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
    suspend fun definitions(exposed: List<ParsedTool>? = null): List<ToolDef>
    suspend fun execute(call: AiToolCall, turnId: String, exposed: List<ParsedTool>? = null, conversationId: String? = null): ToolOutcome
    fun endTurn(turnId: String)
    fun endRun(runKey: String) {}
    fun uidForName(name: String, exposed: List<ParsedTool>? = null): String?
    fun nameForUid(uid: String, exposed: List<ParsedTool>? = null): String?
    fun definitionsForUids(uids: List<String>): List<Pair<String, ToolDef>>
    fun definitionsForAgent(agent: SubAgentConfig, uids: List<String>): List<Pair<String, ToolDef>> =
        definitionsForUids(uids)
    fun allUids(): List<String>
}
