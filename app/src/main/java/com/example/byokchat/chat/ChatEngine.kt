package com.example.byokchat.chat

import com.example.byokchat.ai.AiEvent
import com.example.byokchat.ai.AiException
import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiRequest
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.MetadataParams
import com.example.byokchat.ai.Role
import com.example.byokchat.ai.ProviderFactory
import com.example.byokchat.ai.REQUEST_LOG_KIND_NAMING
import com.example.byokchat.ai.RequestLog
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageDao
import com.example.byokchat.data.DEFAULT_TITLE
import com.example.byokchat.data.displayTitle
import com.example.byokchat.data.isDefaultTitle
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.encodeImages
import com.example.byokchat.data.ProviderType
import com.example.byokchat.data.CardKind
import com.example.byokchat.data.RequestCard
import com.example.byokchat.data.RequestLayout
import com.example.byokchat.data.RequestLayoutStore
import com.example.byokchat.data.SettingsRepository
import com.example.byokchat.browser.AgentRunEnd
import com.example.byokchat.browser.BrowserNarrationGate
import com.example.byokchat.browser.DirectOrderText
import com.example.byokchat.util.ModelTimeBudget
import com.example.byokchat.tools.CallerScope
import com.example.byokchat.tools.RunScope
import com.example.byokchat.tools.WorkspaceFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class RepairMode { NONE, NO_TOOLS, DROP_LAST_TOOL_ROUND }

class ChatEngine(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val tools: ToolRuntime,
    private val notifier: ChatNotifier,
    private val requestLog: RequestLog? = null,
    private val layoutStore: RequestLayoutStore? = null,
    private val fs: WorkspaceFs? = null,
    private val historySync: HistorySync? = null,
    private val browserNarration: BrowserNarrationGate? = null,
    private val currentAgent: ((String) -> SubAgentConfig?)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val interruptedWriteMutex = Mutex()
    private val turnIds = ConcurrentHashMap<String, String>()
    private val runKeys = ConcurrentHashMap<String, String>()
    private val settleMutex = Mutex()
    private val _active = MutableStateFlow<Set<String>>(emptySet())
    val activeConversations: StateFlow<Set<String>> = _active.asStateFlow()
    private val pendingWake = ConcurrentHashMap<String, MutableList<SubRunResult>>()
    private val pendingWakeTexts = ConcurrentHashMap<String, MutableList<String>>()
    private val wakeMutex = Mutex()

    var onTurnEnded: ((String, AgentRunEnd) -> Unit)? = null
    private val userStoppedTurns = ConcurrentHashMap.newKeySet<String>()

    private val _live = MutableStateFlow<Map<String, String>>(emptyMap())
    val liveText: StateFlow<Map<String, String>> = _live.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    fun start(conversationId: String, turnId: String, repair: RepairMode = RepairMode.NONE, wakeText: String? = null, wakeTurnNo: Int? = null, servingAgentId: String? = null) {
        val agent = servingAgentId?.let { currentAgent?.invoke(it) }?.takeIf { it.enabled }
        val runKey = agent?.let { "sub:${it.id}:$turnId" } ?: "main:$turnId"
        val oldTurnId = turnIds.remove(conversationId)
        jobs[conversationId]?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                run(conversationId, turnId, repair, wakeText, wakeTurnNo, agent, runKey)
            } finally {
                withContext(NonCancellable) {
                    tools.finishDirectOrders(runKey)
                        .filter { !it.delivered }
                        .forEach { order ->
                            runCatching {
                                writeDirectOrderEvent(db, order, undelivered = true)
                            }
                        }
                }
                if (!userStoppedTurns.remove(turnId)) {
                    runCatching { onTurnEnded?.invoke(runKey, AgentRunEnd.NORMAL) }
                }
                tools.endTurn(turnId)
                turnIds.remove(conversationId, turnId)
                runKeys.remove(conversationId, runKey)
                if (jobs.remove(conversationId, currentCoroutineContext()[Job])) {
                    _active.update { it - conversationId }
                    withContext(NonCancellable) {
                        wakeMutex.withLock {
                            takeWake(conversationId)?.let { startWake(conversationId, it) }
                        }
                    }
                }
            }
        }
        jobs[conversationId] = job
        turnIds[conversationId] = turnId
        runKeys[conversationId] = runKey
        _active.update { it + conversationId }
        job.start()
        if (oldTurnId != null) scope.launch {
            settleTurn(conversationId, oldTurnId)
            exportHistory(conversationId)
        }
    }

    fun isActive(conversationId: String): Boolean = conversationId in _active.value

    fun requestWake(conversationId: String, outcomes: List<SubRunResult>) {
        scope.launch {
            withContext(NonCancellable) {
                wakeMutex.withLock {
                    val list = pendingWake.getOrPut(conversationId) { mutableListOf() }
                    list += outcomes
                    if (!isActive(conversationId)) {
                        takeWake(conversationId)?.let { startWake(conversationId, it) }
                    }
                }
            }
        }
    }

    fun requestWakeText(conversationId: String, text: String) {
        scope.launch {
            withContext(NonCancellable) {
                wakeMutex.withLock {
                    val list = pendingWakeTexts.getOrPut(conversationId) { mutableListOf() }
                    list += text
                    if (!isActive(conversationId)) {
                        takeWake(conversationId)?.let { startWake(conversationId, it) }
                    }
                }
            }
        }
    }

    private fun takeWake(conversationId: String): String? {
        val outcomes = pendingWake.remove(conversationId)?.takeIf { it.isNotEmpty() }
        val texts = pendingWakeTexts.remove(conversationId)?.takeIf { it.isNotEmpty() }
        if (outcomes == null && texts == null) return null
        return listOfNotNull(
            outcomes?.let { buildWakeText(it) },
            texts?.joinToString("\n\n"),
        ).joinToString("\n\n")
    }

    private suspend fun startWake(conversationId: String, wakeText: String) {
        val turnId = UUID.randomUUID().toString()
        val turnNo = (db.messages().maxTurnNo(conversationId) ?: 0) + 1
        start(conversationId, turnId, wakeText = wakeText, wakeTurnNo = turnNo)
    }

    fun stop(conversationId: String, endKind: AgentRunEnd = AgentRunEnd.USER_STOP) {
        val turnId = turnIds.remove(conversationId)
        val runKey = runKeys.remove(conversationId) ?: turnId?.let { "main:$it" }
        jobs.remove(conversationId)?.cancel()
        _active.update { it - conversationId }
        if (turnId != null) {
            userStoppedTurns += turnId
            runCatching { runKey?.let { onTurnEnded?.invoke(it, endKind) } }
        }
        if (turnId != null) scope.launch {
            settleTurn(conversationId, turnId)
            exportHistory(conversationId)
        }
    }

    fun stopTurn(turnId: String) {
        val conversationId = turnIds.entries.firstOrNull { it.value == turnId }?.key ?: return
        stop(conversationId)
    }

    suspend fun stopTurnAndAwait(turnId: String): Boolean {
        val conversationId = turnIds.entries.firstOrNull { it.value == turnId }?.key
            ?: return true
        val job = jobs[conversationId]
        stop(conversationId)
        if (job == null) return true
        return withTimeoutOrNull(120_000L) { job.join() } != null
    }

    suspend fun awaitSettled() {
        settleMutex.withLock { }
    }

    private suspend fun run(conversationId: String, turnId: String, repair: RepairMode = RepairMode.NONE, wakeText: String? = null, wakeTurnNo: Int? = null, agent: SubAgentConfig? = null, runKey: String = "main:$turnId") {
        val msgDao = db.messages()
        val myJob = currentCoroutineContext()[Job]
        val turnNo = wakeTurnNo ?: msgDao.getTurn(conversationId, turnId)
            .firstOrNull { it.role == "user" }?.turnNo ?: 0
        val runReasoningEpoch = db.conversations().get(conversationId)?.reasoningEpoch ?: 0
        val userMessage = msgDao.getTurn(conversationId, turnId)
            .firstOrNull { it.role == "user" }
        val firstUserText = userMessage?.text.orEmpty()
        val taskStartedAtMs = userMessage?.createdAt ?: 0L
        val titleAtTurnStart = db.conversations().get(conversationId)?.title ?: DEFAULT_TITLE
        val autoNameEligible = settings.autoNameConversations.value &&
            wakeText == null && turnNo == 1 &&
            (isDefaultTitle(titleAtTurnStart) || titleAtTurnStart == temporaryTitle(firstUserText))
        val deferNaming = autoNameEligible && firstUserText.isBlank()
        if (autoNameEligible && !deferNaming) {
            launchNamingRequest(conversationId, turnNo, firstUserText, titleAtTurnStart, namingContent = firstUserText)
        } else if (settings.autoNameConversations.value && wakeText == null && turnNo == 1 && !deferNaming) {
            val (namingProvider, namingModel) = settings.effectiveNamingModel()
                ?.let { (pid, m) -> (settings.provider(pid)?.name ?: pid) to m }
                ?: ("—" to "—")
            logNamingNotSent(
                conversationId, turnNo, namingProvider, namingModel,
                "title is already \"$titleAtTurnStart\" — naming only runs while the title is still the default or the temporary title",
            )
        }
        historySync?.let { runCatching { it.ensureSession(conversationId) } }
        val dropToolTurnId = if (repair == RepairMode.DROP_LAST_TOOL_ROUND) {
            msgDao.getAll(conversationId).filter { it.role == "tool" }.maxByOrNull { it.seq }?.turnId
        } else null
        var rounds = 0
        val errorBlocker = ToolErrorBlocker(settings.maxConsecutiveToolErrors.value)
        val timeoutMinutes = settings.maxToolRoundTimeoutMinutes.value
        val timeBudget = ModelTimeBudget(timeoutMinutes * 60_000L, System.currentTimeMillis())
        while (true) {
            timeBudget.addApprovalWait(tools.awaitTakeoverResumed(runKey))
            writeDirectOrderUserRows(
                msgDao, conversationId, turnId, turnNo, runReasoningEpoch, runKey,
            )
            val conv = db.conversations().get(conversationId) ?: return
            val assistantId = UUID.randomUUID().toString()
            val base = MessageEntity(
                id = assistantId,
                conversationId = conversationId,
                turnId = turnId,
                turnNo = turnNo,
                seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                role = "assistant",
                sender = agent?.id,
                text = "",
                status = "streaming",
                createdAt = System.currentTimeMillis(),
                reasoningEpoch = runReasoningEpoch,
            )
            msgDao.upsert(base)

            val text = StringBuilder()
            var calls: List<AiToolCall> = emptyList()
            var textSignature: String? = null
            val reasoning = StringBuilder()
            var replayJson: String? = null
            var reasoningProvider: String? = null
            var error: String? = null
            var cancelled: CancellationException? = null
            var exposed: List<com.example.byokchat.tools.ParsedTool>? = null
            try {
                val cfg = if (agent != null && agent.hasOwnModel) {
                    settings.provider(agent.modelProviderId)
                        ?: throw AiException("The agent's own model is not available: provider '${agent.modelProviderId}' was removed or renamed. Pick another model in the agent settings, or clear it to follow Main.")
                } else {
                    settings.currentModelProvider()
                        ?: throw AiException("No AI provider is selected. Go to Settings → AI providers to add one, then tap the model name in the message box to choose a model.")
                }
                if (cfg.apiKey.isBlank() && cfg.type != ProviderType.CUSTOM) {
                    throw AiException("The provider \"${cfg.name}\" has no API key yet. Enter the key in Settings.")
                }
                val model = if (agent != null && agent.hasOwnModel) agent.model.orEmpty()
                    else settings.currentModel.value.orEmpty()
                if (model.isBlank()) throw AiException("No model is selected. Tap the model name in the message box to choose one.")
                if (!cfg.effectiveBaseUrl().startsWith("http")) {
                    throw AiException("The server address of \"${cfg.name}\" is not valid (it must start with http:// or https://).")
                }

                val baseLayout = layoutStore?.effectiveLayout?.value
                    ?: RequestLayout.layoutWithNoTools(settings.defaultSystemPrompt.value)
                val vars = RequestLayout.requestVars(model, cfg.name)
                val readFile: (String) -> Result<String> = { path ->
                    runCatching { fs?.readCardFile(path) ?: error("No AI playground folder has been chosen.") }
                }
                val (resolvedLayout, fileErrors) = withContext(Dispatchers.IO) { baseLayout.resolveFiles(readFile) }
                layoutStore?.setFileErrors(fileErrors)
                val layout = if (agent == null) resolvedLayout else {
                    val cards = resolvedLayout.cards.mapNotNull { card ->
                        when (card.kind) {
                            CardKind.SYSTEM -> card.copy(text = agent.systemPrompt, enabled = true)
                            CardKind.FREE -> null
                            else -> card
                        }
                    }
                    if (cards.any { it.kind == CardKind.SYSTEM }) resolvedLayout.copy(cards = cards)
                    else resolvedLayout.copy(
                        cards = listOf(
                            RequestCard(RequestLayout.SYSTEM_ID, CardKind.SYSTEM, text = agent.systemPrompt),
                        ) + cards,
                    )
                }
                val defsForUids = when {
                    repair == RepairMode.NO_TOOLS -> emptyList()
                    agent != null -> tools.definitionsForSub(agent)
                        .filterNot { (uid, _) -> uid in SERVING_EXCLUDED_TOOL_UIDS }
                    else -> {
                        val selectedUids = layout.toolsCard()?.takeIf { it.enabled }
                            ?.effectiveSelectedToolUids(tools.allUids()).orEmpty()
                        tools.definitionsForMain(selectedUids)
                    }
                }
                exposed = defsForUids.map { (uid, def) ->
                    com.example.byokchat.tools.ParsedTool(uid, def.name, def.description)
                }
                val toolDefs = defsForUids.map { it.second }
                val system = layout.systemText(vars)
                val budget = ContextBuilder.budget(
                    cfg, model, system,
                    toolDefs.sumOf { TokenEstimator.text(it.name + it.description + it.schema.toString()) },
                )
                val assembled = RequestAssembler.assemble(
                    layout = layout,
                    rows = msgDao.getAll(conversationId).filter { it.id != assistantId },
                    toolDefs = toolDefs,
                    budget = budget,
                    nameForUid = { uid -> tools.nameForUid(uid, exposed) },
                    vars = vars,
                    dropToolTurnId = dropToolTurnId,
                    currentReasoningEpoch = conv.reasoningEpoch,
                    activeTurnId = turnId,
                )
                val metadata = settings.metadata.value
                val request = AiRequest(
                    model,
                    assembled.system,
                    if (wakeText != null && rounds == 0) assembled.sentMessages + AiMessage(Role.USER, wakeText) else assembled.sentMessages,
                    assembled.toolDefs,
                    cfg.maxOutputTokens,
                    metadata,
                    sessionId = conversationId,
                    turnNo = turnNo,
                    cutReasoningProviders = assembled.messages
                        .map { it.message }
                        .filter { it.reasoningCut && !it.reasoningText.isNullOrBlank() }
                        .mapNotNull { it.reasoningProvider }
                        .toSet(),
                )

                var lastFlush = System.currentTimeMillis()
                var lastLive = 0L
                reasoningProvider = when (cfg.type) {
                    ProviderType.OPENAI -> "openai"
                    ProviderType.CUSTOM -> "custom"
                    else -> null
                }
                val modelSegmentStart = System.currentTimeMillis()
                try {
                ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                    when (ev) {
                        is AiEvent.Text -> {
                            text.append(ev.delta)
                            ev.signature?.let { textSignature = it }
                            val now = System.currentTimeMillis()
                            if (now - lastLive >= LIVE_INTERVAL_MS) {
                                _live.update { it + (assistantId to text.toString()) }
                                browserNarration?.roundText(
                                    conversationId, agent?.id ?: "main", assistantId, text.toString(),
                                )
                                lastLive = now
                            }
                            if (now - lastFlush > DB_FLUSH_MS) {
                                msgDao.updateText(assistantId, text.toString())
                                lastFlush = now
                            }
                        }
                        is AiEvent.Reasoning -> reasoning.append(ev.delta)
                        is AiEvent.Replay -> replayJson = ev.json
                        is AiEvent.ToolCalls -> calls = ev.calls
                    }
                }
                } finally {
                    timeBudget.addModelSegment(modelSegmentStart, System.currentTimeMillis())
                }
            } catch (e: CancellationException) {
                cancelled = e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }

            calls = calls.map { it.copy(uid = tools.uidForName(it.name, exposed)) }

            val replyText = text.toString()
            browserNarration?.roundText(conversationId, agent?.id ?: "main", assistantId, replyText)

            var persistError: String? = null
            try {
                withContext(NonCancellable) {
                    if (jobs[conversationId] === myJob) {
                        if (replyText.isNotEmpty()) _live.update { it + (assistantId to replyText) }
                        when {
                            error != null -> msgDao.upsert(base.copy(text = replyText, status = "error", error = error))
                            replyText.isEmpty() && calls.isEmpty() ->
                                if (cancelled != null) msgDao.deleteById(assistantId)
                                else msgDao.upsert(base.copy(status = "error", error = "The AI returned no content."))
                            else -> msgDao.upsert(
                                base.copy(
                                    text = replyText,
                                    toolCallsJson = if (calls.isEmpty()) null else json.encodeToString(callsSer, calls),
                                    thoughtSignature = textSignature,
                                    reasoningText = reasoning.toString().takeIf { it.isNotBlank() },
                                    reasoningReplay = replayJson,
                                    reasoningProvider = if (reasoning.isNotBlank() || replayJson != null) reasoningProvider else null,
                                    status = "done",
                                )
                            )
                        }

                    } else if (replyText.isEmpty() && calls.isEmpty()) {
                        settleMutex.withLock {
                            val cur = msgDao.getAll(conversationId).firstOrNull { it.id == assistantId }
                            if (cur?.status == "streaming" && cur.text.isBlank()) msgDao.deleteById(assistantId)
                        }
                    }
                    db.conversations().touch(conversationId, System.currentTimeMillis())
                    _live.update { it - assistantId }
                }
            } catch (e: Exception) {
                val detail = e.message ?: e.javaClass.simpleName
                _live.update { it - assistantId }
                if (cancelled == null && jobs[conversationId] === myJob) {
                    val bubbleError = error ?: "Could not save the reply: $detail"
                    runCatching {
                        withContext(NonCancellable) {
                            msgDao.upsert(base.copy(text = replyText, status = "error", error = bubbleError))
                        }
                    }.onFailure {
                        runCatching { withContext(NonCancellable) { msgDao.deleteById(assistantId) } }
                    }
                    if (error == null) persistError = bubbleError
                }
            }
            if (persistError != null) error = persistError
            cancelled?.let { throw it }
            if (error == null && calls.isEmpty() &&
                rounds < settings.maxToolRounds.value &&
                tools.hasDirectOrders(runKey)
            ) {
                continue
            }
            if (error != null || calls.isEmpty()) {
                if (jobs[conversationId] === myJob) {
                    browserNarration?.roundFinished(
                        conversationId, agent?.id ?: "main", assistantId, replyText,
                    )
                }
                if (jobs[conversationId] === myJob) notifyFinished(conversationId, displayTitle(conv.title), success = error == null && replyText.isNotEmpty(), answer = replyText)
                if (deferNaming && jobs[conversationId] === myJob) {
                    if (error == null && replyText.isNotBlank()) {
                        launchNamingRequest(
                            conversationId, turnNo, firstUserText, titleAtTurnStart,
                            namingContent = namingContentFromReply(replyText),
                        )
                    } else {
                        val (namingProvider, namingModel) = settings.effectiveNamingModel()
                            ?.let { (pid, m) -> (settings.provider(pid)?.name ?: pid) to m }
                            ?: ("—" to "—")
                        logNamingNotSent(
                            conversationId, turnNo, namingProvider, namingModel,
                            if (error != null) "main turn ended with an error — no reply text to name from"
                            else "main reply has no text — first message had no text, so there is nothing to name from",
                        )
                    }
                }
                exportHistoryInBackground(conversationId, turnNo)
                return
            }

            rounds++
            val maxToolRounds = settings.maxToolRounds.value
            if (rounds > maxToolRounds) {
                msgDao.upsert(
                    base.copy(
                        id = UUID.randomUUID().toString(),
                        turnNo = turnNo,
                        seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                        status = "error",
                        text = "",
                        toolCallsJson = null,
                        error = "Stopped because the AI called tools for more than $maxToolRounds rounds in a row.",
                    )
                )
                browserNarration?.roundFinished(
                    conversationId, agent?.id ?: "main", assistantId, replyText,
                )
                notifyFinished(conversationId, displayTitle(conv.title), success = false, answer = "")
                exportHistoryInBackground(conversationId, turnNo)
                return
            }
            val wallCapHit = !timeBudget.budgetExceeded() &&
                timeBudget.wallCapExceeded(System.currentTimeMillis())
            if (timeBudget.budgetExceeded() || wallCapHit) {
                msgDao.upsert(
                    base.copy(
                        id = UUID.randomUUID().toString(),
                        turnNo = turnNo,
                        seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                        status = "error",
                        text = "",
                        toolCallsJson = null,
                        error = if (wallCapHit)
                            "Stopped because the run's total working time passed the safety limit. Tool time counts toward that limit; waiting for your approval does not."
                        else
                            "Stopped because the model used more than $timeoutMinutes minute(s) of model time (Max tool-round timeout). Tool time and waiting for your approval do not count.",
                    )
                )
                browserNarration?.roundFinished(
                    conversationId, agent?.id ?: "main", assistantId, replyText,
                )
                notifyFinished(conversationId, displayTitle(conv.title), success = false, answer = "")
                exportHistoryInBackground(conversationId, turnNo)
                return
            }
            for ((callIndex, call) in calls.withIndex()) {
                timeBudget.addApprovalWait(
                    tools.awaitTakeoverResumed(runKey),
                )
                if (tools.hasDirectOrders(runKey)) {
                    for (skipped in calls.subList(callIndex, calls.size)) {
                        val skippedUid = skipped.uid
                            ?: tools.uidForName(skipped.name, exposed)
                            ?: skipped.name
                        recordToolResult(
                            msgDao, conversationId, turnId, turnNo, skipped,
                            ToolOutcome(
                                skippedUid,
                                DirectOrderText.notRunResult(skipped.name),
                                false,
                            ),
                            runReasoningEpoch,
                        )
                    }
                    break
                }
                val toolUid = call.uid ?: tools.uidForName(call.name, exposed) ?: call.name
                browserNarration?.toolStarting(conversationId)
                val outcome = try {
                    val callAction = ToolErrorBlocker.actionOf(call.argsJson)
                    errorBlocker.refusalFor(toolUid, call.name, callAction)?.let { refusal ->
                        ToolOutcome(toolUid, refusal, false)
                    } ?: withContext(
                        RunScope(
                            runKey,
                            explicitUserTask = wakeText == null,
                            taskStartedAtMs = taskStartedAtMs,
                            agentName = agent?.name ?: "Main",
                            turnNo = turnNo,
                        ) + (agent?.let { CallerScope(it.id) }
                            ?: kotlinx.coroutines.EmptyCoroutineContext),
                    ) {
                        tools.execute(call, turnId, exposed, conversationId)
                    }
                        .also { errorBlocker.recordOutcome(toolUid, callAction, it.classification) }
                } catch (e: CancellationException) {
                    browserNarration?.toolFinished(conversationId, agent?.id ?: "main", completed = false)
                    writeInterruptedResults(msgDao, conversationId, turnId, turnNo, calls, calls.indexOf(call), runReasoningEpoch)
                    throw e
                } catch (e: Exception) {
                    browserNarration?.toolFinished(conversationId, agent?.id ?: "main", completed = false)
                    throw e
                }
                browserNarration?.toolFinished(conversationId, agent?.id ?: "main", completed = true)
                if (jobs[conversationId] !== myJob) return
                timeBudget.addApprovalWait(outcome.approvalWaitMs)
                recordToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, runReasoningEpoch)
            }
        }
    }

    private suspend fun writeDirectOrderUserRows(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        reasoningEpoch: Int,
        runKey: String,
    ) {
        tools.drainDirectOrders(runKey).forEach { order ->
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "user",
                    text = DirectOrderText.modelText(order),
                    imagePaths = encodeImages(order.imagePaths),
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                ),
            )
        }
    }

    private suspend fun recordToolResult(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ) {
        try {
            withTimeout(TOOL_RESULT_UPSERT_TIMEOUT_MS) {
                msgDao.upsert(toolResultEntity(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch))
            }
        } catch (e: TimeoutCancellationException) {
            recordErrorToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordErrorToolResult(msgDao, conversationId, turnId, turnNo, call, outcome, reasoningEpoch)
        }
    }

    private suspend fun recordErrorToolResult(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ): Boolean = runCatching {
        withTimeout(TOOL_RESULT_UPSERT_TIMEOUT_MS) {
            msgDao.upsert(
                toolResultEntity(
                    msgDao, conversationId, turnId, turnNo, call,
                    outcome.copy(resultText = ModelFacingText.subResultNotRecorded(call.name), isError = true, classification = com.example.byokchat.tools.ToolResultClassification.ERROR),
                    reasoningEpoch,
                ),
            )
        }
    }.isSuccess

    private suspend fun toolResultEntity(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        call: AiToolCall,
        outcome: ToolOutcome,
        reasoningEpoch: Int,
    ): MessageEntity = MessageEntity(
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
    )

    private suspend fun writeInterruptedResults(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        calls: List<AiToolCall>,
        fromIndex: Int,
        reasoningEpoch: Int,
    ) = withContext(NonCancellable) {
        interruptedWriteMutex.withLock {
            writeInterruptedResultsLocked(msgDao, conversationId, turnId, turnNo, calls, fromIndex, reasoningEpoch)
        }
    }

    private suspend fun writeInterruptedResultsLocked(
        msgDao: MessageDao,
        conversationId: String,
        turnId: String,
        turnNo: Int,
        calls: List<AiToolCall>,
        fromIndex: Int,
        reasoningEpoch: Int,
    ) {
        if (calls.isEmpty()) return
        val existing = msgDao.getAll(conversationId)
            .filter { it.role == "tool" }
            .mapNotNull { it.toolCallId }
            .toSet()
        for (call in calls.subList(fromIndex.coerceIn(0, calls.size), calls.size)) {
            if (call.id in existing) continue
            msgDao.upsert(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    turnId = turnId,
                    turnNo = turnNo,
                    seq = (msgDao.maxSeq(conversationId) ?: 0) + 1,
                    role = "tool",
                    text = ModelFacingText.INTERRUPTED,
                    toolCallId = call.id,
                    toolUid = call.uid,
                    toolName = call.name,
                    toolIsError = false,
                    createdAt = System.currentTimeMillis(),
                    reasoningEpoch = reasoningEpoch,
                )
            )
        }
    }

    private suspend fun settleTurn(conversationId: String, turnId: String) {
        settleMutex.withLock {
            markTurnInterrupted(conversationId, turnId)
            settleStreamingMessages(conversationId, turnId)
        }
    }

    private suspend fun markTurnInterrupted(conversationId: String, turnId: String) {
        val msgDao = db.messages()
        val turnRows = msgDao.getAll(conversationId).filter { it.turnId == turnId }
        val turnNo = turnRows.firstOrNull { it.role == "assistant" }?.turnNo ?: return
        val calls = turnRows.filter { it.role == "assistant" }.flatMap { m ->
            runCatching { json.decodeFromString(callsSer, m.toolCallsJson ?: "[]") }.getOrDefault(emptyList())
        }
        val epoch = turnRows.maxOfOrNull { it.reasoningEpoch } ?: 0
        writeInterruptedResults(msgDao, conversationId, turnId, turnNo, calls, 0, epoch)
    }

    private suspend fun settleStreamingMessages(conversationId: String, turnId: String) {
        val msgDao = db.messages()
        val live = _live.value
        for (m in msgDao.getAll(conversationId).filter { it.turnId == turnId && it.role == "assistant" && it.status == "streaming" }) {
            val text = live[m.id]?.takeIf { it.isNotBlank() } ?: m.text
            val calls = runCatching { json.decodeFromString(callsSer, m.toolCallsJson ?: "[]") }.getOrDefault(emptyList())
            if (text.isBlank() && calls.isEmpty()) {
                msgDao.deleteById(m.id)
            } else {
                msgDao.upsert(m.copy(text = text, status = "done"))
            }
            _live.update { it - m.id }
        }
    }

    suspend fun exportHistory(conversationId: String) {
        if (historySync != null) {
            historySync.export(conversationId)
            return
        }
        val f = fs ?: return
        HistoryExporter.exportHistory(f, db, conversationId)
    }

    suspend fun exportHistory(conversationId: String, turnNo: Int) {
        if (historySync != null) {
            if (historySync.appendTurn(conversationId, turnNo)) return
            historySync.export(conversationId)
            return
        }
        val f = fs ?: return
        HistoryExporter.exportHistory(f, db, conversationId)
    }

    private fun exportHistoryInBackground(conversationId: String, turnNo: Int) {
        scope.launch { exportHistory(conversationId, turnNo) }
    }

    private fun launchNamingRequest(
        conversationId: String,
        turnNo: Int,
        firstUserText: String,
        titleAtTurnStart: String,
        namingContent: String,
    ) {
        val naming = settings.effectiveNamingModel()
        if (naming == null) {
            logNamingNotSent(conversationId, turnNo, "—", "—", "no naming model selected — no main model chosen")
            return
        }
        val cfg = settings.provider(naming.first)
        if (cfg == null) {
            logNamingNotSent(conversationId, turnNo, naming.first, naming.second, "naming provider \"${naming.first}\" not found")
            return
        }
        if (cfg.apiKey.isBlank() && cfg.type != ProviderType.CUSTOM) {
            logNamingNotSent(conversationId, turnNo, cfg.name, naming.second, "API key is blank for provider \"${cfg.name}\"")
            return
        }
        if (!cfg.effectiveBaseUrl().startsWith("http")) {
            logNamingNotSent(conversationId, turnNo, cfg.name, naming.second, "base URL \"${cfg.effectiveBaseUrl()}\" is not http(s)")
            return
        }
        scope.launch {
            val launchedAt = System.currentTimeMillis()
            var rawText = ""
            var parsed: AutoName? = null
            var applied = false
            var failure: Throwable? = null
            runCatching {
                val text = StringBuilder()
                val request = AiRequest(
                    model = naming.second,
                    system = NAMING_SYSTEM_PROMPT,
                    messages = listOf(AiMessage(Role.USER, namingUserPrompt(namingContent))),
                    tools = emptyList(),
                    maxOutputTokens = 1024,
                    metadata = MetadataParams(
                        effort = settings.metadata.value.effort,
                    ),
                    sessionId = conversationId,
                    turnNo = turnNo,
                    logKind = REQUEST_LOG_KIND_NAMING,
                )
                ProviderFactory.create(cfg, requestLog).stream(request).collect { ev ->
                    if (ev is AiEvent.Text) text.append(ev.delta)
                }
                rawText = text.toString()
                parsed = parseAutoNameJson(rawText)
                parsed?.let { applied = applyAutoName(conversationId, titleAtTurnStart, firstUserText, it) }
            }.onFailure { failure = it }
            recordNamingOutcome(conversationId, turnNo, launchedAt, cfg.name, naming.second, rawText, parsed, applied, failure)
        }
    }

    private fun logNamingNotSent(conversationId: String, turnNo: Int, provider: String, model: String, reason: String) {
        val log = requestLog ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val body = buildJsonObject {
                        put("naming", "not sent")
                        put("reason", reason)
                    }
                    val id = log.beginRequest(provider, model, body, sessionId = conversationId, turnNo = turnNo, kind = REQUEST_LOG_KIND_NAMING)
                    if (id >= 0) log.setNote(id, conversationId, "Naming result: not sent — $reason")
                }
            }
        }
    }

    private suspend fun recordNamingOutcome(
        conversationId: String,
        turnNo: Int,
        launchedAt: Long,
        provider: String,
        model: String,
        rawText: String,
        parsed: AutoName?,
        applied: Boolean,
        failure: Throwable?,
    ) {
        val log = requestLog ?: return
        val note = when {
            failure != null -> "Naming result: request failed — ${failure.message ?: failure::class.simpleName}"
            parsed != null -> buildString {
                append("Naming result: title=\"${parsed.title}\" icon=${parsed.iconEmoji ?: "(none)"}")
                append(if (applied) " — applied." else " — not applied (title changed meanwhile, kept as is).")
            }
            rawText.isBlank() -> "Naming result: no text received — model returned no content (see raw response in this entry)."
            else -> "Naming result: could not parse JSON from: ${rawText.take(500)}"
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val entry = log.entries(conversationId).firstOrNull {
                    it.kind == REQUEST_LOG_KIND_NAMING && it.turnNo == turnNo && it.timeMillis >= launchedAt
                }
                if (entry != null) {
                    log.setNote(entry.id, entry.sessionId, note)
                } else if (failure != null) {
                    logNamingNotSent(conversationId, turnNo, provider, model, "request failed before send — ${failure.message ?: failure::class.simpleName}")
                }
            }
        }
    }

    private suspend fun applyAutoName(conversationId: String, expectedTitle: String, firstUserText: String, name: AutoName): Boolean {
        if (!isDefaultTitle(expectedTitle) && expectedTitle != temporaryTitle(firstUserText)) return false
        return db.conversations().renameIfUnchanged(conversationId, expectedTitle, name.title, name.iconEmoji) > 0
    }

    private fun notifyFinished(conversationId: String, title: String, success: Boolean, answer: String) {
        if (AppVisibility.inForeground) return
        val preview = if (success) answer.trim().replace("\n", " ").take(100) else "Couldn't answer. Open the app to see the error."
        notifier.notifyAnswer(conversationId, title, preview)
    }

    companion object {
        private val SERVING_EXCLUDED_TOOL_UIDS = setOf(
            "sub.send", "sub.delegate", "sub.recruit", "sub.stop", "sub.wake", "sub.recall",
        )
        const val MAX_TOOL_ROUNDS = 12
        private const val LIVE_INTERVAL_MS = 200L
        private const val DB_FLUSH_MS = 3000L
        const val TOOL_RESULT_UPSERT_TIMEOUT_MS = 30_000L
    }
}
