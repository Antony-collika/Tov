package com.example.byokchat.ui

import com.example.byokchat.data.ConversationEntity
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class DateBucket(val label: String) {
    PINNED("Pinned"),
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    PREVIOUS_7_DAYS("Previous 7 days"),
    OLDER("Older"),
}

fun dateBucket(updatedAt: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): DateBucket {
    val day = Instant.ofEpochMilli(updatedAt).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (ChronoUnit.DAYS.between(day, today)) {
        in Long.MIN_VALUE..0L -> DateBucket.TODAY
        1L -> DateBucket.YESTERDAY
        in 2L..7L -> DateBucket.PREVIOUS_7_DAYS
        else -> DateBucket.OLDER
    }
}

fun groupConversations(
    list: List<ConversationEntity>,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    pinnedSection: Boolean = false,
): List<Pair<DateBucket, List<ConversationEntity>>> {
    if (pinnedSection) {
        return if (list.isEmpty()) emptyList() else listOf(DateBucket.PINNED to list)
    }
    val byBucket = list.groupBy { dateBucket(it.updatedAt, now, zone) }
    return DateBucket.entries.mapNotNull { b -> byBucket[b]?.takeIf { it.isNotEmpty() }?.let { b to it } }
}

fun previewOf(text: String): String = text.replace(Regex("\\s+"), " ").trim()
