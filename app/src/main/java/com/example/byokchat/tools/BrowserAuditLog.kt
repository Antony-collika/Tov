package com.example.byokchat.tools

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Các key mà giá trị của chúng KHÔNG BAO GIỜ được ghi ra log
 * (brief §5 layer 8 + layer 2: mật khẩu/token không lọt vào log).
 * So khớp không phân biệt hoa/thường, theo tên key chính xác.
 */
private val SECRET_KEYS = setOf(
    "password", "passwd", "token", "secret", "otp", "authorization",
)

/**
 * Che giá trị của các key nhạy cảm trong một map detail: giá trị thật
 * thành "***", các key khác giữ nguyên. Dùng cho mọi thứ ghi ra audit
 * log và mọi thứ gửi lên model — mật khẩu/token không bao giờ lọt ra.
 */
fun redactDetail(detail: Map<String, String>): Map<String, String> =
    detail.mapValues { (key, value) ->
        if (key.lowercase() in SECRET_KEYS) "***" else value
    }

/** Một dòng trong audit log: một event JSON trên một dòng. */
@Serializable
private data class AuditEvent(
    val ts: Long,
    val session: String,
    val event: String,
    val detail: Map<String, String> = emptyMap(),
)

/**
 * Audit log append-only theo phiên duyệt web (11/12/2026, web-session
 * MVP, brief §5 layer 8): ghi mọi browser action, lần chạy script và
 * mọi thứ gửi lên model — một dòng JSON cho một event, một file cho
 * một phiên, trong thư mục riêng của app (filesDir/browser_audit).
 * Đọc lại log không thuộc phạm vi MVP.
 *
 * Ghi log không bao giờ được làm crash app: lỗi I/O được nuốt lặng.
 */
class BrowserAuditLog(private val dir: File) {
    private val json = Json { encodeDefaults = true }

    /** Bắt đầu một phiên mới, trả về session id (dùng cho mọi lần log sau). */
    fun startSession(): String {
        val sessionId = UUID.randomUUID().toString().take(8)
        // Tạo file ngay để phiên có log rỗng vẫn để lại dấu vết.
        runCatching { sessionFile(sessionId).createNewFile() }
        return sessionId
    }

    /**
     * Ghi một event. [detail] được [redactDetail] trước khi ghi nên
     * mật khẩu/token/secret không bao giờ lọt vào file.
     */
    @Synchronized
    fun log(sessionId: String, event: String, detail: Map<String, String> = emptyMap()) {
        runCatching {
            val file = sessionFile(sessionId)
            val line = json.encodeToString(
                AuditEvent.serializer(),
                AuditEvent(
                    ts = System.currentTimeMillis(),
                    session = sessionId,
                    event = event,
                    detail = redactDetail(detail),
                ),
            )
            file.appendText(line + "\n")
        }
    }

    /** File của một phiên: browser_<ngày>_<sessionId>.jsonl. */
    fun sessionFile(sessionId: String): File {
        if (!dir.exists()) dir.mkdirs()
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return File(dir, "browser_${date}_$sessionId.jsonl")
    }

    companion object {
        /** Bản dùng trong app: log nằm trong filesDir/browser_audit. */
        fun create(context: Context): BrowserAuditLog =
            BrowserAuditLog(File(context.filesDir, "browser_audit"))
    }
}
