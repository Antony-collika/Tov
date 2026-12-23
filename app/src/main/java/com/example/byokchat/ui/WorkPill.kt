package com.example.byokchat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.chat.ActiveToolPhase
import com.example.byokchat.chat.AgentActivityStatus
import com.example.byokchat.container
import com.example.byokchat.tools.ApprovalText
import kotlinx.coroutines.delay
import com.example.byokchat.data.images
import com.example.byokchat.util.workedElapsedMs
import java.io.File

/** Status of one work step, derived exactly like the old per-tool cards did. */
internal enum class StepStatus { RUNNING, WAITING, DONE, FAILED, INTERRUPTED, DENIED }

/**
 * The collapsed line's status for one burst, from its per-step statuses
 * in burst order (#6, Duy 06–07/12/2026): one failed tool round must not
 * fail the whole line when the agent recovered — the segment is FAILED
 * only when its LAST tool step failed. A burst that ends on a DONE step
 * is DONE even if an earlier step failed (Linda 07/12: fs.list "svg"
 * failed, then fs.list / fs.find / fs.tree / txt.read all succeeded);
 * a burst that ends on the stop marker reads INTERRUPTED ("Đã dừng").
 * Live states still outrank finished ones. Pure, so it can be
 * unit-tested without Android.
 */
internal fun computeSegmentStatus(
    toolStatuses: List<StepStatus>,
    generating: Boolean,
    liveSegment: Boolean = false,
): StepStatus {
    // A reasoning-only segment has no tool steps: it is running while the
    // chat is still generating, done once the turn is over.
    if (toolStatuses.isEmpty()) return if (generating) StepStatus.RUNNING else StepStatus.DONE
    return when {
        toolStatuses.contains(StepStatus.WAITING) -> StepStatus.WAITING
        toolStatuses.contains(StepStatus.RUNNING) -> StepStatus.RUNNING
        // The live segment stays live until the whole agent turn ends:
        // tools finishing while the final answer still streams must not
        // collapse the line into "Worked for …" early (Duy, 22/12/2026).
        // An interrupted marker is terminal even then.
        generating && liveSegment &&
            toolStatuses.last() != StepStatus.INTERRUPTED -> StepStatus.RUNNING
        // Finished: the burst's outcome is its last tool step's status.
        else -> toolStatuses.last()
    }
}

/**
 * The collapsed error label for one burst: "Lỗi khi …" naming the LAST
 * FAILED tool step — never the last step of the burst, which may have
 * succeeded (Linda 07/12: the label said "Lỗi khi đọc file test.txt"
 * although reading the file succeeded; the real failure was the first
 * list step). [toolStatuses] must align with [toolSteps] by index (as
 * computed by `toolSteps.map { statusOf(it) }`). Null when no step
 * failed. Pure, so it can be unit-tested without Android.
 */
internal fun failedStepLabel(
    toolSteps: List<WorkStep.Tool>,
    toolStatuses: List<StepStatus>,
    agentNameFor: (String) -> String = { it },
): String? {
    val failed = toolSteps.getOrNull(toolStatuses.lastIndexOf(StepStatus.FAILED)) ?: return null
    return "Lỗi khi " + stepPhrase(failed, agentNameFor).replaceFirstChar { it.lowercaseChar() }
}

/**
 * One stretch of work by one agent as inline text lines (chat redesign
 * 28/11/2026): no pill, no bubble — each reasoning passage or tool call
 * is one line in the same flow as the message, in the agent's colour.
 * While the agent works, the stream is ONE line (28/11/2026
 * revision, Duy): the current step, in the present tense (via
 * [pillLabel]) — whichever step the agent is on right now is the line
 * shown. Tapping it (or its chevron) opens all the steps so far
 * inline below it. Once the work is done the line collapses into
 * "Worked for …" (tools) or "Thought for …" (reasoning only) — no
 * agent name, the header above already says who it is (28/11/2026,
 * Duy, option 1) — with the elapsed time frozen at the last activity;
 * tapping it (or its chevron) re-opens the step rows inline below it.
 * Only this one line ever carries a chevron (28/11/2026: the step rows
 * below it have none). A finished sub waiting for its turn to speak, a
 * failed run and a stopped run keep their old one-line labels
 * ("Đã xong · đang chờ X nói xong" / "Lỗi khi …" / "Đã dừng") with a
 * chevron to open the rows. Reasoning appears only when the provider
 * really returned readable text — never invented. The stream only
 * renders when the turn has tool calls or readable reasoning (a plain
 * answer has no segment, so no line); the grouping lives in
 * WorkSegments.
 */
@Composable
internal fun WorkStream(
    segment: WorkSegment,
    generating: Boolean,
    conversationId: String? = null,
    liveSegment: Boolean = false,
    finalTextStreaming: Boolean = false,
    /** Phase 4: a finished sub waiting for its turn to speak — the name of the agent currently speaking (null = not waiting). */
    waitingForName: String? = null,
    /** The sender's member (for the agent colour); null falls back to the colour derived from the segment's sender id. */
    senderMember: GroupMember? = null,
) {
    val container = LocalContext.current.container
    val pending by container.confirmations.pending.collectAsState()
    val agentName = if (segment.sender == null) "Main" else subAgentMember(segment.sender).name
    val agentColor = senderMember?.let { memberColor(it) }
        ?: memberColor(subAgentMember(segment.sender ?: "main"))
    // Display name for a sub-agent id (the id itself when the agent is gone).
    val agentNameFor: (String) -> String = { id -> subAgentMember(id).name }

    fun displayName(call: AiToolCall): String =
        call.uid?.let { container.registry.nameForUid(it) } ?: call.name

    fun statusOf(step: WorkStep.Tool): StepStatus {
        val res = step.result
        val waiting = res == null && generating && pending.any { it.uid == step.call.uid }
        val running = res == null && generating && !waiting
        return when {
            waiting -> StepStatus.WAITING
            running -> StepStatus.RUNNING
            res == null -> StepStatus.DONE
            res.text == ModelFacingText.INTERRUPTED -> StepStatus.INTERRUPTED
            // Denied is not FAILED (audit item 2) and not DONE either.
            ApprovalText.isDenial(res.text) ||
                res.text == ModelFacingText.DENIED_ACTION -> StepStatus.DENIED
            res.toolIsError -> StepStatus.FAILED
            else -> StepStatus.DONE
        }
    }

    val toolStatuses = segment.toolSteps.map { statusOf(it) }
    // The collapsed line's status: FAILED only when the burst's last
    // tool step failed — an early failed round the agent recovered
    // from leaves the line DONE (#6, Duy 06–07/12/2026).
    val segmentStatus = computeSegmentStatus(toolStatuses, generating, liveSegment)
    // The step the stream follows while the agent works: the latest one with
    // no result yet.
    val runningStep = segment.toolSteps.lastOrNull { statusOf(it) == StepStatus.RUNNING }
    val latestStep = segment.steps.lastOrNull()
    // Live = still working (running, or waiting for approval). A finished
    // sub waiting for its turn to speak is NOT live: it shows the single
    // collapsed line instead of the open rows.
    val isLive = segmentStatus == StepStatus.RUNNING || segmentStatus == StepStatus.WAITING
    // Shared live status: the exact phrase chosen for the running tool
    // call in this segment (same phrase the browser strip shows).
    val activeTools by container.agentActivity.activeTools.collectAsState()
    val segmentCallIds = segment.toolSteps.map { it.call.id }.toSet()
    val activeTool = AgentActivityStatus.latest(
        activeTools.filter { it.callId in segmentCallIds },
    )
        ?: if (liveSegment) {
            AgentActivityStatus.latest(
                activeTools,
                conversationId = conversationId,
                agentId = segment.sender,
                filterAgent = true,
            )
        } else {
            null
        }
    var statusTick by remember {
        mutableStateOf(AgentStatus.tickAt(System.currentTimeMillis()))
    }
    LaunchedEffect(isLive, activeTool?.id) {
        while (isLive && activeTool == null) {
            statusTick = AgentStatus.tickAt(System.currentTimeMillis())
            delay(AgentStatus.ROTATION_MS)
        }
    }

    // One step's row: its display status and its label (present tense
    // while it runs, past tense once done, plain phrase while it has not
    // started yet / failed / stopped).
    fun stepLine(step: WorkStep): Pair<StepStatus, String> {
        if (step is WorkStep.Reasoning) {
            val running = segmentStatus == StepStatus.RUNNING && step == latestStep && runningStep == null
            return if (running) StepStatus.RUNNING to pillLabel(step, running = true, done = false, agentNameFor)
            else StepStatus.DONE to pillLabel(step, running = false, done = true, agentNameFor)
        }
        step as WorkStep.Tool
        return when (val st = statusOf(step)) {
            StepStatus.RUNNING -> st to pillLabel(step, running = true, done = false, agentNameFor)
            StepStatus.DONE -> st to pillLabel(step, running = false, done = true, agentNameFor)
            else -> st to pillLabel(step, running = false, done = false, agentNameFor)
        }
    }

    // The collapsed line's sentence. Done: "Worked for …" when the
    // segment called tools, "Thought for …" for reasoning only — the
    // seconds are the total elapsed (tool waiting included) minus
    // approval/answer waiting (the agent resting, 12/12/2026),
    // frozen once done (no ticking). Waiting / failed / stopped keep
    // the old pill labels.
    val collapsedLabel = when {
        waitingForName != null -> "Đã xong · đang chờ $waitingForName nói xong"
        segmentStatus == StepStatus.FAILED -> failedStepLabel(segment.toolSteps, toolStatuses, agentNameFor) ?: "Lỗi"
        segmentStatus == StepStatus.DENIED -> "Denied"
        segmentStatus == StepStatus.INTERRUPTED -> "Đã dừng"
        else -> {
            val elapsedMs = workedElapsedMs(segment.startedAt, segment.lastActivityAt, segment.approvalWaitMs)
            (if (segment.hasTools) "Worked for " else "Thought for ") + formatElapsedEn(elapsedMs)
        }
    }

    var userExpanded by remember(segment.anchorId) { mutableStateOf(false) }
    var detailStep by remember(segment.anchorId) { mutableStateOf<WorkStep?>(null) }
    // The step the live line follows: the running one, else the
    // latest step (a finished step shown while the agent moves on to
    // the next one, which has no row yet).
    val currentStep = runningStep?.let { step -> segment.steps.lastOrNull { it == step } }
        ?: segment.steps.lastOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (isLive && currentStep != null) {
            // Live = one line, the current step (28/11/2026 revision):
            // tapping it (or its chevron) opens all steps so far.
            val (status, concreteLabel) = stepLine(currentStep)
            val label = when {
                segmentStatus == StepStatus.WAITING ||
                    activeTool?.phase == ActiveToolPhase.WAITING_APPROVAL ->
                    "Waiting for your approval"
                activeTool != null -> activeTool.phrase + " · " + concreteLabel
                finalTextStreaming -> "I'm writing ✍️ · " + concreteLabel
                else -> AgentStatus.wordAt(AgentStatusMode.WORKING, statusTick) +
                    " · " + concreteLabel
            }
            Row(
                Modifier.fillMaxWidth().clickable { userExpanded = !userExpanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (status) {
                    StepStatus.RUNNING, StepStatus.WAITING ->
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    StepStatus.FAILED ->
                        Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    StepStatus.INTERRUPTED, StepStatus.DENIED ->
                        Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    StepStatus.DONE ->
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = agentColor, modifier = Modifier.size(16.dp))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = agentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (userExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (userExpanded) "Collapse $agentName work steps" else "Show $agentName work steps",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (userExpanded) {
                segment.steps.forEach { step ->
                    val (st, lb) = stepLine(step)
                    WorkStepLine(step, st, lb, agentColor) { detailStep = step }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().clickable { userExpanded = !userExpanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    waitingForName != null ->
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    segmentStatus == StepStatus.FAILED ->
                        Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                    segmentStatus == StepStatus.INTERRUPTED ||
                        segmentStatus == StepStatus.DENIED ->
                        Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    else ->
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = agentColor, modifier = Modifier.size(16.dp))
                }
                // Collapsed line (28/11/2026, Duy, option 1): only the
                // sentence, no agent name — the Avatar + Name header
                // above already says who it is. Grey, like the mockup.
                Text(
                    collapsedLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (userExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (userExpanded) "Collapse $agentName work steps" else "Show $agentName work steps",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (userExpanded) {
                segment.steps.forEach { step ->
                    val (status, label) = stepLine(step)
                    WorkStepLine(step, status, label, agentColor) { detailStep = step }
                }
            }
        }
    }
    detailStep?.let { step ->
        WorkDetailSheet(
            step = step,
            agentNameFor = agentNameFor,
            displayName = ::displayName,
            statusOf = ::statusOf,
            onDismiss = { detailStep = null },
        )
    }
}

/**
 * One inline work row: a 16dp status icon and the step's label in the
 * agent's colour — no chevron (28/11/2026: only the single
 * collapsed/expanded line carries one). Tapping the row opens the
 * step's detail in the bottom sheet.
 */
@Composable
private fun WorkStepLine(
    step: WorkStep,
    status: StepStatus,
    label: String,
    agentColor: Color,
    onClick: () -> Unit,
) {
    // A finished web step keeps the mockup's globe; every other finished
    // step keeps the check — both in the agent's colour.
    val isWeb = step is WorkStep.Tool && (step.call.uid == "web.search" || step.call.uid == "web.fetch")
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when (status) {
            StepStatus.RUNNING, StepStatus.WAITING ->
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            StepStatus.FAILED ->
                Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            StepStatus.INTERRUPTED, StepStatus.DENIED ->
                Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            StepStatus.DONE ->
                if (isWeb) {
                    Icon(Icons.Default.Public, contentDescription = null, tint = agentColor, modifier = Modifier.size(16.dp))
                } else {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = agentColor, modifier = Modifier.size(16.dp))
                }
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = agentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Third level: one step's detail as a bottom sheet. The sheet always
 * opens at a FIXED 50% height — its content is forced to at least
 * half the screen, so even a short detail leaves empty space below
 * instead of sticking to the bottom edge, and it can always be
 * dragged up to 100% (Claude style, 18/11/2026). Drag down returns
 * to 50%, further down dismisses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkDetailSheet(
    step: WorkStep,
    agentNameFor: (String) -> String,
    displayName: (AiToolCall) -> String,
    statusOf: (WorkStep.Tool) -> StepStatus,
    onDismiss: () -> Unit,
) {
    // skipPartiallyExpanded = false: the sheet opens at the 50% detent
    // and can be dragged up to full height (the expanded state still
    // leaves the status bar visible).
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier.fillMaxWidth()
                .heightIn(min = screenHeight * 0.5f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding(),
        ) {
            WorkStepDetail(
                step = step,
                agentNameFor = agentNameFor,
                displayName = displayName,
                statusOf = statusOf,
                onBack = onDismiss,
            )
        }
    }
}

/**
 * Third level: one step's detail, slid in from the right over the list
 * — what tool did it, what it aimed at, its status, and the result
 * (shown here only, never streamed on the pill).
 */
@Composable
private fun WorkStepDetail(
    step: WorkStep,
    agentNameFor: (String) -> String,
    displayName: (AiToolCall) -> String,
    statusOf: (WorkStep.Tool) -> StepStatus,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Tất cả công việc")
            }
            Text("Tất cả công việc", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                Text("Chi tiết", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (step) {
                is WorkStep.Reasoning -> {
                    Text("Suy nghĩ", style = MaterialTheme.typography.titleMedium)
                    Text("Xong", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    SelectionContainer {
                        Text(step.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is WorkStep.Tool -> {
                    val name = displayName(step.call)
                    val status = statusOf(step)
                    val res = step.result
                    val (statusLabel, statusColor) = when (status) {
                        StepStatus.WAITING -> "Chờ duyệt…" to MaterialTheme.colorScheme.tertiary
                        StepStatus.RUNNING -> "Đang chạy…" to MaterialTheme.colorScheme.onSurfaceVariant
                        StepStatus.FAILED -> "Lỗi" to MaterialTheme.colorScheme.error
                        StepStatus.INTERRUPTED -> "Đã dừng" to MaterialTheme.colorScheme.onSurfaceVariant
                        StepStatus.DENIED -> "Denied" to MaterialTheme.colorScheme.onSurfaceVariant
                        StepStatus.DONE -> "Xong" to MaterialTheme.colorScheme.primary
                    }
                    Text(stepPhrase(step, agentNameFor), style = MaterialTheme.typography.titleMedium)
                    Text(statusLabel, style = MaterialTheme.typography.labelLarge, color = statusColor)
                    DetailRow("Làm bằng", name)
                    stepTarget(step, agentNameFor)?.let { DetailRow("Nhắm vào", it) }
                    DetailRow("Trạng thái", statusLabel)
                    Text("Tham số", style = MaterialTheme.typography.labelSmall)
                    // Full content, never truncated (Duy): the sheet
                    // scrolls, and the text stays selectable so the
                    // whole args/result can be copied for checking.
                    SelectionContainer {
                        Text(
                            prettyArgs(step.call.argsJson),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    Text("Kết quả", style = MaterialTheme.typography.labelSmall)
                    SelectionContainer {
                        Text(
                            res?.text ?: "Chưa có kết quả",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // C2: a screenshot step shows the image it sent to
                    // the model, full width so it stays readable on a
                    // narrow screen; the file is the shrunk JPEG.
                    res?.images().orEmpty().forEach { path ->
                        AsyncImage(
                            model = File(path),
                            contentDescription = "Screenshot of the page",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxWidth()
                                .heightIn(max = 480.dp)
                                .clip(MaterialTheme.shapes.medium),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 96.dp),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}
