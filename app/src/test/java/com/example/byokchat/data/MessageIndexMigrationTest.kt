package com.example.byokchat.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageIndexMigrationTest {

    @Test
    fun `migration only replaces message indexes`() {
        assertEquals(4, MESSAGE_INDEX_MIGRATION_SQL.size)
        assertTrue(
            MESSAGE_INDEX_MIGRATION_SQL.any {
                it.contains("index_messages_conversationId_seq") &&
                    it.contains("(`conversationId`, `seq`)")
            },
        )
        assertTrue(
            MESSAGE_INDEX_MIGRATION_SQL.any {
                it.contains("index_messages_conversationId_turnId_seq") &&
                    it.contains("(`conversationId`, `turnId`, `seq`)")
            },
        )
        assertFalse(
            MESSAGE_INDEX_MIGRATION_SQL.any {
                val sql = it.uppercase()
                "DROP TABLE" in sql || "DELETE" in sql || "ALTER TABLE" in sql
            },
        )
    }
}
