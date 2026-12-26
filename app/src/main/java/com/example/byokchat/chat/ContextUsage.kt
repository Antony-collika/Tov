package com.example.byokchat.chat

import com.example.byokchat.data.MessageEntity

fun realUsedTokens(
    lastTotal: Int,
    lastTurnNo: Int,
    rows: List<MessageEntity>,
    droppedTurnIds: Set<String>,
): Int {
    var used = lastTotal
    for (row in rows) {
        if (row.turnNo > lastTurnNo) used += estimateRow(row)
        if (row.turnId in droppedTurnIds) used -= estimateRow(row)
    }
    return maxOf(used, 0)
}

private fun estimateRow(row: MessageEntity): Int =
    TokenEstimator.text(row.text) + 6
