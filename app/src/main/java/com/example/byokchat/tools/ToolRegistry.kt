package com.example.byokchat.tools

import com.example.byokchat.ai.AiToolCall
import com.example.byokchat.ai.ToolDef
import com.example.byokchat.chat.ActiveToolPhase
import com.example.byokchat.chat.AgentActivityStatus
import com.example.byokchat.chat.ModelFacingText
import com.example.byokchat.chat.TokenEstimator
import com.example.byokchat.chat.ToolOutcome
import com.example.byokchat.chat.ToolRuntime
import com.example.byokchat.data.normalizeWriteSubfolder
import com.example.byokchat.util.ApprovalWaitTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Danh sách toàn bộ công cụ + cầu nối với vòng chat.
 * - UID cố định do app đặt; tên/mô tả GỐC lấy từ code, không bao giờ mất.
 *   Tên model thấy luôn là tên gốc; mô tả model thấy là mô tả gốc, trừ
 *   khi user sửa trong Manage tools (ToolPrefs.description) — thẻ Tools
 *   chỉ chọn tool nào được offer, không còn đổi tên/mô tả qua file tools.md
 *   nữa (RCP, 17/11/2026). Xóa thẻ Tools = 0 tool.
 * - Chế độ Auto/Ask/Off (tầng quyền) vẫn ở trong app (ToolPrefs); tool tắt
 *   vẫn được offer cho model, chỉ chặn lúc gọi (quyết định 8, Đợt E).
 * - Mọi thay đổi trong ToolPrefs có hiệu lực từ request kế tiếp (definitions() đọc lại mỗi lần).
 */
class ToolRegistry(
    private val env: ToolEnv,
    private val prefs: ToolPrefs,
    private val confirmations: ConfirmationBroker,
    /** The loaded sub-agent team (Phase 3): the delegate tool's agent enum is built from it. */
    private val teamProvider: () -> List<com.example.byokchat.chat.SubAgentConfig> = { emptyList() },
    /** The agent store (recruit_teammate writes agents.json). Null = no recruiting. */
    private val agentStore: () -> com.example.byokchat.chat.SubAgentStore? = { null },
    /** Ask-the-user broker (08/12/2026): the ask_user tool suspends on it. Null = no ask_user tool (tests). */
    private val askUserBroker: AskUserBroker? = null,
    /**
     * Browser deps (11/12/2026, web-session MVP): the session, the
     * script-interpreter model call, the vault and the audit log the
     * web.* tools need. Null = no web tools (tests / before the harness
     * wave wires them in AppContainer). The harness wave owns that
     * wiring: AppContainer must build a BrowserSession, adapt it to
     * BrowserSessionGateway, and pass
     * BrowserDeps(session, WebTools.interpreterDeps(settings, requestLog),
     * BrowserVault.create(context), BrowserAuditLog.create(context)).
     */
    private val browserDeps: BrowserDeps? = null,
    /** Live per-tool status phrases, shared by chat and browser. */
    private val activityStatus: AgentActivityStatus = AgentActivityStatus(),
) : ToolRuntime {
    /** Set by AppContainer after the sub-agent runner is built (it needs this registry for the sub's own tools). */
    var subRunner: com.example.byokchat.chat.SubAgentRunner? = null
    /** Wake Main with a message (peer mode, 19/11/2026): set by AppContainer to the engine's text-wake entry. Null = Main cannot be woken. Read lazily by the wake tool, like [subRunner]. */
    var onMainWakeText: ((String, String) -> Unit)? = null

    // One offer order for picker and model request alike (audit
    // item 8): group order, Internet access ending in web_search /
    // fetch_url immediately before the Web browser family.
    val all: List<Tool> = orderToolsForOffer(FsTools.build() + TextTools.build() + DataTools.build() + JsTools.build() + DailyTools.build() + WeatherTools.build() + YouTubeTools.build() + MediaTools.build() + SubAgentTools.build({ subRunner }, teamProvider, agentStore = agentStore, allTools = { all }, requestMainWakeText = { onMainWakeText }) + (askUserBroker?.let { AskUserTools.build(it) } ?: emptyList()) + (browserDeps?.let { WebTools.build(
                it.session, it.interpreter, it.vault, it.audit,
                userScripts = it.userScripts
                    ?: com.example.byokchat.browser.InMemoryUserScriptStore(),
            ) } ?: emptyList()))
    private val byUid = all.associateBy { it.uid }

    fun tool(uid: String): Tool? = byUid[uid]

    /**
     * Tên model thấy của tool: luôn là tên gốc trong code (Đợt E, quyết
     * định 5) — tên không sửa được, kể cả trong Manage tools.
     */
    fun effectiveName(t: Tool): String = t.defaultName

    /**
     * Mô tả model thấy của tool: mô tả sửa trong Manage tools nếu có
     * (RCP, 17/11/2026), không thì mô tả gốc trong code.
     */
    fun effectiveDescription(t: Tool): String =
        resolveEffectiveDescription(t.defaultDescription, prefs.get(t.uid).description)

    /**
     * Lưu mô tả user sửa trong Manage tools. Text trống hoặc giống hệt mô
     * tả gốc thì xóa override (về mặc định) thay vì lưu trùng.
     */
    fun setDescription(t: Tool, text: String) {
        val trimmed = text.trim()
        prefs.update(t.uid) {
            it.copy(description = if (trimmed.isEmpty() || trimmed == t.defaultDescription) null else trimmed)
        }
    }

    /**
     * Mode shown in Manage tools. For a grouped set this is the stored
     * choice, or the set's default when none is stored; the mode one
     * call actually runs under is [modeFor], because actions inside a
     * set carry different risks.
     */
    fun mode(t: Tool): ToolMode {
        val m = prefs.get(t.uid).mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() } ?: t.defaultMode
        // Công cụ xóa không bao giờ được chạy tự động
        return if (t.risk == Risk.DELETE && m == ToolMode.AUTO) ToolMode.ASK else m
    }

    /**
     * Mode one call runs under (grouped sets, 21/12/2026): checkpoint
     * is per action, never per set.
     * - Off/Ask first stored for the set applies to every action.
     * - Auto stored for the set covers read/write actions; a delete
     *   action still always asks.
     * - Nothing stored: read actions run Auto, write/delete actions
     *   ask — exactly the defaults the member tools had.
     */
    fun modeFor(t: Tool, args: JsonObject): ToolMode {
        val stored = prefs.get(t.uid).mode?.let { runCatching { ToolMode.valueOf(it) }.getOrNull() }
        val risk = t.riskFor(args)
        return when (stored) {
            ToolMode.OFF -> ToolMode.OFF
            ToolMode.ASK -> ToolMode.ASK
            ToolMode.AUTO -> if (risk == Risk.DELETE) ToolMode.ASK else ToolMode.AUTO
            null -> if (risk == Risk.READ) ToolMode.AUTO else ToolMode.ASK
        }
    }

    fun setMode(t: Tool, m: ToolMode) {
        // A grouped set stores every explicit choice: its default is
        // per action (reads Auto, writes Ask), so "Ask first" chosen
        // in the sheet must not collapse back to that default.
        prefs.update(t.uid) {
            it.copy(mode = if (!t.isGrouped && m == t.defaultMode) null else m.name)
        }
    }

    /** Back to defaults: clears the stored mode (per-action for a set). */
    fun resetMode(t: Tool) {
        prefs.update(t.uid) { it.copy(mode = null) }
    }

    /** All per-tool edits (mode + edited description), for backup export. */
    fun toolPrefsSnapshot(): Map<String, ToolPref> = prefs.prefs.value

    /** Mô tả gốc của một tham số trong code (null nếu tham số không có mô tả). */
    fun defaultParamDescription(t: Tool, param: String): String? {
        val props = t.schema["properties"] as? JsonObject ?: return null
        val p = props[param] as? JsonObject ?: return null
        return (p["description"] as? JsonPrimitive)?.contentOrNull
    }

    /**
     * Mô tả tham số mà AI nhìn thấy (Đợt E, quyết định 5): luôn là mô tả
     * gốc trong code. Các override mô tả tham số cũ trong ToolPrefs không
     * còn hiệu lực nữa; tham số cũng không sửa được trong Manage tools.
     */
    fun paramDescription(t: Tool, param: String): String =
        defaultParamDescription(t, param).orEmpty()

    /** Schema thật sự gửi cho AI: luôn là schema gốc trong code — hoặc schema
     *  dựng lại từ đội đã load (tool delegate, Phase 3). */
    fun effectiveSchema(t: Tool): JsonObject = t.schemaProvider?.invoke() ?: t.schema

    fun isAvailable(t: Tool): Boolean {
        if (!t.needsWorkspace) return t.isAvailable(env)
        // Chưa kiểm tra xong (accessible == null) thì coi như dùng được
        // khi đã chọn folder — definitions() đã refreshIfStale() trước
        // khi offer, và execute() kiểm tra lại lúc chạy, nên không offer
        // rồi mới lỗi oan. Chưa chọn folder nào thì chặn ngay: biết chắc
        // từ playgroundUris (đọc đồng bộ từ prefs), không cần chờ SAF.
        val workspaceOk = env.fs.accessible.value ?: env.settings.playgroundUris.value.isNotEmpty()
        return workspaceOk && t.isAvailable(env)
    }

    /** Có công cụ tệp nào đang bật không (để cảnh báo khi chưa chọn playground folder). */
    fun hasEnabledWorkspaceTools(): Boolean = all.any { it.needsWorkspace && mode(it) != ToolMode.OFF }

    // ---------- ToolRuntime ----------

    /**
     * Danh sách công cụ đưa cho model (RCP, 17/11/2026).
     * - exposed == null: không còn đường nào tạo ra null nữa (thẻ Tools
     *   chỉ chọn trong app; xóa thẻ = 0 tool) — coi như không có tool nào,
     *   giữ lại để tương thích chữ ký.
     * - exposed != null: chỉ các tool trong danh sách đã chọn, đúng thứ tự
     *   đó; tên lấy từ danh sách, mô tả lấy từ mô tả hiệu dụng (override
     *   trong ToolPrefs thắng mô tả trong danh sách), schema tham số lấy từ
     *   tool thật theo uid.
     * - Cả hai đường đều KHÔNG lọc tool mode OFF (quyết định 8): tool tắt
     *   vẫn được offer, chỉ chặn lúc gọi trong execute(). Chỉ lọc tool
     *   không dùng được (chưa chọn playground folder / thiếu API key) vì model có
     *   gọi cũng không chạy được.
     */
    override suspend fun definitions(exposed: List<ParsedTool>?): List<ToolDef> {
        withContext(Dispatchers.IO) { env.fs.refreshIfStale() }
        return if (exposed == null) {
            emptyList()
        } else {
            exposed.mapNotNull { parsed ->
                val tool = byUid[parsed.uid] ?: return@mapNotNull null // uid đã kiểm tra lúc chọn; phòng thủ.
                if (!isAvailable(tool)) null else ToolDef(parsed.name, effectiveDescription(tool), effectiveSchema(tool))
            }
        }
    }

    /**
     * Map tên model gọi -> uid thật. Khi có danh sách đã chọn: CHỈ tra
     * trong đó (tool không được chọn thì không được offer nên cũng không
     * chạy được, kể cả khi tên đó trùng tên gốc của một tool khác). Khi
     * không có danh sách: tra tên gốc.
     */
    override fun uidForName(name: String, exposed: List<ParsedTool>?): String? =
        if (exposed != null) exposed.firstOrNull { it.name == name }?.uid
        else all.firstOrNull { it.defaultName == name }?.uid

    /** Tên model thấy của một uid: tên trong danh sách đã chọn nếu có, không thì tên gốc. */
    override fun nameForUid(uid: String, exposed: List<ParsedTool>?): String? =
        exposed?.firstOrNull { it.uid == uid }?.name ?: byUid[uid]?.defaultName

    /**
     * uid -> mô tả gốc của mọi tool. 17/11/2026 — bỏ hẳn file tools.md
     * ngoài: không còn chỗ nào trong app dùng nữa (chỉ còn
     * ToolsMdParser.collectUids, mà cũng chỉ test dùng). Giữ lại vì là
     * một phần của ToolRuntime, để sau này quyết có xóa hay không.
     */
    override fun originDescriptions(): Map<String, String> =
        all.associate { it.uid to it.defaultDescription }

    override fun allUids(): List<String> = all.map { it.uid }

    /**
     * Tool definitions cho các uid đã cho (RCP, 17/11/2026): theo thứ tự
     * nhóm + registry mặc định (KHÔNG theo thứ tự uid truyền vào — thứ tự
     * user tích không phải thứ tự offer), tên gốc + mô tả hiệu dụng
     * (override trong ToolPrefs nếu có), schema hiệu dụng. Chỉ tool dùng
     * được mới trả về. Main và sub dùng chung (sub cũng thấy mô tả đã sửa).
     */
    override fun definitionsForUids(uids: List<String>): List<Pair<String, ToolDef>> {
        // Stored lists from before the grouping (21/12/2026) name the
        // member tools; migrate so they keep their tools as sets.
        val wanted = migrateToolUids(uids).toSet()
        return all.filter { it.uid in wanted && isAvailable(it) }
            .map { it.uid to ToolDef(it.defaultName, effectiveDescription(it), effectiveSchema(it)) }
    }

    /**
     * Definitions cho một sub-agent (chroot, 12/2026): sub không có
     * workspace folder thì không được offer tool tệp; sub có folder thì
     * mô tả + schema của tool tệp được viết lại cho workspace của nó
     * (đường dẫn tương đối, không bắt đầu bằng tên folder).
     */
    override fun definitionsForAgent(agent: com.example.byokchat.chat.SubAgentConfig, uids: List<String>): List<Pair<String, ToolDef>> {
        val folder = agent.workspaceFolder.trim()
        val wanted = migrateToolUids(uids).toSet()
        return all.filter { it.uid in wanted && isAvailable(it) }
            .filterNot { folder.isEmpty() && it.needsWorkspace }
            // ask_user is Main-only (08/12/2026): a sub asking would have
            // to surface on the main chat and wait — deferred, so subs
            // are never offered it (the handler refuses them too).
            .filterNot { it.uid == AskUserTools.ASK_USER_TOOL_UID }
            .map { tool ->
                val def = ToolDef(tool.defaultName, effectiveDescription(tool), effectiveSchema(tool))
                if (folder.isEmpty() || !tool.needsWorkspace) tool.uid to def
                else tool.uid to ToolDef(
                    def.name,
                    ModelFacingText.jailToolText(def.description),
                    jailJson(def.schema) as JsonObject,
                )
            }
    }

    /** Viết lại mọi chuỗi trong schema của một tool theo từ ngữ của jail. */
    private fun jailJson(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { (_, v) -> jailJson(v) })
        is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(element.map(::jailJson))
        is JsonPrimitive -> if (element.isString) JsonPrimitive(ModelFacingText.jailToolText(element.content)) else element
        else -> element
    }

    override fun estimateToolTokens(): Int =
        all.filter { isAvailable(it) }
            .sumOf { TokenEstimator.text(it.defaultName + effectiveDescription(it) + effectiveSchema(it).toString()) }

    /**
     * Folder workspace của sub đang gọi tool (chroot, 12/2026): null = Main
     * (không bị nhốt); "" = sub không có folder hoặc đã bị xóa khỏi team
     * (tool tệp sẽ bị chặn); còn lại = tên folder làm gốc ảo của sub.
     */
    private suspend fun callerWorkspaceFolder(): String? {
        val callerId = currentCallerAgentId() ?: return null
        return teamProvider().firstOrNull { it.id == callerId }?.workspaceFolder?.trim() ?: ""
    }

    /**
     * Kiểm tra giới hạn ghi của AI (Đợt E, quyết định 6 + quyết định 14). Trả về câu báo lỗi
     * cho model nếu vi phạm, null nếu được phép.
     * - Mọi đường dẫn ghi phải nằm dưới allowedWriteSubfolder (nếu có) — áp
     *   dụng BÊN TRONG từng folder playground (đoạn đầu là tên folder).
     * - Tool ghi nội dung văn bản (txt.* WRITE) thì đích phải là file
     *   dạng text — xét theo NỘI DUNG, không theo extension (quyết định
     *   14): file text sửa được bất kể đuôi nào, file nhị phân thì không.
     *   note.save/update không có đường dẫn trong args (app tự ghi
     *   notes/<id>.md trong thư mục Storage) nên mặc nhiên đúng.
     * - Tool ghi khác (fs.copy/move/rename/zip, convert.*, csv.*, json.*):
     *   đích là file đầu ra theo đúng chức năng của tool (.zip/.json/.csv...)
     *   nên chỉ kiểm tra subfolder, không ép đuôi .md.
     * - Thư mục đích (dest_dir, directory, và path của fs.mkdir) chỉ kiểm
     *   tra subfolder (thư mục không có đuôi .md).
     * - Chỉ áp cho tool WRITE; tool READ không giới hạn, tool DELETE luôn
     *   hỏi user trước (và xóa không phải là ghi).
     */
    private fun aiWriteViolation(tool: Tool, args: JsonObject, jailFolder: String? = null): String? {
        // Grouped sets: the action's own risk and member uid decide,
        // so e.g. json_read format is checked like json.format was,
        // while its read actions are not write-checked at all.
        if (tool.riskFor(args) != Risk.WRITE) return null
        val memberUid = tool.memberUidFor(args)
        val sub = normalizeWriteSubfolder(env.settings.allowedWriteSubfolder.value)
        // Chroot (12/2026): đường dẫn sub đưa vào là tương đối so với
        // workspace của nó — gắn tên folder vào trước khi kiểm tra subfolder
        // và trước khi tìm file đích, vì underWriteSubfolder coi đoạn đầu là
        // tên folder playground.
        fun eff(path: String): String = if (!jailFolder.isNullOrEmpty()) "$jailFolder/$path" else path
        fun underSubfolder(path: String): Boolean = underWriteSubfolder(eff(path), sub)
        /**
         * Đích ghi có phải file dạng text không (quyết định 14): xét theo
         * nội dung (không có byte NUL trong 2000 byte đầu — xem
         * WorkspaceFs.isTextFile), không theo extension.
         * - File chưa có → file mới, nội dung ghi là text nên cho phép mọi đuôi.
         * - Không đọc được đích (chưa chọn playground folder / đường dẫn sai) →
         *   cho qua để tool tự báo lỗi như cũ, không crash ở đây.
         * - Thư mục → cho qua để tool tự báo lỗi như cũ.
         */
        fun isTextTarget(path: String): Boolean {
            val doc = runCatching { env.fs.find(eff(path)) }.getOrNull() ?: return true
            if (env.fs.isDir(doc)) return true
            return env.fs.isTextFile(doc)
        }
        // Đích ghi dạng file của từng tool ("path" của fs.copy/move là NGUỒN
        // đọc nên không tính; đích của chúng nằm ở "dest").
        val fileDestKeys: List<String> = when {
            memberUid.startsWith("txt.") -> listOf("path", "output_path")
            memberUid in setOf("fs.copy", "fs.move", "fs.rename", "fs.zip") -> listOf("dest")
            memberUid.startsWith("convert.") -> listOf("output_path")
            memberUid.startsWith("csv.") || memberUid.startsWith("json.") -> listOf("path")
            memberUid == "fs.mkdir" || memberUid == "note.save" || memberUid == "note.update" -> emptyList()
            else -> listOf("path", "dest", "output_path")
        }
        val dirDestKeys = listOf("dest_dir", "directory") +
            if (memberUid == "fs.mkdir") listOf("path") else emptyList()
        val textWriter = memberUid.startsWith("txt.")
        for (key in fileDestKeys) {
            val p = args.str(key) ?: continue
            if (textWriter && !isTextTarget(p)) return ModelFacingText.notTextFile(p)
            if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
        }
        if (memberUid == "txt.replace_many") {
            args.strList("paths")?.forEach { p ->
                if (!isTextTarget(p)) return ModelFacingText.notTextFile(p)
                if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
            }
        }
        for (key in dirDestKeys) {
            val p = args.str(key) ?: continue
            if (!underSubfolder(p)) return ModelFacingText.outsideWriteSubfolder(p, sub)
        }
        return null
    }

    override fun endTurn(turnId: String) {
        confirmations.endTurn(turnId)
        // The whole turn finished: only now may generic non-tool
        // phrases take over from the held tool phrase.
        activityStatus.clearHeldForTurn(turnId)
    }

    override fun endRun(runKey: String) = confirmations.endRun(runKey)

    override suspend fun execute(call: AiToolCall, turnId: String, exposed: List<ParsedTool>?, conversationId: String?): ToolOutcome {
        // Approval/answer waiting inside this call is recorded on a
        // tracker (12/12/2026) and carried back on the outcome, so the
        // worked display can exclude the agent's rest. A parent
        // tracker (an outer tool call, when the context propagates)
        // receives the same wait.
        val tracker = ApprovalWaitTracker(currentCoroutineContext()[ApprovalWaitTracker])
        val outcome = withContext(tracker) { executeInner(call, turnId, exposed, conversationId) }
        return outcome.copy(approvalWaitMs = tracker.totalMs)
    }

    private suspend fun executeInner(call: AiToolCall, turnId: String, exposed: List<ParsedTool>?, conversationId: String?): ToolOutcome {
        // Mỗi lần chạy công cụ bắt đầu với bộ nhớ đệm metadata sạch (xem WorkspaceFs).
        env.fs.clearMeta()
        // Tôn trọng danh sách đã chọn (RCP): tên model gọi phải nằm trong
        // danh sách (hoặc là tên gốc khi không có danh sách); tool không
        // được offer thì không chạy.
        val tool = if (exposed != null) {
            exposed.firstOrNull { it.name == call.name }?.uid?.let(byUid::get)
        } else {
            all.firstOrNull { it.defaultName == call.name }
        } ?: return ToolOutcome("", ModelFacingText.noSuchTool(call.name), true)
        if (!isAvailable(tool)) return ToolOutcome("", ModelFacingText.noSuchTool(call.name), true)
        // Quyết định 8: tool tắt ở Settings vẫn được offer, chỉ chặn lúc gọi —
        // model được báo rõ là tool đang tắt để tự nói với user.
        if (mode(tool) == ToolMode.OFF) {
            return ToolOutcome(tool.uid, ModelFacingText.toolTurnedOff(call.name), true)
        }
        // Chroot cho sub-agent (12/2026): folder workspace của sub được gắn
        // làm gốc ảo của nó trong lúc chạy tool; Main (không có CallerScope)
        // không bị nhốt. Sub không có folder thì tool tệp bị chặn hẳn — kể
        // cả khi tool vẫn lọt vào danh sách offer (phòng thủ chiều sâu sau
        // definitionsForAgent). Sub đã bị xóa khỏi team giữa chừng thì cũng
        // chặn (fail-closed), không cho chạy tool tệp không rõ chủ.
        val jailFolder: String? = callerWorkspaceFolder()
        val jailScope: String? = jailFolder?.takeIf { it.isNotEmpty() }
        if (tool.needsWorkspace && jailFolder != null && jailScope == null) {
            return ToolOutcome(tool.uid, ModelFacingText.noWorkspaceFolder(), true)
        }
        val displayName = exposed?.firstOrNull { it.uid == tool.uid }?.name ?: tool.defaultName
        val args: JsonObject = try {
            if (call.argsJson.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(call.argsJson) as? JsonObject
                ?: return ToolOutcome(tool.uid, ModelFacingText.ARGS_NOT_OBJECT, true)
        } catch (e: Exception) {
            return ToolOutcome(tool.uid, ModelFacingText.invalidArgsJson(e.message), true)
        }

        // Long-content continuation (audit item 4): a call carrying
        // only a marker (plus the grouped action and offset) reads
        // the next held page instead of running the tool again — no
        // re-fetch, no re-run, no second approval for content the
        // agent was already sent the start of. The marker is scoped
        // to this conversation and agent; a foreign, unknown or
        // expired marker fails with that exact cause. A call with
        // other parameters runs the tool normally (content tools
        // also handle a marker themselves).
        val marker = args.str("marker")?.trim()?.takeIf { it.isNotEmpty() }
        if (marker != null && args.keys.all { it in setOf("action", "marker", "offset") }) {
            val scope = (conversationId ?: currentConversationId())?.let { cid ->
                LongContentScope(cid, currentCallerAgentId() ?: "main",
                    currentRunKey() ?: "main:$turnId")
            }
            return try {
                if (scope == null) throw ToolException(
                    "Marker \"$marker\" cannot be read here: this call has no " +
                        "conversation scope, so the app cannot tell whose held " +
                        "content it is. Re-read the source instead.",
                )
                ToolOutcome(tool.uid, LongContent.continuePageWithScope(
                    scope, marker, args.int("offset") ?: 0,
                ))
            } catch (e: ToolException) {
                val cause = e.message ?: "Unknown marker."
                ToolOutcome(
                    tool.uid,
                    if (tool.uid.startsWith("web.")) {
                        "ok=false effect=refused error=\"" +
                            cause.replace("\\", "\\\\").replace("\"", "'") + "\""
                    } else cause,
                    true,
                )
            }
        }

        // Grouped sets (21/12/2026): an unknown action or a parameter
        // belonging to another action is refused with the specific
        // cause BEFORE any checkpoint — the user is never asked to
        // approve a call that cannot run as given.
        tool.validateArgs?.invoke(args)?.let { cause ->
            return ToolOutcome(tool.uid, tool.errorResult?.invoke(cause) ?: cause, true)
        }

        // Đợt E, quyết định 6 + quyết định 14: "Allowed write subfolder" +
        // AI chỉ ghi file dạng text (theo nội dung, không theo extension) —
        // thực thi ở tầng tool (không phải tầng SAF), chặn ngay trước khi hỏi
        // user để không hỏi về một lần ghi vốn đã bị chặn.
        aiWriteViolation(tool, args, jailScope)?.let { return ToolOutcome(tool.uid, it, true) }

        // Live status (Duy, 22/12/2026): one of this tool's two
        // phrases is chosen now and held for the whole call, approval
        // waiting included, then held across the processing gap
        // until the turn ends (finish() marks it HELD).
        val statusId = activityStatus.begin(
            callId = call.id,
            conversationId = conversationId,
            agentId = currentCallerAgentId(),
            toolName = tool.defaultName,
            turnId = turnId,
        )
        try {
        // Hỏi user trước khi chạy tool ở mode ASK (quyết định Ask).
        // Grouped sets: the action's own mode decides, so a delete
        // action asks even when the set is Auto, and a read action
        // in a write set does not ask by default.
        if (modeFor(tool, args) == ToolMode.ASK) {
            val detail = try {
                // Luồng công việc gắn kèm Job hiện tại: khi bấm Dừng, các vòng lặp của công cụ sẽ thoát sớm.
                // Chroot (12/2026): preview cũng chạy trong jail của sub, để
                // câu preview không lộ tên folder hay nội dung ngoài workspace.
                withContext(Dispatchers.IO + WorkspaceFs.cancelJob.asContextElement(currentCoroutineContext()[Job]) + WorkspaceFs.agentWorkspaceRoot.asContextElement(jailScope)) { tool.preview(env, args) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelFacingText.previewFailed(e.message) + "\n" + args.toString().take(500)
            }
            // Who is asking (25/11/2026): a sub's id comes from CallerScope
            // (the runner sets it around each sub tool call); Main has none.
            // The round is the sub's run, or Main's turn when Main asks.
            val callerId = currentCallerAgentId()
            val agentName = callerId?.let { id ->
                teamProvider().firstOrNull { it.id == id }?.name ?: id
            } ?: "Main"
            val roundId = currentRunKey() ?: "main:$turnId"
            activityStatus.setPhase(statusId, ActiveToolPhase.WAITING_APPROVAL)
            val approval = confirmations.ask(
                ConfirmRequest(displayName, tool.uid, tool.riskFor(args), detail, turnId, agentName = agentName, roundId = roundId),
            )
            activityStatus.setPhase(statusId, ActiveToolPhase.RUNNING)
            // Denied is not an error (audit item 2): "User denied."
            // plus the optional reason, isError=false so the work
            // card never shows FAILED and the error lock ignores it.
            approval.resultText()?.let { deniedText ->
                return ToolOutcome(
                    tool.uid,
                    safetyCap(tool, args, displayName, conversationId, turnId, deniedText),
                    false,
                    classification = approval.classification,
                )
            }
        }

        return try {
            // ConversationScope: cuộc trò chuyện của lần chạy này, để tool
            // ghi những thứ theo từng cuộc trò chuyện (như "Recently played").
            val imageScope = ToolImageScope()
            val runContext =
                Dispatchers.IO + WorkspaceFs.cancelJob.asContextElement(currentCoroutineContext()[Job]) +
                    WorkspaceFs.agentWorkspaceRoot.asContextElement(jailScope) +
                    ToolProgressScope(call.id) + imageScope +
                    if (conversationId != null) ConversationScope(conversationId, turnId) else EmptyCoroutineContext
            val resultText = safetyCap(tool, args, displayName, conversationId, turnId,
                withContext(runContext) { tool.run(env, args) })
            // A browser approval denial/timeout returns its plain
            // outcome text (audit item 2): denied/neutral, never an
            // error, never a success for the error lock.
            val approvalClass = ApprovalText.classificationOf(resultText)
            val isError = approvalClass == null &&
                tool.uid.startsWith("web.") && resultText.startsWith("ok=false")
            val outcome = ToolOutcome(
                tool.uid,
                resultText,
                // Web snapshots report failure as ok=false in the text
                // (12/12/2026): that is a real error, so the error
                // blocker and the work pill must see it as one.
                isError,
                classification = approvalClass
                    ?: if (isError) ToolResultClassification.ERROR
                    else ToolResultClassification.SUCCESS,
                imagePaths = imageScope.imagePaths,
            )
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: ToolException) {
            ToolOutcome(tool.uid, safetyCap(tool, args, displayName, conversationId, turnId,
                e.message ?: "Unknown error."), true)
        } catch (e: Exception) {
            ToolOutcome(tool.uid, safetyCap(tool, args, displayName, conversationId, turnId,
                ModelFacingText.toolError(e.message ?: e.javaClass.simpleName)), true)
        } finally {
            // The call ended: its progress must not linger on the card.
            env.progress.clear(call.id)
        }
        } finally {
            activityStatus.finish(statusId)
        }
    }

    /**
     * Overall safety cap (audit item 4): protects the context from
     * a result no tool paged, but never truncates silently — the
     * overflow is held behind a marker and the footer says exactly
     * how to read on through the same tool. The head of the result
     * is kept verbatim, so ok=false and denial prefixes (audit
     * item 2 classification) survive untouched.
     */
    private suspend fun safetyCap(
        tool: Tool,
        args: JsonObject,
        displayName: String,
        conversationId: String?,
        turnId: String,
        text: String,
    ): String {
        if (text.length <= LongContentPolicy.RESULT_SAFETY_CHARS) return text
        val end = LongContent.sliceEnd(text, 0, LongContentPolicy.PAGE_CHARS)
        val scope = (conversationId ?: currentConversationId())?.let { cid ->
            LongContentScope(cid, currentCallerAgentId() ?: "main",
                currentRunKey() ?: "main:$turnId")
        }
        if (scope == null) {
            return text.substring(0, end) +
                "\n[Partial result: characters 1–$end of ${text.length} shown; " +
                "${text.length - end} not shown. The app could not hold the rest " +
                "because this call has no conversation scope. Re-run with a " +
                "narrower request to see the rest.]"
        }
        val action = args.str("action")?.trim()?.lowercase()
        val continuation = ContinuationCall(
            displayName,
            if (action.isNullOrEmpty()) "" else "\"action\":\"$action\",",
        )
        val entry = LongContent.store.put(
            scope, "result of $displayName", text, continuation = continuation,
        )
        return text.substring(0, end) +
            "\n[Partial result: characters 1–$end of ${text.length} shown; " +
            "${text.length - end} not shown yet. The app holds the full result. " +
            "To read on from character ${end + 1}, " +
            continuation.render(entry.marker, end) + ".]"
    }
}
