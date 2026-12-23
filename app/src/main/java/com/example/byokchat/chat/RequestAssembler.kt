package com.example.byokchat.chat

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.Role
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.data.CardKind
import com.example.byokchat.data.FreeRole
import com.example.byokchat.data.HistoryPolicy
import com.example.byokchat.data.MessageEntity
import com.example.byokchat.data.RequestCard
import com.example.byokchat.data.RequestLayout

/** Nguồn của một phần trong system prompt, để Inspector (Đợt B) ghi nhãn. */
enum class SystemSource { USER_PROMPT, APP_ADDED }

/** Một phần của system prompt kèm nguồn gốc. */
data class SystemPart(val text: String, val source: SystemSource)

/** Một tin trong request kèm cờ gửi/bị cắt và lý do (nếu bị cắt). */
data class AssembledMessage(
    val message: AiMessage,
    val sent: Boolean,
    val dropReason: String? = null,
)

/** Kết quả ghép request: đúng thứ sẽ gửi cho AI, kèm nhãn để kiểm tra. */
data class AssembledRequest(
    val system: String,
    val systemParts: List<SystemPart>,
    /** Mọi tin đã chuyển đổi, theo thứ tự gửi: lượt bị cắt đứng trước, kèm cờ. */
    val messages: List<AssembledMessage>,
    val droppedTurnIds: List<String>,
    val totalTurns: Int,
    /**
     * Số lượt ổn định (Đợt 4), một số cho mỗi lượt khác nhau trong [rows] theo
     * thứ tự seq: số thứ k (bắt đầu từ 0) là số của tin user thứ k trong
     * [messages] (kể cả lượt bị cắt; thẻ Free vai user cũng chiếm một vị trí
     * đếm như trước — hành vi cũ giữ nguyên, chỉ đổi số đếm thành số lưu).
     * Inspector dùng danh sách này để ghi nhãn thay vì đếm lại.
     */
    val turnNumbers: List<Int> = emptyList(),
    val toolDefs: List<ToolDef>,
    /** Token ước lượng của toàn bộ request (system + công cụ + lịch sử giữ lại). */
    val estimatedTokens: Int,
    /** Token ước lượng của phần lịch sử giữ lại. */
    val historyTokens: Int,
) {
    /**
     * Chỉ các tin thật sự gửi đi, theo thứ tự gửi. Cut reasoning/tool
     * rounds are stripped here (and again in provider adapters), so
     * Preview's retained artifacts can never leak into the request.
     */
    val sentMessages: List<AiMessage>
        get() = messages.filter { it.sent }.mapNotNull { it.message.forRequest() }
}

/**
 * Ghép request từ đầu vào ĐÃ resolve sẵn — hàm thuần, không đọc DB, không
 * gọi mạng, không gọi registry.definitions() (hàm đó làm I/O qua
 * refreshIfStale). Cả hai nơi dùng request (ChatEngine.run và
 * ChatViewModel.computeTokenStats) đều qua đây, nên "xem trước", "gửi thật"
 * và "đếm token" không lệch nhau được nữa.
 *
 * Đợt C: đi từng thẻ trong [RequestLayout] từ trên xuống. Bố cục mặc định
 * cho ra đúng request như trước Đợt C (xem RequestLayout.defaultLayout).
 */
object RequestAssembler {
    /**
     * Đường cũ (trước Đợt C): một system prompt + toàn bộ lịch sử cắt theo
     * ngân sách. Giữ lại để test parity và để nơi chưa có layout dùng được;
     * bên trong nó chỉ là bố cục mặc định.
     */
    fun assemble(
        systemPrompt: String,
        rows: List<MessageEntity>,
        toolDefs: List<ToolDef>,
        budget: Int,
        nameForUid: (String) -> String?,
        dropToolTurnId: String? = null,
        currentReasoningEpoch: Int = 0,
        activeTurnId: String? = null,
    ): AssembledRequest = assemble(
        layout = RequestLayout.defaultLayout(systemPrompt),
        rows = rows,
        toolDefs = toolDefs,
        budget = budget,
        nameForUid = nameForUid,
        vars = emptyMap(),
        dropToolTurnId = dropToolTurnId,
        currentReasoningEpoch = currentReasoningEpoch,
        activeTurnId = activeTurnId,
    )

    fun assemble(
        layout: RequestLayout,
        rows: List<MessageEntity>,
        toolDefs: List<ToolDef>,
        budget: Int,
        nameForUid: (String) -> String?,
        vars: Map<String, String>,
        /**
         * Bỏ kết quả tool của lượt này khỏi request (đợt bỏ provider: Retry
         * sau lỗi chữ ký suy luận của Gemini — lượt tool có chữ ký hỏng/mất
         * thì bỏ, model trả lời từ chữ trong lịch sử). null = không bỏ gì.
         */
        dropToolTurnId: String? = null,
        /** Current reasoning epoch; older rows' reasoning/tool rounds are cut from the request. */
        currentReasoningEpoch: Int = 0,
        /** Unfinished tool-loop turn exempt from cutting until it finishes. */
        activeTurnId: String? = null,
    ): AssembledRequest {
        val historyCard = layout.historyCard()
            ?: RequestCard(RequestLayout.HISTORY_ID, CardKind.HISTORY)
        val lastTurnCard = layout.lastTurnCard()
            ?: RequestCard(RequestLayout.LAST_TURN_ID, CardKind.LAST_TURN)

        // Tách lượt mới nhất (Last turn) khỏi lịch sử: lượt mới nhất luôn được
        // giữ, ngân sách còn lại dành cho lịch sử — đúng như một lần gọi
        // plan() trên toàn bộ trước đây (lượt mới nhất luôn được thêm trước).
        // Lịch sử cắt nghiêm theo ngân sách (keepNewest=false) vì lượt mới
        // nhất đã được giữ ở Last turn.
        val turnIds = rows.map { it.turnId }.distinct()
        val lastTurnId = turnIds.lastOrNull()
        val historyRows = if (lastTurnId == null) emptyList() else rows.filter { it.turnId != lastTurnId }
        val lastTurnRows = if (lastTurnId == null) emptyList() else rows.filter { it.turnId == lastTurnId }

        val lastPlan = if (lastTurnCard.enabled) {
            ContextBuilder.plan(
                lastTurnRows, Int.MAX_VALUE, nameForUid,
                includeErrorTurns = historyCard.includeErrorTurns,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
        } else {
            ContextBuilder.plan(emptyList(), 0, nameForUid)
        }
        val historyBudget = maxOf(0, budget - lastPlan.usedTokens)
        // Audit item 7: ages count back from the latest turn,
        // which is assembled separately above, so history turns
        // are one turn older than their position in historyRows.
        val compactAfterTurns = if (historyCard.compactToolResults) {
            historyCard.compactToolResultsAfterTurns.coerceIn(1, 100)
        } else {
            null
        }
        val newerTurnsAfterHistory = if (lastTurnId == null) 0 else 1
        val historyPlan = if (!historyCard.enabled) {
            ContextBuilder.plan(emptyList(), 0, nameForUid)
        } else when (historyCard.policy) {
            HistoryPolicy.LAST_N -> ContextBuilder.plan(
                historyRows, Int.MAX_VALUE, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                maxTurns = historyCard.lastTurns.coerceAtLeast(1),
                dropReason = "outside last ${historyCard.lastTurns.coerceAtLeast(1)} turns",
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
            HistoryPolicy.NO_CUT -> ContextBuilder.plan(
                historyRows, Int.MAX_VALUE, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
            HistoryPolicy.BUDGET -> ContextBuilder.plan(
                historyRows, historyBudget, nameForUid,
                compactToolResultsAfterTurns = compactAfterTurns,
                newerTurnsAfterRows = newerTurnsAfterHistory,
                includeErrorTurns = historyCard.includeErrorTurns,
                keepNewest = false,
                dropToolTurnId = dropToolTurnId,
                currentReasoningEpoch = currentReasoningEpoch,
                activeTurnId = activeTurnId,
            )
        }

        // Đặt tên + icon tự động KHÔNG còn inject vào đây (29/11/2026):
        // nó là một request phụ riêng của ChatEngine, nên system prompt
        // của lượt trả lời chính không bao giờ mang chỉ dẫn đặt tên nữa.
        val systemParts = layout.systemParts(vars)
        val system = systemParts.joinToString("\n\n") { it.text }

        // Đi từng thẻ từ trên xuống; thẻ History đóng góp lượt bị cắt (đứng
        // trước) rồi lượt gửi; thẻ Free vai user chèn một tin vào đúng vị trí.
        val messages = mutableListOf<AssembledMessage>()
        for (card in layout.cards) {
            if (!card.enabled) continue
            when (card.kind) {
                CardKind.HISTORY -> {
                    historyPlan.droppedMessages.forEach {
                        messages += AssembledMessage(it, sent = false, dropReason = historyPlan.dropReason)
                    }
                    historyPlan.messages.forEach { messages += assembled(it) }
                }
                CardKind.LAST_TURN -> {
                    lastPlan.droppedMessages.forEach {
                        messages += AssembledMessage(it, sent = false, dropReason = lastPlan.dropReason)
                    }
                    lastPlan.messages.forEach { messages += assembled(it) }
                }
                CardKind.FREE -> {
                    if (card.role == FreeRole.USER && card.text.isNotBlank()) {
                        messages += AssembledMessage(
                            AiMessage(Role.USER, text = layout.substitute(card.text, vars)),
                            sent = true,
                        )
                    }
                }
                else -> { /* METADATA/SYSTEM/TIME/TOOLS không phải tin nhắn */ }
            }
        }

        // Gắn thẻ lượt [T7] bằng số lượt ổn định (Đợt 4), không đếm theo vị
        // trí: tin user thứ k lấy số thứ k trong turnNumbers. Chỉ gắn vào tin
        // thật sự gửi đi; lượt bị cắt giữ số của nó để Inspector hiện đúng.
        val numbers = TurnNumbers.effectiveTurnNumbers(rows)
        val turnNumbers = rows.map { it.turnId }.distinct().map { numbers[it] ?: 0 }
        val tagged = if (historyCard.turnTags) {
            var turn = 0
            messages.map { am ->
                if (am.message.role == Role.USER && am.message.modelVisible) {
                    val n = turnNumbers.getOrNull(turn) ?: (turn + 1)
                    turn++
                    if (am.sent) am.copy(message = am.message.copy(text = "[T$n] ${am.message.text}")) else am
                } else am
            }
        } else messages

        val toolTokens = toolDefs.sumOf {
            TokenEstimator.text(it.name + it.description + it.schema.toString())
        }
        val historyTokens = historyPlan.usedTokens + lastPlan.usedTokens
        return AssembledRequest(
            system = system,
            systemParts = systemParts,
            messages = tagged,
            droppedTurnIds = historyPlan.droppedTurnIds + lastPlan.droppedTurnIds,
            totalTurns = historyPlan.totalTurns + lastPlan.totalTurns,
            turnNumbers = turnNumbers,
            toolDefs = toolDefs,
            estimatedTokens = TokenEstimator.text(system) + toolTokens + historyTokens,
            historyTokens = historyTokens,
        )
    }

    /** Retained pre-reset tool rows are shown in Preview but never sent. */
    private fun assembled(message: AiMessage): AssembledMessage =
        if (message.modelVisible) AssembledMessage(message, sent = true)
        else AssembledMessage(
            message,
            sent = false,
            dropReason = "reasoning and finished tool rounds cut after history edit",
        )
}
