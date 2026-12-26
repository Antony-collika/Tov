package com.example.byokchat.chat

import com.example.byokchat.data.MessageEntity

object TurnNumbers {

    fun effectiveTurnNumbers(rows: List<MessageEntity>): Map<String, Int> =
        rows.groupBy({ it.turnId }, { it.turnNo })
            .mapValues { (_, nos) -> nos.first() }

    fun nextTurnNo(rows: List<MessageEntity>): Int =
        (effectiveTurnNumbers(rows).values.maxOrNull() ?: 0) + 1
}
