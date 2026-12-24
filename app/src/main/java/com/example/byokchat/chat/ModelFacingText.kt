package com.example.byokchat.chat

import com.example.byokchat.media.StartFailure
import com.example.byokchat.tools.UntrustedContent

/**
 * Mọi chuỗi chữ mà app tự viết để gửi cho AI đều nằm ở đây, để màn
 * "Preview request" (Đợt B) hiện đúng thứ app gửi đi.
 *
 * Chỉ gồm chuỗi GỬI CHO AI (chủ yếu là kết quả tool, vì kết quả tool được
 * đưa lại vào lịch sử và gửi kèm ở vòng sau). Các câu lỗi chỉ lưu trong DB
 * hoặc hiện UI — vd "Interrupted…", "The AI returned no content." — KHÔNG
 * nằm ở đây, vì `ContextBuilder` loại các lượt lỗi khỏi request.
 */
object ModelFacingText {
    /** Legacy denial wording (before audit item 2, 23/12/2026): kept only so old history rows are still recognised as a denial, never sent now — new denials are ApprovalText.userDenied. */
    const val DENIED_ACTION = "The user denied this action. Do not try again unless they ask you to."

    /** Kết quả tool khi user bấm Dừng (hoặc gửi lượt mới) giữa lúc tool đang chạy (ChatEngine). Không phải lỗi: model chỉ cần biết là user ngắt, để làm tiếp theo câu mới của user. */
    const val INTERRUPTED = "Interrupted by the user."

    // No truncatedNote any more (audit item 4): partial sends are
    // marked by LongContent with a marker to read the rest.

    /** AI gọi tên công cụ không có, hoặc công cụ đã tắt. */
    fun noSuchTool(name: String): String = "There is no tool named '$name', or it is turned off."

    /** Tool bị tắt ở Settings (mode OFF) nhưng model vẫn gọi (quyết định 8, Đợt E):
     * model được báo rõ là tool đang tắt, để tự nói với user thay vì tưởng là không có tool. */
    fun toolTurnedOff(name: String): String =
        "The tool '$name' is turned off in the app settings, so it cannot run. Tell the user they can turn it on in Settings → Manage tools."

    /** AI chỉ được ghi file dạng text (quyết định 14): file nhị phân không ghi được. */
    fun notTextFile(path: String): String =
        "The AI can only write text files. '$path' is not a text file, so this write was not done."

    /** Đường dẫn ghi nằm ngoài thư mục con cho phép (Đợt E, quyết định 6). */
    fun outsideWriteSubfolder(path: String, subfolder: String): String =
        "The AI can only write inside '$subfolder/' within a playground folder. '$path' is outside that folder, so this write was not done."

    /** AI dùng tên folder không có trong playground: báo kèm danh sách folder hiện có. */
    fun unknownPlaygroundFolder(name: String, folders: List<String>): String =
        "There is no playground folder named '$name'. The playground folders are: ${folders.joinToString(", ")}."

    /** AI thử tạo/sửa thứ gì đó ở cấp gốc ảo (không nằm trong folder nào). */
    fun topLevelChangeDenied(folders: List<String>): String =
        "You cannot create or change items at the top level. Use a path inside one of these folders: ${folders.joinToString(", ")}."

    /** AI thử xóa/đổi tên/di chuyển/copy/zip chính một folder đã chọn. */
    fun playgroundFolderProtected(name: String): String =
        "Folder '$name' is a playground folder and cannot be deleted, renamed or moved. You can change what is inside it."

    /** Sub-agent không có workspace folder mà gọi tool tệp (chroot, 12/2026). */
    fun noWorkspaceFolder(): String =
        "This agent has no workspace folder, so it cannot use file tools. Ask the user to choose a workspace folder for it in Agent settings."

    /**
     * Câu báo cho sub-agent khi thao tác chạm tới chính folder workspace của
     * nó — giống [playgroundFolderProtected]/[writeToPlaygroundFolder] nhưng
     * KHÔNG nêu tên folder (sub không được biết folder đã chọn cho nó).
     */
    fun workspaceFolderProtected(): String =
        "Your workspace folder cannot be deleted, renamed or moved. You can change what is inside it."

    fun writeToWorkspaceFolder(): String =
        "Your workspace is a folder. Write a file inside it instead, e.g. 'file.txt'."

    fun topLevelChangeDeniedWorkspace(): String =
        "You cannot create or change items at the top level of your workspace. Use a path inside your workspace instead."

    /**
     * Viết lại mô tả tool cho sub-agent đã bị nhốt (chroot, 12/2026): đường
     * dẫn của sub là tương đối so với workspace của nó, không bắt đầu bằng
     * tên folder. Chỉ thay các cụm đã biết — cụm nào không khớp thì giữ
     * nguyên, không bao giờ lộ tên folder.
     */
    fun jailToolText(text: String): String {
        var out = text
        val replacements = listOf(
            " Path starting with a playground folder name (e.g. 'folder_01/reports/november.md')." to
                " Paths are relative to your workspace (e.g. 'reports/november.md'). Leave the path empty for your workspace root.",
            "Download one file from one YouTube video — audio, video, or transcript — to a path inside the Playground folders the user granted. The path is relative to the virtual root and its first segment must be a granted folder name, for example \"Nhac/YouTube/\". Missing subfolders are created automatically; paths outside the granted folders are refused." to
                "Download one file from one YouTube video — audio, video, or transcript — to a path inside your workspace. Paths are relative to your workspace (e.g. 'Nhac/YouTube/'). Missing subfolders are created automatically.",
            "Destination in the Playground: a folder (the app names the file) or a full file path. The first segment must be a granted folder name." to
                "Destination in your workspace: a folder (the app names the file) or a full file path, relative to your workspace.",
            "List the files and subfolders inside a playground folder. Leave path empty to list the playground folders." to
                "List the files and subfolders in your workspace. Leave path empty to list your workspace.",
            "Show the folder tree of the AI playground (nested subfolders)." to
                "Show the folder tree of your workspace (nested subfolders).",
            "Extract a .zip file into a folder inside the AI playground (overwrites files with the same name)." to
                "Extract a .zip file into a folder inside your workspace (overwrites files with the same name).",
            "Compress files/folders into a .zip file inside a playground folder." to
                "Compress files/folders into a .zip file inside your workspace.",
            "Destination folder inside a playground folder (e.g. 'folder_01/extracted')." to
                "Destination folder inside your workspace (e.g. 'extracted').",
            "Output zip file path (e.g. 'folder_01/backup.zip')." to
                "Output zip file path (e.g. 'backup.zip').",
            "Music file paths in the playground, e.g. ['Music/song A.mp3', 'Music/song B.mp3']." to
                "Music file paths in your workspace, e.g. ['Music/song A.mp3', 'Music/song B.mp3'].",
            "Play local music files from the AI playground, in order, in the background." to
                "Play local music files from your workspace, in order, in the background.",
            "(default: playground folders)" to "(default: your workspace)",
        )
        for ((from, to) in replacements) out = out.replace(from, to)
        return out
    }

    /** AI thử ghi vào chính một folder đã chọn (không phải file bên trong nó). */
    fun writeToPlaygroundFolder(name: String): String =
        "Folder '$name' is a playground folder. Write a file inside it instead, e.g. '$name/file.txt'."

    /** Tham số gọi tool không phải object JSON. */
    const val ARGS_NOT_OBJECT = "The arguments must be a JSON object."

    /** Tham số gọi tool không phải JSON hợp lệ. */
    fun invalidArgsJson(detail: String?): String =
        "The arguments are not valid JSON: ${detail?.lineSequence()?.firstOrNull()}"

    /** Không dựng được bản xem trước khi hỏi user (mode ASK). */
    fun previewFailed(detail: String?): String = "(Could not build a preview: $detail)"

    /** Tool chạy lỗi. */
    fun toolError(detail: String): String = "Error while running the tool: $detail"

    /** Kết quả tool khi sub đã xong việc nhưng báo cáo của nó ghi vào DB
     *  không được (16/11/2026): model không có báo cáo, trả lời từ lịch
     *  sử thay vì gọi lại sub ngay. */
    fun subResultNotRecorded(toolName: String): String =
        "The sub-agent finished, but its report could not be recorded (the '$toolName' result was not saved), so you do not have it. Answer from the conversation history instead, or call the sub-agent again if you need the report."

    /**
     * C2: the message that carries a tool screenshot to the model,
     * right after the tool result. The 0–1000 scale is the same one
     * a point click uses (C4), so a position read off this image can
     * be pointed at directly, whatever the screen or image size.
     */
    const val SCREENSHOT_FOLLOW_UP =
        "Screenshot of the visible part of the page (the viewport), attached as an image. " +
            "Columns A-O across the top, rows 1-27 down the left. " +
            UntrustedContent.IMAGE_RULE

    /** Note appended model-side when the user attached image(s). */
    const val ATTACHED_IMAGE_NOTE: String =
        "[Attached image(s): " + UntrustedContent.IMAGE_RULE + "]"

    /** C2: an older screenshot whose image was dropped to save space; only the newest is kept. */
    const val SCREENSHOT_COMPACTED =
        "[An earlier page screenshot was removed here to save space. " +
            "Take a new screenshot if you need to see the page again.]"

    /** Kết quả tool cũ trong lịch sử đã rút gọn thành một dòng (thẻ History, Đợt C). */
    fun compactedToolResult(toolName: String, chars: Int, turn: Int): String =
        "[Shortened result: $toolName, $chars characters, turn T$turn. Call the tool again for the full result.]"

    // ---------- Tool local.media.play / youtube.media.play (kế hoạch media player, Đợt 1) ----------
    // Các câu này viết bằng tiếng Việt theo đúng kế hoạch: AI đọc rồi báo
    // lại cho user bằng tiếng Việt (user nói tiếng Việt với AI).
    /** Tool phát nhạc: câu trả về cho AI khi bắt đầu phát batch. */
    fun mediaPlaying(name: String, duration: String, next: List<String>): String =
        "Đang phát: $name ($duration)" + if (next.isEmpty()) "" else ", tiếp theo: ${next.joinToString(", ")}"

    /** Tool phát nhạc: không xin được audio focus (âm thanh đang bận). */
    fun mediaFocusBusy(): String = "Không phát được nhạc lúc này vì âm thanh đang bận."

    /**
     * Tool phát nhạc: không mở được file nhạc — LUÔN kèm lý do cụ thể.
     * Câu này AI đọc trực tiếp, nên phải đủ thông tin để AI quyết định
     * nên gọi lại hay báo lại, và giải thích lại cho user bằng lời dễ
     * hiểu. Không bao giờ trả câu chung chung không có lý do.
     */
    fun mediaPlayFailed(name: String, reason: StartFailure): String =
        "Không phát được file '$name' vì ${mediaFailureReason(reason)}."

    /** Lý do cụ thể khiến một bài không mở/phát được, viết cho AI đọc. */
    fun mediaFailureReason(reason: StartFailure): String = when (reason) {
        StartFailure.PrepareTimeout -> "hết thời gian chờ mở file (20 giây)"
        StartFailure.StoppedDuringPrepare -> "bài bị dừng giữa chừng khi đang mở file"
        is StartFailure.PlayerError -> "trình phát báo lỗi (what=${reason.what}, extra=${reason.extra})"
        is StartFailure.OpenFailed -> {
            val detail = reason.exception.message?.takeIf { it.isNotBlank() }
            "không mở được file (${reason.exception.javaClass.simpleName}${if (detail != null) ": $detail" else ""})"
        }
        StartFailure.Unknown -> "không rõ lý do"
    }

    /** Tool phát nhạc local: không có đường dẫn nào. */
    const val MEDIA_NEED_PATHS = "Cần ít nhất một đường dẫn file nhạc."

    /** Tool phát nhạc local: không tìm thấy file. */
    fun mediaNotFound(path: String): String = "Không tìm thấy file '$path'."

    /** Tool phát nhạc local: đường dẫn là thư mục. */
    fun mediaIsFolder(path: String): String = "'$path' là thư mục, không phải file nhạc."
}
