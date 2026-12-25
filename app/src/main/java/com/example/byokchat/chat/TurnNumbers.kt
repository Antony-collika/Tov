package com.example.byokchat.chat

import com.example.byokchat.data.MessageEntity

/**
 * Số lượt ổn định (Đợt 4): mỗi lượt có một số [turnNo] lưu trong DB, chỉ tăng
 * không giảm — xóa lượt không làm các số còn lại dồn lại, số đã xóa không
 * bao giờ dùng lại. Mọi chỗ từng đếm lượt theo vị trí đều dùng số này.
 */
object TurnNumbers {

    /** Số lượt của từng turnId, theo thứ tự xuất hiện đầu tiên trong [rows] (đã xếp theo seq). */
    fun effectiveTurnNumbers(rows: List<MessageEntity>): Map<String, Int> =
        rows.groupBy({ it.turnId }, { it.turnNo })
            .mapValues { (_, nos) -> nos.first() }

    /** Số lượt tiếp theo cho một lượt mới: số lớn nhất hiện có + 1. */
    fun nextTurnNo(rows: List<MessageEntity>): Int =
        (effectiveTurnNumbers(rows).values.maxOrNull() ?: 0) + 1
}
