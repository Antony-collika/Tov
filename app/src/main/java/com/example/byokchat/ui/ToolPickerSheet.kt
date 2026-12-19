package com.example.byokchat.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import com.example.byokchat.chat.SubAgentRunner
import com.example.byokchat.tools.AskUserTools
import com.example.byokchat.tools.SubAgentTools
import com.example.byokchat.tools.Tool
import com.example.byokchat.tools.ToolGroup
import com.example.byokchat.ui.theme.TovShapes
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Nhãn hiển thị của một tool trong sheet chọn tool — CHỈ để hiện chữ.
 * UID và Name của tool không đổi (chúng dùng cho tool call của AI).
 * Nhóm lấy từ registry ([Tool.group]), không gán tay ở đây.
 */
data class ToolDisplayInfo(
    /** Cụm động từ 3–4 từ, thân thiện với người dùng (vd "list file/folder"). */
    val label: String,
    /** Mô tả ngắn bằng tiếng Việt, hiện bên dưới tên hiển thị. */
    val description: String,
)

/**
 * Bảng nhãn hiển thị riêng cho bottom sheet, key theo UID (UID không đổi).
 * Tool nào chưa có trong bảng thì [displayInfoFor] tự suy ra từ tên và UID.
 */
private val TOOL_DISPLAY: Map<String, ToolDisplayInfo> = mapOf(
    // Files & folders
    "fs.list" to ToolDisplayInfo("list file/folder", "Liệt kê file trong thư mục"),
    "fs.tree" to ToolDisplayInfo("show folder tree", "Xem cây thư mục"),
    "fs.info" to ToolDisplayInfo("show file information", "Xem thông tin file, thư mục"),
    "fs.mkdir" to ToolDisplayInfo("create a folder", "Tạo thư mục mới"),
    "fs.copy" to ToolDisplayInfo("copy file or folder", "Sao chép file hoặc thư mục"),
    "fs.move" to ToolDisplayInfo("move or rename file", "Di chuyển / đổi tên file"),
    "fs.rename" to ToolDisplayInfo("rename file or folder", "Đổi tên file hoặc thư mục"),
    "fs.delete" to ToolDisplayInfo("delete file or folder", "Xoá file hoặc thư mục"),
    "fs.find" to ToolDisplayInfo("search files by name", "Tìm file theo tên"),
    "fs.grep" to ToolDisplayInfo("search inside text files", "Tìm nội dung trong file văn bản"),
    "fs.zip" to ToolDisplayInfo("compress into zip", "Nén file thành file zip"),
    "fs.unzip" to ToolDisplayInfo("extract zip archive", "Giải nén file zip"),
    // Text files
    "txt.read" to ToolDisplayInfo("read file content", "Đọc nội dung file"),
    "txt.read_many" to ToolDisplayInfo("read several files", "Đọc nhiều file cùng lúc"),
    "txt.create" to ToolDisplayInfo("create new text file", "Tạo file văn bản mới"),
    "txt.write" to ToolDisplayInfo("write or create file", "Ghi / tạo file mới"),
    "txt.append" to ToolDisplayInfo("append to file", "Thêm nội dung vào cuối file"),
    "txt.insert_lines" to ToolDisplayInfo("insert lines into file", "Chèn dòng vào file"),
    "txt.delete_lines" to ToolDisplayInfo("delete lines from file", "Xoá một đoạn dòng trong file"),
    "txt.replace" to ToolDisplayInfo("replace text in file", "Thay một đoạn chữ trong file"),
    "txt.replace_many" to ToolDisplayInfo("find and replace many", "Tìm và thay hàng loạt trong nhiều file"),
    "txt.diff" to ToolDisplayInfo("compare two text files", "So sánh hai file văn bản"),
    "txt.count" to ToolDisplayInfo("count words in file", "Đếm chữ, dòng, ký tự trong file"),
    // Data processing
    "csv.read" to ToolDisplayInfo("read csv file", "Đọc file CSV dạng bảng"),
    "csv.filter" to ToolDisplayInfo("filter csv rows", "Lọc dòng trong file CSV"),
    "csv.sort" to ToolDisplayInfo("sort csv rows", "Sắp xếp dòng trong file CSV"),
    "csv.stats" to ToolDisplayInfo("summarize csv columns", "Thống kê các cột trong file CSV"),
    "csv.append_row" to ToolDisplayInfo("add row to csv", "Thêm một dòng vào file CSV"),
    "csv.update_cell" to ToolDisplayInfo("edit cell in csv", "Sửa một ô trong file CSV"),
    "json.validate" to ToolDisplayInfo("check json is valid", "Kiểm tra file JSON hợp lệ"),
    "json.format" to ToolDisplayInfo("format json file", "Căn lề lại file JSON"),
    "json.get" to ToolDisplayInfo("get value from json", "Lấy giá trị trong file JSON"),
    "json.set" to ToolDisplayInfo("set value in json", "Đặt giá trị trong file JSON"),
    "convert.csv_to_json" to ToolDisplayInfo("convert csv to json", "Đổi file CSV sang JSON"),
    "convert.json_to_csv" to ToolDisplayInfo("convert json to csv", "Đổi file JSON sang CSV"),
    "convert.md_to_html" to ToolDisplayInfo("convert markdown to html", "Đổi file Markdown sang trang HTML"),
    "js.run" to ToolDisplayInfo("run JS code", "Run JavaScript code to analyze data"),
    // Daily tools
    "web.search" to ToolDisplayInfo("search the web", "Tìm kiếm trên web"),
    "web.fetch" to ToolDisplayInfo("read a web page", "Đọc nội dung một trang web"),
    "weather_forecast" to ToolDisplayInfo("check weather forecast", "Xem thời tiết và dự báo"),
    "calc.eval" to ToolDisplayInfo("evaluate math expression", "Tính biểu thức toán học"),
    "time.now" to ToolDisplayInfo("show current time", "Xem ngày giờ hiện tại"),
    "time.diff" to ToolDisplayInfo("compare two dates", "Tính khoảng cách hai thời điểm"),
    "note.save" to ToolDisplayInfo("save a note", "Lưu một ghi chú dài hạn"),
    "note.list" to ToolDisplayInfo("list saved notes", "Liệt kê các ghi chú đã lưu"),
    "note.get" to ToolDisplayInfo("read a note", "Đọc một ghi chú"),
    "note.update" to ToolDisplayInfo("edit a note", "Sửa tiêu đề, nội dung ghi chú"),
    "note.delete" to ToolDisplayInfo("delete a note", "Xoá một ghi chú"),
    "todo.add" to ToolDisplayInfo("add a to-do", "Thêm một việc cần làm"),
    "todo.list" to ToolDisplayInfo("show to-do list", "Xem danh sách việc cần làm"),
    "todo.complete" to ToolDisplayInfo("mark to-do done", "Đánh dấu việc đã xong"),
    "todo.delete" to ToolDisplayInfo("delete a to-do", "Xoá một việc cần làm"),
    "alarm.set" to ToolDisplayInfo("schedule a reminder task", "Đặt lịch nhắc / việc lặp lại"),
    "calendar.create" to ToolDisplayInfo("create calendar event", "Tạo sự kiện trong lịch điện thoại"),
    "clipboard.write" to ToolDisplayInfo("copy text to clipboard", "Sao chép chữ vào clipboard"),
    // Media
    "youtube_search" to ToolDisplayInfo("search YouTube videos", "Tìm video trên YouTube"),
    "youtube_comments" to ToolDisplayInfo("read video comments", "Đọc bình luận của một video"),
    "youtube_download" to ToolDisplayInfo("download from YouTube", "Tải audio, video hoặc phụ đề"),
    "youtube.media.play" to ToolDisplayInfo("stream video audio", "Phát audio trực tuyến, không tải"),
    "local.media.play" to ToolDisplayInfo("play local media", "Tìm và phát nhạc trong thư mục"),
    // Agents — nhãn ngắn (06/12/2026, đợt wake/tools): một dòng có giới
    // hạn diện tích, bỏ từ thừa; hậu tố main only / sub-only cố định ở
    // cả hai sheet, trạng thái khóa khác nhau theo ngữ cảnh. Chỉ tiếng
    // Anh cho chữ mới; mô tả tiếng Việt sẵn có giữ nguyên, chờ đợt làm
    // lại ngôn ngữ sau.
    "sub.delegate" to ToolDisplayInfo("Delegate to agent", "Giao việc cho agent con"),
    "sub.stop" to ToolDisplayInfo("Stop working agent (main only)", "Dừng agent con đang làm việc"),
    "sub.recall" to ToolDisplayInfo("Review agent work", "Xem lại một lượt làm việc của agent con"),
    "sub.recruit" to ToolDisplayInfo("Recruit teammates", "Tạo thêm agent con mới"),
    "sub.wake" to ToolDisplayInfo("Wake inactive agent (sub-only)", "Wake Main or agent with message"),
    "sub.send" to ToolDisplayInfo("Send message (sub-only)", "Send a message to the user or to Main."),
    "ask.user" to ToolDisplayInfo("Ask the user (main only)", "Ask the user a question with options."),
    // Web — saved user scripts (16/12/2026). English labels, like the
    // other new entries; the rest of the web group still falls back to
    // its underscored name.
    "web.create_script" to ToolDisplayInfo("create saved script", "Save a script after your approval"),
    "web.run_script" to ToolDisplayInfo("run saved script", "Run a script you approved"),
    "web.zoom" to ToolDisplayInfo("zoom into cell", "Zoom into one screenshot cell"),
    "web.drag" to ToolDisplayInfo("drag between cells", "Drag from one cell to another"),
    "web.swipe" to ToolDisplayInfo("swipe from cell", "Swipe from one cell in a direction"),
)

/** Nhãn hiển thị của một tool: theo bảng riêng; tool mới chưa có trong bảng thì suy ra từ UID/name. Nhóm luôn lấy từ registry ([Tool.group]). */
internal fun displayInfoFor(tool: Tool): ToolDisplayInfo =
    TOOL_DISPLAY[tool.uid] ?: ToolDisplayInfo(
        label = tool.defaultName.replace('_', ' '),
        description = shortDescription(tool.defaultDescription),
    )

/** Gom tool theo nhóm trong registry ([ToolGroup]), giữ thứ tự nhóm và thứ tự registry trong nhóm. */
internal fun groupTools(tools: List<Tool>): List<Pair<ToolGroup, List<Tool>>> =
    ToolGroup.entries.mapNotNull { group ->
        val inGroup = tools.filter { it.group == group }
        if (inGroup.isEmpty()) null else group to inGroup
    }

internal enum class SelectionState { NONE, SOME, ALL }

internal fun selectionState(total: Int, selectedCount: Int): SelectionState = when {
    selectedCount <= 0 -> SelectionState.NONE
    selectedCount >= total -> SelectionState.ALL
    else -> SelectionState.SOME
}

private fun toToggleableState(state: SelectionState): ToggleableState = when (state) {
    SelectionState.NONE -> ToggleableState.Off
    SelectionState.SOME -> ToggleableState.Indeterminate
    SelectionState.ALL -> ToggleableState.On
}

internal fun toggleOne(selected: Set<String>, uid: String): Set<String> =
    if (uid in selected) selected - uid else selected + uid

/** Bật/tắt cả nhóm: chưa chọn hết thì chọn hết, đã chọn hết thì bỏ hết. Tool ngoài nhóm không động vào. */
internal fun toggleGroup(selected: Set<String>, groupUids: List<String>): Set<String> =
    if (groupUids.all { it in selected }) selected - groupUids.toSet() else selected + groupUids

internal fun toggleAll(selected: Set<String>, allUids: List<String>): Set<String> =
    if (allUids.all { it in selected }) selected - allUids.toSet() else selected + allUids

/** Tìm kiếm khớp nhãn hiển thị và mô tả tiếng Việt (không khớp UID/Name kỹ thuật). */
internal fun toolMatchesQuery(tool: Tool, query: String): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val info = displayInfoFor(tool)
    return info.label.contains(q, ignoreCase = true) || info.description.contains(q, ignoreCase = true)
}

/** Dòng tóm tắt lựa chọn ở màn cài đặt ("No tools selected" / "1 tool: …" / "N tools: …"). */
internal fun toolSelectionSummary(selected: Set<String>, namesByUid: Map<String, String>): String {
    if (selected.isEmpty()) return "No tools selected"
    val names = selected.map { namesByUid[it] ?: it }
    return if (names.size == 1) "1 tool: ${names[0]}" else "${names.size} tools: ${names.joinToString(", ")}"
}

/**
 * Bottom sheet chọn tool, bắt chước y hệt sheet chọn model ([ModelPickerSheet]):
 * ModalBottomSheet 2 điểm neo, không code nested-scroll tự viết, nhóm là
 * nhãn tĩnh (không gập/mở). Lựa chọn lưu ngay qua [onSelectionChange] như
 * cơ chế cũ; nút "Xong" chỉ đóng sheet.
 *
 * Khóa cứng (06/12/2026, đợt wake/tools): [isMain] cho biết sheet này của
 * Main (thẻ Tools trong RCP) hay của một sub-agent — tool của vai còn lại
 * hiện ra nhưng khóa xám không tích được (chỉ xám untick, không xám tick:
 * không agent nào bị bắt phải chọn tool). Tool bị khóa thật sự không nằm
 * trong tập chọn: mọi hiển thị và mọi thao tác đều tính trên tập đã trừ
 * khóa, nên khóa là thật trong code chứ không chỉ xám trên giao diện.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolPickerSheet(
    tools: List<Tool>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    /** True = sheet của Main (thẻ Tools trong RCP), false = sheet của một sub-agent. */
    isMain: Boolean,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        ToolPickerBody(tools, selected, onSelectionChange, onDismiss, isMain)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolPickerBody(
    tools: List<Tool>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    isMain: Boolean,
) {
    var query by remember { mutableStateOf("") }
    // Chip lọc: null = "Tất cả". selectedOnly = chip "Đã chọn".
    var groupFilter by remember { mutableStateOf<ToolGroup?>(null) }
    var selectedOnly by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val q = query.trim()
    // Tool khóa xám không tích được theo vai: Main không cầm wake_agent
    // và send_message (sub-only); sub không cầm stop_subagent và ask_user
    // (main-only). Hàng khóa không tính vào n/m của nhóm và không tính
    // vào "Đã chọn" — chỉ tool chọn được mới được đếm.
    val lockedOffUids: Set<String> = if (isMain) {
        setOf(SubAgentTools.WAKE_TOOL_UID, SubAgentRunner.SEND_TOOL_UID)
    } else {
        setOf(SubAgentTools.STOP_TOOL_UID, AskUserTools.ASK_USER_TOOL_UID)
    }
    val toolUids = tools.map { it.uid }
    val toggleableUids = toolUids - lockedOffUids
    val effectiveSelected = selected - lockedOffUids
    val selectedHere = effectiveSelected.intersect(toolUids.toSet())
    val grouped = groupTools(tools)
    // Nhóm còn hiện sau khi lọc theo chip + tìm kiếm (nhóm rỗng thì ẩn hẳn).
    val visibleGroups: List<Triple<ToolGroup, List<Tool>, List<Tool>>> = grouped.mapNotNull { (group, groupTools) ->
        if (groupFilter != null && groupFilter != group) return@mapNotNull null
        val visible = groupTools.filter { tool ->
            (!selectedOnly || tool.uid in effectiveSelected) && toolMatchesQuery(tool, q)
        }
        val keep = visible.isNotEmpty()
        if (!keep) null else Triple(group, groupTools, visible)
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Chọn tool", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.background(MaterialTheme.colorScheme.secondaryContainer, TovShapes.small)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text("Đã chọn ${selectedHere.size}", style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) {
                Text("Xong", fontWeight = FontWeight.Bold)
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Tìm tool...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !selectedOnly && groupFilter == null,
                onClick = { selectedOnly = false; groupFilter = null },
                label = { Text("Tất cả") },
            )
            FilterChip(
                selected = selectedOnly,
                onClick = { selectedOnly = true; groupFilter = null },
                label = { Text("Đã chọn") },
            )
            grouped.forEach { (group, _) ->
                FilterChip(
                    selected = !selectedOnly && groupFilter == group,
                    onClick = { selectedOnly = false; groupFilter = group },
                    label = { Text(group.label) },
                )
            }
        }
        // Chiều cao cố định 420.dp như sheet chọn model (danh sách của nó
        // lúc nào cũng chạm mốc này nên cao thực tế luôn là 420.dp);
        // danh sách ngắn thì chừa khoảng trắng bên dưới, chiều cao sheet
        // không đổi khi đổi chip lọc.
        LazyColumn(Modifier.height(420.dp)) {
            // Dòng chọn tất cả thật sự: chỉ hiện ở chip "Tất cả", bấm là
            // chọn/bỏ chọn mọi tool chọn được ở mọi nhóm (kể cả tool đang
            // bị ẩn). Tool khóa không bao giờ vào tập chọn.
            if (!selectedOnly && groupFilter == null) {
                item(key = "all-tools") {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectionChange(toggleAll(effectiveSelected, toggleableUids)) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Tất cả tool ${selectedHere.size}/${toggleableUids.size}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        TriStateCheckbox(
                            state = toToggleableState(selectionState(toggleableUids.size, selectedHere.size)),
                            onClick = null,
                        )
                    }
                }
            }
            visibleGroups.forEach { (group, groupTools, visible) ->
                val groupUids = groupTools.map { it.uid }
                val toggleableGroupUids = groupUids - lockedOffUids
                val selectedInGroup = toggleableGroupUids.count { it in effectiveSelected }
                item(key = "h:${group.name}") {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectionChange(toggleGroup(effectiveSelected, toggleableGroupUids)) }
                            .padding(top = 8.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${group.label.uppercase()} $selectedInGroup/${toggleableGroupUids.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TriStateCheckbox(
                            state = toToggleableState(selectionState(toggleableGroupUids.size, selectedInGroup)),
                            onClick = null,
                        )
                    }
                }
                items(visible, key = { tool -> "tool:${tool.uid}" }) { tool ->
                    val info = displayInfoFor(tool)
                    val locked = tool.uid in lockedOffUids
                    // Hàng khóa (06/12/2026): không còn checkbox trống bấm
                    // không được (trông như app lỗi) — thay bằng icon ổ
                    // khóa + chữ mờ theo màu disabled của theme, bấm vào
                    // hiện lý do khóa. Hậu tố "(sub-only)"/"(main only)"
                    // trong nhãn giữ nguyên.
                    val lockedColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable {
                                if (locked) {
                                    Toast.makeText(
                                        context,
                                        if (isMain) "Only sub-agents can use this tool"
                                        else "Only Main can use this tool",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    onSelectionChange(toggleOne(effectiveSelected, tool.uid))
                                }
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                info.label,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = if (locked) lockedColor else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                info.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (locked) lockedColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (locked) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = "Locked",
                                tint = lockedColor,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            Checkbox(checked = tool.uid in effectiveSelected, onCheckedChange = null)
                        }
                    }
                }
            }
            if (visibleGroups.isEmpty()) {
                item(key = "empty") {
                    Text(
                        if (selectedOnly) "Chưa chọn tool nào." else "Không tìm thấy tool nào.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}
