package com.example.byokchat.chat

import com.example.byokchat.browser.DirectBrowserOrder
import com.example.byokchat.browser.DirectOrderText
import com.example.byokchat.data.AppDatabase
import com.example.byokchat.data.MessageEntity
import java.util.UUID

suspend fun writeDirectOrderEvent(
    db: AppDatabase,
    order: DirectBrowserOrder,
    undelivered: Boolean = false,
) {
    val msgDao = db.messages()
    msgDao.upsert(
        MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = order.conversationId,
            turnId = order.turnId,
            turnNo = order.turnNo,
            seq = (msgDao.maxSeq(order.conversationId) ?: 0) + 1,
            role = "event",
            text = if (undelivered) {
                DirectOrderText.undeliveredEventText(order)
            } else {
                DirectOrderText.eventText(order)
            },
            createdAt = System.currentTimeMillis(),
        ),
    )
}
