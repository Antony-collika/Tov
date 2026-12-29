package com.example.byokchat.chat

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.ai.Role
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.DirectOrderText
import com.example.byokchat.util.ModelTimeBudget
import com.example.byokchat.data.SubRunEntity
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.tools.CallerScope
import com.example.byokchat.tools.ParsedTool
import com.example.byokchat.tools.RunScope
import com.example.byokchat.tools.WorkspaceFs
import com.example.byokchat.tools.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class SubRunKey(val conversationId: String, val agentId: String)

enum class SubStopSource { USER, MAIN }

data class ActiveSubRun(
    val agentId: String,
    val name: String,
    val brief: String,
    val startedAt: Long,
    val rounds: Int = 0,
    val roundCap: Int = SubAgentConfig.DEFAULT_ROUND_CAP,
    val tokensUsed: Int = 0,
    val tokenBudget: Int = SubAgentConfig.DEFAULT_TOKEN_BUDGET,
    val turnNo: Int = 0,
    val title: String = "",
    val startedBy: String = "main",
    val startedByName: String = "Main",
)

class SubAgentRunner(
    private val settings: SettingsRepository,
    private val db: AppDatabase,
    private val tools: ToolRuntime,
    private val fs: WorkspaceFs,
    private val requestLog: RequestLog? = null,
    private val historySync: HistorySync? = null,
    private val browserNarration: BrowserNarrationGate? = null,
    private val activityStatus: AgentActivityStatus? = null,
    private val currentAgent: ((String) -> SubAgentConfig?)? = null,
) {
    companion object {
        const val SEND_TOOL_UID = com.example.byokchat.tools.ToolOfferGate.SEND_TOOL_UID
        const val SEND_TOOL_NAME = "send_message"

        const val HISTORY_MESSAGES = 20
        const val HISTORY_MESSAGE_CHARS = 1000

        const val DELIVERY_WAIT_TIMEOUT_MS = 5 * 60 * 1000L
        const val GREETING_ORDER_TIMEOUT_MS = 30_000L
        const val STOP_AWAIT_TIMEOUT_MS = 120_000L
    }

    private val runScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _activeSubs = MutableStateFlow<Map<SubRunKey, ActiveSubRun>>(emptyMap())
    val activeSubs: StateFlow<Map<SubRunKey, ActiveSubRun>> = _activeSubs.asStateFlow()

    fun activeRun(conversationId: String, agentId: String): ActiveSubRun? =
        _activeSubs.value[SubRunKey(conversationId, agentId)]

    private val _sessionSubTokens = MutableStateFlow<Map<String, Int>>(emptyMap())
    val sessionSubTokens: StateFlow<Map<String, Int>> = _sessionSubTokens.asStateFlow()

    private val _waitingDeliveries = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val waitingDeliveries: StateFlow<Map<String, Map<String, String>>> = _waitingDeliveries.asStateFlow()

    private val runJobs = ConcurrentHashMap<SubRunKey, Job>()
    private val runSubJobs = ConcurrentHashMap<SubRunKey, Job>()
    private val runResults = ConcurrentHashMap<SubRunKey, CompletableDeferred<SubRunResult>>()
    private val runKeysByKey = ConcurrentHashMap<SubRunKey, String>()
    private val stopRequested = ConcurrentHashMap<SubRunKey, SubStopSource>()
    private val userStoppedRuns = ConcurrentHashMap.newKeySet<SubRunKey>()
    private val greetingTickets = ConcurrentHashMap<String, AtomicInteger>()
    private val greetingNext = ConcurrentHashMap<String, AtomicInteger>()
    private val runTickets = ConcurrentHashMap<SubRunKey, Int>()
    private val writeMutexes = ConcurrentHashMap<String, Mutex>()
    private val pendingOutcomes = ConcurrentHashMap<String, MutableList<SubRunResult>>()
    private val manualWakeDelivered = ConcurrentHashMap<String, MutableSet<String>>()
    private val wakeMutex = Mutex()

    var onWake: ((String, List<SubRunResult>) -> Unit)? = null

    var onRunEnded: ((String, AgentRunEnd) -> Unit)? = null

    fun noteManualWakeToMain(conversationId: String, agentId: String) {
        manualWakeDelivered.getOrPut(conversationId) { ConcurrentHashMap.newKeySet() } += agentId
    }

    fun startRun(
        agent: SubAgentConfig,
        title: String,
        brief: String,
        conversationId: String,
        turnId: String,
        startedBy: String = "main",
        startedByName: String = "Main",
        explicitUserTask: Boolean = false,
        taskStartedAtMs: Long = 0L,
    ): SubRunKey? {
        val key = SubRunKey(conversationId, agent.id)
        val deferred = CompletableDeferred<SubRunResult>()
        if (runResults.putIfAbsent(key, deferred) != null) return null
        runTickets[key] = greetingTickets.getOrPut(conversationId) { AtomicInteger(0) }.getAndIncrement()
        val runKey = "sub:${agent.id}:${UUID.randomUUID()}"
        runKeysByKey[key] = runKey
        val job = runScope.launch {
            try {
                val result = run(
                    agent, title, brief, conversationId, turnId, startedBy,
                    startedByName, runKey, explicitUserTask, taskStartedAtMs,
                )
                deferred.complete(result)
                runCatching { noteRunFinished(key, result) }
            } catch (e: CancellationException) {
                deferred.completeExceptionally(e)
            } catch (e: Exception) {
                deferred.completeExceptionally(e)
            } finally {
                runJobs.remove(key)
                runResults.remove(key)
                runKeysByKey.remove(key, runKey)
                runCatching { tools.endRun(runKey) }
            }
        }
        runJobs[key] = job
        return key
    }

    suspend fun stopAgent(conversationId: String, agentId: String, source: SubStopSource): SubRunResult? {
        val key = SubRunKey(conversationId, agentId)
        val deferred = runResults[key] ?: return null
        if (runSubJobs.containsKey(key)) {
            stopRequested[key] = source
            runSubJobs[key]?.cancel()
        }
        return try {
            withTimeoutOrNull(STOP_AWAIT_TIMEOUT_MS) { deferred.await() }
        } catch (e: CancellationException) {
            if (currentCoroutineContext().isActive) null else throw e
        } catch (e: Exception) {
            null
        }
    }

    suspend fun stopRunKey(runKey: String): Boolean {
        val key = runKeysByKey.entries.firstOrNull { it.value == runKey }?.key
            ?: return true
        val deferred = runResults[key] ?: return true
        stopRequested[key] = SubStopSource.USER
        runSubJobs[key]?.cancel()
        return try {
            withTimeoutOrNull(STOP_AWAIT_TIMEOUT_MS) { deferred.await() } != null
        } catch (e: CancellationException) {
            if (currentCoroutineContext().isActive) false else throw e
        } catch (e: Exception) {
            true
        }
    }

    fun stopSub(conversationId: String, agentId: String) {
        val key = SubRunKey(conversationId, agentId)
        if (!runResults.containsKey(key)) return
        stopRequested[key] = SubStopSource.USER
        runSubJobs[key]?.cancel()
    }

    suspend fun stopAllSubs(conversationId: String) {
        val keys = runResults.keys.filter { it.conversationId == conversationId }
        if (keys.isEmpty()) return
        for (key in keys) {
            userStoppedRuns += key
            stopRequested[key] = SubStopSource.USER
        }
        wakeMutex.withLock { pendingOutcomes.remove(conversationId) }
        for (key in keys) runSubJobs[key]?.cancel()
    }

    private suspend fun noteRunFinished(key: SubRunKey, result: SubRunResult) {
        val wake = wakeMutex.withLock {
            val userStopped = userStoppedRuns.remove(key)
            val manuallyDelivered = manualWakeDelivered[key.conversationId]?.remove(key.agentId) == true &&
                result.status == SubRunStatus.DONE
            val pending = pendingOutcomes.getOrPut(key.conversationId) { mutableListOf() }
            val othersRunning = runResults.keys.any { it.conversationId == key.conversationId && it != key }
            val (nextPending, wake) = wakeAfterRunFinished(result, userStopped, manuallyDelivered, othersRunning, pending)
            if (nextPending.isEmpty()) pendingOutcomes.remove(key.conversationId)
            else pendingOutcomes[key.conversationId] = nextPending.toMutableList()
            wake
        }
        if (wake != null) onWake?.invoke(key.conversationId, wake)
    }

    private val metaMutex = Mutex()

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    private suspend fun run(
        agent: SubAgentConfig,
        title: String,
        brief: String,
        conversationId: String,
        turnId: String,
        startedBy: String = "main",
        startedByName: String = "Main",
        runKey: String = "sub:${agent.id}:${UUID.randomUUID()}",
        explicitUserTask: Boolean = false,
        taskStartedAtMs: Long = 0L,
    ): SubRunResult {
        val startedAt = System.currentTimeMillis()
        val msgDao = db.messages()
        val turnNo = msgDao.getTurn(conversationId, turnId).firstOrNull { it.role == "user" }?.turnNo ?: 0
        val runReasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0
        var rounds = 0
        val errorBlocker = ToolErrorBlocker(settings.maxConsecutiveToolErrors.value)
        var tokensUsed = 0
        val toolCalls = mutableListOf<String>()
        val mainOutbox = mutableListOf<String>()
        val sentToUser = mutableListOf<String>()
        val allReasoning = StringBuilder()
        val workCallRecords = mutableListOf<SubRunToolCall>()
        var stepResultsChars = 0
        val key = SubRunKey(conversationId, agent.id)
        var status = SubRunStatus.DONE
        var error: String? = null
        var finalText = ""
        var stopSource: SubStopSource? = null
        _activeSubs.update {
            it + (key to ActiveSubRun(agent.id, agent.name, brief, startedAt, roundCap = agent.roundCap, tokenBudget = agent.tokenBudget, turnNo = turnNo, title = title, startedBy = startedBy, startedByName = startedByName))
        }
        val subJob = Job(parent = currentCoroutineContext()[Job])
        runSubJobs[key] = subJob
        val pendingStop = stopRequested.remove(key)
        if (pendingStop != null) subJob.cancel()
        try {
            val cfg: ProviderConfig?
            val model: String
            if (agent.hasOwnModel) {
                cfg = settings.provider(agent.modelProviderId)
                model = agent.model.orEmpty()
                if (cfg == null) {
                    status = SubRunStatus.FAILED
                    error = "The agent's own model is not available: provider '${agent.modelProviderId}' was removed or renamed. Pick another model in the agent settings, or clear it to follow Main."
                }
            } else {
                cfg = settings.currentModelProvider()
                model = settings.currentModel.value.orEmpty()
            }
            if (status != SubRunStatus.FAILED && cfg == null) {
                status = SubRunStatus.FAILED
                error = "No AI provider is selected. Go to Settings → AI providers to add one."
            } else if (status != SubRunStatus.FAILED && model.isBlank()) {
                status = SubRunStatus.FAILED
                error = "No model is selected."
            } else if (status != SubRunStatus.FAILED && cfg != null) {
                val system = agent.systemPrompt
                val subMessages = mutableListOf<AiMessage>()
                if (agent.historyVisibility == HistoryVisibility.SEES_HISTORY) {
                    subMessages += historyForSub(conversationId, turnId)
                }
                subMessages += AiMessage(Role.USER, text = brief, reasoningEpoch = runReasoningEpoch)
                val reasoningProvider = when (cfg.type) {
                    ProviderType.OPENAI -> "openai"
                    ProviderType.CUSTOM -> "custom"
                    else -> null
                }
                val timeoutMinutes = settings.maxToolRoundTimeoutMinutes.value
                val timeBudget = ModelTimeBudget(timeoutMinutes * 60_000L, startedAt)
                withContext(subJob) {
                    while (true) {
                    timeBudget.addApprovalWait(tools.awaitTakeoverResumed(runKey))
                    val liveAgent = if (currentAgent == null) agent
                        else currentAgent(agent.id)?.takeIf { it.enabled }
                            ?: agent.copy(toolUids = emptyList())
                    val defs = tools.definitionsForSub(liveAgent)
                    val exposed = defs.map { (uid, def) -> ParsedTool(uid, def.name, def.description) }
                    val toolDefs = defs.map { it.second }
                    val compactedMessages = ContextBuilder.compactOldScreenshots(subMessages)
                    if (compactedMessages != subMessages) {
                        subMessages.clear()
                        subMessages.addAll(compactedMessages)
                    }
                    val estimate = TokenEstimator.text(system) +
                        subMessages.sumOf { TokenEstimator.message(it) } +
                        toolDefs.sumOf { TokenEstimator.text(it.name + it.description + it.schema.toString()) }
                    tokensUsed = maxOf(tokensUsed, estimate)
                    updateActive(key, agent, rounds, tokensUsed)
                    if (timeBudget.budgetExceeded() || timeBudget.wallCapExceeded(System.currentTimeMillis())) {
                        status = SubRunStatus.TIMEOUT
                        error = if (timeBudget.budgetExceeded())
                            "Stopped: the model used more than $timeoutMinutes minute(s) of model time (Max tool-round timeout). Tool time and waiting for approval do not count."
                        else
                            "Stopped: the run's total working time passed the safety limit. Tool time counts toward that limit; waiting for approval does not."
                        break
                    }
                    if (estimate > agent.tokenBudget) {
                        status = SubRunStatus.BUDGET_EXCEEDED
                        error = "Stopped: the estimated request ($estimate tokens) passed this agent's token budget (${agent.tokenBudget})."
                        break
                    }
                    if (rounds >= agent.roundCap) {
                        status = SubRunStatus.ROUND_CAP
                        error = "Stopped: the agent used all ${agent.roundCap} tool rounds."
                        break
                    }
                    tools.drainDirectOrders(runKey).forEach { order ->
                        subMessages += AiMessage(
                            Role.USER,
                            text = DirectOrderText.modelText(order),
                            imagePaths = order.imagePaths,
                            reasoningEpoch = runReasoningEpoch,
                        )
                    }
                    val request = AiRequest(
                        model, system, subMessages.toList(), toolDefs,
                        cfg.maxOutputTokens, settings.metadata.value,
                        sessionId = conversationId, turnNo = turnNo,
                    )
                    val text = StringBuilder()
                    var calls: List<AiToolCall> = emptyList()
                    var textSignature: String? = null
                    val reasoning = StringBuilder()
                    var replayJson: String? = null
                    val modelSegmentStart = System.currentTimeMillis()
                    try {
                    ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                        when (ev) {
                            is AiEvent.Text -> {
                                text.append(ev.delta)
                                ev.signature?.let { textSignature = it }
                                browserNarration?.roundText(
                                    conversationId, agent.id,
                                    "sub:${agent.id}:$turnId:$rounds",
                                    text.toString().trim(),
                                )
                            }
                            is AiEvent.Reasoning -> reasoning.append(ev.delta)
                            is AiEvent.Replay -> replayJson = ev.json
                            is AiEvent.ToolCalls -> calls = ev.calls
                        }
                    }
                    } finally {
                        timeBudget.addModelSegment(modelSegmentStart, System.currentTimeMillis())
                    }
                    allReasoning.append(reasoning)
                    if (calls.isEmpty() && rounds < agent.roundCap &&
                        tools.hasDirectOrders(runKey)
                    ) {
                        if (text.isNotBlank() || reasoning.isNotBlank()) {
                            subMessages += AiMessage(
                                Role.ASSISTANT, text = text.toString(),
                                thoughtSignature = textSignature,
                                reasoningText = reasoning.toString()
                                    .takeIf { it.isNotBlank() },
                                reasoningReplay = replayJson,
                                reasoningProvider = if (
                                    reasoning.isNotBlank() ||
                                    replayJson != null
                                ) reasoningProvider else null,
                                reasoningEpoch = runReasoningEpoch,
                            )
                        }
                        continue
                    }
                    if (calls.isEmpty()) {
                        finalText = text.toString()
                        browserNarration?.roundFinished(
                            conversationId, agent.id,
                            "sub:${agent.id}:$turnId:$rounds",
                            finalText.trim(),
                        )
                        break
                    }
                    rounds++
                    updateActive(key, agent, rounds, tokensUsed)
                    subMessages += AiMessage(
                        Role.ASSISTANT, text = text.toString(), toolCalls = calls,
                        thoughtSignature = textSignature,
                        reasoningText = reasoning.toString().takeIf { it.isNotBlank() },
                        reasoningReplay = replayJson,
                        reasoningProvider = if (reasoning.isNotBlank() || replayJson != null) reasoningProvider else null,
                        reasoningEpoch = runReasoningEpoch,
                    )
                    val workCalls = calls.filter { it.name != SEND_TOOL_NAME }
                        .map { it.copy(uid = tools.uidForName(it.name, exposed)) }
                    var toolRowWritten = false
                    val screenshotFollowUps = mutableListOf<AiMessage>()
                    for ((callIndex, call) in calls.withIndex()) {
                        timeBudget.addApprovalWait(tools.awaitTakeoverResumed(runKey))
                        if (tools.hasDirectOrders(runKey)) {
                            val remaining = calls.subList(callIndex, calls.size)
                            if (!toolRowWritten &&
                                remaining.any { it.name != SEND_TOOL_NAME }
                            ) {
                                runCatching {
                                    writeSubToolCalls(
                                        conversationId, turnId, turnNo, agent,
                                        workCalls,
                                        reasoningText = reasoning.toString()
                                            .takeIf { it.isNotBlank() },
                                        reasoningEpoch = runReasoningEpoch,
                                    )
                                }
                                toolRowWritten = true
                            }
                            for (skipped in remaining) {
                                val skippedUid = skipped.uid
                                    ?: tools.uidForName(skipped.name, exposed)
                                    ?: skipped.name
                                val notRun = ToolOutcome(
                                    skippedUid,
                                    DirectOrderText.notRunResult(skipped.name),
                                    false,
                                )
                                if (skipped.name != SEND_TOOL_NAME) {
                                    workCallRecords += SubRunToolCall(
                                        skipped.name, skipped.argsJson,
                                        notRun.resultText,
                                    )
                                    runCatching {
                                        writeSubToolResult(
                                            conversationId, turnId, turnNo,
                                            skipped, notRun,
                                            runReasoningEpoch,
                                        )
                                    }
                                }
                                subMessages += AiMessage(
                                    Role.TOOL, text = notRun.resultText,
                                    toolCallId = skipped.id,
                                    toolName = skipped.name,
                                    isError = false,
                                    reasoningEpoch = runReasoningEpoch,
                                )
                            }
                            break
                        }
                        val callUid = call.uid ?: tools.uidForName(call.name, exposed)
                        browserNarration?.toolStarting(conversationId)
                        val outcome = try {
                            if ((call.name == SEND_TOOL_NAME || callUid == SEND_TOOL_UID) &&
                                exposed.any { it.uid == SEND_TOOL_UID } && !tools.isToolOff(SEND_TOOL_UID)) {
                                val statusId = activityStatus?.begin(
                                    call.id, conversationId, agent.id, SEND_TOOL_NAME,
                                    turnId = turnId,
                                )
                                try {
                                    handleSend(call, agent, key, title, conversationId, turnId, turnNo, mainOutbox, sentToUser, runReasoningEpoch)
                                } finally {
                                    statusId?.let { activityStatus?.finish(it) }
                                }
                            } else {
                                workCallRecords += SubRunToolCall(call.name, call.argsJson)
                                if (!toolRowWritten) {
                                    runCatching {
                                        writeSubToolCalls(
                                            conversationId, turnId, turnNo, agent, workCalls,
                                            reasoningText = reasoning.toString().takeIf { it.isNotBlank() },
                                            reasoningEpoch = runReasoningEpoch,
                                        )
                                    }
                                    toolRowWritten = true
                                }
                                val toolUid = call.uid ?: tools.uidForName(call.name, exposed) ?: call.name
                                val callAction = ToolErrorBlocker.actionOf(call.argsJson)
                                val result = errorBlocker.refusalFor(toolUid, call.name, callAction)?.let { refusal ->
                                    ToolOutcome(toolUid, refusal, false)
                                } ?: withContext(
                                    CallerScope(agent.id) + RunScope(
                                        runKey, explicitUserTask, taskStartedAtMs,
                                        agentName = agent.name, turnNo = turnNo,
                                    ),
                                ) {
                                    tools.execute(call, turnId, exposed, conversationId)
                                }.also { errorBlocker.recordOutcome(toolUid, callAction, it.classification) }
                                runCatching {
                                    writeSubToolResult(conversationId, turnId, turnNo, call, result, runReasoningEpoch)
                                }
                                val lastIdx = workCallRecords.lastIndex
                                if (lastIdx >= 0) {
                                    val stored = truncateStepResult(
                                        result.resultText,
                                        RUN_STEP_RESULTS_MAX_CHARS - stepResultsChars,
                                    )
                                    stepResultsChars += stored.length
                                    workCallRecords[lastIdx] =
                                        workCallRecords[lastIdx].copy(result = stored)
                                }
                                result
                            }
                        } catch (e: CancellationException) {
                            browserNarration?.toolFinished(conversationId, agent.id, completed = false)
                            throw e
                        } catch (e: Exception) {
                            browserNarration?.toolFinished(conversationId, agent.id, completed = false)
                            throw e
                        }
                        browserNarration?.toolFinished(conversationId, agent.id, completed = true)
                        timeBudget.addApprovalWait(outcome.approvalWaitMs)
                        toolCalls += call.name
                        subMessages += AiMessage(
                            Role.TOOL, text = outcome.resultText,
                            toolCallId = call.id, toolName = call.name, isError = outcome.isError,
                            reasoningEpoch = runReasoningEpoch,
                        )
                        if (outcome.imagePaths.isNotEmpty()) {
                            screenshotFollowUps += AiMessage(
                                Role.USER,
                                text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
                                imagePaths = outcome.imagePaths,
                                toolCallId = call.id,
                                isToolScreenshot = true,
                                reasoningEpoch = runReasoningEpoch,
                            )
                        }
                    }
                    subMessages += screenshotFollowUps
                    }
                }
            }
        } catch (e: CancellationException) {
            val source = stopRequested.remove(key) ?: pendingStop
            stopSource = source
            status = SubRunStatus.INTERRUPTED
            error = when (source) {
                SubStopSource.USER -> "Stopped from the Members screen."
                SubStopSource.MAIN -> "Interrupted by Main."
                null -> "Interrupted by the user."
            }
        } catch (e: Exception) {
            if (!currentCoroutineContext().isActive) {
                status = SubRunStatus.INTERRUPTED
                error = "Interrupted by the user."
            } else {
                status = SubRunStatus.FAILED
                error = e.message ?: e.toString()
            }
        } finally {
            subJob.complete()
            runCatching {
                onRunEnded?.invoke(
                    runKey,
                    when (status) {
                        SubRunStatus.DONE -> AgentRunEnd.NORMAL
                        SubRunStatus.ROUND_CAP, SubRunStatus.BUDGET_EXCEEDED -> AgentRunEnd.CAP
                        SubRunStatus.TIMEOUT -> AgentRunEnd.TIMEOUT
                        SubRunStatus.FAILED -> AgentRunEnd.ERROR
                        SubRunStatus.INTERRUPTED ->
                            if (stopSource == SubStopSource.MAIN) AgentRunEnd.NORMAL
                            else AgentRunEnd.USER_STOP
                    },
                )
            }
            _activeSubs.update { it - key }
            activityStatus?.clearHeldForAgent(conversationId, agent.id)
            runSubJobs.remove(key)
            advanceGreetingGate(key)
            runTickets.remove(key)
            stopRequested.remove(key)
        }
        val result = withContext(NonCancellable) {
            finishOrFallback(agent, title, brief, conversationId, turnId, turnNo, startedAt, status, error, finalText, rounds, tokensUsed, toolCalls, mainOutbox, sentToUser, allReasoning.toString(), workCallRecords, interruptedByMain = stopSource == SubStopSource.MAIN, startedBy = startedBy, startedByName = startedByName, reasoningEpoch = runReasoningEpoch, runKey = runKey)
        }
        stopRequested.remove(key)
        _sessionSubTokens.update { it + (conversationId to (it[conversationId] ?: 0) + result.tokensUsed) }
        return result
    }

    private fun updateActive(
        key: SubRunKey,
        agent: SubAgentConfig,
        rounds: Int,
        tokensUsed: Int,
    ) {
        _activeSubs.update { current ->
            val active = current[key] ?: return@update current
            current + (key to active.copy(rounds = rounds, roundCap = agent.roundCap, tokensUsed = tokensUsed, tokenBudget = agent.tokenBudget))
        }
    }

    private suspend fun handleSend(
        call: AiToolCall,
        agent: SubAgentConfig,
        key: SubRunKey,
        title: String,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        mainOutbox: MutableList<String>,
        sentToUser: MutableList<String>,
        reasoningEpoch: Int,
    ): ToolOutcome {
        val args: JsonObject = try {
            if (call.argsJson.isBlank()) JsonObject(emptyMap())
            else Json.parseToJsonElement(call.argsJson) as? JsonObject
                ?: return ToolOutcome(SEND_TOOL_UID, "send_message needs an object with 'receiver' and 'text'.", true)
        } catch (e: Exception) {
            return ToolOutcome(SEND_TOOL_UID, "send_message: could not read its arguments (${e.message}).", true)
        }
        val text = args.str("text")?.trim().orEmpty()
        if (text.isEmpty()) {
            return ToolOutcome(SEND_TOOL_UID, "send_message: 'text' is empty — nothing was sent.", true)
        }
        return when (args.str("receiver")) {
            "user" -> {
                if (sentToUser.isEmpty()) {
                    awaitGreetingTurn(key)
                    writeSubMessage(conversationId, turnId, turnNo, agent, text, reasoningEpoch = reasoningEpoch)
                    advanceGreetingGate(key)
                } else {
                    deliverSubMessage(key, agent, title, text, reasoningEpoch)
                }
                sentToUser += text
                ToolOutcome(SEND_TOOL_UID, "Sent to the user.", false)
            }
            "main" -> {
                mainOutbox += text
                ToolOutcome(SEND_TOOL_UID, "Sent to Main — it will be included in your final report.", false)
            }
            else -> ToolOutcome(SEND_TOOL_UID, "send_message: 'receiver' must be \"user\" or \"main\".", true)
        }
    }

    private suspend fun deliverSubMessage(key: SubRunKey, agent: SubAgentConfig, title: String, text: String, reasoningEpoch: Int) {
        waitForFreeChannel(key)
        withContext(NonCancellable) {
            val msgDao = db.messages()
            val turnNo = (msgDao.maxTurnNo(key.conversationId) ?: 0) + 1
            writeSubMessage(key.conversationId, UUID.randomUUID().toString(), turnNo, agent, text, taskTitle = title, reasoningEpoch = reasoningEpoch)
        }
    }

    private suspend fun waitForFreeChannel(key: SubRunKey) {
        try {
            withTimeoutOrNull(DELIVERY_WAIT_TIMEOUT_MS) {
                db.messages().observe(key.conversationId).first { rows ->
                    val streaming = rows.firstOrNull { it.role == "assistant" && it.status == "streaming" }
                    if (streaming != null) {
                        val speaker = if (streaming.sender == null) "Main" else SubAgentStore.snapshot.displayName(streaming.sender)
                        setWaiting(key, speaker)
                        false
                    } else {
                        true
                    }
                }
            }
        } catch (e: CancellationException) {
        } finally {
            clearWaiting(key)
        }
    }

    private fun setWaiting(key: SubRunKey, speakerName: String) {
        _waitingDeliveries.update { current ->
            val conv = current[key.conversationId] ?: emptyMap()
            if (conv[key.agentId] == speakerName) current
            else current + (key.conversationId to (conv + (key.agentId to speakerName)))
        }
    }

    private fun clearWaiting(key: SubRunKey) {
        _waitingDeliveries.update { current ->
            val conv = current[key.conversationId] ?: return@update current
            val next = conv - key.agentId
            if (next.isEmpty()) current - key.conversationId else current + (key.conversationId to next)
        }
    }

    private suspend fun awaitGreetingTurn(key: SubRunKey) {
        val myTicket = runTickets[key] ?: return
        val next = greetingNext.getOrPut(key.conversationId) { AtomicInteger(0) }
        val deadline = System.currentTimeMillis() + GREETING_ORDER_TIMEOUT_MS
        while (next.get() < myTicket) {
            if (System.currentTimeMillis() >= deadline) return
            delay(100)
        }
    }

    private fun advanceGreetingGate(key: SubRunKey) {
        val myTicket = runTickets[key] ?: return
        greetingNext.getOrPut(key.conversationId) { AtomicInteger(0) }.getAndUpdate { current -> maxOf(current, myTicket + 1) }
    }

    private fun writeMutex(conversationId: String): Mutex =
        writeMutexes.getOrPut(conversationId) { Mutex() }

    private suspend fun historyForSub(conversationId: String, turnId: String): List<AiMessage> {
        val rows = db.messages().getAll(conversationId)
        return rows
            .filter { it.turnId != turnId && it.role in listOf("user", "assistant") && it.text.isNotBlank() }
            .takeLast(HISTORY_MESSAGES)
            .map { m ->
                val text = m.text.take(HISTORY_MESSAGE_CHARS)
                when (m.role) {
                    "user" -> AiMessage(Role.USER, text = text, reasoningEpoch = m.reasoningEpoch)
                    else -> {
                        val prefix = m.sender?.let { "[${SubAgentStore.snapshot.displayName(it)}] " }.orEmpty()
                        AiMessage(Role.ASSISTANT, text = prefix + text, reasoningEpoch = m.reasoningEpoch)
                    }
                }
            }
    }

    private suspend fun finishOrFallback(
        agent: SubAgentConfig,
        title: String,
        brief: String,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        startedAt: Long,
        status: SubRunStatus,
        error: String?,
        finalText: String,
        rounds: Int,
        tokensUsed: Int,
        toolCalls: List<String>,
        mainOutbox: List<String>,
        sentToUser: List<String>,
        reasoning: String,
        workCallRecords: List<SubRunToolCall>,
        interruptedByMain: Boolean = false,
        startedBy: String = "main",
        startedByName: String = "Main",
        reasoningEpoch: Int = 0,
        runKey: String = "",
    ): SubRunResult {
        val directOrders = if (runKey.isBlank()) emptyList()
        else tools.finishDirectOrders(runKey)
        return try {
            finish(agent, title, brief, conversationId, turnId, turnNo, startedAt, status, error, finalText, rounds, tokensUsed, toolCalls, mainOutbox, sentToUser, reasoning, workCallRecords, interruptedByMain, startedBy, startedByName, reasoningEpoch, directOrders)
        } catch (e: Exception) {
            SubRunResult(
                agentId = agent.id, agentName = agent.name,
                brief = fallbackBrief(finalText, sentToUser).ifBlank {
                    "${agent.name} couldn't finish: ${error ?: "unknown error"}"
                },
                detailed = listOfNotNull(
                    "Sub-agent ${agent.name} finished: ${status.name.lowercase()}.",
                    DirectOrderText.wakeSection(agent.name, brief, directOrders),
                ).joinToString("\n"),
                status = status, rounds = rounds, tokensUsed = tokensUsed,
                toolCalls = toolCalls.toList(), startedAt = startedAt,
                finishedAt = System.currentTimeMillis(), error = error,
                title = title, turnNo = turnNo,
                receipt = buildSubRunReceipt(agent.name, agent.id, title, turnNo, status),
            )
        }
    }

    private suspend fun finish(
        agent: SubAgentConfig,
        title: String,
        brief: String,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        startedAt: Long,
        status: SubRunStatus,
        error: String?,
        finalText: String,
        rounds: Int,
        tokensUsed: Int,
        toolCalls: List<String>,
        mainOutbox: List<String>,
        sentToUser: List<String>,
        reasoning: String,
        workCallRecords: List<SubRunToolCall>,
        interruptedByMain: Boolean = false,
        startedBy: String = "main",
        startedByName: String = "Main",
        reasoningEpoch: Int = 0,
        directOrders: List<com.example.byokchat.browser.DirectBrowserOrder> =
            emptyList(),
    ): SubRunResult {
        val finishedAt = System.currentTimeMillis()
        val detail = finalText.trim()
        val reportDetail = when {
            !interruptedByMain -> detail
            detail.isBlank() -> "Interrupted by Main."
            else -> "$detail\n\nInterrupted by Main."
        }
        val alreadySent = sentToUser.isNotEmpty()
        val userBrief = if (alreadySent) {
            sentToUser.last()
        } else if (finalText.isBlank()) {
            when (status) {
                SubRunStatus.DONE -> ""
                SubRunStatus.ROUND_CAP -> "${agent.name} did part of the task, then ran out of tool rounds."
                SubRunStatus.BUDGET_EXCEEDED -> "${agent.name} did part of the task, then ran out of token budget."
                SubRunStatus.FAILED -> "${agent.name} couldn't finish: ${error ?: "unknown error"}"
                SubRunStatus.INTERRUPTED -> "${agent.name} was stopped."
                SubRunStatus.TIMEOUT -> "${agent.name} did part of the task, then ran out of time."
            }
        } else {
            fallbackBrief(finalText, sentToUser)
        }
        val detailed = buildString {
            appendLine("Sub-agent ${agent.name} finished: ${status.name.lowercase().replace('_', ' ')}.")
            appendLine("Task: $brief")
            DirectOrderText.wakeSection(agent.name, brief, directOrders)
                ?.let { appendLine(it) }
            if (toolCalls.isNotEmpty()) appendLine("Tools called: ${toolCalls.joinToString(", ")}")
            appendLine("Rounds: $rounds/${agent.roundCap}, estimated tokens: ~$tokensUsed/${agent.tokenBudget}.")
            if (error != null) appendLine("Note: $error")
            if (mainOutbox.isNotEmpty()) {
                appendLine()
                appendLine("Messages from ${agent.name} to Main:")
                mainOutbox.forEach { appendLine("- $it") }
            }
            appendLine()
            append(reportDetail.ifBlank { "(no report text)" })
        }.trim()
        if (!alreadySent && userBrief.isNotBlank()) {
            deliverSubMessage(SubRunKey(conversationId, agent.id), agent, title, userBrief, reasoningEpoch)
        }
        val storedCalls = if (status == SubRunStatus.DONE) {
            workCallRecords.map { it.copy(result = "") }
        } else {
            workCallRecords
        }
        runCatching {
            db.subRuns().insert(
                SubRunEntity(
                    conversationId = conversationId,
                    turnNo = turnNo,
                    agent = agent.id,
                    agentName = agent.name,
                    startedBy = startedBy,
                    startedByName = startedByName,
                    title = title,
                    brief = brief,
                    status = status.name.lowercase(),
                    rounds = rounds,
                    tokens = tokensUsed,
                    toolCallsJson = encodeSubRunToolCalls(storedCalls),
                    messagesToMainJson = encodeSubRunStrings(mainOutbox),
                    directOrdersJson = encodeDirectOrderRecords(
                        directOrders.map { order ->
                            DirectOrderRecord(
                                at = order.createdAt,
                                kind = order.kind.name,
                                text = order.userText,
                                pageContent = order.pageContent,
                                imagePaths = order.imagePaths,
                                delivered = order.delivered,
                            )
                        },
                    ),
                    fullReport = detailed,
                    reasoning = reasoning,
                    error = error,
                    startedAt = startedAt,
                    finishedAt = finishedAt,
                ),
            )
        }
        directOrders.filter { !it.delivered }.forEach { order ->
            runCatching { writeDirectOrderEvent(db, order, undelivered = true) }
        }
        writeMetaRecord(
            conversationId, agent, brief, status, rounds, tokensUsed, toolCalls,
            startedAt, finishedAt, reportDetail.take(500), error, sentToUser.size, mainOutbox,
            startedBy, startedByName,
        )
        return SubRunResult(
            agentId = agent.id, agentName = agent.name, brief = userBrief, detailed = detailed,
            status = status, rounds = rounds, tokensUsed = tokensUsed,
            toolCalls = toolCalls.toList(), startedAt = startedAt, finishedAt = finishedAt, error = error,
            title = title, turnNo = turnNo,
            receipt = buildSubRunReceipt(agent.name, agent.id, title, turnNo, status),
        )
    }

    private suspend fun writeSubToolCalls(
        conversationId: String,
        turnId: String,
        turnNo: Int,
        agent: SubAgentConfig,
        workCalls: List<AiToolCall>,
        reasoningText: String? = null,
        reasoningEpoch: Int = 0,
    ) {
        writeMutex(conversationId).withLock {
            val msgDao = db.messages()
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "assistant",
                    text = "",
                    sender = agent.id,
                    toolCallsJson = json.encodeToString(callsSer, workCalls),
                    reasoningText = reasoningText,
                    status = "done",
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                ),
            )
        }
    }

    private suspend fun writeSubToolResult(
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int = 0,
    ) {
        writeMutex(conversationId).withLock {
            val msgDao = db.messages()
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "tool",
                    text = outcome.resultText,
                    imagePaths = encodeImages(outcome.imagePaths),
                    toolCallId = call.id,
                    toolUid = outcome.uid,
                    toolName = call.name,
                    toolIsError = outcome.isError,
                    approvalWaitMs = outcome.approvalWaitMs,
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                ),
            )
        }
    }

    private suspend fun writeSubMessage(
        conversationId: String,
        turnId: String,
        turnNo: Int,
        agent: SubAgentConfig,
        text: String,
        taskTitle: String? = null,
        reasoningEpoch: Int = 0,
    ) {
        writeMutex(conversationId).withLock {
            val msgDao = db.messages()
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "assistant",
                    text = text,
                    sender = agent.id,
                    taskTitle = taskTitle,
                    status = "done",
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                ),
            )
        }
        historySync?.let { sync ->
            runScope.launch {
                runCatching {
                    if (!sync.appendTurn(conversationId, turnNo)) sync.export(conversationId)
                }
            }
        }
    }

    private suspend fun writeMetaRecord(
        conversationId: String,
        agent: SubAgentConfig,
        brief: String,
        status: SubRunStatus,
        rounds: Int,
        tokens: Int,
        toolCalls: List<String>,
        startedAt: Long,
        finishedAt: Long,
        resultSummary: String,
        error: String?,
        sentToUser: Int = 0,
        messagesToMain: List<String> = emptyList(),
        startedBy: String = "main",
        startedByName: String = "Main",
    ) {
        runCatching {
            val conv = db.conversations().get(conversationId) ?: return
            val path = HistoryExporter.subRunsPath(conv)
            val record = SubRunRecord(
                agent = agent.id, agentName = agent.name, brief = brief,
                status = status.name.lowercase(), rounds = rounds, tokens = tokens,
                toolCalls = toolCalls, startedAt = startedAt, finishedAt = finishedAt,
                resultSummary = resultSummary, error = error,
                sentToUser = sentToUser, messagesToMain = messagesToMain,
                startedBy = startedBy, startedByName = startedByName,
            )
            val line = encodeSubRunRecord(record)
            metaMutex.withLock {
                if (fs.sessionExists(path)) fs.appendSessionText(path, "$line\n")
                else fs.writeSessionText(path, encodeSubRunsHeader(SubRunsHeader(session = conv.id.take(8))) + "\n$line\n")
            }
        }
    }
}
