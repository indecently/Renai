package com.birkneo.Renai.data.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.birkneo.Renai.ai.LtmConsolidator
import com.birkneo.Renai.data.dao.ChatDao
import com.birkneo.Renai.data.dao.WorkspaceRagDao
import com.birkneo.Renai.data.entity.ChatMessageEntity
import com.birkneo.Renai.data.entity.ChatSession
import com.birkneo.Renai.data.entity.LtmFactEntity
import com.birkneo.Renai.data.entity.WorkspaceChunkEntity
import com.birkneo.Renai.data.entity.WorkspaceChunkFtsEntity

@Database(
    entities = [
        ChatSession::class,
        ChatMessageEntity::class,
        WorkspaceChunkEntity::class,
        WorkspaceChunkFtsEntity::class,
        LtmFactEntity::class
    ],
    version = 11,
    exportSchema = false
)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun workspaceRagDao(): WorkspaceRagDao

    companion object {
        @Volatile
        private var INSTANCE: ChatDatabase? = null

        private val fts5SetupCallback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                ensureFts5VirtualTable(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                ensureFts5VirtualTable(db)
            }
        }

        private fun hasColumn(db: SupportSQLiteDatabase, tableName: String, columnName: String): Boolean {
            db.query("PRAGMA table_info(`$tableName`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                if (nameIndex == -1) return false
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIndex).equals(columnName, ignoreCase = true)) {
                        return true
                    }
                }
            }
            return false
        }

        private fun addColumnIfMissing(
            db: SupportSQLiteDatabase,
            tableName: String,
            columnName: String,
            columnDefinition: String
        ) {
            if (!hasColumn(db, tableName, columnName)) {
                db.execSQL("ALTER TABLE `$tableName` ADD COLUMN `$columnName` $columnDefinition")
            }
        }

        /**
         * Ensures base tables and all columns introduced across versions 1..6 exist without data loss.
         */
        internal fun ensureSchemaUpToV6(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `chat_sessions` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `longTermMemory` TEXT,
                    `timestamp` INTEGER NOT NULL,
                    `isIncognito` INTEGER NOT NULL DEFAULT 0,
                    `persona` TEXT,
                    `imageUri` TEXT,
                    `backgroundUri` TEXT,
                    `isFavorite` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            addColumnIfMissing(db, "chat_sessions", "longTermMemory", "TEXT")
            addColumnIfMissing(db, "chat_sessions", "timestamp", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "chat_sessions", "isIncognito", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "chat_sessions", "persona", "TEXT")
            addColumnIfMissing(db, "chat_sessions", "imageUri", "TEXT")
            addColumnIfMissing(db, "chat_sessions", "backgroundUri", "TEXT")
            addColumnIfMissing(db, "chat_sessions", "isFavorite", "INTEGER NOT NULL DEFAULT 0")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `chat_messages` (
                    `id` TEXT NOT NULL,
                    `sessionId` TEXT NOT NULL,
                    `role` TEXT NOT NULL,
                    `text` TEXT NOT NULL,
                    `imageUri` TEXT,
                    `audioUri` TEXT,
                    `timestamp` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            addColumnIfMissing(db, "chat_messages", "imageUri", "TEXT")
            addColumnIfMissing(db, "chat_messages", "audioUri", "TEXT")
            addColumnIfMissing(db, "chat_messages", "timestamp", "INTEGER NOT NULL DEFAULT 0")
        }

        /**
         * Version 6 -> 7: Added `isReasoningMode` to `chat_sessions`.
         */
        internal fun migrateV6ToV7(db: SupportSQLiteDatabase) {
            ensureSchemaUpToV6(db)
            addColumnIfMissing(db, "chat_sessions", "isReasoningMode", "INTEGER NOT NULL DEFAULT 0")
        }

        @Volatile
        var isFts5Available: Boolean = false
            private set

        /**
         * Version 7 -> 8: Added `workspace_chunks` and `workspace_chunks_fts` (Room FTS4).
         * Matches Room's generated schema in ChatDatabase_Impl 100%.
         */
        internal fun migrateV7ToV8(db: SupportSQLiteDatabase) {
            migrateV6ToV7(db)
            // Ensure any stale/partial workspace_chunks table from prior v8 attempts is replaced cleanly
            db.execSQL("DROP TABLE IF EXISTS `workspace_chunks_fts`")
            db.execSQL("DROP TABLE IF EXISTS `workspace_chunks`")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `workspace_chunks` (`rowid` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `chunkKey` TEXT NOT NULL, `projectId` TEXT NOT NULL, `filePath` TEXT NOT NULL, `startLine` INTEGER NOT NULL, `endLine` INTEGER NOT NULL, `headerHint` TEXT, `content` TEXT NOT NULL, `contentHash` TEXT NOT NULL, `embeddingBlob` BLOB NOT NULL, `updatedAt` INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_workspace_chunks_projectId_filePath` ON `workspace_chunks` (`projectId`, `filePath`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_workspace_chunks_chunkKey` ON `workspace_chunks` (`chunkKey`)"
            )
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `workspace_chunks_fts` USING FTS4(`filePath` TEXT NOT NULL, `headerHint` TEXT, `content` TEXT NOT NULL, tokenize=unicode61, content=`workspace_chunks`)"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_workspace_chunks_fts_BEFORE_UPDATE BEFORE UPDATE ON `workspace_chunks` BEGIN DELETE FROM `workspace_chunks_fts` WHERE `docid`=OLD.`rowid`; END"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_workspace_chunks_fts_BEFORE_DELETE BEFORE DELETE ON `workspace_chunks` BEGIN DELETE FROM `workspace_chunks_fts` WHERE `docid`=OLD.`rowid`; END"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_workspace_chunks_fts_AFTER_UPDATE AFTER UPDATE ON `workspace_chunks` BEGIN INSERT INTO `workspace_chunks_fts`(`docid`, `filePath`, `headerHint`, `content`) VALUES (NEW.`rowid`, NEW.`filePath`, NEW.`headerHint`, NEW.`content`); END"
            )
            db.execSQL(
                "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_workspace_chunks_fts_AFTER_INSERT AFTER INSERT ON `workspace_chunks` BEGIN INSERT INTO `workspace_chunks_fts`(`docid`, `filePath`, `headerHint`, `content`) VALUES (NEW.`rowid`, NEW.`filePath`, NEW.`headerHint`, NEW.`content`); END"
            )
            ensureFts5VirtualTable(db)
        }

        /**
         * Version 8 -> 9: Added `session_ltm_facts` table for discrete relational LTM fact storage
         * with bi-temporal (`validAt` / `invalidAt`) tracking and persistent `embeddingBlob` vectors,
         * and migrates existing `chat_sessions.longTermMemory` strings into discrete `LtmFactEntity` rows.
         */
        internal fun migrateV8ToV9(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `session_ltm_facts` (`id` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `tag` TEXT NOT NULL, `content` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `validAt` INTEGER NOT NULL, `invalidAt` INTEGER, `supersededById` TEXT, `accessCount` INTEGER NOT NULL, `lastAccessedAt` INTEGER NOT NULL, `embeddingBlob` BLOB NOT NULL, PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_session_ltm_facts_sessionId_invalidAt` ON `session_ltm_facts` (`sessionId`, `invalidAt`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_session_ltm_facts_sessionId_tag` ON `session_ltm_facts` (`sessionId`, `tag`)"
            )
            backfillLegacySessionMemoryToFacts(db)
        }

        private fun backfillLegacySessionMemoryToFacts(db: SupportSQLiteDatabase) {
            try {
                db.query("SELECT id, longTermMemory, timestamp FROM chat_sessions WHERE longTermMemory IS NOT NULL AND longTermMemory != ''").use { cursor ->
                    val idIdx = cursor.getColumnIndex("id")
                    val memIdx = cursor.getColumnIndex("longTermMemory")
                    val tsIdx = cursor.getColumnIndex("timestamp")
                    if (idIdx < 0 || memIdx < 0) return

                    while (cursor.moveToNext()) {
                        val sessionId = cursor.getString(idIdx) ?: continue
                        val rawLtm = cursor.getString(memIdx) ?: continue
                        val baseTime = if (tsIdx >= 0 && !cursor.isNull(tsIdx)) cursor.getLong(tsIdx) else System.currentTimeMillis()
                        val fragments = LtmConsolidator.splitIntoAtomicFragments(rawLtm)
                        for ((idx, line) in fragments.withIndex()) {
                            val entity = LtmFactEntity.fromTaggedLine(
                                sessionId = sessionId,
                                taggedLine = line,
                                now = baseTime + idx
                            )
                            val values = ContentValues().apply {
                                put("id", entity.id)
                                put("sessionId", entity.sessionId)
                                put("tag", entity.tag)
                                put("content", entity.content)
                                put("createdAt", entity.createdAt)
                                put("validAt", entity.validAt)
                                putNull("invalidAt")
                                putNull("supersededById")
                                put("accessCount", entity.accessCount)
                                put("lastAccessedAt", entity.lastAccessedAt)
                                put("embeddingBlob", entity.embeddingBlob)
                            }
                            db.insert("session_ltm_facts", SQLiteDatabase.CONFLICT_REPLACE, values)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Safe no-op in mocked or empty migration test environments
            }
        }

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureSchemaUpToV6(db)
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureSchemaUpToV6(db)
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureSchemaUpToV6(db)
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureSchemaUpToV6(db)
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = ensureSchemaUpToV6(db)
        }
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) = migrateV6ToV7(db)
        }
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = migrateV7ToV8(db)
        }
        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) = migrateV8ToV9(db)
        }
        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "chat_sessions", "conversationDigest", "TEXT")
                addColumnIfMissing(db, "chat_sessions", "conversationDigestThroughTimestamp", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "chat_sessions", "conversationDigestThroughMessageId", "TEXT")
            }
        }

        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                addColumnIfMissing(db, "chat_messages", "documentName", "TEXT")
                addColumnIfMissing(db, "chat_messages", "documentText", "TEXT")
            }
        }

        val ALL_MIGRATIONS = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11
        )

        private fun supportsFts5Module(db: SupportSQLiteDatabase): Boolean {
            return try {
                db.query("PRAGMA compile_options").use { cursor ->
                    while (cursor.moveToNext()) {
                        val opt = cursor.getString(0) ?: continue
                        if (opt.equals("ENABLE_FTS5", ignoreCase = true)) {
                            return true
                        }
                    }
                }
                false
            } catch (_: Throwable) {
                false
            }
        }

        internal fun ensureFts5VirtualTable(db: SupportSQLiteDatabase) {
            if (!supportsFts5Module(db)) {
                isFts5Available = false
                return
            }
            try {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS workspace_files_fts5 USING fts5(
                        chunkKey UNINDEXED,
                        projectId UNINDEXED,
                        filePath,
                        headerHint,
                        content,
                        tokenize='unicode61'
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS workspace_chunks_fts5_ai AFTER INSERT ON workspace_chunks BEGIN
                        INSERT INTO workspace_files_fts5(rowid, chunkKey, projectId, filePath, headerHint, content)
                        VALUES (new.rowid, new.chunkKey, new.projectId, new.filePath, COALESCE(new.headerHint, ''), new.content);
                    END
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS workspace_chunks_fts5_ad AFTER DELETE ON workspace_chunks BEGIN
                        DELETE FROM workspace_files_fts5 WHERE rowid = old.rowid;
                    END
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TRIGGER IF NOT EXISTS workspace_chunks_fts5_au AFTER UPDATE ON workspace_chunks BEGIN
                        DELETE FROM workspace_files_fts5 WHERE rowid = old.rowid;
                        INSERT INTO workspace_files_fts5(rowid, chunkKey, projectId, filePath, headerHint, content)
                        VALUES (new.rowid, new.chunkKey, new.projectId, new.filePath, COALESCE(new.headerHint, ''), new.content);
                    END
                    """.trimIndent()
                )
                isFts5Available = true
            } catch (e: Throwable) {
                isFts5Available = false
                android.util.Log.w("ChatDatabase", "SQLite FTS5 virtual table setup warning: ${e.message}")
            }
        }

        fun getDatabase(context: Context): ChatDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    ChatDatabase::class.java,
                    "chat_database"
                )
                .addMigrations(*ALL_MIGRATIONS)
                .addCallback(fts5SetupCallback)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
