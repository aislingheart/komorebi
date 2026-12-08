/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: Local Persistence (Room + FTS4)
 * File: KomorebiDatabase.kt
 * Description: Structured Room + FTS4 database for fast full-text searchable local data
 *              (clipboard history, tasks, memories, files/media, and document contents).
 */

package com.aislingheart.komorebi.data.local

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.Locale

@Entity(tableName = "clipboard_entries")
data class ClipboardEntryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "entry_id") val entryId: String,
    @ColumnInfo(name = "text") val text: String,
    @ColumnInfo(name = "pinned") val pinned: Boolean = false,
    @ColumnInfo(name = "timestamp_ms") val timestampMs: Long,
)

@Fts4(contentEntity = ClipboardEntryEntity::class)
@Entity(tableName = "clipboard_entries_fts")
data class ClipboardEntryFts(
    @ColumnInfo(name = "text") val text: String,
)

@Entity(tableName = "local_tasks")
data class LocalTaskEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "task_id") val taskId: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "notes") val notes: String = "",
    @ColumnInfo(name = "completed") val completed: Boolean = false,
    @ColumnInfo(name = "due_at_ms") val dueAtMs: Long? = null,
    @ColumnInfo(name = "created_at_ms") val createdAtMs: Long,
)

@Fts4(contentEntity = LocalTaskEntity::class)
@Entity(tableName = "local_tasks_fts")
data class LocalTaskFts(
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "notes") val notes: String,
)

@Entity(
    tableName = "memory_entries",
    indices = [Index(value = ["normalized_key"], unique = true)],
)
data class MemoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "normalized_key") val normalizedKey: String,
    @ColumnInfo(name = "entry_key") val entryKey: String,
    @ColumnInfo(name = "value") val value: String,
    @ColumnInfo(name = "kind") val kind: String = "fact",
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

@Fts4(contentEntity = MemoryEntryEntity::class)
@Entity(tableName = "memory_entries_fts")
data class MemoryEntryFts(
    @ColumnInfo(name = "entry_key") val entryKey: String,
    @ColumnInfo(name = "value") val value: String,
    @ColumnInfo(name = "kind") val kind: String,
)

@Entity(
    tableName = "indexed_files",
    indices = [
        Index(value = ["media_id"], unique = true),
        Index(value = ["date_modified"]),
        Index(value = ["is_media", "date_modified"]),
    ],
)
data class IndexedFileEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "uri_string") val uriString: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "stem") val stem: String,
    @ColumnInfo(name = "parent_folder") val parentFolder: String = "",
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "date_modified") val dateModified: Long,
    @ColumnInfo(name = "is_media") val isMedia: Boolean,
    @ColumnInfo(name = "is_image") val isImage: Boolean,
    @ColumnInfo(name = "is_gif") val isGif: Boolean,
    @ColumnInfo(name = "is_video") val isVideo: Boolean,
    @ColumnInfo(name = "is_audio") val isAudio: Boolean,
    @ColumnInfo(name = "path") val path: String? = null,
    @ColumnInfo(name = "icon_res") val iconRes: Int,
)

@Fts4(contentEntity = IndexedFileEntity::class)
@Entity(tableName = "indexed_files_fts")
data class IndexedFileFts(
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "stem") val stem: String,
    @ColumnInfo(name = "parent_folder") val parentFolder: String,
)

@Entity(
    tableName = "indexed_documents",
    indices = [
        Index(value = ["media_id"], unique = true),
        Index(value = ["date_modified"]),
    ],
)
data class IndexedDocumentEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "uri_string") val uriString: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "date_modified") val dateModified: Long,
    @ColumnInfo(name = "path") val path: String? = null,
    @ColumnInfo(name = "extracted_text") val extractedText: String,
    @ColumnInfo(name = "indexed_at_ms") val indexedAtMs: Long,
)

@Fts4(contentEntity = IndexedDocumentEntity::class)
@Entity(tableName = "indexed_documents_fts")
data class IndexedDocumentFts(
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "extracted_text") val extractedText: String,
)

data class DocumentStamp(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "date_modified") val dateModified: Long,
)

@Dao
interface ClipboardEntryDao {
    @Query("SELECT * FROM clipboard_entries ORDER BY pinned DESC, timestamp_ms DESC LIMIT :limit")
    suspend fun recent(limit: Int = 100): List<ClipboardEntryEntity>

    @Query(
        """
        SELECT c.* FROM clipboard_entries c
        JOIN clipboard_entries_fts f ON c.rowId = f.docid
        WHERE clipboard_entries_fts MATCH :ftsQuery
        ORDER BY c.pinned DESC, c.timestamp_ms DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 50): List<ClipboardEntryEntity>

    @Query("SELECT * FROM clipboard_entries WHERE text LIKE '%' || :needle || '%' ORDER BY pinned DESC, timestamp_ms DESC LIMIT :limit")
    suspend fun searchLike(needle: String, limit: Int = 30): List<ClipboardEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ClipboardEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<ClipboardEntryEntity>)

    @Query("DELETE FROM clipboard_entries WHERE entry_id = :entryId")
    suspend fun deleteById(entryId: String)

    @Query("DELETE FROM clipboard_entries WHERE text = :text")
    suspend fun deleteByText(text: String)

    @Query("DELETE FROM clipboard_entries WHERE pinned = 0")
    suspend fun clearUnpinned()

    @Query("DELETE FROM clipboard_entries")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM clipboard_entries")
    suspend fun count(): Int
}

@Dao
interface LocalTaskDao {
    @Query("SELECT * FROM local_tasks ORDER BY completed ASC, COALESCE(due_at_ms, 9223372036854775807) ASC, created_at_ms DESC")
    suspend fun all(): List<LocalTaskEntity>

    @Query(
        """
        SELECT t.* FROM local_tasks t
        JOIN local_tasks_fts f ON t.rowId = f.docid
        WHERE local_tasks_fts MATCH :ftsQuery
        ORDER BY t.completed ASC, COALESCE(t.due_at_ms, 9223372036854775807) ASC, t.created_at_ms DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 30): List<LocalTaskEntity>

    @Query("SELECT * FROM local_tasks WHERE title LIKE '%' || :needle || '%' OR notes LIKE '%' || :needle || '%' ORDER BY completed ASC, created_at_ms DESC LIMIT :limit")
    suspend fun searchLike(needle: String, limit: Int = 30): List<LocalTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: LocalTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tasks: List<LocalTaskEntity>)

    @Query("UPDATE local_tasks SET completed = :completed WHERE task_id = :taskId")
    suspend fun setCompleted(taskId: String, completed: Boolean)

    @Query("DELETE FROM local_tasks WHERE task_id = :taskId")
    suspend fun deleteById(taskId: String)

    @Query("DELETE FROM local_tasks")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM local_tasks")
    suspend fun count(): Int
}

@Dao
interface MemoryEntryDao {
    @Query("SELECT * FROM memory_entries ORDER BY updated_at_ms DESC")
    suspend fun all(): List<MemoryEntryEntity>

    @Query(
        """
        SELECT m.* FROM memory_entries m
        JOIN memory_entries_fts f ON m.rowId = f.docid
        WHERE memory_entries_fts MATCH :ftsQuery
        ORDER BY m.updated_at_ms DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 20): List<MemoryEntryEntity>

    @Query("SELECT * FROM memory_entries WHERE entry_key LIKE '%' || :needle || '%' OR value LIKE '%' || :needle || '%' ORDER BY updated_at_ms DESC LIMIT :limit")
    suspend fun searchLike(needle: String, limit: Int = 20): List<MemoryEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: MemoryEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<MemoryEntryEntity>)

    @Query("DELETE FROM memory_entries WHERE normalized_key = :normalizedKey")
    suspend fun deleteByNormalizedKey(normalizedKey: String): Int

    @Query("DELETE FROM memory_entries")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM memory_entries")
    suspend fun count(): Int
}

@Dao
interface IndexedFileDao {
    @Query(
        """
        SELECT f.* FROM indexed_files f
        JOIN indexed_files_fts fts ON f.rowId = fts.docid
        WHERE indexed_files_fts MATCH :ftsQuery
          AND ((:includeMedia = 1 AND f.is_media = 1) OR (:includeDocs = 1 AND f.is_media = 0))
        ORDER BY f.date_modified DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(
        ftsQuery: String,
        includeMedia: Int,
        includeDocs: Int,
        limit: Int = 80,
    ): List<IndexedFileEntity>

    @Query(
        """
        SELECT * FROM indexed_files
        WHERE (display_name LIKE '%' || :needle || '%' OR parent_folder LIKE '%' || :needle || '%')
          AND ((:includeMedia = 1 AND is_media = 1) OR (:includeDocs = 1 AND is_media = 0))
        ORDER BY date_modified DESC
        LIMIT :limit
        """,
    )
    suspend fun searchLike(
        needle: String,
        includeMedia: Int,
        includeDocs: Int,
        limit: Int = 80,
    ): List<IndexedFileEntity>

    @Query(
        """
        SELECT * FROM indexed_files
        WHERE (:includeMedia = 1 AND is_media = 1) OR (:includeDocs = 1 AND is_media = 0)
        ORDER BY date_modified DESC
        LIMIT :limit
        """,
    )
    suspend fun recent(
        includeMedia: Int,
        includeDocs: Int,
        limit: Int = 60,
    ): List<IndexedFileEntity>

    @Query("SELECT MAX(date_modified) FROM indexed_files")
    suspend fun maxDateModified(): Long?

    @Query("SELECT media_id FROM indexed_files")
    suspend fun allMediaIds(): List<Long>

    @Query("SELECT COUNT(*) FROM indexed_files")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM indexed_files WHERE is_media = 1")
    suspend fun countMedia(): Int

    @Query("SELECT COUNT(*) FROM indexed_files WHERE is_media = 0")
    suspend fun countDocs(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<IndexedFileEntity>)

    @Query("DELETE FROM indexed_files WHERE media_id IN (:mediaIds)")
    suspend fun deleteByMediaIds(mediaIds: List<Long>)

    @Query("DELETE FROM indexed_files")
    suspend fun clearAll()
}

@Dao
interface IndexedDocumentDao {
    @Query(
        """
        SELECT d.* FROM indexed_documents d
        JOIN indexed_documents_fts fts ON d.rowId = fts.docid
        WHERE indexed_documents_fts MATCH :ftsQuery
        ORDER BY d.date_modified DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 20): List<IndexedDocumentEntity>

    @Query("SELECT media_id, date_modified FROM indexed_documents")
    suspend fun allStamps(): List<DocumentStamp>

    @Query("SELECT COUNT(*) FROM indexed_documents")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<IndexedDocumentEntity>)

    @Query("DELETE FROM indexed_documents WHERE media_id IN (:mediaIds)")
    suspend fun deleteByMediaIds(mediaIds: List<Long>)

    @Query("DELETE FROM indexed_documents")
    suspend fun clearAll()
}

@Database(
    entities = [
        ClipboardEntryEntity::class,
        ClipboardEntryFts::class,
        LocalTaskEntity::class,
        LocalTaskFts::class,
        MemoryEntryEntity::class,
        MemoryEntryFts::class,
        IndexedFileEntity::class,
        IndexedFileFts::class,
        IndexedDocumentEntity::class,
        IndexedDocumentFts::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class KomorebiDatabase : RoomDatabase() {
    abstract fun clipboardDao(): ClipboardEntryDao
    abstract fun taskDao(): LocalTaskDao
    abstract fun memoryDao(): MemoryEntryDao
    abstract fun fileDao(): IndexedFileDao
    abstract fun documentDao(): IndexedDocumentDao

    companion object {
        const val DB_NAME = "komorebi_local_v1.db"

        @Volatile
        private var instance: KomorebiDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS intent_feedback")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `memory_entries` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `normalized_key` TEXT NOT NULL,
                        `entry_key` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `updated_at_ms` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_memory_entries_normalized_key` ON `memory_entries` (`normalized_key`)",
                )
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `memory_entries_fts` USING FTS4(
                        `entry_key` TEXT NOT NULL,
                        `value` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        content=`memory_entries`
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_entries_fts_BEFORE_UPDATE BEFORE UPDATE ON `memory_entries` BEGIN DELETE FROM `memory_entries_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_entries_fts_BEFORE_DELETE BEFORE DELETE ON `memory_entries` BEGIN DELETE FROM `memory_entries_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_entries_fts_AFTER_UPDATE AFTER UPDATE ON `memory_entries` BEGIN INSERT INTO `memory_entries_fts`(`docid`, `entry_key`, `value`, `kind`) VALUES (NEW.`rowid`, NEW.`entry_key`, NEW.`value`, NEW.`kind`); END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_memory_entries_fts_AFTER_INSERT AFTER INSERT ON `memory_entries` BEGIN INSERT INTO `memory_entries_fts`(`docid`, `entry_key`, `value`, `kind`) VALUES (NEW.`rowid`, NEW.`entry_key`, NEW.`value`, NEW.`kind`); END
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `indexed_files` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `media_id` INTEGER NOT NULL,
                        `uri_string` TEXT NOT NULL,
                        `display_name` TEXT NOT NULL,
                        `stem` TEXT NOT NULL,
                        `parent_folder` TEXT NOT NULL,
                        `mime_type` TEXT NOT NULL,
                        `size_bytes` INTEGER NOT NULL,
                        `date_modified` INTEGER NOT NULL,
                        `is_media` INTEGER NOT NULL,
                        `is_image` INTEGER NOT NULL,
                        `is_gif` INTEGER NOT NULL,
                        `is_video` INTEGER NOT NULL,
                        `is_audio` INTEGER NOT NULL,
                        `path` TEXT,
                        `icon_res` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_indexed_files_media_id` ON `indexed_files` (`media_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_files_date_modified` ON `indexed_files` (`date_modified`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_files_is_media_date_modified` ON `indexed_files` (`is_media`, `date_modified`)")
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `indexed_files_fts` USING FTS4(
                        `display_name` TEXT NOT NULL,
                        `stem` TEXT NOT NULL,
                        `parent_folder` TEXT NOT NULL,
                        content=`indexed_files`
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_files_fts_BEFORE_UPDATE BEFORE UPDATE ON `indexed_files` BEGIN DELETE FROM `indexed_files_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_files_fts_BEFORE_DELETE BEFORE DELETE ON `indexed_files` BEGIN DELETE FROM `indexed_files_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_files_fts_AFTER_UPDATE AFTER UPDATE ON `indexed_files` BEGIN INSERT INTO `indexed_files_fts`(`docid`, `display_name`, `stem`, `parent_folder`) VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`stem`, NEW.`parent_folder`); END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_files_fts_AFTER_INSERT AFTER INSERT ON `indexed_files` BEGIN INSERT INTO `indexed_files_fts`(`docid`, `display_name`, `stem`, `parent_folder`) VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`stem`, NEW.`parent_folder`); END
                    """.trimIndent(),
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `indexed_documents` (
                        `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `media_id` INTEGER NOT NULL,
                        `uri_string` TEXT NOT NULL,
                        `display_name` TEXT NOT NULL,
                        `mime_type` TEXT NOT NULL,
                        `size_bytes` INTEGER NOT NULL,
                        `date_modified` INTEGER NOT NULL,
                        `path` TEXT,
                        `extracted_text` TEXT NOT NULL,
                        `indexed_at_ms` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_indexed_documents_media_id` ON `indexed_documents` (`media_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_indexed_documents_date_modified` ON `indexed_documents` (`date_modified`)")
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `indexed_documents_fts` USING FTS4(
                        `display_name` TEXT NOT NULL,
                        `extracted_text` TEXT NOT NULL,
                        content=`indexed_documents`
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_documents_fts_BEFORE_UPDATE BEFORE UPDATE ON `indexed_documents` BEGIN DELETE FROM `indexed_documents_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_documents_fts_BEFORE_DELETE BEFORE DELETE ON `indexed_documents` BEGIN DELETE FROM `indexed_documents_fts` WHERE `docid`=OLD.`rowid`; END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_documents_fts_AFTER_UPDATE AFTER UPDATE ON `indexed_documents` BEGIN INSERT INTO `indexed_documents_fts`(`docid`, `display_name`, `extracted_text`) VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`extracted_text`); END
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_indexed_documents_fts_AFTER_INSERT AFTER INSERT ON `indexed_documents` BEGIN INSERT INTO `indexed_documents_fts`(`docid`, `display_name`, `extracted_text`) VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`extracted_text`); END
                    """.trimIndent(),
                )
            }
        }

        fun getInstance(context: Context): KomorebiDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KomorebiDatabase::class.java,
                    DB_NAME,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }

        fun databaseSizeBytes(context: Context): Long {
            val base = context.applicationContext.getDatabasePath(DB_NAME)
            val wal = java.io.File("${base.path}-wal")
            val shm = java.io.File("${base.path}-shm")
            return listOf(base, wal, shm).sumOf { if (it.exists()) it.length() else 0L }
        }

        /**
         * Formats raw user input into a safe SQLite FTS4 prefix query (`tok1* tok2*`).
         */
        fun toFtsPrefixQuery(raw: String): String {
            val tokens = raw.lowercase(Locale.US)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.length >= 2 }
                .take(8)
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}
