package com.example.byokchat.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Whether a live tool call is running or still waiting for approval. */
enum class ActiveToolPhase { WAITING_APPROVAL, RUNNING, HELD }

/**
 * One tool call currently in flight. [phrase] is chosen once, at the
 * start of this call, from the two phrases for [toolName], and held
 * for the whole call (Duy, 22/12/2026) — it never rotates on a timer
 * while the tool runs.
 */
data class ActiveToolStatus(
    val id: Long,
    val callId: String,
    val conversationId: String?,
    /** Null = Main; otherwise the sub-agent id. */
    val agentId: String?,
    val toolName: String,
    val phrase: String,
    val phase: ActiveToolPhase,
    val turnId: String? = null,
)

/**
 * The one shared agent-activity source the chat work line and the
 * browser status strip both read, so the two screens always show the
 * same phrase for the same call. Tool phrases come from Duy's
 * vocabulary table (67 tools x 2 phrases); each call picks one of its
 * tool's two at random when it starts and held through the gaps
 * between calls until the whole turn/run finishes, so generic
 * non-tool phrases never interleave inside a tool round. The idle
 * phrase is picked once
 * per idle stretch and held until work resumes — no rotation while
 * resting.
 */
class AgentActivityStatus(
    private val pickIndex: (Int) -> Int = { bound -> Random.nextInt(bound) },
) {
    private val nextId = AtomicLong(0)
    private val _activeTools = MutableStateFlow<List<ActiveToolStatus>>(emptyList())
    val activeTools: StateFlow<List<ActiveToolStatus>> = _activeTools.asStateFlow()

    private val _idlePhrase = MutableStateFlow(pickIdle())
    val idlePhrase: StateFlow<String> = _idlePhrase.asStateFlow()

    private fun pickIdle(): String = IDLE_PHRASES[pickIndex(IDLE_PHRASES.size)]

    /** A new idle stretch begins: choose its one phrase, then hold it. */
    fun refreshIdlePhrase() {
        _idlePhrase.value = pickIdle()
    }

    fun begin(
        callId: String,
        conversationId: String?,
        agentId: String?,
        toolName: String,
        turnId: String? = null,
    ): Long {
        val phrases = TOOL_PHRASES[toolName]
        val phrase = phrases?.get(pickIndex(phrases.size)) ?: "I'm working 👨‍💻"
        val id = nextId.incrementAndGet()
        _activeTools.update { current ->
            // A new call supersedes this scope's held phrase; other
            // scopes keep theirs until their own turn/run ends.
            current.filterNot {
                it.phase == ActiveToolPhase.HELD &&
                    it.conversationId == conversationId && it.agentId == agentId
            } + ActiveToolStatus(
                id = id,
                callId = callId,
                conversationId = conversationId,
                agentId = agentId,
                toolName = toolName,
                phrase = phrase,
                phase = ActiveToolPhase.RUNNING,
                turnId = turnId,
            )
        }
        return id
    }

    fun setPhase(id: Long, phase: ActiveToolPhase) {
        _activeTools.update { list ->
            list.map { if (it.id == id) it.copy(phase = phase) else it }
        }
    }

    /**
     * The call returned, but its phrase stays held: the app/model
     * processing gap before the next call is still inside the tool
     * round, so no generic phrase may interleave there. Only the
     * latest held phrase per conversation/agent is kept.
     */
    fun finish(id: Long) {
        _activeTools.update { list ->
            val done = list.firstOrNull { it.id == id } ?: return@update list
            list.filterNot {
                it.id == id || (it.phase == ActiveToolPhase.HELD &&
                    it.conversationId == done.conversationId &&
                    it.agentId == done.agentId)
            } + done.copy(phase = ActiveToolPhase.HELD)
        }
    }

    /** Whole Main turn finished: held phrases for it end here. */
    fun clearHeldForTurn(turnId: String) {
        _activeTools.update { list ->
            list.filterNot {
                it.phase == ActiveToolPhase.HELD && it.turnId == turnId
            }
        }
    }

    /** Whole sub run finished: its held phrase ends here. */
    fun clearHeldForAgent(conversationId: String, agentId: String) {
        _activeTools.update { list ->
            list.filterNot {
                it.phase == ActiveToolPhase.HELD &&
                    it.conversationId == conversationId && it.agentId == agentId
            }
        }
    }

    companion object {
        val IDLE_PHRASES: List<String> = listOf(
            "I'm sleeping 😴",
            "I'm recharging 🔋",
            "I'm snoozing 💤",
            "I'm napping 🌙",
        )

        /** Duy's table: every tool, exactly two phrases. */
        val TOOL_PHRASES: Map<String, List<String>> = mapOf(
        "list_dir" to listOf("I'm listing 📂", "I'm scanning 🗂️"),
        "tree" to listOf("I'm mapping 🌳", "I'm drawing 🗺️"),
        "file_info" to listOf("I'm inspecting 🔍", "I'm checking 📋"),
        "file_manage" to listOf("I'm managing 🛠️", "I'm arranging 📁"),
        "find_files" to listOf("I'm hunting 🎯", "I'm matching 🔎"),
        "search_in_files" to listOf("I'm grepping 📝", "I'm searching 🧵"),
        "file_archive" to listOf("I'm zipping 🗜️", "I'm unpacking 📦"),
        "text_read" to listOf("I'm reading 📖", "I'm pulling 📄"),
        "create_file" to listOf("I'm creating ✨", "I'm writing 🆕"),
        "write_file" to listOf("I'm overwriting ✍️", "I'm saving 💾"),
        "append_to_file" to listOf("I'm appending ➕", "I'm adding 📌"),
        "text_edit_lines" to listOf("I'm editing ✏️", "I'm inserting 🧮"),
        "replace_in_file" to listOf("I'm replacing 🔁", "I'm swapping ♻️"),
        "find_replace_many" to listOf("I'm bulk-replacing 🧹", "I'm replacing 🌐"),
        "compare_files" to listOf("I'm diffing ⚖️", "I'm comparing 👀"),
        "count_text" to listOf("I'm counting 🔢", "I'm measuring 📏"),
        "csv_analyze" to listOf("I'm analyzing 📊", "I'm filtering 🧾"),
        "csv_edit" to listOf("I'm editing 🛠️", "I'm updating 🧱"),
        "json_read" to listOf("I'm inspecting 🔎", "I'm validating 🧩"),
        "json_set" to listOf("I'm setting 🎯", "I'm editing 🔑"),
        "convert_format" to listOf("I'm converting 🔄", "I'm transforming 🧪"),
        "js_run" to listOf("I'm running ⚡", "I'm crunching 🧠"),
        "calculator" to listOf("I'm calculating 🧮", "I'm evaluating ➗"),
        "current_time" to listOf("I'm checking 🕰️", "I'm reading 📅"),
        "date_difference" to listOf("I'm measuring ⏳", "I'm computing 📆"),
        "fetch_url" to listOf("I'm fetching 🌐", "I'm pulling 📥"),
        "web_search" to listOf("I'm searching 🔍", "I'm gathering 🧭"),
        "note" to listOf("I'm noting 🗒️", "I'm saving 📝"),
        "todo" to listOf("I'm listing ✅", "I'm completing 📋"),
        "set_alarm" to listOf("I'm setting ⏰", "I'm scheduling 🔔"),
        "create_calendar_event" to listOf("I'm creating 🗓️", "I'm scheduling 📌"),
        "copy_to_clipboard" to listOf("I'm copying 📋", "I'm placing 📎"),
        "weather_forecast" to listOf("I'm checking 🌤️", "I'm forecasting 🌦️"),
        "youtube_search" to listOf("I'm searching 🎬", "I'm finding 📺"),
        "youtube_comments" to listOf("I'm reading 💬", "I'm scanning 🗨️"),
        "youtube_download" to listOf("I'm downloading ⬇️", "I'm saving 🎧"),
        "local_media_play" to listOf("I'm playing 🎵", "I'm queuing 🔊"),
        "youtube_media_play" to listOf("I'm playing ▶️", "I'm streaming 🎶"),
        "delegate_to_subagent" to listOf("I'm delegating 🤝", "I'm handing 📤"),
        "stop_subagent" to listOf("I'm stopping 🛑", "I'm halting ⏹️"),
        "get_completed_subagent_run" to listOf("I'm recalling 📜", "I'm reading 🗃️"),
        "recruit_teammate" to listOf("I'm recruiting 🧑‍💻", "I'm creating 🛠️"),
        "wake_agent" to listOf("I'm waking ⏰", "I'm nudging 📨"),
        "send_message" to listOf("I'm sending ✉️", "I'm messaging 📬"),
        "ask_user" to listOf("I'm asking ❓", "I'm offering 🙋"),
        "web_url" to listOf("I'm opening 🌐", "I'm navigating 🔗"),
        "web_navigation" to listOf("I'm moving ⏪", "I'm going 🔁"),
        "web_read_page" to listOf("I'm reading 📄", "I'm snapshotting 🧲"),
        "web_find" to listOf("I'm finding 🎯", "I'm locating 🔎"),
        "web_get_text" to listOf("I'm reading 📃", "I'm extracting 🧾"),
        "web_read_download" to listOf("I'm reading 📥", "I'm checking 🗂️"),
        "web_click" to listOf("I'm clicking 🖱️", "I'm tapping 👆"),
        "web_fill" to listOf("I'm filling ⌨️", "I'm typing 📝"),
        "web_upload" to listOf("I'm uploading ⬆️", "I'm attaching 📎"),
        "web_select" to listOf("I'm selecting 🔽", "I'm choosing 🎚️"),
        "web_scroll" to listOf("I'm scrolling 📜", "I'm moving ↕️"),
        "web_key" to listOf("I'm pressing ⌨️", "I'm sending ⏎"),
        "web_wait" to listOf("I'm waiting ⏱️", "I'm pausing ⏳"),
        "web_screenshot" to listOf("I'm screenshotting 📸", "I'm capturing 🖼️"),
        "web_screenshot_full_page" to listOf("I'm capturing the full page 🖼️", "I'm tiling the page 🧩"),
        "web_zoom" to listOf("I'm zooming 🔍", "I'm enlarging 🧐"),
        "web_drag" to listOf("I'm dragging 🖐️", "I'm moving 🧲"),
        "web_swipe" to listOf("I'm swiping 👉", "I'm flicking 🌀"),
        "web_tab" to listOf("I'm managing 🗂️", "I'm switching 🚪"),
        "web_script" to listOf("I'm running ⚙️", "I'm investigating 🧪"),
        "web_create_script" to listOf("I'm saving 💾", "I'm creating 🧰"),
        "web_run_script" to listOf("I'm running ▶️", "I'm replaying 🎞️"),
        "web_batch" to listOf("I'm batching 📦", "I'm running 🔗"),
        )

        /**
         * The status to show: a still-running call always wins over
         * a held phrase (newest running call first, previous running
         * call resurfacing when it finishes); only when nothing is
         * running does the latest held phrase show, bridging the
         * processing gap inside the tool round. Filters keep one
         * conversation/agent from wearing another's phrase.
         */
        fun latest(
            active: List<ActiveToolStatus>,
            conversationId: String? = null,
            agentId: String? = null,
            filterAgent: Boolean = false,
        ): ActiveToolStatus? {
            val matching = active.filter {
                (conversationId == null || it.conversationId == conversationId) &&
                    (!filterAgent || it.agentId == agentId)
            }
            return matching.lastOrNull { it.phase != ActiveToolPhase.HELD }
                ?: matching.lastOrNull()
        }
    }
}
