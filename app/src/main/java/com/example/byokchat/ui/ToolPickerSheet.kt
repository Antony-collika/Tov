package com.example.byokchat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Nhóm hiển thị trong sheet chọn tool — nhãn và thứ tự chip/nhóm, theo
 * mockup đã duyệt. Khác với [ToolGroup] trong registry (nhóm kỹ thuật):
 * đây là cách gom tool cho người dùng nhìn (Web, YouTube, File, Media,
 * Agent, Dữ liệu, Hàng ngày).
 */
enum class ToolDisplayGroup(val label: String) {
    WEB("Web"),
    YOUTUBE("YouTube"),
    FILE("File"),
    MEDIA("Media"),
    AGENT("Agent"),
    DATA("Dữ liệu"),
    DAILY("Hàng ngày"),
}

/**
 * Nhãn hiển thị của một tool trong sheet chọn tool — CHỈ để hiện chữ.
 * UID và Name của tool không đổi (chúng dùng cho tool call của AI).
 */
data class ToolDisplayInfo(
    val group: ToolDisplayGroup,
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
    // Web
    "web.search" to ToolDisplayInfo(ToolDisplayGroup.WEB, "search the web", "Tìm kiếm trên web"),
    "web.fetch" to ToolDisplayInfo(ToolDisplayGroup.WEB, "read a web page", "Đọc nội dung một trang web"),
    "weather_forecast" to ToolDisplayInfo(ToolDisplayGroup.WEB, "check weather forecast", "Xem thời tiết và dự báo"),
    // YouTube
    "youtube_search" to ToolDisplayInfo(ToolDisplayGroup.YOUTUBE, "search YouTube videos", "Tìm video trên YouTube"),
    "youtube_comments" to ToolDisplayInfo(ToolDisplayGroup.YOUTUBE, "read video comments", "Đọc bình luận của một video"),
    "youtube_download" to ToolDisplayInfo(ToolDisplayGroup.YOUTUBE, "download from YouTube", "Tải audio, video hoặc phụ đề"),
    "youtube.media.play" to ToolDisplayInfo(ToolDisplayGroup.YOUTUBE, "stream video audio", "Phát audio trực tuyến, không tải"),
    // File
    "fs.list" to ToolDisplayInfo(ToolDisplayGroup.FILE, "list file/folder", "Liệt kê file trong thư mục"),
    "fs.tree" to ToolDisplayInfo(ToolDisplayGroup.FILE, "show folder tree", "Xem cây thư mục"),
    "fs.info" to ToolDisplayInfo(ToolDisplayGroup.FILE, "show file information", "Xem thông tin file, thư mục"),
    "fs.mkdir" to ToolDisplayInfo(ToolDisplayGroup.FILE, "create a folder", "Tạo thư mục mới"),
    "fs.copy" to ToolDisplayInfo(ToolDisplayGroup.FILE, "copy file or folder", "Sao chép file hoặc thư mục"),
    "fs.move" to ToolDisplayInfo(ToolDisplayGroup.FILE, "move or rename file", "Di chuyển / đổi tên file"),
    "fs.rename" to ToolDisplayInfo(ToolDisplayGroup.FILE, "rename file or folder", "Đổi tên file hoặc thư mục"),
    "fs.delete" to ToolDisplayInfo(ToolDisplayGroup.FILE, "delete file or folder", "Xoá file hoặc thư mục"),
    "fs.find" to ToolDisplayInfo(ToolDisplayGroup.FILE, "search files by name", "Tìm file theo tên"),
    "fs.grep" to ToolDisplayInfo(ToolDisplayGroup.FILE, "search inside text files", "Tìm nội dung trong file văn bản"),
    "fs.zip" to ToolDisplayInfo(ToolDisplayGroup.FILE, "compress into zip", "Nén file thành file zip"),
    "fs.unzip" to ToolDisplayInfo(ToolDisplayGroup.FILE, "extract zip archive", "Giải nén file zip"),
    "txt.read" to ToolDisplayInfo(ToolDisplayGroup.FILE, "read file content", "Đọc nội dung file"),
    "txt.read_many" to ToolDisplayInfo(ToolDisplayGroup.FILE, "read several files", "Đọc nhiều file cùng lúc"),
    "txt.create" to ToolDisplayInfo(ToolDisplayGroup.FILE, "create new text file", "Tạo file văn bản mới"),
    "txt.write" to ToolDisplayInfo(ToolDisplayGroup.FILE, "write or create file", "Ghi / tạo file mới"),
    "txt.append" to ToolDisplayInfo(ToolDisplayGroup.FILE, "append to file", "Thêm nội dung vào cuối file"),
    "txt.insert_lines" to ToolDisplayInfo(ToolDisplayGroup.FILE, "insert lines into file", "Chèn dòng vào file"),
    "txt.delete_lines" to ToolDisplayInfo(ToolDisplayGroup.FILE, "delete lines from file", "Xoá một đoạn dòng trong file"),
    "txt.replace" to ToolDisplayInfo(ToolDisplayGroup.FILE, "replace text in file", "Thay một đoạn chữ trong file"),
    "txt.replace_many" to ToolDisplayInfo(ToolDisplayGroup.FILE, "find and replace many", "Tìm và thay hàng loạt trong nhiều file"),
    "txt.diff" to ToolDisplayInfo(ToolDisplayGroup.FILE, "compare two text files", "So sánh hai file văn bản"),
    "txt.count" to ToolDisplayInfo(ToolDisplayGroup.FILE, "count words in file", "Đếm chữ, dòng, ký tự trong file"),
    // Media
    "local.media.play" to ToolDisplayInfo(ToolDisplayGroup.MEDIA, "find and play music", "Tìm và phát nhạc trong thư mục"),
    // Agent
    "sub.delegate" to ToolDisplayInfo(ToolDisplayGroup.AGENT, "delegate work to sub-agent", "Giao việc cho agent con"),
    "sub.stop" to ToolDisplayInfo(ToolDisplayGroup.AGENT, "stop working sub-agent", "Dừng agent con đang làm việc"),
    "sub.recall" to ToolDisplayInfo(ToolDisplayGroup.AGENT, "review sub-agent work", "Xem lại một lượt làm việc của agent con"),
    "sub.recruit" to ToolDisplayInfo(ToolDisplayGroup.AGENT, "recruit a new teammate", "Tạo thêm agent con mới"),
    "sub.wake" to ToolDisplayInfo(ToolDisplayGroup.AGENT, "message a working sub-agent", "Nhắn thêm cho agent con đang làm"),
    // Dữ liệu
    "csv.read" to ToolDisplayInfo(ToolDisplayGroup.DATA, "read csv file", "Đọc file CSV dạng bảng"),
    "csv.filter" to ToolDisplayInfo(ToolDisplayGroup.DATA, "filter csv rows", "Lọc dòng trong file CSV"),
    "csv.sort" to ToolDisplayInfo(ToolDisplayGroup.DATA, "sort csv rows", "Sắp xếp dòng trong file CSV"),
    "csv.stats" to ToolDisplayInfo(ToolDisplayGroup.DATA, "summarize csv columns", "Thống kê các cột trong file CSV"),
    "csv.append_row" to ToolDisplayInfo(ToolDisplayGroup.DATA, "add row to csv", "Thêm một dòng vào file CSV"),
    "csv.update_cell" to ToolDisplayInfo(ToolDisplayGroup.DATA, "edit cell in csv", "Sửa một ô trong file CSV"),
    "json.validate" to ToolDisplayInfo(ToolDisplayGroup.DATA, "check json is valid", "Kiểm tra file JSON hợp lệ"),
    "json.format" to ToolDisplayInfo(ToolDisplayGroup.DATA, "format json file", "Căn lề lại file JSON"),
    "json.get" to ToolDisplayInfo(ToolDisplayGroup.DATA, "get value from json", "Lấy giá trị trong file JSON"),
    "json.set" to ToolDisplayInfo(ToolDisplayGroup.DATA, "set value in json", "Đặt giá trị trong file JSON"),
    "convert.csv_to_json" to ToolDisplayInfo(ToolDisplayGroup.DATA, "convert csv to json", "Đổi file CSV sang JSON"),
    "convert.json_to_csv" to ToolDisplayInfo(ToolDisplayGroup.DATA, "convert json to csv", "Đổi file JSON sang CSV"),
    "convert.md_to_html" to ToolDisplayInfo(ToolDisplayGroup.DATA, "convert markdown to html", "Đổi file Markdown sang trang HTML"),
    // Hàng ngày
    "calc.eval" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "evaluate math expression", "Tính biểu thức toán học"),
    "time.now" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "show current time", "Xem ngày giờ hiện tại"),
    "time.diff" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "compare two dates", "Tính khoảng cách hai thời điểm"),
    "note.save" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "save a note", "Lưu một ghi chú dài hạn"),
    "note.list" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "list saved notes", "Liệt kê các ghi chú đã lưu"),
    "note.get" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "read a note", "Đọc một ghi chú"),
    "note.update" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "edit a note", "Sửa tiêu đề, nội dung ghi chú"),
    "note.delete" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "delete a note", "Xoá một ghi chú"),
    "todo.add" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "add a to-do", "Thêm một việc cần làm"),
    "todo.list" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "show to-do list", "Xem danh sách việc cần làm"),
    "todo.complete" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "mark to-do done", "Đánh dấu việc đã xong"),
    "todo.delete" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "delete a to-do", "Xoá một việc cần làm"),
    "alarm.set" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "schedule a reminder task", "Đặt lịch nhắc / việc lặp lại"),
    "calendar.create" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "create calendar event", "Tạo sự kiện trong lịch điện thoại"),
    "clipboard.write" to ToolDisplayInfo(ToolDisplayGroup.DAILY, "copy text to clipboard", "Sao chép chữ vào clipboard"),
)

/** Nhãn hiển thị của một tool: theo bảng riêng; tool mới chưa có trong bảng thì suy ra từ UID rồi tới nhóm kỹ thuật. */
internal fun displayInfoFor(tool: Tool): ToolDisplayInfo =
    TOOL_DISPLAY[tool.uid] ?: ToolDisplayInfo(
        group = fallbackDisplayGroup(tool),
        label = tool.defaultName.replace('_', ' '),
        description = shortDescription(tool.defaultDescription),
    )

internal fun displayGroupFor(tool: Tool): ToolDisplayGroup = displayInfoFor(tool).group

private fun fallbackDisplayGroup(tool: Tool): ToolDisplayGroup = when {
    tool.uid.startsWith("youtube") -> ToolDisplayGroup.YOUTUBE
    tool.uid.startsWith("web.") -> ToolDisplayGroup.WEB
    tool.uid == "weather_forecast" -> ToolDisplayGroup.WEB
    tool.uid.startsWith("fs.") || tool.uid.startsWith("txt.") -> ToolDisplayGroup.FILE
    tool.uid.startsWith("csv.") || tool.uid.startsWith("json.") || tool.uid.startsWith("convert.") -> ToolDisplayGroup.DATA
    tool.uid.startsWith("sub.") -> ToolDisplayGroup.AGENT
    tool.uid.startsWith("local.media") || tool.uid.startsWith("media.") -> ToolDisplayGroup.MEDIA
    else -> when (tool.group) {
        ToolGroup.FILES, ToolGroup.TEXT -> ToolDisplayGroup.FILE
        ToolGroup.DAILY -> ToolDisplayGroup.DAILY
        ToolGroup.MEDIA -> ToolDisplayGroup.MEDIA
        ToolGroup.AGENTS -> ToolDisplayGroup.AGENT
    }
}

/** Gom tool theo nhóm hiển thị, giữ thứ tự nhóm và thứ tự registry trong nhóm. */
internal fun groupTools(tools: List<Tool>): List<Pair<ToolDisplayGroup, List<Tool>>> =
    ToolDisplayGroup.entries.mapNotNull { group ->
        val inGroup = tools.filter { displayGroupFor(it) == group }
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
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolPickerSheet(
    tools: List<Tool>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        ToolPickerBody(tools, selected, onSelectionChange, onDismiss)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolPickerBody(
    tools: List<Tool>,
    selected: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    // Chip lọc: null = "Tất cả". selectedOnly = chip "Đã chọn".
    var groupFilter by remember { mutableStateOf<ToolDisplayGroup?>(null) }
    var selectedOnly by remember { mutableStateOf(false) }
    val q = query.trim()
    val toolUids = tools.map { it.uid }
    val selectedHere = selected.intersect(toolUids.toSet())
    val grouped = groupTools(tools)
    // Nhóm còn hiện sau khi lọc theo chip + tìm kiếm (nhóm rỗng thì ẩn hẳn).
    val visibleGroups: List<Triple<ToolDisplayGroup, List<Tool>, List<Tool>>> = grouped.mapNotNull { (group, groupTools) ->
        if (groupFilter != null && groupFilter != group) return@mapNotNull null
        val visible = groupTools.filter { tool ->
            (!selectedOnly || tool.uid in selected) && toolMatchesQuery(tool, q)
        }
        if (visible.isEmpty()) null else Triple(group, groupTools, visible)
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
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            // Dòng chọn tất cả thật sự: chỉ hiện ở chip "Tất cả", bấm là
            // chọn/bỏ chọn mọi tool ở mọi nhóm (kể cả tool đang bị ẩn).
            if (!selectedOnly && groupFilter == null) {
                item(key = "all-tools") {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectionChange(toggleAll(selected, toolUids)) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Tất cả tool ${selectedHere.size}/${tools.size}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        TriStateCheckbox(
                            state = toToggleableState(selectionState(tools.size, selectedHere.size)),
                            onClick = null,
                        )
                    }
                }
            }
            visibleGroups.forEach { (group, groupTools, visible) ->
                val groupUids = groupTools.map { it.uid }
                val selectedInGroup = groupUids.count { it in selected }
                item(key = "h:${group.name}") {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectionChange(toggleGroup(selected, groupUids)) }
                            .padding(top = 8.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${group.label.uppercase()} $selectedInGroup/${groupTools.size}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TriStateCheckbox(
                            state = toToggleableState(selectionState(groupTools.size, selectedInGroup)),
                            onClick = null,
                        )
                    }
                }
                items(visible, key = { tool -> "tool:${tool.uid}" }) { tool ->
                    val info = displayInfoFor(tool)
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { onSelectionChange(toggleOne(selected, tool.uid)) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                info.label,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                info.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Checkbox(checked = tool.uid in selected, onCheckedChange = null)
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
