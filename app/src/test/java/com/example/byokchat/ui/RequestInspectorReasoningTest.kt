package com.example.byokchat.ui

import com.example.byokchat.ai.AiMessage
import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.Role
import com.example.byokchat.chat.AssembledMessage
import com.example.byokchat.data.ProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Preview phải thể hiện đúng lần gửi tiếp theo sẽ gửi (quyết định Duy
 * 12/11/2026): suy luận chỉ được coi là "sẽ gửi" khi hãng thật sự gửi lại
 * nó — cùng luật với code gửi (ResponsesProvider cho OpenAI, OpenAiProvider
 * cho Custom).
 */
class RequestInspectorReasoningTest {
    private val reasoningReplay = """[{"type":"reasoning","id":"rs_1","encrypted_content":"abc"},{"type":"message","content":[{"type":"output_text","text":"hi"}]}]"""
    private val toolCallReplay = """[{"type":"reasoning","id":"rs_1"},{"type":"function_call","call_id":"call_1","name":"get_time","arguments":"{}"}]"""
    private val messageOnlyReplay = """[{"type":"message","content":[{"type":"output_text","text":"hi"}]}]"""

    private fun msg(
        reasoningText: String? = "some reasoning",
        reasoningReplay: String? = this.reasoningReplay,
        reasoningProvider: String? = "openai",
        toolCalls: List<AiToolCall> = emptyList(),
        text: String = "hi",
        thoughtSignature: String? = null,
        reasoningCut: Boolean = false,
    ) = AiMessage(
        role = Role.ASSISTANT,
        text = text,
        toolCalls = toolCalls,
        thoughtSignature = thoughtSignature,
        reasoningText = reasoningText,
        reasoningReplay = reasoningReplay,
        reasoningProvider = reasoningProvider,
        reasoningCut = reasoningCut,
    )

    private fun status(
        m: AiMessage,
        sent: Boolean = true,
        type: ProviderType = ProviderType.OPENAI,
        toolsOffered: Boolean = true,
    ) = reasoningSendStatus(AssembledMessage(m, sent), type, toolsOffered)

    @Test fun openAiIntactReasoningSendsAutomatically() {
        assertEquals(ReasoningSendStatus.SENT, status(msg()))
    }

    @Test fun openAiCutReasoningIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT,
            status(msg(reasoningCut = true)),
        )
    }

    @Test fun openAiReplayMismatchIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_REPLAY_MISMATCH,
            status(msg(text = "edited")),
        )
    }

    @Test fun openAiFunctionCallReplaySends() {
        assertEquals(
            ReasoningSendStatus.SENT,
            status(msg(reasoningReplay = toolCallReplay, text = "")),
        )
    }

    @Test fun openAiReplayWithoutReasoningItemShowsNothing() {
        assertNull(status(msg(reasoningText = null, reasoningReplay = messageOnlyReplay)))
    }

    @Test fun openAiTextWithoutReplayIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_NO_REPLAY,
            status(msg(reasoningText = "some reasoning", reasoningReplay = null)),
        )
    }

    @Test fun openAiOtherProviderReasoningIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_OTHER_PROVIDER,
            status(msg(reasoningProvider = "custom")),
        )
    }

    @Test fun customWithToolsSendsReasoningText() {
        assertEquals(
            ReasoningSendStatus.SENT,
            status(
                msg(reasoningReplay = null, reasoningProvider = "custom"),
                type = ProviderType.CUSTOM,
                toolsOffered = true,
            ),
        )
    }

    @Test fun customWithoutToolsDoesNotSend() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_NO_TOOLS,
            status(
                msg(reasoningReplay = null, reasoningProvider = "custom"),
                type = ProviderType.CUSTOM,
                toolsOffered = false,
            ),
        )
    }

    @Test fun customOtherProviderReasoningIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_OTHER_PROVIDER,
            status(
                msg(reasoningReplay = null, reasoningProvider = "openai"),
                type = ProviderType.CUSTOM,
                toolsOffered = true,
            ),
        )
    }

    @Test fun customReplayOnlyShowsNothing() {
        assertNull(
            status(
                msg(reasoningText = null, reasoningReplay = reasoningReplay, reasoningProvider = "custom"),
                type = ProviderType.CUSTOM,
            ),
        )
    }

    @Test fun geminiWithoutSignatureShowsNothing() {
        assertNull(status(msg(reasoningText = null, reasoningReplay = null, reasoningProvider = null), type = ProviderType.GEMINI))
    }

    @Test fun geminiSignatureSentWhenIntactAndCutAfterEdit() {
        val signed = msg(
            reasoningText = null, reasoningReplay = null, reasoningProvider = null,
            thoughtSignature = "sig",
        )
        assertEquals(ReasoningSendStatus.SENT, status(signed, type = ProviderType.GEMINI))
        assertEquals(
            ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT,
            status(signed.copy(reasoningCut = true), type = ProviderType.GEMINI),
        )
    }

    @Test fun customCutReasoningIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT,
            status(
                msg(reasoningReplay = null, reasoningProvider = "custom", reasoningCut = true),
                type = ProviderType.CUSTOM,
            ),
        )
    }

    @Test fun noReasoningShowsNothing() {
        assertNull(status(msg(reasoningText = null, reasoningReplay = null, reasoningProvider = null)))
    }

    @Test fun droppedMessageReasoningIsNotSent() {
        assertEquals(
            ReasoningSendStatus.NOT_SENT_MESSAGE_DROPPED,
            status(msg(), sent = false),
        )
    }

    @Test fun notSentReasonMentionsHistoryEdit() {
        assertEquals(
            "cut after history edit",
            reasoningNotSentReason(ReasoningSendStatus.NOT_SENT_CUT_AFTER_EDIT, null),
        )
    }

    @Test fun droppedReasonUsesDropReason() {
        assertEquals(
            "this message isn't sent (over budget)",
            reasoningNotSentReason(ReasoningSendStatus.NOT_SENT_MESSAGE_DROPPED, "over budget"),
        )
    }
}
