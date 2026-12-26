package com.example.byokchat.data

import java.util.UUID

class ConversationRepository(
    private val db: AppDatabase,
) {
    suspend fun create(): String {
        db.conversations().deleteEmpty()
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.conversations().insert(
            ConversationEntity(
                id = id,
                title = DEFAULT_TITLE,
                createdAt = now,
                updatedAt = now,
            )
        )
        return id
    }

    suspend fun rename(id: String, title: String) {
        if (title.isNotBlank()) db.conversations().rename(id, title.trim())
    }

    suspend fun delete(id: String) {
        val usedElsewhere = db.messages().imagePathsOutside(id).flatMap { decodeImages(it) }.toHashSet()
        db.messages().imagePathsOf(id).flatMap { decodeImages(it) }.distinct()
            .forEach { path -> if (path !in usedElsewhere) java.io.File(path).delete() }
        db.conversations().delete(id)
    }
}
