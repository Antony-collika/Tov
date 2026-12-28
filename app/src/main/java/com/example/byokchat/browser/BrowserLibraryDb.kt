package com.example.byokchat.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class LegacyBrowserLists(
    val history: List<HistoryEntry>,
    val bookmarks: List<BookmarkEntry>,
    val downloads: List<DownloadEntry>,
)

internal object BrowserLibraryPlan {

    fun <T> legacyInsertionOrder(entries: List<T>): List<T> = entries.asReversed()

    fun historyTitleAfterRepeat(newTitle: String, oldTitle: String): String =
        if (newTitle.isNotBlank()) newTitle else oldTitle

    fun rowIdsToDelete(
        rows: List<Pair<Long, HistoryEntry>>,
        kept: List<HistoryEntry>,
    ): List<Long> {
        val keptCounts = kept.groupingBy { it }.eachCount().toMutableMap()
        val removed = mutableListOf<Long>()
        for ((rowId, entry) in rows) {
            val remaining = keptCounts[entry] ?: 0
            if (remaining > 0) {
                keptCounts[entry] = remaining - 1
            } else {
                removed.add(rowId)
            }
        }
        return removed
    }
}

internal class BrowserLibraryDb(context: Context) {

    private val helper = object : SQLiteOpenHelper(
        context.applicationContext,
        DATABASE_NAME,
        null,
        DATABASE_VERSION,
    ) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.setWriteAheadLoggingEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE history (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "url TEXT NOT NULL, " +
                    "title TEXT NOT NULL, " +
                    "visited_at INTEGER NOT NULL)",
            )
            db.execSQL("CREATE INDEX history_url ON history (url)")
            db.execSQL("CREATE INDEX history_visited_at ON history (visited_at)")
            db.execSQL(
                "CREATE TABLE bookmarks (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "url TEXT NOT NULL, " +
                    "title TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL)",
            )
            db.execSQL("CREATE INDEX bookmarks_url ON bookmarks (url)")
            db.execSQL(
                "CREATE TABLE downloads (" +
                    "row_id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "download_id TEXT NOT NULL, " +
                    "url TEXT NOT NULL, " +
                    "file_name TEXT NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "path TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "total_bytes INTEGER NOT NULL, " +
                    "downloaded_bytes INTEGER NOT NULL, " +
                    "mime_type TEXT NOT NULL, " +
                    "error TEXT NOT NULL, " +
                    "owner TEXT NOT NULL)",
            )
            db.execSQL("CREATE INDEX downloads_download_id ON downloads (download_id)")
            db.execSQL("CREATE INDEX downloads_status ON downloads (status)")
            db.execSQL(
                "CREATE TABLE meta (" +
                    "key TEXT PRIMARY KEY, " +
                    "value TEXT NOT NULL)",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    private val db: SQLiteDatabase
        get() = helper.writableDatabase

    fun ensureMigrated(loadLegacy: () -> LegacyBrowserLists) {
        val database = db
        if (migrationMarkerPresent(database)) return
        val legacy = loadLegacy()
        database.beginTransaction()
        try {
            if (!migrationMarkerPresent(database)) {
                for (entry in BrowserLibraryPlan.legacyInsertionOrder(legacy.history)) {
                    database.insertOrThrow("history", null, historyValues(entry))
                }
                for (entry in BrowserLibraryPlan.legacyInsertionOrder(legacy.bookmarks)) {
                    database.insertOrThrow("bookmarks", null, bookmarkValues(entry))
                }
                for (entry in BrowserLibraryPlan.legacyInsertionOrder(legacy.downloads)) {
                    database.insertOrThrow("downloads", null, downloadValues(entry))
                }
                database.insertOrThrow(
                    "meta",
                    null,
                    ContentValues().apply {
                        put("key", KEY_LEGACY_MIGRATED)
                        put("value", "1")
                    },
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun addHistory(url: String, title: String, now: Long, cap: Int) {
        val database = db
        database.beginTransaction()
        try {
            val newest = database.query(
                "history",
                arrayOf("id", "url", "title"),
                null,
                null,
                null,
                null,
                "id DESC",
                "1",
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    Triple(
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2),
                    )
                } else {
                    null
                }
            }
            if (newest != null && newest.second == url) {
                database.update(
                    "history",
                    ContentValues().apply {
                        put(
                            "title",
                            BrowserLibraryPlan.historyTitleAfterRepeat(title, newest.third),
                        )
                        put("visited_at", now)
                    },
                    "id = ?",
                    arrayOf(newest.first.toString()),
                )
            } else {
                database.insertOrThrow(
                    "history",
                    null,
                    historyValues(HistoryEntry(url = url, title = title, visitedAt = now)),
                )
            }
            database.execSQL(
                "DELETE FROM history WHERE id NOT IN " +
                    "(SELECT id FROM history ORDER BY id DESC LIMIT $cap)",
            )
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun history(): List<HistoryEntry> = historyRows().map { it.second }

    fun deleteHistory(url: String, visitedAt: Long) {
        db.delete(
            "history",
            "url = ? AND visited_at = ?",
            arrayOf(url, visitedAt.toString()),
        )
    }

    fun clearHistory(sinceMs: Long) {
        if (sinceMs <= 0L) {
            db.delete("history", null, null)
        } else {
            db.delete("history", "visited_at >= ?", arrayOf(sinceMs.toString()))
        }
    }

    fun deleteHistoryForHosts(hosts: Collection<String>) {
        val database = db
        database.beginTransaction()
        try {
            val rows = historyRows(database)
            val kept = SiteDataPolicy.historyAfterClearingHosts(
                rows.map { it.second },
                hosts,
            )
            for (rowId in BrowserLibraryPlan.rowIdsToDelete(rows, kept)) {
                database.delete("history", "id = ?", arrayOf(rowId.toString()))
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun bookmarks(): List<BookmarkEntry> {
        val result = mutableListOf<BookmarkEntry>()
        db.query(
            "bookmarks",
            arrayOf("url", "title", "created_at"),
            null,
            null,
            null,
            null,
            "id DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    BookmarkEntry(
                        url = cursor.getString(0),
                        title = cursor.getString(1),
                        createdAt = cursor.getLong(2),
                    ),
                )
            }
        }
        return result
    }

    fun addBookmark(url: String, title: String, now: Long) {
        val database = db
        database.beginTransaction()
        try {
            if (exists(database, "bookmarks", "url = ?", arrayOf(url))) {
                if (title.isNotBlank()) {
                    database.update(
                        "bookmarks",
                        ContentValues().apply { put("title", title) },
                        "url = ?",
                        arrayOf(url),
                    )
                }
            } else {
                database.insertOrThrow(
                    "bookmarks",
                    null,
                    bookmarkValues(
                        BookmarkEntry(url = url, title = title, createdAt = now),
                    ),
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun removeBookmark(url: String) {
        db.delete("bookmarks", "url = ?", arrayOf(url))
    }

    fun renameBookmark(url: String, newTitle: String) {
        db.update(
            "bookmarks",
            ContentValues().apply { put("title", newTitle) },
            "url = ?",
            arrayOf(url),
        )
    }

    fun isBookmarked(url: String): Boolean =
        exists(db, "bookmarks", "url = ?", arrayOf(url))

    fun downloads(): List<DownloadEntry> {
        val result = mutableListOf<DownloadEntry>()
        db.query(
            "downloads",
            arrayOf(
                "download_id",
                "url",
                "file_name",
                "status",
                "path",
                "created_at",
                "total_bytes",
                "downloaded_bytes",
                "mime_type",
                "error",
                "owner",
            ),
            null,
            null,
            null,
            null,
            "row_id DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val status = runCatching {
                    DownloadStatus.valueOf(cursor.getString(3))
                }.getOrNull() ?: continue
                result.add(
                    DownloadEntry(
                        id = cursor.getString(0),
                        url = cursor.getString(1),
                        fileName = cursor.getString(2),
                        status = status,
                        path = cursor.getString(4),
                        createdAt = cursor.getLong(5),
                        totalBytes = cursor.getLong(6),
                        downloadedBytes = cursor.getLong(7),
                        mimeType = cursor.getString(8),
                        error = cursor.getString(9),
                        owner = runCatching {
                            DownloadOwner.valueOf(cursor.getString(10))
                        }.getOrDefault(DownloadOwner.USER),
                    ),
                )
            }
        }
        return result
    }

    fun upsertDownload(entry: DownloadEntry) {
        if (entry.id.isBlank()) return
        if (entry.url.isBlank()) {
            removeDownload(entry.id)
            return
        }
        val database = db
        database.beginTransaction()
        try {
            if (exists(
                    database,
                    "downloads",
                    "download_id = ?",
                    arrayOf(entry.id),
                )
            ) {
                database.update(
                    "downloads",
                    downloadValues(entry),
                    "download_id = ?",
                    arrayOf(entry.id),
                )
            } else {
                database.insertOrThrow("downloads", null, downloadValues(entry))
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun removeDownload(id: String) {
        db.delete("downloads", "download_id = ?", arrayOf(id))
    }

    fun clearFinishedDownloads() {
        db.delete(
            "downloads",
            "status <> ?",
            arrayOf(DownloadStatus.RUNNING.name),
        )
    }

    fun clearDownloads() {
        db.delete("downloads", null, null)
    }

    private fun migrationMarkerPresent(database: SQLiteDatabase): Boolean =
        exists(database, "meta", "key = ?", arrayOf(KEY_LEGACY_MIGRATED))

    private fun exists(
        database: SQLiteDatabase,
        table: String,
        selection: String,
        args: Array<String>,
    ): Boolean =
        database.query(
            table,
            arrayOf("1"),
            selection,
            args,
            null,
            null,
            null,
            "1",
        ).use { it.moveToFirst() }

    private fun historyRows(
        database: SQLiteDatabase = db,
    ): List<Pair<Long, HistoryEntry>> {
        val result = mutableListOf<Pair<Long, HistoryEntry>>()
        database.query(
            "history",
            arrayOf("id", "url", "title", "visited_at"),
            null,
            null,
            null,
            null,
            "id DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    cursor.getLong(0) to HistoryEntry(
                        url = cursor.getString(1),
                        title = cursor.getString(2),
                        visitedAt = cursor.getLong(3),
                    ),
                )
            }
        }
        return result
    }

    private fun historyValues(entry: HistoryEntry): ContentValues =
        ContentValues().apply {
            put("url", entry.url)
            put("title", entry.title)
            put("visited_at", entry.visitedAt)
        }

    private fun bookmarkValues(entry: BookmarkEntry): ContentValues =
        ContentValues().apply {
            put("url", entry.url)
            put("title", entry.title)
            put("created_at", entry.createdAt)
        }

    private fun downloadValues(entry: DownloadEntry): ContentValues =
        ContentValues().apply {
            put("download_id", entry.id)
            put("url", entry.url)
            put("file_name", entry.fileName)
            put("status", entry.status.name)
            put("path", entry.path)
            put("created_at", entry.createdAt)
            put("total_bytes", entry.totalBytes)
            put("downloaded_bytes", entry.downloadedBytes)
            put("mime_type", entry.mimeType)
            put("error", entry.error)
            put("owner", entry.owner.name)
        }

    private companion object {
        const val DATABASE_NAME = "browser_library.db"
        const val DATABASE_VERSION = 1
        const val KEY_LEGACY_MIGRATED = "legacy_prefs_migrated"
    }
}
