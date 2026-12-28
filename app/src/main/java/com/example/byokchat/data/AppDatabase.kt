package com.example.byokchat.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ConversationEntity::class, MessageEntity::class, NoteEntity::class, TodoEntity::class, RecentlyPlayedEntity::class, SubRunEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun notes(): NoteDao
    abstract fun todos(): TodoDao
    abstract fun recentlyPlayed(): RecentlyPlayedDao
    abstract fun subRuns(): SubRunDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MESSAGE_INDEX_MIGRATION_SQL.forEach(db::execSQL)
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "byokchat.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .fallbackToDestructiveMigrationOnDowngrade()
                .build()
    }
}

internal val MESSAGE_INDEX_MIGRATION_SQL = listOf(
    "DROP INDEX IF EXISTS `index_messages_conversationId`",
    "DROP INDEX IF EXISTS `index_messages_turnId`",
    "CREATE INDEX IF NOT EXISTS `index_messages_conversationId_seq` " +
        "ON `messages` (`conversationId`, `seq`)",
    "CREATE INDEX IF NOT EXISTS `index_messages_conversationId_turnId_seq` " +
        "ON `messages` (`conversationId`, `turnId`, `seq`)",
)
