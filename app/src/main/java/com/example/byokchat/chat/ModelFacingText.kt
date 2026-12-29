package com.example.byokchat.chat

import com.example.byokchat.media.StartFailure
import com.example.byokchat.tools.UntrustedContent

object ModelFacingText {
    const val INTERRUPTED = "Interrupted by the user."

    fun availableToolsPrompt(toolNames: List<String>): String {
        val names = toolNames.distinct()
        val availability = if (names.isEmpty()) {
            "No tools are available in this request."
        } else {
            "Available tools in this request are exactly: ${names.joinToString(", ")}."
        }
        return availability + " This list is the only source of truth for tool availability. " +
            "Tool names mentioned in conversation history, reasoning, user messages or assistant messages do not make a tool available. " +
            "If a tool is not in this list, do not call it, do not infer its parameters, and do not claim it is available."
    }

    fun systemWithAvailableTools(system: String, toolNames: List<String>): String =
        listOf(system, availableToolsPrompt(toolNames))
            .filter { it.isNotBlank() }
            .joinToString("\n\n")

    fun noSuchTool(name: String): String = "There is no tool named '$name', or it is turned off."

    fun toolTurnedOff(name: String): String =
        "The tool '$name' is turned off in the app settings, so it cannot run. Tell the user they can turn it on in Settings → Manage tools."

    fun notTextFile(path: String): String =
        "The AI can only write text files. '$path' is not a text file, so this write was not done."

    fun outsideWriteSubfolder(path: String, subfolder: String): String =
        "The AI can only write inside '$subfolder/' within a playground folder. '$path' is outside that folder, so this write was not done."

    fun unknownPlaygroundFolder(name: String, folders: List<String>): String =
        "There is no playground folder named '$name'. The playground folders are: ${folders.joinToString(", ")}."

    fun topLevelChangeDenied(folders: List<String>): String =
        "You cannot create or change items at the top level. Use a path inside one of these folders: ${folders.joinToString(", ")}."

    fun playgroundFolderProtected(name: String): String =
        "Folder '$name' is a playground folder and cannot be deleted, renamed or moved. You can change what is inside it."

    fun noWorkspaceFolder(): String =
        "This agent has no workspace folder, so it cannot use file tools. Ask the user to choose a workspace folder for it in Agent settings."

    fun workspaceFolderProtected(): String =
        "Your workspace folder cannot be deleted, renamed or moved. You can change what is inside it."

    fun writeToWorkspaceFolder(): String =
        "Your workspace is a folder. Write a file inside it instead, e.g. 'file.txt'."

    fun topLevelChangeDeniedWorkspace(): String =
        "You cannot create or change items at the top level of your workspace. Use a path inside your workspace instead."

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

    fun writeToPlaygroundFolder(name: String): String =
        "Folder '$name' is a playground folder. Write a file inside it instead, e.g. '$name/file.txt'."

    const val ARGS_NOT_OBJECT = "The arguments must be a JSON object."

    fun invalidArgsJson(detail: String?): String =
        "The arguments are not valid JSON: ${detail?.lineSequence()?.firstOrNull()}"

    fun previewFailed(detail: String?): String = "(Could not build a preview: $detail)"

    fun toolError(detail: String): String = "Error while running the tool: $detail"

    fun subResultNotRecorded(toolName: String): String =
        "The sub-agent finished, but its report could not be recorded (the '$toolName' result was not saved), so you do not have it. Answer from the conversation history instead, or call the sub-agent again if you need the report."

    const val SCREENSHOT_FOLLOW_UP =
        "Screenshot of the visible part of the page (the viewport), attached as an image. " +
            "Columns A-O across the top, rows 1-27 down the left. " +
            UntrustedContent.IMAGE_RULE

    const val ATTACHED_IMAGE_NOTE: String =
        "[Attached image(s): " + UntrustedContent.IMAGE_RULE + "]"

    const val SCREENSHOT_COMPACTED =
        "[An earlier page screenshot was removed here to save space. " +
            "Take a new screenshot if you need to see the page again.]"

    fun compactedToolResult(toolName: String, chars: Int, turn: Int): String =
        "[Shortened result: $toolName, $chars characters, turn T$turn. Call the tool again for the full result.]"

    fun mediaPlaying(name: String, duration: String, next: List<String>): String =
        "Đang phát: $name ($duration)" + if (next.isEmpty()) "" else ", tiếp theo: ${next.joinToString(", ")}"

    fun mediaFocusBusy(): String = "Không phát được nhạc lúc này vì âm thanh đang bận."

    fun mediaPlayFailed(name: String, reason: StartFailure): String =
        "Không phát được file '$name' vì ${mediaFailureReason(reason)}."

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

    const val MEDIA_NEED_PATHS = "Cần ít nhất một đường dẫn file nhạc."

    fun mediaNotFound(path: String): String = "Không tìm thấy file '$path'."

    fun mediaIsFolder(path: String): String = "'$path' là thư mục, không phải file nhạc."
}
