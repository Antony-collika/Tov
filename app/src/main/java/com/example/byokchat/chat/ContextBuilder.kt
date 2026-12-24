package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.data.ContextLimits
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.ProviderConfig
import com.example.byokchat.data.images
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

data class ContextPlan(
    val messages: List<AiMessage>,
    val usedTokens: Int,
    val totalTurns: Int,
    val droppedTurns: Int,
    /** ID các lượt bị cắt (cũ nhất trước), để Đợt B hiện lượt nào bị cắt chứ không chỉ đếm số lượt. */
    val droppedTurnIds: List<String> = emptyList(),
    /** Tin của các lượt bị cắt (cũ nhất trước), để Inspector hiện cả phần bị cắt. */
    val droppedMessages: List<AiMessage> = emptyList(),
    /** Lý do các lượt bị cắt (vd "over budget", "outside last 10 turns"). */
    val dropReason: String = "over budget",
)

/**
 * Biến các dòng trong cơ sở dữ liệu thành tin nhắn gửi cho AI:
 * - luôn dùng nội dung hiện tại (đã sửa tay nếu có)
 * - bỏ các lượt lỗi / đang dở
 * - tên công cụ được ánh xạ lại theo UID (đổi tên công cụ không làm hỏng lịch sử)
 * - cắt các lượt cũ nhất khi vượt giới hạn ngữ cảnh (cắt nguyên lượt, luôn giữ lượt mới nhất)
 */
object ContextBuilder {
    private val json = Json { ignoreUnknownKeys = true }
    private val callsSer = ListSerializer(AiToolCall.serializer())

    /** Kết quả tool trong lịch sử dài hơn ngần này ký tự thì rút gọn thành một dòng (thẻ History). */
    const val COMPACT_TOOL_RESULT_CHARS = 500

    fun budget(cfg: ProviderConfig, model: String, system: String, toolTokens: Int): Int {
        val limit = ContextLimits.forModel(cfg, model)
        val reserve = cfg.maxOutputTokens + TokenEstimator.text(system) + toolTokens + 400
        return maxOf(limit - reserve, limit / 4)
    }

    fun plan(
        rows: List<MessageEntity>,
        budget: Int,
        nameForUid: (String) -> String?,
        /**
         * Shorten long tool results whose turn is older than this
         * many turns (History card, audit item 7); null = off.
         * Age counts whole turns (user message + reply, including
         * tool rounds) back from the newest turn: exactly this
         * many turns old stays full, older shortens, and the
         * latest turn (age 0) always stays full for any sane
         * threshold. Only this model-facing copy changes; stored
         * rows and the UI keep the verbatim result.
         */
        compactToolResultsAfterTurns: Int? = null,
        /**
         * Newer turns that exist after [rows] but are assembled
         * separately (the Last turn card), so ages above count
         * from the real newest turn, not from the newest history
         * turn handed in here.
         */
        newerTurnsAfterRows: Int = 0,
        /** Có gửi lượt lỗi (assistant status "error") hay không (thẻ History). */
        includeErrorTurns: Boolean = false,
        /** Chỉ giữ N lượt gần nhất (chính sách LAST_N của thẻ History). */
        maxTurns: Int? = null,
        /** Lý do ghi cho các lượt bị cắt. */
        dropReason: String = "over budget",
        /**
         * Luôn giữ lượt mới nhất dù vượt ngân sách (mặc định đúng — lượt đang
         * trả lời không bao giờ bị cắt). Khi ghép lịch sử riêng (Đợt C), lượt
         * mới nhất đã nằm ở Last turn nên lịch sử cắt nghiêm theo ngân sách.
         */
        keepNewest: Boolean = true,
        /**
         * Bỏ kết quả tool của lượt này khỏi request (đợt bỏ provider: Retry
         * sau lỗi chữ ký suy luận của Gemini). Lệnh gọi tool lẻ (không còn
         * kết quả) cũng bị loại theo ở [sanitize]. null = không bỏ gì.
         */
        dropToolTurnId: String? = null,
        /**
         * Current conversation reasoning epoch (edit-history reset).
         * Rows created in an older epoch keep Q&A text in the request
         * but their reasoning and finished tool rounds are marked cut.
         */
        currentReasoningEpoch: Int = 0,
        /**
         * Turn whose tool loop is still unfinished. Its reasoning is
         * never cut mid-loop, even if an edit reset happened while a
         * sub-agent loop was running; after it finishes, later
         * assembly without this exemption cuts it as pre-reset work.
         */
        activeTurnId: String? = null,
    ): ContextPlan {
        // Bỏ lượt tool cần loại TRƯỚC khi chia lượt: sanitize sẽ loại luôn
        // lệnh gọi lẻ của tin assistant cùng lượt (và cả tin đó nếu chỉ còn
        // lệnh gọi đã mất kết quả).
        val effectiveRows = if (dropToolTurnId == null) rows
        else rows.filterNot { it.role == "tool" && it.turnId == dropToolTurnId }
        val turns = LinkedHashMap<String, MutableList<MessageEntity>>()
        effectiveRows.forEach { turns.getOrPut(it.turnId) { mutableListOf() }.add(it) }
        // Đợt 4: số lượt ổn định cho ghi chú rút gọn (không đếm theo vị trí).
        val turnNumbers = TurnNumbers.effectiveTurnNumbers(effectiveRows)
        val converted = turns.entries
            .map { (turnId, rs) ->
                turnId to sanitize(rs.flatMap { r ->
                    toAiList(
                        r, nameForUid, includeErrorTurns,
                        reasoningCut = r.reasoningEpoch < currentReasoningEpoch && turnId != activeTurnId,
                    )
                })
            }
            .filter { it.second.isNotEmpty() }
        // C2: only the newest tool screenshot keeps its image; older
        // ones become a one-line note, so screenshots are not re-sent
        // forever. Done before budgeting so the estimate is honest.
        val screenshotCompacted = compactOldScreenshotsInTurns(converted)
        // Turn age is by distinct turn order in the stored rows
        // (a turn excluded above, e.g. an error turn, still was a
        // turn), plus any newer turn assembled separately.
        val turnOrder = effectiveRows.map { it.turnId }.distinct()
        val ageByTurnId = turnOrder.mapIndexed { index, turnId ->
            turnId to (newerTurnsAfterRows.coerceAtLeast(0) +
                (turnOrder.size - 1 - index))
        }.toMap()
        val compacted = if (compactToolResultsAfterTurns == null) {
            screenshotCompacted
        } else {
            val afterTurns = compactToolResultsAfterTurns.coerceIn(1, 100)
            screenshotCompacted.mapIndexed { index, (turnId, msgs) ->
                val turnNo = turnNumbers[turnId] ?: index + 1
                val age = ageByTurnId[turnId] ?: 0
                turnId to msgs.map { m ->
                    if (age > afterTurns && m.modelVisible &&
                        m.role == Role.TOOL &&
                        m.text.length > COMPACT_TOOL_RESULT_CHARS
                    ) {
                        m.copy(
                            text = ModelFacingText.compactedToolResult(
                                m.toolName ?: "tool", m.text.length, turnNo,
                            ),
                        )
                    } else m
                }
            }
        }

        val keep = ArrayDeque<Pair<String, List<AiMessage>>>()
        var used = 0
        for ((turnId, turn) in compacted.asReversed()) {
            val cost = turn.sumOf { TokenEstimator.message(it) }
            if (used + cost > budget && (keep.isNotEmpty() || !keepNewest)) break
            keep.addFirst(turnId to turn)
            used += cost
        }
        if (maxTurns != null) {
            while (keep.size > maxTurns) {
                val removed = keep.removeFirst()
                used -= removed.second.sumOf { TokenEstimator.message(it) }
            }
        }
        val keptIds = keep.map { it.first }.toSet()
        val dropped = compacted.filter { (turnId, _) -> turnId !in keptIds }
        return ContextPlan(
            messages = keep.flatMap { it.second },
            usedTokens = used,
            totalTurns = compacted.size,
            droppedTurns = compacted.size - keep.size,
            droppedTurnIds = dropped.map { it.first },
            droppedMessages = dropped.flatMap { it.second },
            dropReason = dropReason,
        )
    }

    /**
     * One stored row as model messages. A tool row carrying images
     * (C2 screenshot) becomes the tool result plus a following user
     * message with the image — providers take images in a user
     * message, not inside a tool result. The follow-up keeps the
     * tool call id so [sanitize] can drop it with an orphan result
     * (a sub-agent's screenshot must not leak into Main's request).
     */
    private fun toAiList(
        m: MessageEntity,
        nameForUid: (String) -> String?,
        includeErrorTurns: Boolean = false,
        reasoningCut: Boolean = false,
    ): List<AiMessage> {
        val base = toAi(m, nameForUid, includeErrorTurns, reasoningCut) ?: return emptyList()
        val images = if (m.role == "tool") m.images() else emptyList()
        if (images.isEmpty()) return listOf(base)
        return listOf(
            base,
            AiMessage(
                Role.USER,
                text = ModelFacingText.SCREENSHOT_FOLLOW_UP,
                imagePaths = images,
                toolCallId = m.toolCallId,
                isToolScreenshot = true,
                reasoningEpoch = m.reasoningEpoch,
                reasoningCut = reasoningCut,
                modelVisible = !reasoningCut,
            ),
        )
    }

    /**
     * C2: keep only the newest tool screenshot's image in a message
     * list; older screenshots keep a one-line note instead of the
     * image. The user's own attached images are never touched.
     * Pure, so the sub-agent runner applies the same rule in memory.
     */
    fun compactOldScreenshots(messages: List<AiMessage>): List<AiMessage> {
        val last = messages.indexOfLast { it.modelVisible && it.isToolScreenshot && it.imagePaths.isNotEmpty() }
        if (last < 0) return messages
        return messages.mapIndexed { index, m ->
            if (index < last && m.modelVisible && m.isToolScreenshot && m.imagePaths.isNotEmpty()) {
                m.copy(text = ModelFacingText.SCREENSHOT_COMPACTED, imagePaths = emptyList())
            } else m
        }
    }

    private fun compactOldScreenshotsInTurns(
        turns: List<Pair<String, List<AiMessage>>>,
    ): List<Pair<String, List<AiMessage>>> {
        val flat = compactOldScreenshots(turns.flatMap { it.second })
        var offset = 0
        return turns.map { (turnId, msgs) ->
            val slice = flat.subList(offset, offset + msgs.size)
            offset += msgs.size
            turnId to slice
        }
    }

    private fun toAi(
        m: MessageEntity,
        nameForUid: (String) -> String?,
        includeErrorTurns: Boolean = false,
        reasoningCut: Boolean = false,
    ): AiMessage? = when (m.role) {
        // Edited Q&A always reaches the model, whatever epoch it was
        // created in; only reasoning/tool rounds are cut.
        "user" -> AiMessage(
            Role.USER,
            // Attached images carry the untrusted-text note on the
            // model side only; the stored user message is unchanged.
            text = if (m.images().isEmpty()) m.text
            else m.text + "\n" + ModelFacingText.ATTACHED_IMAGE_NOTE,
            imagePaths = m.images(),
            reasoningEpoch = m.reasoningEpoch,
        )
        "assistant" -> {
            // A sub-agent's own message (sender = agent id, written by
            // SubAgentRunner.writeSubMessage): shown in the chat from the
            // DB, but NEVER sent to Main. Main already has the detailed
            // report as the delegate tool's result, and a request ending
            // with these model messages is rejected by Gemini with a 400
            // ("Requests ending with a model turn are not supported",
            // 17/11/2026). Dropping them here also drops them from
            // Preview, which is built from the same plan, so Preview keeps
            // showing exactly what is sent. The DB rows are untouched, and
            // the sub's own history (SEES_HISTORY, historyForSub) does not
            // go through here, so a sub still sees earlier sub messages.
            if (m.sender != null) null
            else if (m.status == "error" && includeErrorTurns) {
                AiMessage(
                    Role.ASSISTANT, text = m.text.ifBlank { m.error ?: "" },
                    reasoningEpoch = m.reasoningEpoch, reasoningCut = reasoningCut,
                )
            } else if (m.status != "done") null
            else {
                val calls = m.toolCallsJson
                    ?.let { runCatching { json.decodeFromString(callsSer, it) }.getOrNull() }
                    .orEmpty()
                    .map { c -> c.uid?.takeIf { it.isNotEmpty() }?.let(nameForUid)?.let { n -> c.copy(name = n) } ?: c }
                // Hãng đã bỏ (Anthropic): khối thinking cũ trong lịch sử thì
                // bỏ qua hẳn ở request — không gửi lại cho hãng nào, không
                // làm hỏng request, và Preview cũng không hiện nó (Preview
                // chỉ hiện thứ thật sự gửi). Tin nhắn trong DB giữ nguyên;
                // khối "Suy luận" ở màn chat vẫn đọc trực tiếp từ DB nên
                // user vẫn xem được chữ suy luận đã lưu.
                val reasoningProvider = m.reasoningProvider?.takeIf { it != "anthropic" }
                AiMessage(
                    Role.ASSISTANT, text = m.text, toolCalls = calls,
                    thoughtSignature = m.thoughtSignature,
                    reasoningText = if (reasoningProvider == null) null else m.reasoningText,
                    reasoningReplay = if (reasoningProvider == null) null else m.reasoningReplay,
                    reasoningProvider = reasoningProvider,
                    reasoningEpoch = m.reasoningEpoch,
                    reasoningCut = reasoningCut,
                    // A blank pre-reset tool-round row has no Q&A text
                    // to send; retain it for Preview only. A pre-reset
                    // answer with text stays visible, stripped by
                    // AiMessage.forRequest().
                    modelVisible = !(reasoningCut && m.text.isBlank()),
                )
            }
        }
        "tool" -> AiMessage(
            Role.TOOL,
            text = m.text,
            toolCallId = m.toolCallId,
            toolName = m.toolUid?.takeIf { it.isNotEmpty() }?.let(nameForUid) ?: m.toolName,
            isError = m.toolIsError,
            reasoningEpoch = m.reasoningEpoch,
            reasoningCut = reasoningCut,
            modelVisible = !reasoningCut,
        )
        else -> null
    }

    /** Gọi công cụ mà không có kết quả (hoặc ngược lại) sẽ làm API báo lỗi, nên loại bỏ phần lẻ. */
    private fun sanitize(msgs: List<AiMessage>): List<AiMessage> {
        val resultIds = msgs.filter { it.role == Role.TOOL }.mapNotNull { it.toolCallId }.toSet()
        val withCalls = msgs.mapNotNull { m ->
            if (m.role != Role.ASSISTANT) m
            else {
                val c = m.toolCalls.filter { it.id in resultIds }
                val fixed = m.copy(toolCalls = c)
                // Retain a cut blank tool-round row for Preview even
                // if its result row is gone; it is not model-visible.
                if (fixed.text.isBlank() && c.isEmpty() && !fixed.reasoningCut) null else fixed
            }
        }
        val callIds = withCalls.flatMap { it.toolCalls }.map { it.id }.toSet()
        val paired = withCalls.filter { m ->
            when {
                m.role == Role.TOOL -> m.toolCallId in callIds
                // A screenshot follow-up lives and dies with its tool result.
                m.isToolScreenshot -> m.toolCallId in callIds
                else -> true
            }
        }
        return orderToolResults(paired)
    }

    /**
     * Tool-call adjacency (16/11/2026): OpenAI-compatible servers (and
     * Gemini) require a tool-call message to be followed immediately by
     * its tool-result messages. A sub-agent writes its own messages into
     * the chat DURING the delegate tool call, so they land between Main's
     * tool-call message and the tool result — and the next request would
     * fail with a 400 once the run returns. Pull each call's results
     * forward to right after the call; the intervening messages keep
     * their relative order and move after the results. Content is
     * preserved, only the order changes.
     */
    private fun orderToolResults(msgs: List<AiMessage>): List<AiMessage> {
        val remaining = msgs.toMutableList()
        val out = ArrayList<AiMessage>(msgs.size)
        while (remaining.isNotEmpty()) {
            val m = remaining.removeAt(0)
            out += m
            if (m.role == Role.ASSISTANT && m.toolCalls.isNotEmpty()) {
                val wanted = m.toolCalls.map { it.id }.toSet()
                val it = remaining.iterator()
                while (it.hasNext()) {
                    val r = it.next()
                    if (r.role == Role.TOOL && r.toolCallId in wanted) {
                        out += r
                        it.remove()
                    }
                }
            }
        }
        return out
    }
}
