package com.example.byokchat.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

const val DEFAULT_TITLE = "New chat"

/** Title used by older versions of the app (before the app was switched to English). */
const val LEGACY_DEFAULT_TITLE = "Cuộc trò chuyện mới"

/** True for the placeholder title of a conversation that has not been named yet (new or legacy). */
fun isDefaultTitle(title: String): Boolean = title == DEFAULT_TITLE || title == LEGACY_DEFAULT_TITLE

/** Title to show in the UI: old Vietnamese placeholder titles are shown as "New chat". */
fun displayTitle(title: String): String = if (title == LEGACY_DEFAULT_TITLE) DEFAULT_TITLE else title

@Serializable
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Id of the conversation this one was branched from (null if it is not a branch). */
    val parentId: String? = null,
    /** Pinned conversations show a pin icon instead of the chat bubble. */
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    /**
     * Icon emoji tự động của hội thoại (28/11/2026): một emoji đơn do
     * model gợi ý ở lượt đầu khi option auto-name bật, hiện thay cho icon
     * bong bóng ở hàng Drawer. Null = chưa có (hội thoại cũ, option tắt,
     * hoặc model không trả icon hợp lệ). Hội thoại ghim vẫn hiện icon ghim.
     */
    val iconEmoji: String? = null,
    /** Archived conversations are hidden from the drawer and listed on the Backup screen. */
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
    /**
     * Nhánh history hiện tại của cuộc trò chuyện (fork khi regenerate,
     * quyết định 15/11/2026): 0 = file gốc history.md, N ≥ 1 = file
     * history_(NN).md + history.meta_(NN).json. File cũ giữ nguyên bản
     * cũ thay vì bị ghi đè; mọi đường đọc/ghi đều đi qua nhánh này nên
     * không bao giờ parse nhầm tên file. Cuộc nhánh mới bắt đầu từ 0.
     */
    @ColumnInfo(defaultValue = "0") val historyBranch: Int = 0,
    /**
     * Current reasoning epoch (edit-history reset, 14/12/2026). An
     * unedited conversation starts at 0. Every history-editing event
     * increments it; messages created before that event keep their old
     * epoch and their reasoning/tool rounds are filtered out of model
     * requests, while their Q&A text, UI work parts and logs remain.
     * Messages created after the event carry the new epoch and resend
     * normally until the next editing event.
     */
    @ColumnInfo(defaultValue = "0") val reasoningEpoch: Int = 0,
    /** True after the first history-edit warning has been accepted in this conversation. */
    @ColumnInfo(defaultValue = "0") val historyEditWarningShown: Boolean = false,
    /**
     * Per-conversation history-editing switch (14/12/2026). Default off:
     * Edit, ghost turns and middle-history deletion stay locked until
     * the user enables editing on the History screen and confirms the
     * short explanation. Turning it off only locks later edits; it
     * never restores reasoning already cut by an earlier edit.
     */
    @ColumnInfo(defaultValue = "0") val historyEditingEnabled: Boolean = false,
    /**
     * True when an external history.md edit reset reasoning while the
     * user was outside the session; consumed as an in-app notice when
     * the session is re-entered.
     */
    @ColumnInfo(defaultValue = "0") val pendingHistoryEditNotice: Boolean = false,
    /** Specific cause when writing the reset history meta failed; Room reset still stands. */
    val pendingHistoryEditError: String? = null,
)

/**
 * Một dòng tin nhắn. Mỗi "lượt" (turn) gồm: tin nhắn của bạn + (các) tin nhắn trả lời của AI
 * + (nếu có) kết quả công cụ. Tất cả cùng một turnId để xóa/tạo lại theo lượt.
 * role: "user" | "assistant" | "tool"
 * status: "done" | "streaming" | "error"
 */
@Serializable
@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId"), Index("turnId")],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val turnId: String,
    /**
     * Số lượt ổn định, không dùng lại (Đợt 4): gán khi tạo lượt mới bằng
     * (số lớn nhất hiện có trong cuộc trò chuyện + 1), chỉ tăng không giảm.
     * Tin assistant và kết quả tool dùng chung số của tin user cùng lượt.
     * Hàng cũ (trước migration 4→5) được điền lại theo thứ tự lượt.
     */
    @ColumnInfo(defaultValue = "0") val turnNo: Int = 0,
    val seq: Long,
    val role: String,
    /**
     * Who sent an assistant message: null = Main, otherwise the sub-agent
     * id (Phase 2) — the chat shows that agent's avatar + name, and
     * history.md writes it in the heading ("## Tn assistant (Research)").
     */
    val sender: String? = null,
    /**
     * The task title a sub-agent's late message belongs to (Phase 4):
     * the one-line goal Main set when delegating (e.g. "tìm nhạc xưa").
     * Shown as a small "↩ <title>" anchor above the message, so a result
     * that arrives after the conversation moved on still says which task
     * it is. Null for every other message — greetings carry no anchor.
     */
    val taskTitle: String? = null,
    val text: String,
    val edited: Boolean = false,
    val imagePaths: String = "[]",
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val toolUid: String? = null,
    val toolName: String? = null,
    val toolIsError: Boolean = false,
    /**
     * On a tool-result row: how long the call waited for the user to
     * approve or answer (12/12/2026). The worked display subtracts
     * it — waiting for the user is the agent resting, not working.
     * 0 on every other row and on rows written before v18.
     */
    @ColumnInfo(defaultValue = "0") val approvalWaitMs: Long = 0,
    val status: String = "done",
    val error: String? = null,
    val createdAt: Long,
    /**
     * Chữ ký suy luận của Gemini cho phần chữ của tin assistant này (Đợt fix
     * 12/11/2026): gửi lại nguyên vẹn ở request sau để giữ mạch suy luận.
     * Chỉ Gemini dùng; chữ ký của lệnh gọi tool nằm trong AiToolCall.signature.
     */
    val thoughtSignature: String? = null,
    /**
     * Suy luận đọc được của tin assistant này (Đợt provider 12/11/2026):
     * Responses thì là tóm tắt suy luận, Custom (máy chủ tương thích, vd
     * DeepSeek) thì là reasoning_content. Hiện ở khối "Suy luận" + Preview.
     */
    val reasoningText: String? = null,
    /**
     * Dữ liệu gửi lại nguyên vẹn ở request sau (Đợt provider 12/11/2026),
     * dạng JSON: Responses thì là mảng output items (kèm encrypted_content).
     * Custom: null (gửi lại dùng reasoningText làm reasoning_content).
     * Dữ liệu cũ của hãng đã bỏ ("anthropic") thì app bỏ qua khi đọc,
     * không gửi lại.
     */
    val reasoningReplay: String? = null,
    /** Hãng đã sinh ra suy luận của tin này ("openai" / "custom" / "deepseek" — "deepseek" là dữ liệu cũ, nay DeepSeek dùng qua Custom; "anthropic" là dữ liệu cũ, hãng đó đã bỏ). */
    val reasoningProvider: String? = null,
    /**
     * Kept unused for DB v14 compatibility (see MIGRATION_13_14);
     * @mention itself is parked on feat/group-chat-ui.
     */
    val mentionAgentId: String? = null,
    /**
     * Ghost turn (08/12/2026, Duy): a turn the user inserted by hand
     * (Add ghost turn) instead of a real Q&A with the model. Treated
     * exactly like a real turn everywhere except the "ghost turn" label
     * in the UI and the "ghost":true marker in history.md.
     */
    val ghost: Boolean = false,
    /**
     * Reasoning epoch in force when this row was created. Compared
     * with [ConversationEntity.reasoningEpoch] at request assembly:
     * older rows keep Q&A text but lose reasoning/tool rounds from
     * the model request. The artifacts themselves stay in storage.
     */
    @ColumnInfo(defaultValue = "0") val reasoningEpoch: Int = 0,
)

@Serializable
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
@Entity(tableName = "todos")
data class TodoEntity(
    @PrimaryKey val id: String,
    val text: String,
    val done: Boolean = false,
    val createdAt: Long,
)

/**
 * Một bài trong "Recently played" của một cuộc trò chuyện (2026-11-14):
 * chỉ lưu nguồn + khóa phát lại + tên hiển thị — KHÔNG BAO GIỜ lưu stream
 * URL (link YouTube có hạn dùng, phát lại phải resolve lại link mới từ khóa).
 * `position`: 0 = mới nhất; đọc theo position tăng dần.
 * Xóa cuộc trò chuyện thì các hàng này xóa theo (CASCADE).
 */
@Serializable
@Entity(
    tableName = "recently_played",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId")],
)
data class RecentlyPlayedEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    /** Tên enum PlayedSource (LOCAL / YOUTUBE). */
    val source: String,
    /** Khóa phát lại: đường dẫn playground (local), video ID (YouTube). */
    val replayKey: String,
    val name: String,
    /** Vị trí trong danh sách: 0 = mới nhất. */
    val position: Int,
)

/**
 * One stored sub-agent run (context-manager phase, 17/11/2026): the full
 * record of a run, keyed by conversation + agent + turn number, so Main
 * can read it back later with get_completed_subagent_run and the run detail
 * screen can show it. This table is ADDITIVE: the sub_runs.meta.json
 * journal file in the session folder stays as it is (the user-readable
 * journal); both are written when a run ends, and this table is what
 * reads use. Two runs of the same agent in the same turn are two rows,
 * and reads take the latest. Deleting the conversation deletes its rows
 * (CASCADE).
 */
@Serializable
@Entity(
    tableName = "sub_runs",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class,
        parentColumns = ["id"],
        childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("conversationId"), Index("conversationId", "agent", "turnNo")],
)
data class SubRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val turnNo: Int,
    /** Id of the sub-agent that ran. */
    val agent: String,
    val agentName: String,
    /** Who started the run: "main" for Main, else the id of the sub-agent that delegated / woke this run (peer mode, 20/11/2026). Old rows read "main" — before peer mode every run was Main-delegated. */
    val startedBy: String = "main",
    /** Display name of who started the run ("Main" for Main). Stored like agentName, so the conversation screens can name the sender without the agent registry. */
    val startedByName: String = "Main",
    /** One-line title Main gave the task when delegating. */
    val title: String,
    /** The detailed brief Main gave the agent. */
    val brief: String,
    /** Lowercase SubRunStatus name: done / failed / round_cap / budget_exceeded / interrupted / timeout. */
    val status: String,
    val rounds: Int,
    val tokens: Int,
    /** Tool calls with arguments, as JSON: [{name, args}]. */
    val toolCallsJson: String,
    /** Messages the sub sent to Main, as a JSON string array. */
    val messagesToMainJson: String,
    /** The full detailed report (the delegate tool's old result text). */
    val fullReport: String,
    /** Readable reasoning across all rounds, "" when the provider returned none. */
    val reasoning: String,
    val error: String? = null,
    val startedAt: Long,
    val finishedAt: Long,
)

private val listSer = ListSerializer(String.serializer())

/** Giải mã danh sách đường dẫn ảnh (dạng JSON) thành List; lỗi thì trả về rỗng. */
fun decodeImages(json: String): List<String> =
    runCatching { Json.decodeFromString(listSer, json) }.getOrDefault(emptyList())

fun MessageEntity.images(): List<String> = decodeImages(imagePaths)

fun encodeImages(paths: List<String>): String = Json.encodeToString(listSer, paths)
