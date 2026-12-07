package com.example.byokchat.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.example.byokchat.container
import com.example.byokchat.tools.ToolException
import java.io.FileNotFoundException

/**
 * Hộp chọn file (SAF OpenDocument), dùng chung cho mục "File" của thẻ
 * System/Free, trình sửa thẻ Tools (đợt fix 11/11/2026, A1+A2 — theo mẫu
 * FPilot: chọn bằng hộp chọn, không gõ đường dẫn tay) và mục "Config
 * file" của màn cài đặt agent.
 * Đợt fix 11/11/2026 (I1): file có thể ở BẤT CỨ ĐÂU trên máy, đuôi bất kỳ
 * — nội dung mới là thứ được parse, playground chỉ là thư mục của AI chứ
 * không phải nơi bắt buộc chứa file. Chọn xong thì giữ quyền đọc lâu dài
 * (persistable) rồi trả về URI dạng chuỗi; giữ không được quyền thì báo
 * lỗi (không lưu URI sẽ mất quyền khi khởi động lại app). File trong
 * playground vẫn lưu bằng đường dẫn tương đối như thẻ cũ.
 * Chỉ giữ quyền ĐỌC (Duy 07/12/2026): file config/thẻ chỉ nhập một chiều
 * vào app, không ghi lại file nên không cần xin quyền ghi nữa.
 */
@Composable
internal fun rememberCardFilePicker(
    onPicked: (String) -> Unit,
    /** File đã chọn không dùng được (không giữ được quyền, ...). */
    onPickError: (String) -> Unit,
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val fs = LocalContext.current.container.fs
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // File trong playground thì lưu đường dẫn tương đối như thẻ cũ (dễ
        // đọc, quyền đọc đã có sẵn từ quyền của cả cây); file ngoài thì
        // giữ quyền lâu dài rồi lưu URI dạng chuỗi.
        val relative = fs.relativePathForDocument(uri)
        if (relative != null) {
            onPicked(relative)
            return@rememberLauncherForActivityResult
        }
        val kept = fs.takeCardFilePermission(uri)
        if (!kept) {
            onPickError("Could not keep access to this file. Pick it again, or copy it into one of the playground folders.")
            return@rememberLauncherForActivityResult
        }
        onPicked(uri.toString())
    }
}

/**
 * Friendly message for a config/card file read failure (Duy 07/12/2026):
 * plain words, never the raw system error. The file is only imported
 * into the app, so a read failure is a "pick it again" situation, not a
 * system error to quote. [ToolException] messages are our own clear
 * wording already (too large, not a text file, ...), so they are used
 * as-is.
 */
internal fun friendlyCardFileReadError(e: Throwable): String = when (e) {
    is SecurityException -> "Tov no longer has access to this file. Pick it again to restore access."
    is FileNotFoundException -> "This file could not be found. It may have been moved or deleted. Pick it again."
    is ToolException -> e.message ?: "Could not read this file."
    else -> "Could not read this file. Pick it again or choose another file."
}
